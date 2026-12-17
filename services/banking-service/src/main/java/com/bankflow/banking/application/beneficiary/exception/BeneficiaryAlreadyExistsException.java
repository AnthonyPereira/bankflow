package com.bankflow.banking.application.beneficiary.exception;

/** Le client a déjà un bénéficiaire avec cet IBAN. */
public class BeneficiaryAlreadyExistsException extends RuntimeException {

    public BeneficiaryAlreadyExistsException() {
        super("Ce bénéficiaire existe déjà.");
    }
}
