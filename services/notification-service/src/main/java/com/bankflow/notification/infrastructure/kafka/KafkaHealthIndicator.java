package com.bankflow.notification.infrastructure.kafka;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Sonde Kafka légère : un appel {@code describeCluster} plafonné à deux secondes, sans accès aux
 * topics ni aux groupes de consommateurs. Un seul client est créé pour la vie du service : la sonde
 * est interrogée à chaque health, souvent par les probes. La Gateway, qui n'utilise pas Kafka, n'a
 * pas de sonde. Une panne Kafka renvoie UNKNOWN (HTTP 200), jamais DOWN : le service reste
 * utilisable sans Kafka, et Docker ne doit pas le redémarrer pour cela (BF-019-01).
 */
@Component
class KafkaHealthIndicator implements HealthIndicator {

    private static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final AdminClient admin;

    KafkaHealthIndicator(
            @Value("${spring.kafka.bootstrap-servers}") List<String> bootstrapServers) {
        this.admin =
                AdminClient.create(
                        Map.of(
                                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG,
                                String.join(",", bootstrapServers),
                                AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG,
                                (int) TIMEOUT.toMillis()));
    }

    @Override
    public Health health() {
        try {
            var nodes =
                    admin.describeCluster().nodes().get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            return Health.up().withDetail("nodes", nodes.size()).build();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return Health.unknown().withDetail("erreur", "appel interrompu").build();
        } catch (Exception exception) {
            return Health.unknown().withException(exception).build();
        }
    }

    /** Fermé par Spring à l'arrêt du contexte (méthode de destruction déduite). */
    public void close() {
        admin.close(TIMEOUT);
    }
}
