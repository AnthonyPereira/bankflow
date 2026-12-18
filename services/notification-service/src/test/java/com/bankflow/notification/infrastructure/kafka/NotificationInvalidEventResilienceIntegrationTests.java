package com.bankflow.notification.infrastructure.kafka;

import com.bankflow.notification.ResilienceTestSupport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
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
 * Résilience de la notification (BF-019-04) : un événement invalide part en Dead Letter Topic et
 * l'événement suivant est traité normalement. Conteneurs propres à cette classe, jamais ceux
 * partagés.
 */
@Tag("resilience")
@Timeout(value = 3, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
@Testcontainers
class NotificationInvalidEventResilienceIntegrationTests extends ResilienceTestSupport {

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
    void unEvenementInvalideVaEnDltEtLeSuivantEstTraite() throws Exception {
        var cle = UUID.randomUUID().toString();
        var illegible = "pas du json {" + cle;
        publier("bank.transactions", cle, illegible);

        // L'événement suivant, valide, est traité sans être bloqué par le précédent
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        publier(
                "bank.transactions",
                accountId.toString(),
                messageDepot(UUID.randomUUID(), accountId, customerId));

        attendreQue(() -> nombreNotifications(customerId) == 1);
        attendreQue(() -> lireDlt("bank.transactions.DLT").contains(illegible));
    }

    private List<String> lireDlt(String topic) {
        var config =
                Map.<String, Object>of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        KAFKA.getBootstrapServers(),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        "test-dlt-" + UUID.randomUUID(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest",
                        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class,
                        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class);
        try (var consumer = new KafkaConsumer<String, String>(config)) {
            consumer.subscribe(List.of(topic));
            var valeurs = new ArrayList<String>();
            for (int i = 0; i < 5; i++) {
                consumer.poll(Duration.ofSeconds(1)).forEach(record -> valeurs.add(record.value()));
            }
            return valeurs;
        }
    }
}
