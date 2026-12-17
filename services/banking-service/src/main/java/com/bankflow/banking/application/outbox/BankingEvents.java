package com.bankflow.banking.application.outbox;

import com.bankflow.banking.domain.account.Account;
import com.bankflow.banking.domain.transaction.Transaction;
import com.bankflow.banking.domain.transaction.TransactionType;
import com.bankflow.banking.domain.transfer.Transfer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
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
    public static final String TOPIC_TRANSFER_OUTCOMES = "bank.transfer-outcomes";
    public static final String TOPIC_ONBOARDING_REPLIES = "bank.onboarding-replies";

    private final OutboxWriter outbox;
    private final Clock clock;

    BankingEvents(OutboxWriter outbox, Clock clock) {
        this.outbox = outbox;
        this.clock = clock;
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

    /**
     * Annulation d'un dépôt ou d'un retrait par une écriture inverse, publiée sur le même topic et
     * avec la même clé que l'opération d'origine. {@code originalOccurredAt} porte le moment de
     * l'opération annulée : les statistiques se déduisent sur son jour, pas celui de la
     * compensation.
     */
    public void operationCompensated(
            Transaction compensation, Transaction original, UUID customerId) {
        var accountId = original.getAccountId().toString();
        var payload = new LinkedHashMap<String, Object>();
        payload.put("transactionId", compensation.getId().toString());
        payload.put("compensatedTransactionId", original.getId().toString());
        payload.put("compensatedType", original.getType().name());
        payload.put("originalOccurredAt", original.getCreatedAt().toString());
        payload.put("accountId", accountId);
        payload.put("customerId", customerId.toString());
        payload.put("amount", formatAmount(compensation.getAmount().amount()));
        payload.put("currency", compensation.getCurrency().name());
        payload.put("performedByRole", compensation.getPerformedByRole().name());
        outbox.append(
                "TRANSACTION",
                compensation.getId(),
                "OperationCompensated",
                TOPIC_TRANSACTIONS,
                accountId,
                payload,
                compensation.getCreatedAt());
    }

    /**
     * {@code reviewed} vaut vrai seulement pour un virement exécuté après validation d'un
     * conseiller (ADR-008) ; le champ facultatif du contrat est alors ajouté au payload.
     */
    public void transferCompleted(
            Transfer transfer, Account source, Account destination, boolean reviewed) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("transferId", transfer.getId().toString());
        payload.put("sourceAccountId", transfer.getSourceAccountId().toString());
        payload.put("sourceCustomerId", source.getCustomerId().toString());
        payload.put("destinationAccountId", transfer.getDestinationAccountId().toString());
        payload.put("destinationCustomerId", destination.getCustomerId().toString());
        payload.put("amount", formatAmount(transfer.getAmount().amount()));
        payload.put("currency", transfer.getCurrency().name());
        payload.put("performedByRole", transfer.getPerformedByRole().name());
        if (reviewed) {
            payload.put("reviewed", true);
        }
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
     * les consommateurs de {@code bank.transfers} renverraient un type inconnu en DLQ. {@code demo}
     * indique si le client source est un client de démonstration (ADR-007) : l'administrateur de
     * démonstration ne décide que ces revues.
     */
    public void transferReviewRequested(
            Transfer transfer, Account source, Account destination, boolean demo) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("transferId", transfer.getId().toString());
        payload.put("sourceAccountId", transfer.getSourceAccountId().toString());
        payload.put("sourceCustomerId", source.getCustomerId().toString());
        payload.put("destinationAccountId", transfer.getDestinationAccountId().toString());
        payload.put("destinationCustomerId", destination.getCustomerId().toString());
        payload.put("amount", formatAmount(transfer.getAmount().amount()));
        payload.put("currency", transfer.getCurrency().name());
        payload.put("performedByRole", transfer.getPerformedByRole().name());
        payload.put("demo", demo);
        outbox.append(
                "TRANSFER",
                transfer.getId(),
                "TransferReviewRequested",
                TOPIC_TRANSFER_REVIEWS,
                transfer.getSourceAccountId().toString(),
                payload,
                transfer.getCreatedAt());
    }

    /**
     * Refus d'un virement en attente de revue (ADR-008), publié sur son propre topic : les
     * consommateurs de {@code bank.transfers} renverraient un type inconnu en DLQ.
     */
    public void transferRejected(
            Transfer transfer,
            Account source,
            Account destination,
            String reasonCode,
            String reason) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("transferId", transfer.getId().toString());
        payload.put("sourceAccountId", transfer.getSourceAccountId().toString());
        payload.put("sourceCustomerId", source.getCustomerId().toString());
        payload.put("destinationAccountId", transfer.getDestinationAccountId().toString());
        payload.put("destinationCustomerId", destination.getCustomerId().toString());
        payload.put("amount", formatAmount(transfer.getAmount().amount()));
        payload.put("currency", transfer.getCurrency().name());
        payload.put("performedByRole", transfer.getPerformedByRole().name());
        payload.put("reasonCode", reasonCode);
        payload.put("reason", reason);
        outbox.append(
                "TRANSFER",
                transfer.getId(),
                "TransferRejected",
                TOPIC_TRANSFER_OUTCOMES,
                transfer.getSourceAccountId().toString(),
                payload,
                clock.instant().truncatedTo(ChronoUnit.MICROS));
    }

    /**
     * Réponses de la saga de bienvenue au Customer Service (ADR-008, section 2.6), sur son propre
     * topic. La clé est le {@code customerId} : les réponses d'une saga restent ordonnées.
     */
    public void welcomeAccountOpened(UUID sagaId, UUID customerId, UUID accountId) {
        reply("WelcomeAccountOpened", sagaId, customerId, accountId, null);
    }

    public void welcomeBonusGranted(UUID sagaId, UUID customerId, UUID accountId) {
        reply("WelcomeBonusGranted", sagaId, customerId, accountId, null);
    }

    /** Échec d'une étape : la saga est rejetée au Customer Service avec un motif en français. */
    public void welcomeStepFailed(UUID sagaId, UUID customerId, String reason) {
        reply("WelcomeStepFailed", sagaId, customerId, null, reason);
    }

    /**
     * Étape sautée sans faute du service : le client n'est plus éligible (compte clôturé ou client
     * suspendu) et rien n'a été crédité ni ouvert. Le Customer Service achève la saga sans
     * compensation ni suspension.
     */
    public void welcomeSkipped(UUID sagaId, UUID customerId, String reason) {
        reply("WelcomeSkipped", sagaId, customerId, null, reason);
    }

    public void welcomeCancelled(UUID sagaId, UUID customerId, UUID accountId) {
        reply("WelcomeCancelled", sagaId, customerId, accountId, null);
    }

    /**
     * Annulation refusée : le compte a une activité postérieure au bonus (fonds retenus, dépôt ou
     * dépense). Rien n'est débité ni clôturé ; le Customer Service passe la saga en revue manuelle.
     */
    public void welcomeCancellationRefused(UUID sagaId, UUID customerId, String reason) {
        reply("WelcomeCancellationRefused", sagaId, customerId, null, reason);
    }

    private void reply(
            String eventType, UUID sagaId, UUID customerId, UUID accountId, String reason) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("sagaId", sagaId.toString());
        payload.put("customerId", customerId.toString());
        if (accountId != null) {
            payload.put("accountId", accountId.toString());
        }
        if (reason != null) {
            payload.put("reason", reason);
        }
        outbox.append(
                "ONBOARDING",
                sagaId,
                eventType,
                TOPIC_ONBOARDING_REPLIES,
                customerId.toString(),
                payload,
                clock.instant().truncatedTo(ChronoUnit.MICROS));
    }

    /** Montant en texte décimal à deux décimales, jamais en nombre JSON. */
    static String formatAmount(BigDecimal value) {
        return value.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }
}
