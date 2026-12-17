package com.bankflow.banking.application.statement;

import com.bankflow.banking.application.account.AccountService;
import com.bankflow.banking.application.statement.exception.StatementTooLargeException;
import com.bankflow.banking.application.statement.model.StatementData;
import com.bankflow.banking.application.statement.model.StatementDocument;
import com.bankflow.banking.application.statement.model.StatementFormat;
import com.bankflow.banking.application.statement.model.StatementLine;
import com.bankflow.banking.application.statement.render.StatementCsvRenderer;
import com.bankflow.banking.application.statement.render.StatementPdfRenderer;
import com.bankflow.banking.domain.ledger.LedgerDirection;
import com.bankflow.banking.domain.transaction.Actor;
import com.bankflow.banking.domain.transaction.Transaction;
import com.bankflow.banking.domain.transaction.TransactionRepository;
import com.bankflow.banking.domain.transaction.TransactionType;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Relevé d'un compte sur une période, rendu en CSV ou en PDF. L'accès suit la même règle de
 * visibilité que la consultation du compte (un compte invisible est introuvable).
 */
@Service
public class StatementService {

    static final int MAX_LINES = 5000;

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ISO_LOCAL_DATE;

    private final AccountService accountService;
    private final TransactionRepository transactions;
    private final StatementCsvRenderer csvRenderer;
    private final StatementPdfRenderer pdfRenderer;

    StatementService(
            AccountService accountService,
            TransactionRepository transactions,
            StatementCsvRenderer csvRenderer,
            StatementPdfRenderer pdfRenderer) {
        this.accountService = accountService;
        this.transactions = transactions;
        this.csvRenderer = csvRenderer;
        this.pdfRenderer = pdfRenderer;
    }

    @Transactional(readOnly = true)
    public StatementDocument createStatement(
            Actor actor, UUID accountId, LocalDate from, LocalDate to, StatementFormat format) {
        var account = accountService.getAccount(actor, accountId);
        var start = from.atStartOfDay(PARIS).toInstant();
        var end = to.plusDays(1).atStartOfDay(PARIS).toInstant();
        var entries =
                transactions.findStatementEntries(
                        account.getId(), start, end, PageRequest.of(0, MAX_LINES + 1));
        if (entries.size() > MAX_LINES) {
            throw new StatementTooLargeException();
        }
        var data = new StatementData(account.getAccountNumber(), from, to, createLines(entries));
        return new StatementDocument(
                render(data, format), format.fileName(from, to), format.mediaType());
    }

    /** Lignes du relevé du plus ancien au plus récent, dans la devise du compte. */
    private List<StatementLine> createLines(List<Transaction> entries) {
        if (entries.isEmpty()) {
            return List.of();
        }
        var compensatedTypes = findCompensatedTypes(entries);
        var lines = new ArrayList<StatementLine>(entries.size());
        for (var transaction : entries) {
            var direction =
                    transaction.getType() == TransactionType.COMPENSATION
                            ? compensatedTypes
                                    .get(transaction.getCompensatesTransactionId())
                                    .getDirection()
                                    .createOpposite()
                            : transaction.getType().getDirection();
            var amount = transaction.getAmount().toApiString();
            lines.add(
                    new StatementLine(
                            DAY.format(transaction.getCreatedAt().atZone(PARIS)),
                            label(transaction.getType()),
                            transaction.getDescription(),
                            direction == LedgerDirection.DEBIT ? "-" + amount : amount,
                            transaction.getBalanceAfter().toApiString()));
        }
        return lines;
    }

    /** Type de l'opération compensée par chaque compensation du relevé. */
    private Map<UUID, TransactionType> findCompensatedTypes(List<Transaction> entries) {
        var compensatedIds =
                entries.stream()
                        .map(Transaction::getCompensatesTransactionId)
                        .filter(Objects::nonNull)
                        .toList();
        if (compensatedIds.isEmpty()) {
            return Map.of();
        }
        return transactions.findAllById(compensatedIds).stream()
                .collect(Collectors.toMap(Transaction::getId, Transaction::getType));
    }

    /** Type en français, pour les colonnes de relevé. */
    private static String label(TransactionType type) {
        return switch (type) {
            case DEPOSIT -> "Dépôt";
            case WITHDRAWAL -> "Retrait";
            case TRANSFER_IN -> "Virement reçu";
            case TRANSFER_OUT -> "Virement émis";
            case COMPENSATION -> "Annulation";
        };
    }

    private byte[] render(StatementData data, StatementFormat format) {
        return format == StatementFormat.CSV ? csvRenderer.render(data) : pdfRenderer.render(data);
    }
}
