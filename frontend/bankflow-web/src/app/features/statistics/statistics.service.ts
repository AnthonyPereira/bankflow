import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { inject, Service } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_ERRORS } from '../../core/http/api';
import {
  AnalyticsFilters,
  ExpensesResponse,
  SummaryResponse,
  TrendsResponse,
} from './statistics.models';

const ANALYTICS_URL = `${environment.apiUrl}/analytics/me`;

function toParams(filters: AnalyticsFilters): HttpParams {
  let params = new HttpParams().set('from', filters.from).set('to', filters.to);
  if (filters.accountId) {
    params = params.set('accountId', filters.accountId);
  }
  return params;
}

/** Les erreurs sont affichées par l'écran des statistiques, pas par un message global. */
@Service()
export class StatisticsService {
  private readonly http = inject(HttpClient);

  summary(filters: AnalyticsFilters): Observable<SummaryResponse> {
    return this.request<SummaryResponse>('summary', filters);
  }

  expenses(filters: AnalyticsFilters): Observable<ExpensesResponse> {
    return this.request<ExpensesResponse>('expenses', filters);
  }

  trends(filters: AnalyticsFilters): Observable<TrendsResponse> {
    return this.request<TrendsResponse>('trends', filters);
  }

  private request<T>(endpoint: string, filters: AnalyticsFilters): Observable<T> {
    return this.http.get<T>(`${ANALYTICS_URL}/${endpoint}`, {
      params: toParams(filters),
      context: new HttpContext().set(SILENT_ERRORS, true),
    });
  }
}
