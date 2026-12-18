package com.bankflow.banking.application.transfer;

import com.bankflow.banking.application.event.ProcessedEventRecorder;
import com.bankflow.banking.application.operation.LedgerWriter;
import com.bankflow.banking.application.outbox.BankingEvents;
import com.bankflow.banking.domain.account.Account;
import com.bankflow.banking.domain.account.AccountRepository;
import com.bankflow.banking.domain.customer.CustomerRef;
import com.bankflow.banking.domain.customer.CustomerRefRepository;
import com.bankflow.banking.domain.ledger.LedgerDirection;
import com.bankflow.banking.domain.transaction.Actor;
import com.bankflow.banking.domain.transaction.Transaction;
import com.bankflow.banking.domain.transaction.TransactionType;
import com.bankflow.banking.domain.transfer.Transfer;
import com.bankflow.banking.domain.transfer.TransferRepository;
import com.bankflow.banking.domain.transfer.TransferStatus;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Exécute ou refuse un virement en attente de revue, sur décision d'un conseiller (ADR-008, section
 * 2.2 étape 5). Idempotent : l'effet métier et la marque {@code processed_events} sont écrits dans
 * la même transaction, et la première décision gagne.
 */
@Service
public class TransferDecisionService {

    private static final Logger log = LoggerFactory.getLogger(TransferDecisionService.class);
    static final String CONSUMER_NAME = "banking-service:transfer-decisions";

    private final TransferRepository transfers;
    private final AccountRepository accounts;
    private final CustomerRefRepository customerRefs;
    private final LedgerWriter ledgerWriter;
    private final BankingEvents events;
    private final ProcessedEventRecorder processedEvents;
    private final Clock clock;
    private final TransferMetrics metrics;
    private final MeterRegistry meters;

    TransferDecisionService(
            TransferRepository transfers,
            AccountRepository accounts,
            CustomerRefRepository customerRefs,
            LedgerWriter ledgerWriter,
            BankingEvents events,
            ProcessedEventRecorder processedEvents,
            Clock clock,
            TransferMetrics metrics,
            MeterRegistry meters) {
        this.transfers = transfers;
        this.accounts = accounts;
        this.customerRefs = customerRefs;
        this.ledgerWriter = ledgerWriter;
        this.events = events;
        this.processedEvents = processedEvents;
        this.clock = clock;
        this.metrics = metrics;
        this.meters = meters;
    }

    /**
     * @param reason motif du refus saisi par le conseiller, ou nul (approbation, ou sans motif)
     */
    @Transactional
    public void decide(UUID eventId, UUID transferId, TransferDecision decision, String reason) {
        if (!processedEvents.markProcessed(eventId, CONSUMER_NAME)) {
            log.info("Décision de revue {} déjà traitée", eventId);
            return;
        }
        var transfer =
                transfers
                        .findById(transferId)
                        .orElseThrow(() ->
                                new InvalidTransferEventException(
                                        "Virement de revue inconnu : " + transferId));
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);

        // Les deux comptes sont verrouillés par identifiant croissant, comme pour un virement
        // ordinaire : deux décisions concurrentes (ou un virement) ne peuvent pas s'interbloquer.
        var locked =
                lockAccounts(transfer.getSourceAccountId(), transfer.getDestinationAccountId());
        var source = locked.get(transfer.getSourceAccountId());
        var destination = locked.get(transfer.getDestinationAccountId());
        // Le statut est relu depuis la base, sous le verrou des comptes : la première décision
        // publiée gagne, la suivante est acquittée sans effet.
        var status =
                transfers
                        .findStatusById(transferId)
                        .orElseThrow(() ->
                                new InvalidTransferEventException(
                                        "Virement de revue inconnu : " + transferId));
        if (status != TransferStatus.PENDING_REVIEW) {
            log.info("Virement {} déjà décidé ({}), décision ignorée", transferId, status);
            return;
        }

        // Les contrôles d'exécution précèdent toute modification de solde : un refus ne doit
        // jamais dépendre d'une exception qui annulerait la transaction (et la marque).
        var rejection = rejectionFor(transfer, decision, source, destination, reason);
        if (rejection != null) {
            source.release(transfer.getAmount());
            accounts.saveAndFlush(source);
            transfer.markRejected(rejection.reasonCode(), reason, now);
            // Le virement avait été compté pending_review à sa création : son issue finale est
            // comptée ici, une seule fois, quand le conseiller le refuse.
            recordTransferOutcome("rejected");
            events.transferRejected(transfer, source, destination, rejection.reasonCode(), reason);
            return;
        }

        source.release(transfer.getAmount());
        source.debit(transfer.getAmount());
        destination.credit(transfer.getAmount());
        accounts.saveAndFlush(source);
        accounts.saveAndFlush(destination);

        transfer.markCompleted(now);
        // Un virement approuvé par un conseiller est compté completed à sa décision : il n'a pas
        // été exécuté à la création, seulement compté pending_review.
        recordTransferOutcome("completed");
        metrics.recordExecuted(transfer.getAmount());
        var actor =
                new Actor(transfer.getPerformedByUserId(), transfer.getPerformedByRole(), false);
        saveLeg(transfer, source, TransactionType.TRANSFER_OUT, LedgerDirection.DEBIT, actor, now);
        saveLeg(
                transfer,
                destination,
                TransactionType.TRANSFER_IN,
                LedgerDirection.CREDIT,
                actor,
                now);
        events.transferCompleted(transfer, source, destination, true);
    }

    /**
     * Décide du refus éventuel avant tout changement de solde : refus du conseiller, compte
     * destination clôturé, client source suspendu.
     */
    private Rejection rejectionFor(
            Transfer transfer,
            TransferDecision decision,
            Account source,
            Account destination,
            String reason) {
        if (decision == TransferDecision.REJECTED) {
            return new Rejection("REVIEW_REJECTED", reason);
        }
        if (destination.isClosed()) {
            return new Rejection("DESTINATION_ACCOUNT_CLOSED", null);
        }
        var suspended =
                customerRefs
                        .findById(source.getCustomerId())
                        .map(CustomerRef::isSuspended)
                        .orElse(false);
        if (suspended) {
            return new Rejection("CUSTOMER_SUSPENDED", null);
        }
        return null;
    }

    /**
     * Compteur métier pour les dashboards, incrémenté après le commit comme dans {@code
     * TransferService} : si la transaction est annulée, l'issue n'a pas eu lieu et ne compte pas.
     */
    private void recordTransferOutcome(String outcome) {
        Runnable increment =
                () -> meters.counter("bankflow.transfers", "outcome", outcome).increment();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            increment.run();
                        }
                    });
        } else {
            increment.run();
        }
    }

    /**
     * Verrouille les comptes par UUID croissant, quel que soit le sens du virement (même algorithme
     * que {@code TransferService}).
     */
    private Map<UUID, Account> lockAccounts(UUID sourceId, UUID otherId) {
        var locked = new HashMap<UUID, Account>();
        var first = sourceId;
        var second = otherId;
        if (otherId != null && otherId.compareTo(sourceId) < 0) {
            first = otherId;
            second = sourceId;
        }
        accounts.findByIdForUpdate(first)
                .ifPresent(account -> locked.put(account.getId(), account));
        if (second != null && !second.equals(first)) {
            accounts.findByIdForUpdate(second)
                    .ifPresent(account -> locked.put(account.getId(), account));
        }
        return locked;
    }

    private void saveLeg(
            Transfer transfer,
            Account account,
            TransactionType type,
            LedgerDirection direction,
            Actor actor,
            Instant now) {
        var leg =
                Transaction.createTransferLeg(
                        account.getId(),
                        type,
                        transfer.getAmount(),
                        account.getBalance(),
                        transfer.getId(),
                        transfer.getDescription(),
                        actor,
                        now);
        ledgerWriter.saveWithAccountEntry(leg, direction);
    }

    /** Un contrôle d'exécution ou la décision du conseiller refuse le virement. */
    private record Rejection(String reasonCode, String reason) {}

    /** Virement désigné par la décision introuvable : erreur permanente, message en DLT. */
    public static class InvalidTransferEventException extends RuntimeException {
        InvalidTransferEventException(String message) {
            super(message);
        }
    }
}
