package com.bankflow.banking.api.beneficiary.dto;

import com.bankflow.banking.domain.beneficiary.Beneficiary;
import java.util.UUID;

/** Bénéficiaire vu par le client. */
public record BeneficiaryResponse(UUID id, String label, String iban) {

    public static BeneficiaryResponse createFrom(Beneficiary beneficiary) {
        return new BeneficiaryResponse(
                beneficiary.getId(), beneficiary.getLabel(), beneficiary.getIban());
    }
}
