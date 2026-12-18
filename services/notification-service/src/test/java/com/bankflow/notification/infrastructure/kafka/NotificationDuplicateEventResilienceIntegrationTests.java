package com.bankflow.notification.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.ResilienceTestSupport;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Résilience de la notification (BF-019-03) : un événement bancaire reçu deux fois ne crée qu'une
 * seule notification. Conteneurs propres à cette classe, jamais ceux partagés.
 */
@Tag("resilience")
@Timeout(value = 3, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
@Testcontainers
class NotificationDuplicateEventResilienceIntegrationTests extends ResilienceTestSupport {

    @Container @ServiceConnection
    private static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse("apache/kafka-native:4.4.0"));

    @Container @ServiceConnection
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

    @BeforeAll
    static void avantTout() {
        creerTopics(KAFKA.getBootstrapServers());
    }

    @Test
    void unEvenementRecuDeuxFoisNeCreeQuUneSeuleNotification() throws Exception {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        insererContact(customerId);
        var message = messageDepot(UUID.randomUUID(), accountId, customerId);

        publier("bank.transactions", accountId.toString(), message);
        publier("bank.transactions", accountId.toString(), message);
        attendreQue(() -> nombreNotifications(customerId) >= 1);

        // Marqueur : un événement suivant, traité après les deux envois (même partition)
        var marqueur = UUID.randomUUID();
        publier(
                "bank.transactions",
                accountId.toString(),
                messageDepot(UUID.randomUUID(), accountId, marqueur));
        attendreQue(() -> nombreNotifications(marqueur) == 1);

        assertThat(nombreNotifications(customerId)).isEqualTo(1);
    }
}
