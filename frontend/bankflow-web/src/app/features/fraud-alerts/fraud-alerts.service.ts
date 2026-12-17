import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { inject, Service } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_ERRORS } from '../../core/http/api';
import { translateProblem } from '../../core/http/problem-details';
import {
  FraudAlert,
  FraudAlertSearch,
  FraudAlertsPage,
  FraudAlertStatus,
} from './fraud-alerts.models';

const FRAUD_ALERTS_URL = `${environment.apiUrl}/analytics/fraud-alerts`;

const ERROR_MESSAGES: Record<string, string> = {
  ALERT_NOT_FOUND: "Cette alerte n'existe plus.",
};

/** Traduit le `code` du ProblemDetail en français, avec repli sur son `detail`. */
export function getFraudAlertErrorMessage(error: unknown): string {
  return translateProblem(error, ERROR_MESSAGES);
}

/** Les erreurs sont affichées par l'écran, pas par un message global. */
function createSilentContext(): HttpContext {
  return new HttpContext().set(SILENT_ERRORS, true);
}

@Service()
export class FraudAlertsService {
  private readonly http = inject(HttpClient);

  listAlerts(search: FraudAlertSearch): Observable<FraudAlertsPage> {
    let params = new HttpParams()
      .set('status', search.status)
      .set('page', search.page)
      .set('size', search.size);
    if (search.ruleCode !== 'ALL') {
      params = params.set('ruleCode', search.ruleCode);
    }
    return this.http.get<FraudAlertsPage>(FRAUD_ALERTS_URL, {
      params,
      context: createSilentContext(),
    });
  }

  changeStatus(id: string, status: FraudAlertStatus): Observable<FraudAlert> {
    return this.http.patch<FraudAlert>(
      `${FRAUD_ALERTS_URL}/${encodeURIComponent(id)}`,
      { status },
      { context: createSilentContext() },
    );
  }
}
