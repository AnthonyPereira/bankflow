import { PageResponse } from '../accounts/accounts.models';

export type { PageResponse };

/** Type d'une opération du tableau des transactions. */
export type TransactionType =
  'DEPOSIT' | 'WITHDRAWAL' | 'TRANSFER_IN' | 'TRANSFER_OUT' | 'COMPENSATION';

export interface AdminTransaction {
  id: string;
  type: TransactionType;
  /** Montant décimal en chaîne, jamais un nombre JavaScript. */
  amount: string;
  currency: string;
  description: string;
  accountId: string;
  createdAt: string;
}

export type AdminTransactionsPageResponse = PageResponse<AdminTransaction>;

/** Filtre par type : chaîne vide pour tous les types. */
export type TransactionTypeFilter = TransactionType | '';

export interface AdminTransactionSearch {
  page: number;
  size: number;
  type: TransactionTypeFilter;
}

export const TYPE_FILTERS: readonly { value: TransactionTypeFilter; label: string }[] = [
  { value: '', label: 'Tous les types' },
  { value: 'DEPOSIT', label: 'Dépôts' },
  { value: 'WITHDRAWAL', label: 'Retraits' },
  { value: 'TRANSFER_IN', label: 'Virements reçus' },
  { value: 'TRANSFER_OUT', label: 'Virements envoyés' },
  { value: 'COMPENSATION', label: 'Compensations' },
];

export const TRANSACTION_TYPE_LABELS: Record<TransactionType, string> = {
  DEPOSIT: 'Dépôt',
  WITHDRAWAL: 'Retrait',
  TRANSFER_IN: 'Virement reçu',
  TRANSFER_OUT: 'Virement envoyé',
  COMPENSATION: 'Compensation',
};
