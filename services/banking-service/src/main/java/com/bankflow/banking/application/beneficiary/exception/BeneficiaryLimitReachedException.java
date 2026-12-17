package com.bankflow.banking.application.beneficiary.exception;

import com.bankflow.banking.application.beneficiary.BeneficiaryService;

public class BeneficiaryLimitReachedException extends RuntimeException {

    public BeneficiaryLimitReachedException() {
        super(
                "Vous avez atteint la limite de "
                        + BeneficiaryService.MAX_PER_CUSTOMER
                        + " bénéficiaires.");
    }
}
