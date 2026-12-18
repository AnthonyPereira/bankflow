package com.bankflow.analytics.api.global;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.AnalyticsApiTestSupport;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Statistiques du jour courant en temps réel (BF-022-04) : réservée aux administrateurs comme
 * {@code /analytics/global}, un administrateur de démonstration ne voit rien (les agrégats couvrent
 * toute la banque), et l'API répond toujours, même avant que le magasin ne soit rempli.
 */
class LiveStatsApiIntegrationTests extends AnalyticsApiTestSupport {

    @Test
    void uneRouteSansJwtOuPourUnClientEstRefusee() throws Exception {
        assertThat(call("GET", "/analytics/global/live", null).statusCode()).isEqualTo(401);
        assertThat(
                        call("GET", "/analytics/global/live", clientToken(UUID.randomUUID()))
                                .statusCode())
                .isEqualTo(403);
    }

    @Test
    void unAdminDemoNeRecoitRien() throws Exception {
        var response = call("GET", "/analytics/global/live", demoAdminToken(UUID.randomUUID()));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("volumes").isEmpty()).isTrue();
    }

    @Test
    void lesOperationsPublieesLeJourCourantSontAgreges() throws Exception {
        send("bank.transactions", UUID.randomUUID().toString(), depositToday());

        awaitTrue(() -> {
            try {
                return json(call("GET", "/analytics/global/live", adminToken(UUID.randomUUID())))
                                .get("volumes")
                                .size()
                        > 0;
            } catch (Exception exception) {
                return false;
            }
        });

        var body = json(call("GET", "/analytics/global/live", adminToken(UUID.randomUUID())));
        var volumes = body.get("volumes");
        var volume = volumes.get(0);
        assertThat(volume.get("currency").asString()).isEqualTo("EUR");
        assertThat(volume.get("operations").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(volume.get("total").asString()).isNotEqualTo("0.00");
    }

    private static String depositToday() {
        return """
        {"eventId":"%s","eventType":"DepositCompleted","eventVersion":1,"occurredAt":"%s",\
        "producer":"banking-service","payload":{"transactionId":"%s","accountId":"%s",\
        "customerId":"%s","amount":"7.25","currency":"EUR","balanceAfter":"7.25",\
        "performedByRole":"CLIENT"}}\
        """
                .formatted(
                        UUID.randomUUID(),
                        Instant.now(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID());
    }
}
