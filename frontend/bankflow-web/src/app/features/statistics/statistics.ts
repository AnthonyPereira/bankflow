import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { AmountPipe } from '../../core/format/amount.pipe';
import { MAX_ACCOUNT_CHOICES } from '../accounts/accounts.models';
import { AccountsService } from '../accounts/accounts.service';
import { StatisticChart } from './statistic-chart';
import {
  AnalyticsFilters,
  combineAnalytics,
  CurrencyStatistics,
  DayPoint,
  getOperationTypeLabel,
  getPeriodRange,
  hasNoOperations,
  OperationType,
  PERIOD_OPTIONS,
} from './statistics.models';
import { StatisticsService } from './statistics.service';

const EMPTY_ACCOUNT = 'Tous mes comptes';

@Component({
  selector: 'app-statistics',
  imports: [
    AmountPipe,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatProgressSpinnerModule,
    StatisticChart,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './statistics.html',
  styleUrl: './statistics.scss',
})
export class Statistics {
  private readonly statisticsService = inject(StatisticsService);
  private readonly accountsService = inject(AccountsService);

  protected readonly periodOptions = PERIOD_OPTIONS;
  protected readonly periodDays = signal(PERIOD_OPTIONS[0].days);
  /** Chaîne vide : tous les comptes. */
  protected readonly accountId = signal('');
  protected readonly emptyAccountChoice = EMPTY_ACCOUNT;

  protected readonly accounts = rxResource({
    stream: () => this.accountsService.listAccounts(0, MAX_ACCOUNT_CHOICES, true),
  });

  // Une ressource par endpoint : chacune se recharge indépendamment des autres.
  protected readonly summary = rxResource({
    params: () => this.getFilters(),
    stream: ({ params }) => this.statisticsService.summary(params),
  });
  protected readonly expenses = rxResource({
    params: () => this.getFilters(),
    stream: ({ params }) => this.statisticsService.expenses(params),
  });
  protected readonly trends = rxResource({
    params: () => this.getFilters(),
    stream: ({ params }) => this.statisticsService.trends(params),
  });

  protected readonly hasError = computed(
    () => !!(this.summary.error() || this.expenses.error() || this.trends.error()),
  );
  protected readonly isReady = computed(
    () => this.summary.hasValue() && this.expenses.hasValue() && this.trends.hasValue(),
  );

  /** Statistiques regroupées par devise, une fois les trois réponses reçues. */
  protected readonly currencies = computed(() => {
    const summary = this.summary.value();
    const expenses = this.expenses.value();
    const trends = this.trends.value();
    return summary && expenses && trends ? combineAnalytics(summary, expenses, trends) : undefined;
  });

  protected readonly isEmpty = computed(() =>
    this.summary.hasValue() ? hasNoOperations(this.summary.value()) : false,
  );

  protected readonly accountsList = computed(() =>
    this.accounts.hasValue()
      ? this.accounts.value().content.filter((account) => account.status === 'ACTIVE')
      : [],
  );

  private getFilters(): AnalyticsFilters {
    const { from, to } = getPeriodRange(this.periodDays());
    return { from, to, accountId: this.accountId() || null };
  }

  protected retry(): void {
    this.summary.reload();
    this.expenses.reload();
    this.trends.reload();
  }

  protected changePeriod(event: Event): void {
    this.periodDays.set(Number((event.target as HTMLSelectElement).value));
  }

  protected changeAccount(event: Event): void {
    this.accountId.set((event.target as HTMLSelectElement).value);
  }

  /** Convertit un montant en nombre pour chart.js uniquement (jamais pour un montant affiché). */
  protected toNumber(amount: string): number {
    return Number(amount);
  }

  protected getDayLabel(day: DayPoint): string {
    return `${day.date.slice(8)}/${day.date.slice(5, 7)}`;
  }

  protected getTypeLabel(type: OperationType): string {
    return getOperationTypeLabel(type);
  }

  /** Types d'opération représentés dans l'anneau, dans l'ordre métier. */
  protected getDonutTypes(stats: CurrencyStatistics): OperationType[] {
    const order: OperationType[] = ['DEPOSIT', 'WITHDRAWAL', 'TRANSFER_IN', 'TRANSFER_OUT'];
    return order.filter((type) =>
      stats.byType.some((entry) => entry.type === type && this.toNumber(entry.total) > 0),
    );
  }

  protected getTotal(stats: CurrencyStatistics, type: OperationType): string {
    return stats.byType.find((entry) => entry.type === type)?.total ?? '0.00';
  }

  protected buildBarConfig(stats: CurrencyStatistics) {
    return {
      type: 'bar' as const,
      data: {
        labels: stats.days.map((day) => this.getDayLabel(day)),
        datasets: [
          {
            label: 'Revenus',
            data: stats.days.map((day) => this.toNumber(day.income)),
            backgroundColor: '#2e7d32',
          },
          {
            label: 'Dépenses',
            data: stats.days.map((day) => this.toNumber(day.expenses)),
            backgroundColor: '#c62828',
          },
        ],
      },
      options: { responsive: true },
    };
  }

  protected buildDonutConfig(stats: CurrencyStatistics) {
    const types = this.getDonutTypes(stats);
    return {
      type: 'doughnut' as const,
      data: {
        labels: types.map((type) => this.getTypeLabel(type)),
        datasets: [
          {
            data: types.map((type) => this.toNumber(this.getTotal(stats, type))),
          },
        ],
      },
      options: { responsive: true },
    };
  }
}
