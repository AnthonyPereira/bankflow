/** Réponse de `GET /analytics/global` : vue d'ensemble de la banque pour l'administrateur. */
export interface GlobalStats {
  customers: number;
  openAlerts: number;
  pendingReviews: number;
  volumes: Volume[];
  daily: DayTotal[];
}

/**
 * Totaux d'une devise sur la fenêtre : `transfers` ne compte chaque virement qu'une seule fois,
 * `operations` est le nombre d'opérations.
 */
export interface Volume {
  currency: string;
  deposits: string;
  withdrawals: string;
  transfers: string;
  operations: number;
}

/** Total journalier d'une devise, du plus ancien au plus récent. */
export interface DayTotal {
  day: string;
  currency: string;
  operations: number;
  total: string;
}

export interface PeriodOption {
  days: number;
  label: string;
}

export const PERIOD_OPTIONS: readonly PeriodOption[] = [
  { days: 7, label: '7 derniers jours' },
  { days: 30, label: '30 derniers jours' },
  { days: 90, label: '90 derniers jours' },
];

/** Somme des opérations de toutes les devises, par jour, pour le graphique. */
export function totalOperationsByDay(daily: DayTotal[]): { day: string; operations: number }[] {
  const byDay = new Map<string, number>();
  for (const entry of daily) {
    byDay.set(entry.day, (byDay.get(entry.day) ?? 0) + entry.operations);
  }
  return [...byDay.entries()]
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([day, operations]) => ({ day, operations }));
}

/** Étiquette française d'un type d'opération du tableau des transactions. */
export const TRANSACTION_TYPE_LABELS: Record<string, string> = {
  DEPOSIT: 'Dépôt',
  WITHDRAWAL: 'Retrait',
  TRANSFER_IN: 'Virement reçu',
  TRANSFER_OUT: 'Virement envoyé',
  COMPENSATION: 'Compensation',
};

export function getTransactionTypeLabel(type: string): string {
  return TRANSACTION_TYPE_LABELS[type] ?? type;
}
