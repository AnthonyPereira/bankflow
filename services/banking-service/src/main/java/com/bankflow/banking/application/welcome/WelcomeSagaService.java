package com.bankflow.banking.application.welcome;

import com.bankflow.banking.application.account.AccountService;
import com.bankflow.banking.application.event.ProcessedEventRecorder;
import com.bankflow.banking.application.operation.LedgerWriter;
import com.bankflow.banking.application.outbox.BankingEvents;
import com.bankflow.banking.domain.account.Account;
import com.bankflow.banking.domain.account.AccountRepository;
import com.bankflow.banking.domain.account.AccountStatus;
import com.bankflow.banking.domain.customer.CustomerRefRepository;
import com.bankflow.banking.domain.ledger.LedgerDirection;
import com.bankflow.banking.domain.money.Currency;
import com.bankflow.banking.domain.money.Money;
import com.bankflow.banking.domain.transaction.Actor;
import com.bankflow.banking.domain.transaction.PerformedByRole;
import com.bankflow.banking.domain.transaction.Transaction;
import com.bankflow.banking.domain.transaction.TransactionRepository;
import com.bankflow.banking.domain.transaction.TransactionType;
import com.bankflow.banking.domain.welcome.WelcomeAccount;
import com.bankflow.banking.domain.welcome.WelcomeAccountRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Étapes bancaires de la saga de bienvenue (ADR-008, section 2.6) : ouverture du compte, bonus et
 * annulation, sur commande du Customer Service. Idempotent : l'effet métier et la marque {@code
 * processed_events} sont écrits dans la même transaction, et la réponse part dans l'outbox de la
 * même transaction. Une commande reçue après l'annulation de la saga est acquittée sans effet.
 */
@Service
@EnableConfigurationProperties(WelcomeProperties.class)
public class WelcomeSagaService {

    private static final Logger log = LoggerFactory.getLogger(WelcomeSagaService.class);
    static final String CONSUMER_NAME = "banking-service:welcome-sagas";
    private static final String ACCOUNT_LABEL = "Compte courant";
    private static final String BONUS_DESCRIPTION = "Bonus de bienvenue";
    private static final String BONUS_REVERSAL_DESCRIPTION = "Annulation du bonus de bienvenue";

    private final WelcomeAccountRepository welcomeAccounts;
    private final CustomerRefRepository customerRefs;
    private final AccountRepository accounts;
    private final TransactionRepository transactions;
    private final AccountService accountService;
    private final LedgerWriter ledgerWriter;
    private final BankingEvents events;
    private final ProcessedEventRecorder processedEvents;
    private final WelcomeProperties properties;
    private final Clock clock;

    WelcomeSagaService(
            WelcomeAccountRepository welcomeAccounts,
            CustomerRefRepository customerRefs,
            AccountRepository accounts,
            TransactionRepository transactions,
            AccountService accountService,
            LedgerWriter ledgerWriter,
            BankingEvents events,
            ProcessedEventRecorder processedEvents,
            WelcomeProperties properties,
            Clock clock) {
        this.welcomeAccounts = welcomeAccounts;
        this.customerRefs = customerRefs;
        this.accounts = accounts;
        this.transactions = transactions;
        this.accountService = accountService;
        this.ledgerWriter = ledgerWriter;
        this.events = events;
        this.processedEvents = processedEvents;
        this.properties = properties;
        this.clock = clock;
    }

    /** Ouvre le compte de bienvenue et répond {@code WelcomeAccountOpened}. */
    @Transactional
    public void openWelcomeAccount(UUID eventId, UUID sagaId, UUID customerId) {
        if (!processedEvents.markProcessed(eventId, CONSUMER_NAME)) {
            log.info("Commande d'ouverture {} déjà traitée", eventId);
            return;
        }
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var existing = welcomeAccounts.findByIdForUpdate(sagaId);
        if (existing.isEmpty()) {
            // Une seule saga par client : la ligne peut exister pour une autre exécution.
            existing = welcomeAccounts.findByCustomerIdForUpdate(customerId);
        }
        if (existing.isPresent()) {
            var welcome = existing.get();
            if (welcome.isCancelled()) {
                log.info("Saga {} déjà annulée, ouverture ignorée", sagaId);
                return;
            }
            events.welcomeAccountOpened(sagaId, customerId, welcome.getAccountId());
            return;
        }
        var customer =
                customerRefs
                        .findByCustomerIdForUpdate(customerId)
                        .orElseThrow(CustomerNotReadyException::new);
        // Les refus métier sont vérifiés avant d'agir : la réponse d'échec est écrite dans la
        // même transaction, elle ne dépend jamais d'une exception qui l'annulerait.
        if (customer.isDemo()) {
            events.welcomeStepFailed(
                    sagaId, customerId, "Client de démonstration : pas de compte de bienvenue");
            return;
        }
        if (customer.isSuspended()) {
            // La saga est terminée : la ligne annulée sans compte trace l'abandon, pour qu'une
            // commande republiée après réactivation du client ne rouvre rien.
            var abandoned = new WelcomeAccount(sagaId, customerId, null);
            abandoned.markCancelled();
            welcomeAccounts.saveAndFlush(abandoned);
            events.welcomeSkipped(sagaId, customerId, "Client suspendu");
            return;
        }
        var activeAccounts = accounts.countByCustomerIdAndStatus(customerId, AccountStatus.ACTIVE);
        if (activeAccounts >= Account.MAX_ACTIVE_PER_CUSTOMER) {
            events.welcomeStepFailed(sagaId, customerId, "Limite de comptes atteinte");
            return;
        }
        Account account =
                accountService.openAccount(customer.getUserId(), Currency.EUR, ACCOUNT_LABEL);
        welcomeAccounts.saveAndFlush(new WelcomeAccount(sagaId, customerId, account.getId()));
        events.welcomeAccountOpened(sagaId, customerId, account.getId());
    }

    /** Verse le bonus une seule fois et répond {@code WelcomeBonusGranted}. */
    @Transactional
    public void grantWelcomeBonus(UUID eventId, UUID sagaId, UUID customerId) {
        if (!processedEvents.markProcessed(eventId, CONSUMER_NAME)) {
            log.info("Commande de bonus {} déjà traitée", eventId);
            return;
        }
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var welcome =
                welcomeAccounts
                        .findByIdForUpdate(sagaId)
                        .orElseThrow(() ->
                                new InvalidWelcomeEventException(
                                        "Saga de bienvenue inconnue : " + sagaId));
        if (welcome.isCancelled()) {
            log.info("Saga {} déjà annulée, bonus ignoré", sagaId);
            return;
        }
        if (welcome.getBonusTransactionId() != null) {
            // Le bonus a déjà été versé (commande dupliquée) : la réponse est republiée.
            events.welcomeBonusGranted(sagaId, customerId, welcome.getAccountId());
            return;
        }
        var customer =
                customerRefs
                        .findById(welcome.getCustomerId())
                        .orElseThrow(() ->
                                new InvalidWelcomeEventException(
                                        "Client de la saga inconnu : " + welcome.getCustomerId()));
        if (customer.isSuspended()) {
            // La saga est terminée sans bonus : la ligne annulée trace l'abandon, pour qu'une
            // commande republiée après réactivation du client ne verse rien.
            welcome.markCancelled();
            events.welcomeSkipped(sagaId, customerId, "Client suspendu");
            return;
        }
        var account =
                accounts.findByIdForUpdate(welcome.getAccountId())
                        .orElseThrow(() ->
                                new InvalidWelcomeEventException(
                                        "Compte de la saga inconnu : " + welcome.getAccountId()));
        if (account.isClosed()) {
            // Le compte n'existera plus jamais pour cette saga : la ligne annulée trace
            // l'abandon, pour qu'une commande republiée ne verse rien.
            welcome.markCancelled();
            events.welcomeSkipped(sagaId, customerId, "Compte clôturé");
            return;
        }
        var bonus = new Money(properties.welcomeBonus(), Currency.EUR);
        account.credit(bonus);
        accounts.saveAndFlush(account);
        var actor = new Actor(customer.getUserId(), PerformedByRole.CLIENT, customer.isDemo());
        var transaction =
                Transaction.createOperation(
                        account.getId(),
                        TransactionType.DEPOSIT,
                        bonus,
                        account.getBalance(),
                        BONUS_DESCRIPTION,
                        actor,
                        now);
        var saved = ledgerWriter.saveWithEntries(transaction, LedgerDirection.CREDIT);
        events.operationCompleted(saved, account.getCustomerId());
        welcome.markGranted(saved.getId());
        events.welcomeBonusGranted(sagaId, customerId, account.getId());
    }

    /**
     * Annule le bonus par une écriture inverse, clôture le compte à zéro et répond. Si le compte a
     * une activité postérieure au bonus (fonds retenus, dépôt ou dépense), rien n'est touché : la
     * réponse {@code WelcomeCancellationRefused} demande une revue manuelle au Customer Service.
     */
    @Transactional
    public void cancelWelcome(UUID eventId, UUID sagaId, UUID customerId) {
        if (!processedEvents.markProcessed(eventId, CONSUMER_NAME)) {
            log.info("Commande d'annulation {} déjà traitée", eventId);
            return;
        }
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var welcome = welcomeAccounts.findByIdForUpdate(sagaId);
        if (welcome.isEmpty()) {
            // Rien n'a été ouvert pour cette saga : la ligne annulée sans compte trace l'annulation
            // et empêche un OpenWelcomeAccount tardif d'ouvrir un compte orphelin.
            var abandoned = new WelcomeAccount(sagaId, customerId, null);
            abandoned.markCancelled();
            welcomeAccounts.saveAndFlush(abandoned);
            events.welcomeCancelled(sagaId, customerId, null);
            return;
        }
        var state = welcome.get();
        if (state.isCancelled()) {
            events.welcomeCancelled(sagaId, customerId, state.getAccountId());
            return;
        }
        var account =
                accounts.findByIdForUpdate(state.getAccountId())
                        .orElseThrow(() ->
                                new InvalidWelcomeEventException(
                                        "Compte de la saga inconnu : " + state.getAccountId()));
        Money bonus = null;
        if (state.getBonusTransactionId() != null) {
            bonus =
                    transactions
                            .findById(state.getBonusTransactionId())
                            .orElseThrow(() ->
                                    new InvalidWelcomeEventException(
                                            "Transaction du bonus inconnue : "
                                                    + state.getBonusTransactionId()))
                            .getAmount();
        }
        var expectedBalance = bonus == null ? BigDecimal.ZERO : bonus.amount();
        String refusal;
        if (account.getHeldAmount().amount().signum() != 0) {
            refusal = "Des fonds sont retenus sur le compte";
        } else if (account.getBalance().amount().compareTo(expectedBalance) != 0) {
            refusal = "Le solde du compte a changé depuis le bonus de bienvenue";
        } else {
            refusal = null;
        }
        if (refusal != null) {
            log.warn("Annulation refusée pour la saga {} : {}", sagaId, refusal);
            events.welcomeCancellationRefused(sagaId, customerId, refusal);
            return;
        }
        if (bonus != null) {
            var customer = customerRefs.findById(state.getCustomerId()).orElseThrow();
            account.debit(bonus);
            accounts.saveAndFlush(account);
            var actor = new Actor(customer.getUserId(), PerformedByRole.CLIENT, customer.isDemo());
            var reversal =
                    Transaction.createOperation(
                            account.getId(),
                            TransactionType.WITHDRAWAL,
                            bonus,
                            account.getBalance(),
                            BONUS_REVERSAL_DESCRIPTION,
                            actor,
                            now);
            var saved = ledgerWriter.saveWithEntries(reversal, LedgerDirection.DEBIT);
            events.operationCompleted(saved, account.getCustomerId());
        }
        if (!account.isClosed()
                && account.getBalance().isZero()
                && account.getHeldAmount().amount().signum() == 0) {
            account.close(now);
            accounts.saveAndFlush(account);
            events.accountClosed(account);
        }
        state.markCancelled();
        events.welcomeCancelled(sagaId, customerId, account.getId());
    }

    /** Saga désignée par la commande introuvable en base : erreur permanente, message en DLT. */
    public static class InvalidWelcomeEventException extends RuntimeException {
        InvalidWelcomeEventException(String message) {
            super(message);
        }
    }

    /**
     * La référence du client n'est pas encore arrivée par Kafka : exception réessayable, la
     * commande sera rejouée sans partir en DLT.
     */
    public static class CustomerNotReadyException extends RuntimeException {
        CustomerNotReadyException() {
            super("La référence du client n'est pas encore arrivée par Kafka");
        }
    }
}
