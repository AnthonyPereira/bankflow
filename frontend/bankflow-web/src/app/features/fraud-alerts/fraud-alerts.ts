import { ChangeDetectionStrategy, Component, inject, linkedSignal, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { HttpErrorResponse } from '@angular/common/http';
import { DateFrPipe } from '../../core/format/date-fr.pipe';
import { Pager } from '../../core/pagination/pager';
import {
  FRAUD_ALERTS_PAGE_SIZE,
  FRAUD_ALERTS_TITLE,
  FraudAlert,
  FraudAlertStatus,
  FraudAlertStatusFilter,
  FraudAlertsPage,
  FraudRuleFilter,
  RULE_FILTERS,
  STATUS_FILTERS,
  STATUS_LABELS,
  ruleLabel,
  severityLabel,
  totalPages as computeTotalPages,
} from './fraud-alerts.models';
import { FraudAlertsService, getFraudAlertErrorMessage } from './fraud-alerts.service';

interface Notice {
  kind: 'success' | 'error';
  text: string;
}

const SUCCESS_MESSAGES: Record<FraudAlertStatus, string> = {
  REVIEWED: 'Alerte marquée comme traitée.',
  DISMISSED: 'Alerte ignorée.',
  OPEN: 'Alerte rouverte.',
};

@Component({
  selector: 'app-fraud-alerts',
  imports: [
    DateFrPipe,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatProgressSpinnerModule,
    Pager,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './fraud-alerts.html',
  styleUrl: './fraud-alerts.scss',
})
export class FraudAlerts {
  private readonly service = inject(FraudAlertsService);

  protected readonly title = FRAUD_ALERTS_TITLE;
  protected readonly pageSize = FRAUD_ALERTS_PAGE_SIZE;
  protected readonly statusFilters = STATUS_FILTERS;
  protected readonly ruleFilters = RULE_FILTERS;
  protected readonly statusLabels = STATUS_LABELS;
  protected readonly ruleLabel = ruleLabel;
  protected readonly severityLabel = severityLabel;

  protected readonly status = signal<FraudAlertStatusFilter>('OPEN');
  protected readonly ruleCode = signal<FraudRuleFilter>('ALL');
  protected readonly pageIndex = signal(0);
  protected readonly alerts = rxResource({
    params: () => ({ page: this.pageIndex(), status: this.status(), ruleCode: this.ruleCode() }),
    stream: ({ params }) => this.service.listAlerts({ ...params, size: FRAUD_ALERTS_PAGE_SIZE }),
  });

  /** Dernière page reçue : elle reste affichée pendant le chargement de la suivante. */
  protected readonly page = linkedSignal<FraudAlertsPage | undefined, FraudAlertsPage | undefined>({
    source: () => (this.alerts.hasValue() ? this.alerts.value() : undefined),
    computation: (value, previous) => value ?? previous?.value,
  });

  /** Identifiant de l'alerte en cours de changement de statut : les boutons sont désactivés. */
  protected readonly updatingId = signal<string | null>(null);
  protected readonly notice = signal<Notice | null>(null);

  protected changeStatus(event: Event): void {
    this.status.set((event.target as HTMLSelectElement).value as FraudAlertStatusFilter);
    this.pageIndex.set(0);
  }

  protected changeRule(event: Event): void {
    this.ruleCode.set((event.target as HTMLSelectElement).value as FraudRuleFilter);
    this.pageIndex.set(0);
  }

  protected changePage(pageIndex: number): void {
    this.pageIndex.set(pageIndex);
  }

  protected update(alert: FraudAlert, status: FraudAlertStatus): void {
    if (this.updatingId() !== null) {
      return;
    }
    this.updatingId.set(alert.id);
    this.notice.set(null);
    this.service.changeStatus(alert.id, status).subscribe({
      next: () => this.afterUpdate('success', SUCCESS_MESSAGES[status]),
      error: (error: unknown) =>
        this.afterUpdate(
          'error',
          error instanceof HttpErrorResponse && error.status === 404
            ? "Cette alerte n'existe plus."
            : getFraudAlertErrorMessage(error),
        ),
    });
  }

  private afterUpdate(kind: Notice['kind'], text: string): void {
    this.updatingId.set(null);
    this.notice.set({ kind, text });
    this.alerts.reload();
  }

  protected pages(current: FraudAlertsPage): number {
    return computeTotalPages(current.totalElements, current.size);
  }
}
