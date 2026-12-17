import { PageResponse } from '../accounts/accounts.models';

export type { PageResponse };

/** Statut d'une revue de fraude côté API. */
export type FraudReviewStatus = 'OPEN' | 'APPROVED' | 'REJECTED';

/** Filtre de statut de la liste : « En attente » par défaut. */
export type FraudReviewFilter = FraudReviewStatus;

export interface FraudReview {
  id: string;
  transferId: string;
  /** Montant décimal en chaîne, jamais un nombre JavaScript. */
  amount: string;
  currency: string;
  sourceAccountId: string;
  sourceCustomerId: string;
  destinationAccountId: string;
  destinationCustomerId: string;
  status: FraudReviewStatus;
  reason: string | null;
  requestedAt: string;
  decidedAt: string | null;
}

export interface FraudReviewSearch {
  page: number;
  size: number;
  status: FraudReviewFilter;
}

export type FraudDecision = 'APPROVE' | 'REJECT';

export interface FraudDecisionRequest {
  decision: FraudDecision;
  reason: string | null;
}

export const STATUS_FILTERS: readonly { value: FraudReviewFilter; label: string }[] = [
  { value: 'OPEN', label: 'En attente' },
  { value: 'APPROVED', label: 'Validés' },
  { value: 'REJECTED', label: 'Refusés' },
];

export const STATUS_LABELS: Record<FraudReviewStatus, string> = {
  OPEN: 'En attente',
  APPROVED: 'Validé',
  REJECTED: 'Refusé',
};

export const FRAUD_REVIEWS_TITLE = 'Virements en attente';
export const MAX_REASON_LENGTH = 280;
