package com.bankflow.banking.api.admin;

import com.bankflow.banking.api.admin.dto.AdminTransactionResponse;
import com.bankflow.banking.api.admin.dto.AdminTransactionsPage;
import com.bankflow.banking.api.security.JwtActors;
import com.bankflow.banking.application.transaction.TransactionService;
import com.bankflow.banking.application.transaction.model.TransactionQuery;
import com.bankflow.banking.domain.transaction.TransactionType;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Opérations de tous les clients pour le tableau de bord administrateur (BF-018-05) : la règle
 * d'accès est dans SecurityConfig, un administrateur de démonstration ne voit que les clients de
 * démonstration.
 */
@RestController
@RequestMapping("/admin")
@Tag(name = "Tableau de bord admin", description = "Opérations de tous les clients")
class AdminTransactionController {

    private final TransactionService transactionService;

    AdminTransactionController(TransactionService transactionService) {
        this.transactionService = transactionService;
    }

    @Operation(summary = "Opérations de tous les clients, de la plus récente à la plus ancienne")
    @GetMapping("/transactions")
    AdminTransactionsPage listTransactions(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) TransactionType type,
            @RequestParam(defaultValue = "0")
                    @Min(value = 0, message = "La page doit être positive.")
                    @Max(value = 10000, message = "La page doit être inférieure à 10 000.")
                    int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = "La taille doit être comprise entre 1 et 100.")
                    @Max(value = 100, message = "La taille doit être comprise entre 1 et 100.")
                    int size) {
        var query = new TransactionQuery(null, type, null, null, null, page, size);
        var result = transactionService.listTransactions(JwtActors.createFrom(jwt), query);
        return AdminTransactionsPage.createFrom(result, AdminTransactionResponse::createFrom);
    }
}
