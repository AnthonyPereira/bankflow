export type OperationType = 'DEPOSIT' | 'WITHDRAWAL' | 'TRANSFER_IN' | 'TRANSFER_OUT';

export interface AnalyticsFilters {
  from: string;
  to: string;
  accountId: string | null;
}

export interface CurrencySummary {
  currency: string;
  income: string;
  expenses: string;
  operationCount: number;
}

export interface SummaryResponse {
  from: string;
  to: string;
  currencies: CurrencySummary[];
}

export interface DayPoint {
  date: string;
  income: string;
  expenses: string;
}

export interface ExpensesResponse {
  from: string;
  to: string;
  currencies: { currency: string; days: DayPoint[] }[];
}

export interface TypeTotal {
  type: OperationType;
  total: string;
  operationCount: number;
}

export interface TrendsResponse {
  from: string;
  to: string;
  currencies: { currency: string; byType: TypeTotal[] }[];
}

/** Statistiques d'une devise, après regroupement des trois réponses de l'API. */
export interface CurrencyStatistics {
  currency: string;
  income: string;
  expenses: string;
  operationCount: number;
  days: DayPoint[];
  byType: TypeTotal[];
}

export const OPERATION_TYPE_LABELS: Record<OperationType, string> = {
  DEPOSIT: 'Dépôts',
  WITHDRAWAL: 'Retraits',
  TRANSFER_IN: 'Virements reçus',
  TRANSFER_OUT: 'Virements envoyés',
};

export function getOperationTypeLabel(type: OperationType): string {
  return OPERATION_TYPE_LABELS[type] ?? type;
}

export interface PeriodOption {
  days: number;
  label: string;
}

export const PERIOD_OPTIONS: readonly PeriodOption[] = [
  { days: 30, label: '30 derniers jours' },
  { days: 90, label: '90 derniers jours' },
  { days: 365, label: '12 derniers mois' },
];

/** Date locale au format `YYYY-MM-DD` attendu par l'API. */
export function formatDate(date: Date): string {
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return `${date.getFullYear()}-${month}-${day}`;
}

/** Période glissante de `days` jours, aujourd'hui compris. */
export function getPeriodRange(days: number, today = new Date()): { from: string; to: string } {
  const from = new Date(today);
  from.setDate(from.getDate() - (days - 1));
  return { from: formatDate(from), to: formatDate(today) };
}

/** Réunit les trois réponses, une entrée par devise présente. */
export function combineAnalytics(
  summary: SummaryResponse,
  expenses: ExpensesResponse,
  trends: TrendsResponse,
): CurrencyStatistics[] {
  const byCurrency = new Map<string, CurrencyStatistics>();
  for (const entry of summary.currencies) {
    byCurrency.set(entry.currency, {
      currency: entry.currency,
      income: entry.income,
      expenses: entry.expenses,
      operationCount: entry.operationCount,
      days: [],
      byType: [],
    });
  }
  for (const entry of expenses.currencies) {
    const stats = byCurrency.get(entry.currency);
    if (stats) {
      stats.days = entry.days;
    }
  }
  for (const entry of trends.currencies) {
    const stats = byCurrency.get(entry.currency);
    if (stats) {
      stats.byType = entry.byType;
    }
  }
  return [...byCurrency.values()].sort((a, b) => a.currency.localeCompare(b.currency));
}

/** Vrai quand aucune opération n'a eu lieu sur la période, toutes devises confondues. */
export function hasNoOperations(summary: SummaryResponse): boolean {
  return summary.currencies.every((entry) => entry.operationCount === 0);
}
