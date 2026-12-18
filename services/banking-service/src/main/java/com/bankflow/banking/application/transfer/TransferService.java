package com.bankflow.banking.application.transfer;

import com.bankflow.banking.application.account.AccountAccess;
import com.bankflow.banking.application.account.exception.AccountNotFoundException;
import com.bankflow.banking.application.account.exception.CustomerSuspendedException;
import com.bankflow.banking.application.operation.LedgerWriter;
import com.bankflow.banking.application.outbox.BankingEvents;
import com.bankflow.banking.application.transfer.config.TransfersProperties;
import com.bankflow.banking.application.transfer.exception.DestinationAccountNotFoundException;
import com.bankflow.banking.application.transfer.exception.SameAccountTransferException;
import com.bankflow.banking.application.transfer.exception.TransferCurrencyMismatchException;
import com.bankflow.banking.application.transfer.exception.TransferNotFoundException;
import com.bankflow.banking.application.transfer.model.TransferView;
import com.bankflow.banking.domain.account.Account;
import com.bankflow.banking.domain.account.AccountRepository;
import com.bankflow.banking.domain.account.exception.AccountClosedException;
import com.bankflow.banking.domain.account.exception.InsufficientFundsException;
import com.bankflow.banking.domain.customer.CustomerRef;
import com.bankflow.banking.domain.customer.CustomerRefRepository;
import com.bankflow.banking.domain.ledger.LedgerDirection;
import com.bankflow.banking.domain.money.Money;
import com.bankflow.banking.domain.transaction.Actor;
import com.bankflow.banking.domain.transaction.Transaction;
import com.bankflow.banking.domain.transaction.TransactionType;
import com.bankflow.banking.domain.transfer.Transfer;
import com.bankflow.banking.domain.transfer.TransferRepository;
import com.bankflow.banking.domain.transfer.TransferStatus;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Virements entre comptes. Les deux comptes sont verrouillés par identifiant croissant, quel que
 * soit le sens du virement : deux virements croisés ne peuvent pas s'interbloquer. Le {@code
 * transactionId} est placé dans le MDC pendant le traitement pour suivre le virement dans les logs
 * (BF-020-07).
 */
@Service
@EnableConfigurationProperties(TransfersProperties.class)
public class TransferService {

    static final String MDC_PROCESSING_ID = "processingId";
    private final AccountAccess access;
    private final AccountRepository accounts;
    private final CustomerRefRepository customerRefs;
    private final TransferRepository transfers;
    private final LedgerWriter ledgerWriter;
    private final Clock clock;
    private final BankingEvents events;
    private final TransfersProperties properties;
    private final TransferMetrics metrics;
    private final MeterRegistry meters;

    TransferService(
            AccountAccess access,
            AccountRepository accounts,
            CustomerRefRepository customerRefs,
            TransferRepository transfers,
            LedgerWriter ledgerWriter,
            Clock clock,
            BankingEvents events,
            TransfersProperties properties,
            TransferMetrics metrics,
            MeterRegistry meters) {
        this.events = events;
        this.access = access;
        this.accounts = accounts;
        this.customerRefs = customerRefs;
        this.transfers = transfers;
        this.ledgerWriter = ledgerWriter;
        this.clock = clock;
        this.properties = properties;
        this.metrics = metrics;
        this.meters = meters;
    }

    /**
     * @param destinationIban IBAN normalisé (sans espaces, en majuscules)
     */
    @Transactional
    public TransferView createTransfer(
            Actor actor,
            UUID sourceAccountId,
            String destinationIban,
            BigDecimal amount,
            String description) {
        // Identifiant de corrélation du traitement, indépendant de l'identifiant du virement
        MDC.put(MDC_PROCESSING_ID, UUID.randomUUID().toString());
        try {
            return doCreateTransfer(actor, sourceAccountId, destinationIban, amount, description);
        } catch (AccountNotFoundException
                | CustomerSuspendedException
                | AccountClosedException
                | DestinationAccountNotFoundException
                | SameAccountTransferException
                | TransferCurrencyMismatchException
                | InsufficientFundsException exception) {
            // BF-020-03 : compteur des refus à la création, raison = code métier
            metrics.recordRejected(resolveRejectionReason(exception));
            throw exception;
        } finally {
            MDC.remove(MDC_PROCESSING_ID);
        }
    }

    private static String resolveRejectionReason(RuntimeException exception) {
        return switch (exception) {
            case AccountNotFoundException ignored -> "ACCOUNT_NOT_FOUND";
            case CustomerSuspendedException ignored -> "CUSTOMER_SUSPENDED";
            case AccountClosedException ignored -> "ACCOUNT_CLOSED";
            case DestinationAccountNotFoundException ignored -> "DESTINATION_ACCOUNT_NOT_FOUND";
            case SameAccountTransferException ignored -> "SAME_ACCOUNT";
            case TransferCurrencyMismatchException ignored -> "CURRENCY_MISMATCH";
            case InsufficientFundsException ignored -> "INSUFFICIENT_FUNDS";
            default -> throw exception;
        };
    }

    private TransferView doCreateTransfer(
            Actor actor,
            UUID sourceAccountId,
            String destinationIban,
            BigDecimal amount,
            String description) {
        var destinationId = accounts.findIdByAccountNumber(destinationIban).orElse(null);
        var locked = lockAccounts(sourceAccountId, destinationId);

        // Ordre des contrôles : source, destination, même compte, client, état, devise, solde
        var source = locked.get(sourceAccountId);
        if (source == null) {
            throw new AccountNotFoundException();
        }
        access.requireVisible(actor, source);
        var destination = destinationId == null ? null : locked.get(destinationId);
        if (destination == null || destination.isClosed()) {
            throw new DestinationAccountNotFoundException();
        }
        if (source.getId().equals(destination.getId())) {
            throw new SameAccountTransferException();
        }
        if (customerRefs
                .findById(source.getCustomerId())
                .map(CustomerRef::isSuspended)
                .orElse(false)) {
            throw new CustomerSuspendedException();
        }
        if (source.isClosed()) {
            throw new AccountClosedException();
        }
        if (source.getCurrency() != destination.getCurrency()) {
            throw new TransferCurrencyMismatchException();
        }

        var money = new Money(amount, source.getCurrency());
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);

        // ADR-008 : au-dessus du seuil de revue, les fonds sont réservés et la décision d'un
        // conseiller est demandée. Aucun débit, aucun crédit, aucune écriture comptable.
        if (money.amount().compareTo(properties.reviewThreshold()) > 0) {
            source.hold(money);
            accounts.saveAndFlush(source);
            var pending =
                    transfers.saveAndFlush(
                            Transfer.createPendingReview(
                                    source.getId(),
                                    destination.getId(),
                                    money,
                                    description,
                                    source.getCustomerId(),
                                    actor,
                                    now));
            // Le booléen demo indique au destinataire de l'événement si la revue appartient à
            // l'administrateur de démonstration (ADR-007, section 5).
            var demo =
                    customerRefs
                            .findById(source.getCustomerId())
                            .map(CustomerRef::isDemo)
                            .orElse(false);
            events.transferReviewRequested(pending, source, destination, demo);
            recordTransferOutcome("pending_review");
            return new TransferView(
                    pending, source.getAccountNumber(), destination.getAccountNumber(), true);
        }

        source.debit(money);
        destination.credit(money);
        accounts.saveAndFlush(source);
        accounts.saveAndFlush(destination);

        var transfer =
                transfers.saveAndFlush(
                        Transfer.createCompleted(
                                source.getId(),
                                destination.getId(),
                                money,
                                description,
                                source.getCustomerId(),
                                actor,
                                now));
        saveLeg(transfer, source, TransactionType.TRANSFER_OUT, LedgerDirection.DEBIT, actor, now);
        saveLeg(
                transfer,
                destination,
                TransactionType.TRANSFER_IN,
                LedgerDirection.CREDIT,
                actor,
                now);
        events.transferCompleted(transfer, source, destination, false);
        recordTransferOutcome("completed");
        metrics.recordExecuted(money);
        return new TransferView(
                transfer, source.getAccountNumber(), destination.getAccountNumber(), true);
    }

    /** Titulaire de la source ou de la destination, ou administrateur ; sinon introuvable. */
    @Transactional(readOnly = true)
    public TransferView getTransfer(Actor actor, UUID transferId) {
        var transfer = transfers.findById(transferId).orElseThrow(TransferNotFoundException::new);
        var source = accounts.findById(transfer.getSourceAccountId()).orElseThrow();
        var destination = accounts.findById(transfer.getDestinationAccountId()).orElseThrow();
        var sourceVisible = access.isVisible(actor, source);
        if (!sourceVisible) {
            // Un virement en attente de revue ou refusé est invisible pour le titulaire de la
            // destination : un virement refusé ne lui a jamais rien apporté (ADR-008).
            if (transfer.getStatus() == TransferStatus.PENDING_REVIEW
                    || transfer.getStatus() == TransferStatus.REJECTED
                    || !access.isVisible(actor, destination)) {
                throw new TransferNotFoundException();
            }
        }
        return new TransferView(
                transfer, source.getAccountNumber(), destination.getAccountNumber(), sourceVisible);
    }

    /**
     * Compteur métier pour les dashboards. Un virement exécuté à la création est compté {@code
     * completed} ; un virement au-dessus du seuil de revue est compté {@code pending_review} puis,
     * à la décision du conseiller, {@code completed} ou {@code rejected} par {@code
     * TransferDecisionService}.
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
     * Verrouille les comptes par UUID croissant ; {@code otherId} peut être nul ou égal au premier.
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
}
