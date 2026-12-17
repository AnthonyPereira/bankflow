package com.bankflow.banking.application.outbox;

import com.bankflow.banking.domain.account.Account;
import com.bankflow.banking.domain.transaction.Transaction;
import com.bankflow.banking.domain.transaction.TransactionType;
import com.bankflow.banking.domain.transfer.Transfer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Événements métier du Banking Service (contrats {@code contracts/events}). Chaque méthode doit
 * être appelée dans la transaction de l'opération.
 */
@Service
public class BankingEvents {

    public static final String TOPIC_ACCOUNTS = "bank.accounts";
    public static final String TOPIC_TRANSACTIONS = "bank.transactions";
    public static final String TOPIC_TRANSFERS = "bank.transfers";
    public static final String TOPIC_TRANSFER_REVIEWS = "bank.transfer-reviews";

    private final OutboxWriter outbox;

    BankingEvents(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    public void accountCreated(Account account) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("accountId", account.getId().toString());
        payload.put("customerId", account.getCustomerId().toString());
        payload.put("label", account.getLabel());
        payload.put("currency", account.getCurrency().name());
        outbox.append(
                "ACCOUNT",
                account.getId(),
                "AccountCreated",
                TOPIC_ACCOUNTS,
                account.getId().toString(),
                payload,
                account.getCreatedAt());
    }

    public void accountClosed(Account account) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("accountId", account.getId().toString());
        payload.put("customerId", account.getCustomerId().toString());
        outbox.append(
                "ACCOUNT",
                account.getId(),
                "AccountClosed",
                TOPIC_ACCOUNTS,
                account.getId().toString(),
                payload,
                account.getClosedAt());
    }

    public void operationCompleted(Transaction transaction, UUID customerId) {
        var type = transaction.getType();
        String eventType;
        if (type == TransactionType.DEPOSIT) {
            eventType = "DepositCompleted";
        } else if (type == TransactionType.WITHDRAWAL) {
            eventType = "WithdrawalCompleted";
        } else {
            throw new IllegalArgumentException("Type d'opération non publié : " + type);
        }
        var accountId = transaction.getAccountId().toString();
        var payload = new LinkedHashMap<String, Object>();
        payload.put("transactionId", transaction.getId().toString());
        payload.put("accountId", accountId);
        payload.put("customerId", customerId.toString());
        payload.put("amount", formatAmount(transaction.getAmount().amount()));
        payload.put("currency", transaction.getCurrency().name());
        payload.put("balanceAfter", formatAmount(transaction.getBalanceAfter().amount()));
        payload.put("performedByRole", transaction.getPerformedByRole().name());
        outbox.append(
                "TRANSACTION",
                transaction.getId(),
                eventType,
                TOPIC_TRANSACTIONS,
                accountId,
                payload,
                transaction.getCreatedAt());
    }

    public void transferCompleted(Transfer transfer, Account source, Account destination) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("transferId", transfer.getId().toString());
        payload.put("sourceAccountId", transfer.getSourceAccountId().toString());
        payload.put("sourceCustomerId", source.getCustomerId().toString());
        payload.put("destinationAccountId", transfer.getDestinationAccountId().toString());
        payload.put("destinationCustomerId", destination.getCustomerId().toString());
        payload.put("amount", formatAmount(transfer.getAmount().amount()));
        payload.put("currency", transfer.getCurrency().name());
        payload.put("performedByRole", transfer.getPerformedByRole().name());
        var occurredAt =
                transfer.getCompletedAt() != null
                        ? transfer.getCompletedAt()
                        : transfer.getCreatedAt();
        outbox.append(
                "TRANSFER",
                transfer.getId(),
                "TransferCompleted",
                TOPIC_TRANSFERS,
                transfer.getSourceAccountId().toString(),
                payload,
                occurredAt);
    }

    /**
     * Demande de revue d'un virement au-dessus du seuil (ADR-008), publiée sur son propre topic :
     * les consommateurs de {@code bank.transfers} renverraient un type inconnu en DLQ.
     */
    public void transferReviewRequested(Transfer transfer, Account source, Account destination) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("transferId", transfer.getId().toString());
        payload.put("sourceAccountId", transfer.getSourceAccountId().toString());
        payload.put("sourceCustomerId", source.getCustomerId().toString());
        payload.put("destinationAccountId", transfer.getDestinationAccountId().toString());
        payload.put("destinationCustomerId", destination.getCustomerId().toString());
        payload.put("amount", formatAmount(transfer.getAmount().amount()));
        payload.put("currency", transfer.getCurrency().name());
        payload.put("performedByRole", transfer.getPerformedByRole().name());
        outbox.append(
                "TRANSFER",
                transfer.getId(),
                "TransferReviewRequested",
                TOPIC_TRANSFER_REVIEWS,
                transfer.getSourceAccountId().toString(),
                payload,
                transfer.getCreatedAt());
    }

    /** Montant en texte décimal à deux décimales, jamais en nombre JSON. */
    static String formatAmount(BigDecimal value) {
        return value.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }
}
