import { normalizeIban } from '../accounts/accounts.models';
import { IBAN_PATTERN, INVALID_IBAN_MESSAGE } from '../transfer/transfer.models';

/** Un bénéficiaire enregistré du client, pour préremplir l'IBAN d'un virement. */
export interface Beneficiary {
  id: string;
  label: string;
  iban: string;
}

/** Données envoyées à la création ou la modification d'un bénéficiaire. */
export interface BeneficiaryRequest {
  label: string;
  iban: string;
}

/** L'IBAN est enregistré normalisé (sans espaces, en majuscules), comme pour un virement. */
export function toBeneficiaryRequest(label: string, iban: string): BeneficiaryRequest {
  return { label: label.trim(), iban: normalizeIban(iban) };
}

/** Messages français par code métier du ProblemDetail. */
export const BENEFICIARY_ERROR_MESSAGES: Record<string, string> = {
  BENEFICIARY_ACCOUNT_NOT_FOUND: "Ce compte n'existe pas. Vérifiez l'IBAN saisi.",
  BENEFICIARY_ALREADY_EXISTS: 'Un bénéficiaire avec cet IBAN existe déjà.',
  BENEFICIARY_LIMIT_REACHED: 'Vous avez atteint la limite de bénéficiaires enregistrés.',
};

export const LABEL_MAX_LENGTH = 100;
export const EMPTY_MESSAGE = "Vous n'avez encore aucun bénéficiaire enregistré.";
export const EMPTY_HINT = "Ajoutez un bénéficiaire pour remplir plus vite l'IBAN d'un virement.";
export const LOAD_ERROR_MESSAGE = "La liste des bénéficiaires n'a pas pu être chargée.";
export const SAVED_MESSAGE = 'Le bénéficiaire a été enregistré.';
export const DELETED_MESSAGE = 'Le bénéficiaire a été supprimé.';
export const DELETE_CONFIRM_MESSAGE = 'Supprimer ce bénéficiaire ?';
export const DELETE_ERROR_MESSAGE = "Le bénéficiaire n'a pas pu être supprimé. Réessayez.";
export const GENERIC_SAVE_ERROR_MESSAGE = "Le bénéficiaire n'a pas pu être enregistré. Réessayez.";
export { IBAN_PATTERN, INVALID_IBAN_MESSAGE };
