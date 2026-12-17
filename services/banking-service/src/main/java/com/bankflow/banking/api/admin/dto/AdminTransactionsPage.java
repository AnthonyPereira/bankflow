package com.bankflow.banking.api.admin.dto;

import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Page;

/**
 * Page d'opérations du tableau de bord administrateur (BF-018-05), de la plus récente à la plus
 * ancienne, au format de l'API indépendant de la sérialisation de Spring Data.
 */
public record AdminTransactionsPage(
        List<AdminTransactionResponse> items, int page, int size, long totalElements) {

    public static <S> AdminTransactionsPage createFrom(
            Page<S> source, Function<S, AdminTransactionResponse> mapper) {
        return new AdminTransactionsPage(
                source.getContent().stream().map(mapper).toList(),
                source.getNumber(),
                source.getSize(),
                source.getTotalElements());
    }
}
