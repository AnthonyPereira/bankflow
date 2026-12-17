/** Statut d'une alerte de fraude côté API. */
export type FraudAlertStatus = 'OPEN' | 'REVIEWED' | 'DISMISSED';

/** Filtre de statut de la liste : « À traiter » par défaut. */
export type FraudAlertStatusFilter = FraudAlertStatus;

/** Codes des règles de détection de fraude. */
export type FraudRuleCode = 'HIGH_AMOUNT' | 'RAPID_SUCCESSION' | 'CUMULATIVE_AMOUNT';

/** Filtre par règle, « Toutes les règles » inclus. */
export type FraudRuleFilter = FraudRuleCode | 'ALL';

export interface FraudAlert {
  id: string;
  ruleCode: FraudRuleCode;
  severity: string;
  description: string;
  status: FraudAlertStatus;
  customerId: string;
  transferId: string | null;
  demo: boolean;
  createdAt: string;
}

/** Page renvoyée par l'API : les alertes sont dans `items`, sans `totalPages`. */
export interface FraudAlertsPage {
  items: FraudAlert[];
  page: number;
  size: number;
  totalElements: number;
}

export interface FraudAlertSearch {
  page: number;
  size: number;
  status: FraudAlertStatusFilter;
  ruleCode: FraudRuleFilter;
}

export const STATUS_FILTERS: readonly { value: FraudAlertStatusFilter; label: string }[] = [
  { value: 'OPEN', label: 'À traiter' },
  { value: 'REVIEWED', label: 'Traitées' },
  { value: 'DISMISSED', label: 'Ignorées' },
];

export const STATUS_LABELS: Record<FraudAlertStatus, string> = {
  OPEN: 'À traiter',
  REVIEWED: 'Traitée',
  DISMISSED: 'Ignorée',
};

export const RULE_FILTERS: readonly { value: FraudRuleFilter; label: string }[] = [
  { value: 'ALL', label: 'Toutes les règles' },
  { value: 'HIGH_AMOUNT', label: 'Montant élevé' },
  { value: 'RAPID_SUCCESSION', label: 'Opérations rapprochées' },
  { value: 'CUMULATIVE_AMOUNT', label: 'Cumul élevé' },
];

export const RULE_LABELS: Record<FraudRuleCode, string> = {
  HIGH_AMOUNT: 'Montant élevé',
  RAPID_SUCCESSION: 'Opérations rapprochées',
  CUMULATIVE_AMOUNT: 'Cumul élevé',
};

export const SEVERITY_LABELS: Record<string, string> = {
  HIGH: 'Haute',
  MEDIUM: 'Moyenne',
  LOW: 'Basse',
};

export const FRAUD_ALERTS_TITLE = 'Alertes de fraude';
export const FRAUD_ALERTS_PAGE_SIZE = 20;

/** Nom de règle en clair, avec repli sur le code brut si une nouvelle règle apparaît. */
export function ruleLabel(ruleCode: string): string {
  return RULE_LABELS[ruleCode as FraudRuleCode] ?? ruleCode;
}

/** Gravité en clair, avec repli sur la valeur brute. */
export function severityLabel(severity: string): string {
  return SEVERITY_LABELS[severity] ?? severity;
}

/** Nombre de pages déduit du total et de la taille de page, au minimum 1. */
export function totalPages(totalElements: number, size: number): number {
  return Math.max(Math.ceil(totalElements / size), 1);
}
