package com.bankflow.analytics.application.fraud;

import com.bankflow.analytics.application.event.ProcessedEventRecorder;
import com.bankflow.analytics.application.fraud.exception.ReviewAlreadyDecidedException;
import com.bankflow.analytics.application.fraud.exception.ReviewNotFoundException;
import com.bankflow.analytics.application.fraud.model.TransferReview;
import com.bankflow.analytics.application.outbox.FraudEvents;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Revues de virements bloqués (ADR-008, section 2.2) : création à la consommation de {@code
 * bank.transfer-reviews}, liste pour l'administrateur, décision atomique publiée dans l'outbox.
 */
@Service
public class TransferReviewService {

    /** Nom du consommateur pour l'idempotence, distinct de celui des statistiques. */
    public static final String CONSUMER_NAME = "analytics-fraud-reviews";

    static final String RULE_HIGH_AMOUNT = "HIGH_AMOUNT";
    static final String SEVERITY_HIGH = "HIGH";
    static final String DESCRIPTION_HIGH_AMOUNT =
            "Virement en attente de validation : montant supérieur au seuil de revue.";
    private static final String SELECT_COLUMNS =
            "id, transfer_id, source_account_id, source_customer_id, destination_account_id,"
                    + " destination_customer_id, amount, currency, demo, status, reason,"
                    + " requested_at, decided_at";

    private final JdbcTemplate jdbc;
    private final ProcessedEventRecorder processedEvents;
    private final FraudEvents events;
    private final Clock clock;
    private final AlertCounter alerts;

    TransferReviewService(
            JdbcTemplate jdbc,
            ProcessedEventRecorder processedEvents,
            FraudEvents events,
            Clock clock,
            AlertCounter alerts) {
        this.jdbc = jdbc;
        this.processedEvents = processedEvents;
        this.events = events;
        this.clock = clock;
        this.alerts = alerts;
    }

    /**
     * Crée la revue OPEN et l'alerte {@code HIGH_AMOUNT} d'un virement en attente. Un événement
     * déjà vu est ignoré (republication de l'outbox).
     */
    @Transactional
    public void recordRequested(TransferReviewRequested requested) {
        if (!processedEvents.markProcessed(requested.eventId(), CONSUMER_NAME)) {
            return;
        }
        jdbc.update(
                "INSERT INTO transfer_reviews (id, transfer_id, source_account_id,"
                        + " source_customer_id, destination_account_id, destination_customer_id,"
                        + " amount, currency, demo, status, requested_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'OPEN', ?)"
                        + " ON CONFLICT (transfer_id) DO NOTHING",
                UUID.randomUUID(),
                requested.transferId(),
                requested.sourceAccountId(),
                requested.sourceCustomerId(),
                requested.destinationAccountId(),
                requested.destinationCustomerId(),
                requested.amount(),
                requested.currency(),
                requested.demo(),
                Timestamp.from(requested.requestedAt()));
        var alertId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fraud_alerts (id, transfer_id, customer_id, rule_code, severity,"
                        + " description, status, demo, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 'OPEN', ?, ?)",
                alertId,
                requested.transferId(),
                requested.sourceCustomerId(),
                RULE_HIGH_AMOUNT,
                SEVERITY_HIGH,
                DESCRIPTION_HIGH_AMOUNT,
                requested.demo(),
                Timestamp.from(requested.requestedAt()));
        events.fraudAlertDetected(
                alertId,
                requested.sourceCustomerId(),
                RULE_HIGH_AMOUNT,
                SEVERITY_HIGH,
                DESCRIPTION_HIGH_AMOUNT,
                requested.demo(),
                requested.requestedAt());
        alerts.countAfterCommit(RULE_HIGH_AMOUNT);
    }

    /** Liste paginée des revues du statut demandé, triée par date de demande croissante. */
    public List<TransferReview> list(String status, boolean demoOnly, int page, int size) {
        var where = new StringBuilder(" WHERE status = ?");
        if (demoOnly) {
            where.append(" AND demo = TRUE");
        }
        where.append(" ORDER BY requested_at ASC LIMIT ? OFFSET ?");
        return jdbc.query(
                "SELECT " + SELECT_COLUMNS + " FROM transfer_reviews" + where,
                TransferReviewService::mapRow,
                status,
                size,
                (long) page * size);
    }

    public long count(String status, boolean demoOnly) {
        var sql = "SELECT count(*) FROM transfer_reviews WHERE status = ?";
        if (demoOnly) {
            sql += " AND demo = TRUE";
        }
        var count = jdbc.queryForObject(sql, Long.class, status);
        return count != null ? count : 0;
    }

    /**
     * Décide une revue : mise à jour atomique restreinte au statut {@code OPEN}, puis événement
     * {@code TransferReviewDecided} écrit dans l'outbox, dans la même transaction.
     */
    @Transactional
    public TransferReview decide(
            UUID reviewId, UUID adminId, boolean demoOnly, String decision, String reason) {
        var review = findVisible(reviewId, demoOnly);
        var normalized = "APPROVE".equals(decision) ? "APPROVED" : "REJECTED";
        var decidedAt = Instant.now(clock);
        int updated =
                jdbc.update(
                        "UPDATE transfer_reviews SET status = ?, reason = ?, decided_at = ?,"
                                + " decided_by = ? WHERE id = ? AND status = 'OPEN'",
                        normalized,
                        reason,
                        Timestamp.from(decidedAt),
                        adminId,
                        reviewId);
        if (updated == 0) {
            throw new ReviewAlreadyDecidedException();
        }
        events.transferReviewDecided(
                reviewId,
                review.transferId(),
                review.sourceAccountId(),
                normalized,
                reason,
                decidedAt);
        return new TransferReview(
                review.id(),
                review.transferId(),
                review.sourceAccountId(),
                review.sourceCustomerId(),
                review.destinationAccountId(),
                review.destinationCustomerId(),
                review.amount(),
                review.currency(),
                review.demo(),
                normalized,
                reason,
                review.requestedAt(),
                decidedAt);
    }

    private TransferReview findVisible(UUID reviewId, boolean demoOnly) {
        var reviews =
                jdbc.query(
                        "SELECT " + SELECT_COLUMNS + " FROM transfer_reviews WHERE id = ?",
                        TransferReviewService::mapRow,
                        reviewId);
        // Un administrateur de démonstration ne voit que les revues de démonstration : 404 sinon
        return reviews.stream()
                .filter(review -> !demoOnly || review.demo())
                .findFirst()
                .orElseThrow(ReviewNotFoundException::new);
    }

    private static TransferReview mapRow(java.sql.ResultSet rs, int row)
            throws java.sql.SQLException {
        return new TransferReview(
                rs.getObject("id", UUID.class),
                rs.getObject("transfer_id", UUID.class),
                rs.getObject("source_account_id", UUID.class),
                rs.getObject("source_customer_id", UUID.class),
                rs.getObject("destination_account_id", UUID.class),
                rs.getObject("destination_customer_id", UUID.class),
                rs.getBigDecimal("amount"),
                rs.getString("currency"),
                rs.getBoolean("demo"),
                rs.getString("status"),
                rs.getString("reason"),
                rs.getTimestamp("requested_at").toInstant(),
                Optional.ofNullable(rs.getTimestamp("decided_at"))
                        .map(Timestamp::toInstant)
                        .orElse(null));
    }

    /**
     * Refus notifié par le Banking Service sur {@code bank.transfer-outcomes} (contrat
     * TransferRejected v1) : un virement validé par le conseiller peut ensuite être refusé au
     * moment de l'exécution (compte destination clôturé, client suspendu). La revue encore APPROVED
     * ou OPEN passe REJECTED avec le motif de l'événement, et l'alerte {@code HIGH_AMOUNT} de ce
     * virement passe de OPEN à REVIEWED. Un événement déjà vu est ignoré (republication de
     * l'outbox) ; revue inconnue ou déjà REJECTED : rien ne change.
     */
    @Transactional
    public void recordRejected(TransferRejected rejected) {
        if (!processedEvents.markProcessed(rejected.eventId(), CONSUMER_NAME)) {
            return;
        }
        var reason = rejected.reason();
        if (reason == null || reason.isBlank()) {
            reason =
                    switch (rejected.reasonCode()) {
                        case "DESTINATION_ACCOUNT_CLOSED" -> "Compte de destination clôturé";
                        case "CUSTOMER_SUSPENDED" -> "Client suspendu";
                        default -> "Virement refusé par le conseiller";
                    };
        }
        var decidedAt = Timestamp.from(rejected.occurredAt());
        jdbc.update(
                "UPDATE transfer_reviews SET status = 'REJECTED', reason = ?, decided_at = ?"
                        + " WHERE transfer_id = ? AND status IN ('APPROVED', 'OPEN')",
                reason,
                decidedAt,
                rejected.transferId());
        jdbc.update(
                "UPDATE fraud_alerts SET status = 'REVIEWED'"
                        + " WHERE transfer_id = ? AND rule_code = ? AND status = 'OPEN'",
                rejected.transferId(),
                RULE_HIGH_AMOUNT);
    }

    /**
     * Demande de revue reçue sur {@code bank.transfer-reviews} (contrat TransferReviewRequested v1,
     * complété du booléen {@code demo} absent des premiers messages).
     */
    public record TransferReviewRequested(
            UUID eventId,
            UUID transferId,
            UUID sourceAccountId,
            UUID sourceCustomerId,
            UUID destinationAccountId,
            UUID destinationCustomerId,
            BigDecimal amount,
            String currency,
            boolean demo,
            Instant requestedAt) {}

    /**
     * Refus reçu sur {@code bank.transfer-outcomes} (contrat TransferRejected v1) : le motif saisi
     * par le conseiller est facultatif, le code de refus est obligatoire.
     */
    public record TransferRejected(
            UUID eventId, UUID transferId, String reasonCode, String reason, Instant occurredAt) {}
}
