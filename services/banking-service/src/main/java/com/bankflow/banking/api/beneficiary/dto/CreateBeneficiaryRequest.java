package com.bankflow.banking.api.beneficiary.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Locale;

/** Bénéficiaire demandé : l'IBAN est normalisé (espaces retirés, majuscules) avant validation. */
public record CreateBeneficiaryRequest(
        @NotBlank(message = "Le libellé est obligatoire.")
                @Size(max = 80, message = "Le libellé ne peut pas dépasser 80 caractères.")
                String label,
        @NotBlank(message = "L'IBAN est obligatoire.")
                @Size(max = 34, message = "L'IBAN ne peut pas dépasser 34 caractères.")
                String iban) {

    public CreateBeneficiaryRequest {
        if (label != null) {
            label = label.strip();
            if (label.isEmpty()) {
                label = null;
            }
        }
        if (iban != null) {
            iban = iban.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        }
    }
}
