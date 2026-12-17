package com.bankflow.analytics.application.demo;

import com.bankflow.analytics.application.fraud.TransferReviewService;
import com.bankflow.analytics.application.fraud.exception.ReviewAlreadyDecidedException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Nettoyage nocturne de la démonstration (BF-021-09) : chaque revue de virement OPEN d'un client de
 * démonstration est refusée par la même logique qu'un refus d'administrateur, avec le motif du
 * nettoyage. Une revue déjà décidée entre-temps est ignorée sans faire échouer les autres.
 */
@Service
public class DemoCleanupJob {

    /** Identifiant fictif du système pour {@code decided_by} : UUID nul. */
    static final UUID SYSTEM_ID = new UUID(0, 0);

    static final String REASON = "Nettoyage de la démonstration";

    private static final Logger log = LoggerFactory.getLogger(DemoCleanupJob.class);

    private final JdbcTemplate jdbc;
    private final TransferReviewService reviews;

    DemoCleanupJob(JdbcTemplate jdbc, TransferReviewService reviews) {
        this.jdbc = jdbc;
        this.reviews = reviews;
    }

    /** Refuse toutes les revues OPEN de démonstration, une transaction par revue. */
    @Scheduled(cron = "${bankflow.demo.cleanup-cron}", zone = "Europe/Paris")
    public void cleanup() {
        var reviewIds =
                jdbc.queryForList(
                        "SELECT id FROM transfer_reviews WHERE status = 'OPEN' AND demo = TRUE",
                        UUID.class);
        for (var reviewId : reviewIds) {
            try {
                reviews.decide(reviewId, SYSTEM_ID, true, "REJECT", REASON);
                log.info("Revue de démonstration {} refusée par le nettoyage nocturne", reviewId);
            } catch (ReviewAlreadyDecidedException exception) {
                // Une décision prise entre-temps gagne : la revue est ignorée
            }
        }
    }
}
