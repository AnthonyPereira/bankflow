package com.bankflow.banking.api.admin.dto;

import com.bankflow.banking.application.transaction.model.TransactionView;
import com.bankflow.banking.domain.money.Currency;
import com.bankflow.banking.domain.transaction.TransactionType;
import java.time.Instant;
import java.util.UUID;

/**
 * Opération du tableau de bord administrateur (BF-018-05) : les champs utiles à la liste, sans
 * sensibilité client. Le montant est un texte à deux décimales.
 */
public record AdminTransactionResponse(
        UUID id,
        TransactionType type,
        String amount,
        Currency currency,
        String description,
        UUID accountId,
        Instant createdAt) {

    public static AdminTransactionResponse createFrom(TransactionView view) {
        var transaction = view.transaction();
        return new AdminTransactionResponse(
                transaction.getId(),
                transaction.getType(),
                transaction.getAmount().toApiString(),
                transaction.getCurrency(),
                transaction.getDescription(),
                transaction.getAccountId(),
                transaction.getCreatedAt());
    }
}
