import { ChangeDetectionStrategy, Component, inject, linkedSignal, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { HttpErrorResponse } from '@angular/common/http';
import { RouterLink } from '@angular/router';
import { AmountPipe } from '../../core/format/amount.pipe';
import { DateFrPipe } from '../../core/format/date-fr.pipe';
import { Pager } from '../../core/pagination/pager';
import {
  FRAUD_REVIEWS_TITLE,
  FraudDecision,
  FraudReview,
  FraudReviewFilter,
  MAX_REASON_LENGTH,
  PageResponse,
  STATUS_FILTERS,
  STATUS_LABELS,
} from './fraud-reviews.models';
import { FraudReviewsService, getFraudReviewErrorMessage } from './fraud-reviews.service';

export const FRAUD_REVIEWS_PAGE_SIZE = 20;

interface Notice {
  kind: 'success' | 'conflict' | 'error';
  text: string;
}

const SUCCESS_MESSAGE = 'Décision enregistrée. Le virement sera traité dans quelques instants.';
const CONFLICT_MESSAGE = 'Ce virement a déjà été traité.';

@Component({
  selector: 'app-fraud-reviews',
  imports: [
    AmountPipe,
    DateFrPipe,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatProgressSpinnerModule,
    Pager,
    ReactiveFormsModule,
    RouterLink,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './fraud-reviews.html',
  styleUrl: './fraud-reviews.scss',
})
export class FraudReviews {
  private readonly service = inject(FraudReviewsService);

  protected readonly title = FRAUD_REVIEWS_TITLE;
  protected readonly pageSize = FRAUD_REVIEWS_PAGE_SIZE;
  protected readonly statusFilters = STATUS_FILTERS;
  protected readonly statusLabels = STATUS_LABELS;
  protected readonly maxReasonLength = MAX_REASON_LENGTH;

  protected readonly status = signal<FraudReviewFilter>('OPEN');
  protected readonly pageIndex = signal(0);
  protected readonly reviews = rxResource({
    params: () => ({ page: this.pageIndex(), status: this.status() }),
    stream: ({ params }) => this.service.listReviews({ ...params, size: FRAUD_REVIEWS_PAGE_SIZE }),
  });

  /** Dernière page reçue : elle reste affichée pendant le chargement de la suivante. */
  protected readonly page = linkedSignal<
    PageResponse<FraudReview> | undefined,
    PageResponse<FraudReview> | undefined
  >({
    source: () => (this.reviews.hasValue() ? this.reviews.value() : undefined),
    computation: (value, previous) => value ?? previous?.value,
  });

  /** Revue dont la validation attend une confirmation inline. */
  protected readonly confirmingId = signal<string | null>(null);
  /** Revue dont le refus attend un motif. */
  protected readonly rejectingId = signal<string | null>(null);
  protected readonly reasonControl = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(MAX_REASON_LENGTH)],
  });
  /** Identifiant de la revue en cours de décision : les boutons sont désactivés. */
  protected readonly decidingId = signal<string | null>(null);
  protected readonly notice = signal<Notice | null>(null);

  protected changeStatus(event: Event): void {
    this.status.set((event.target as HTMLSelectElement).value as FraudReviewFilter);
    this.pageIndex.set(0);
    this.resetInline();
  }

  protected changePage(pageIndex: number): void {
    this.pageIndex.set(pageIndex);
    this.resetInline();
  }

  protected askConfirm(id: string): void {
    this.resetInline();
    this.confirmingId.set(id);
  }

  protected askReject(id: string): void {
    this.resetInline();
    this.rejectingId.set(id);
    this.reasonControl.reset();
  }

  protected cancel(): void {
    this.resetInline();
  }

  protected decide(review: FraudReview, decision: FraudDecision): void {
    if (this.decidingId() !== null) {
      return;
    }
    const reason = decision === 'REJECT' ? this.reasonControl.value.trim() : null;
    if (decision === 'REJECT' && !reason) {
      this.reasonControl.markAsTouched();
      return;
    }
    this.decidingId.set(review.id);
    this.notice.set(null);
    this.service.decide(review.id, { decision, reason }).subscribe({
      next: () => this.afterDecision('success', SUCCESS_MESSAGE),
      error: (error: unknown) =>
        error instanceof HttpErrorResponse && error.status === 409
          ? this.afterDecision('conflict', CONFLICT_MESSAGE)
          : this.afterDecision('error', getFraudReviewErrorMessage(error)),
    });
  }

  private afterDecision(kind: Notice['kind'], text: string): void {
    this.decidingId.set(null);
    this.resetInline();
    this.notice.set({ kind, text });
    this.reviews.reload();
  }

  private resetInline(): void {
    this.confirmingId.set(null);
    this.rejectingId.set(null);
  }
}
