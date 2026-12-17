import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { inject, Service } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_ERRORS } from '../../core/http/api';
import {
  AdminTransactionSearch,
  AdminTransactionsPageResponse,
  TransactionTypeFilter,
} from './admin-transactions.models';

const TRANSACTIONS_URL = `${environment.apiUrl}/admin/transactions`;

/** Les erreurs sont affichées par l'écran des transactions, pas par un message global. */
@Service()
export class AdminTransactionsService {
  private readonly http = inject(HttpClient);

  listTransactions(search: AdminTransactionSearch): Observable<AdminTransactionsPageResponse> {
    let params = new HttpParams().set('page', search.page).set('size', search.size);
    if (search.type) {
      params = params.set('type', search.type);
    }
    return this.http.get<AdminTransactionsPageResponse>(TRANSACTIONS_URL, {
      params,
      context: new HttpContext().set(SILENT_ERRORS, true),
    });
  }
}

export function isTypeFilter(value: string): value is Exclude<TransactionTypeFilter, ''> {
  return value !== '';
}
