package com.bankflow.banking.domain.beneficiary.exception;

/** Bénéficiaire introuvable, y compris celui d'un autre client : même réponse. */
public class BeneficiaryNotFoundException extends RuntimeException {

    public BeneficiaryNotFoundException() {
        super("Bénéficiaire introuvable.");
    }
}
