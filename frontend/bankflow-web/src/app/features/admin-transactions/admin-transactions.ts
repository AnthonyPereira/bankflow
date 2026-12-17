import { ChangeDetectionStrategy, Component, inject, linkedSignal, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { AmountPipe } from '../../core/format/amount.pipe';
import { DateFrPipe } from '../../core/format/date-fr.pipe';
import { Pager } from '../../core/pagination/pager';
import {
  AdminTransactionsPageResponse,
  TransactionTypeFilter,
  TYPE_FILTERS,
  TRANSACTION_TYPE_LABELS,
} from './admin-transactions.models';
import { AdminTransactionsService } from './admin-transactions.service';

export const ADMIN_TRANSACTIONS_PAGE_SIZE = 20;

@Component({
  selector: 'app-admin-transactions',
  imports: [
    AmountPipe,
    DateFrPipe,
    MatFormFieldModule,
    MatInputModule,
    MatProgressSpinnerModule,
    Pager,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './admin-transactions.html',
  styleUrl: './admin-transactions.scss',
})
export class AdminTransactions {
  private readonly service = inject(AdminTransactionsService);

  protected readonly title = 'Transactions';
  protected readonly pageSize = ADMIN_TRANSACTIONS_PAGE_SIZE;
  protected readonly typeFilters = TYPE_FILTERS;
  protected readonly typeLabels = TRANSACTION_TYPE_LABELS;

  protected readonly type = signal<TransactionTypeFilter>('');
  protected readonly pageIndex = signal(0);
  protected readonly transactions = rxResource({
    params: () => ({ page: this.pageIndex(), type: this.type() }),
    stream: ({ params }) =>
      this.service.listTransactions({ ...params, size: ADMIN_TRANSACTIONS_PAGE_SIZE }),
  });

  /** Dernière page reçue : elle reste affichée pendant le chargement de la suivante. */
  protected readonly page = linkedSignal<
    AdminTransactionsPageResponse | undefined,
    AdminTransactionsPageResponse | undefined
  >({
    source: () => (this.transactions.hasValue() ? this.transactions.value() : undefined),
    computation: (value, previous) => value ?? previous?.value,
  });

  protected changeType(event: Event): void {
    this.type.set((event.target as HTMLSelectElement).value as TransactionTypeFilter);
    this.pageIndex.set(0);
  }

  protected changePage(pageIndex: number): void {
    this.pageIndex.set(pageIndex);
  }
}
