package com.bankflow.banking.application.beneficiary.exception;

/** L'IBAN ne désigne aucun compte actif de la banque. */
public class BeneficiaryAccountNotFoundException extends RuntimeException {

    public BeneficiaryAccountNotFoundException() {
        super("Aucun compte actif de la banque ne correspond à cet IBAN.");
    }
}
