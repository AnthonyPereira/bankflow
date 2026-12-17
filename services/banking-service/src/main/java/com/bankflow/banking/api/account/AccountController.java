package com.bankflow.banking.api.account;

import com.bankflow.banking.api.account.dto.AccountResponse;
import com.bankflow.banking.api.account.dto.AccountSummaryResponse;
import com.bankflow.banking.api.account.dto.BalanceResponse;
import com.bankflow.banking.api.account.dto.CreateAccountRequest;
import com.bankflow.banking.api.error.FieldValidationException;
import com.bankflow.banking.api.page.PageResponse;
import com.bankflow.banking.api.security.JwtActors;
import com.bankflow.banking.application.account.AccountService;
import com.bankflow.banking.application.statement.StatementService;
import com.bankflow.banking.application.statement.model.StatementFormat;
import com.bankflow.banking.domain.account.Account;
import com.bankflow.banking.domain.transaction.Actor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
@RequestMapping("/accounts")
class AccountController {

    private final AccountService accountService;
    private final StatementService statementService;
    private final Clock clock;

    AccountController(
            AccountService accountService, StatementService statementService, Clock clock) {
        this.accountService = accountService;
        this.statementService = statementService;
        this.clock = clock;
    }

    @PostMapping
    ResponseEntity<AccountResponse> createAccount(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateAccountRequest request) {
        var account = openAccount(JwtActors.createFrom(jwt), request);
        var location =
                ServletUriComponentsBuilder.fromCurrentContextPath()
                        .path("/accounts/{id}")
                        .buildAndExpand(account.getId())
                        .toUri();
        return ResponseEntity.created(location).body(AccountResponse.createFrom(account));
    }

    private Account openAccount(Actor actor, CreateAccountRequest request) {
        if (!actor.isAdmin()) {
            if (request.customerId() != null) {
                throw new FieldValidationException(
                        "customerId", "Ce champ est réservé aux conseillers.");
            }
            return accountService.openAccount(actor.userId(), request.currency(), request.label());
        }
        if (request.customerId() == null) {
            throw new FieldValidationException("customerId", "Choisissez le client.");
        }
        return accountService.openAccountForCustomer(
                actor, request.customerId(), request.currency(), request.label());
    }

    @GetMapping
    PageResponse<AccountResponse> listAccounts(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) UUID customerId,
            @RequestParam(defaultValue = "0")
                    @Min(value = 0, message = "La page doit être positive.")
                    @Max(value = 10000, message = "La page doit être inférieure à 10 000.")
                    int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = "La taille doit être comprise entre 1 et 100.")
                    @Max(value = 100, message = "La taille doit être comprise entre 1 et 100.")
                    int size) {
        // Le filtre est réservé aux administrateurs : un client ne voit que ses comptes
        var accounts =
                accountService.listAccounts(JwtActors.createFrom(jwt), customerId, page, size);
        return PageResponse.createFrom(accounts, AccountResponse::createFrom);
    }

    /** Chemin littéral : prioritaire sur {@code /{id}}, il n'est jamais lu comme un identifiant. */
    @GetMapping("/summary")
    AccountSummaryResponse getSummary() {
        return AccountSummaryResponse.createFrom(accountService.getSummary());
    }

    @GetMapping("/{id}")
    AccountResponse getAccount(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return AccountResponse.createFrom(accountService.getAccount(JwtActors.createFrom(jwt), id));
    }

    @GetMapping("/{id}/balance")
    BalanceResponse getBalance(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        var account = accountService.getAccount(JwtActors.createFrom(jwt), id);
        return BalanceResponse.createFrom(account, clock.instant());
    }

    /** Relevé du compte en CSV ou PDF, sur une période bornée (366 jours au plus). */
    @GetMapping("/{id}/statement")
    ResponseEntity<byte[]> getStatement(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to,
            @RequestParam(required = false) String format) {
        if (from == null) {
            throw new FieldValidationException("from", "La date de début est obligatoire.");
        }
        if (to == null) {
            throw new FieldValidationException("to", "La date de fin est obligatoire.");
        }
        if (format == null) {
            throw new FieldValidationException("format", "Le format est obligatoire (csv ou pdf).");
        }
        var statementFormat = parseFormat(format);
        if (from.isAfter(to)) {
            throw new FieldValidationException("from", "La date de début doit précéder la fin.");
        }
        if (ChronoUnit.DAYS.between(from, to) >= 366) {
            throw new FieldValidationException(
                    "from", "La période ne peut pas dépasser 366 jours.");
        }
        var document =
                statementService.createStatement(
                        JwtActors.createFrom(jwt), id, from, to, statementFormat);
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(document.mediaType()));
        headers.setContentDisposition(
                ContentDisposition.attachment()
                        .filename(document.fileName(), StandardCharsets.UTF_8)
                        .build());
        return new ResponseEntity<>(document.content(), headers, HttpStatus.OK);
    }

    private static StatementFormat parseFormat(String format) {
        try {
            return StatementFormat.valueOf(format.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new FieldValidationException("format", "Le format attendu est csv ou pdf.");
        }
    }

    @PostMapping("/{id}/close")
    AccountResponse closeAccount(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return AccountResponse.createFrom(
                accountService.closeAccount(JwtActors.createFrom(jwt), id));
    }
}
