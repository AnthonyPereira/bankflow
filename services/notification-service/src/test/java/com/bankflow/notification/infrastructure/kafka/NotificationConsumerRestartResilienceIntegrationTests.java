package com.bankflow.notification.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.ResilienceTestSupport;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Résilience de la notification (BF-019-02) : le consommateur est arrêté pendant la publication
 * d'un événement, puis relancé ; il reprend à l'offset validé et l'événement est traité sans perte.
 * Conteneurs propres à cette classe, jamais ceux partagés.
 */
@Tag("resilience")
@Timeout(value = 3, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
@Testcontainers
class NotificationConsumerRestartResilienceIntegrationTests extends ResilienceTestSupport {

    @Container @ServiceConnection
    private static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse("apache/kafka-native:4.4.0"));

    @Container @ServiceConnection
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

    @Autowired private KafkaListenerEndpointRegistry registry;

    @BeforeAll
    static void avantTout() {
        creerTopics(KAFKA.getBootstrapServers());
    }

    private void arreterConsommateurs() {
        registry.getListenerContainers().forEach(container -> container.stop());
    }

    private void relancerConsommateurs() {
        registry.getListenerContainers().forEach(container -> container.start());
    }

    @Test
    void unEvenementPubliePendantLArretDuConsommateurEstTraiteALaReprise() throws Exception {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        insererContact(customerId);

        // Le consommateur est arrêté avant la publication
        arreterConsommateurs();
        try {
            publier(
                    "bank.transactions",
                    accountId.toString(),
                    messageDepot(UUID.randomUUID(), accountId, customerId));
            // Le message est bien sur le topic, mais rien n'est traité tant que le
            // consommateur est arrêté
            Thread.sleep(1500);
            assertThat(nombreNotifications(customerId)).isZero();
        } finally {
            relancerConsommateurs();
        }

        // À la reprise, le consommateur reprend à l'offset validé : l'événement est traité
        attendreQue(() -> nombreNotifications(customerId) == 1);
        assertThat(nombreNotifications(customerId)).isEqualTo(1);
    }
}
