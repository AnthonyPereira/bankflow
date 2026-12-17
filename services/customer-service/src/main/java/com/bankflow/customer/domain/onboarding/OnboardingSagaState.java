package com.bankflow.customer.domain.onboarding;

/** États de la saga d'initialisation client (ADR-010). */
public enum OnboardingSagaState {
    /** Saga démarrée, {@code OpenWelcomeAccount} envoyé. */
    ACCOUNT_REQUESTED,
    /** Compte ouvert, {@code GrantWelcomeBonus} envoyé. */
    BONUS_REQUESTED,
    /** Compte et bonus obtenus : état terminal. */
    COMPLETED,
    /** Une étape a échoué, {@code CancelWelcome} envoyé pour tout annuler. */
    COMPENSATING,
    /** Compensation effectuée, fiche client suspendue : état terminal. */
    COMPENSATED,
    /** Annulation refusée par la banque (fonds mobilisés) : revue manuelle nécessaire, terminal. */
    MANUAL_REVIEW;

    public boolean isTerminal() {
        return this == COMPLETED || this == COMPENSATED || this == MANUAL_REVIEW;
    }
}
