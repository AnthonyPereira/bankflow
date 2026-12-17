import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { inject, Service } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_ERRORS } from '../../core/http/api';
import { translateProblem } from '../../core/http/problem-details';
import {
  FraudDecisionRequest,
  FraudReview,
  FraudReviewSearch,
  PageResponse,
} from './fraud-reviews.models';

const FRAUD_REVIEWS_URL = `${environment.apiUrl}/analytics/fraud-reviews`;

const ERROR_MESSAGES: Record<string, string> = {
  REVIEW_ALREADY_DECIDED: 'Ce virement a déjà été traité.',
};

/** Traduit le `code` du ProblemDetail en français, avec repli sur son `detail`. */
export function getFraudReviewErrorMessage(error: unknown): string {
  return translateProblem(error, ERROR_MESSAGES);
}

/** Les erreurs sont affichées par l'écran, pas par un message global. */
function createSilentContext(): HttpContext {
  return new HttpContext().set(SILENT_ERRORS, true);
}

@Service()
export class FraudReviewsService {
  private readonly http = inject(HttpClient);

  listReviews(search: FraudReviewSearch): Observable<PageResponse<FraudReview>> {
    const params = new HttpParams()
      .set('status', search.status)
      .set('page', search.page)
      .set('size', search.size);
    return this.http.get<PageResponse<FraudReview>>(FRAUD_REVIEWS_URL, {
      params,
      context: createSilentContext(),
    });
  }

  decide(id: string, request: FraudDecisionRequest): Observable<FraudReview> {
    return this.http.post<FraudReview>(
      `${FRAUD_REVIEWS_URL}/${encodeURIComponent(id)}/decision`,
      request,
      { context: createSilentContext() },
    );
  }
}
