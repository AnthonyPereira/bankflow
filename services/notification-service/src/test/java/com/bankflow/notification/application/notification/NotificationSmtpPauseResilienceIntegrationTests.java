package com.bankflow.notification.application.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.ResilienceTestSupport;
import com.bankflow.notification.TestcontainersConfiguration;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Résilience de la notification (BF-019-08) : le serveur SMTP (Mailpit) est suspendu par Docker. La
 * notification est gardée en attente, et l'email part à la reprise du serveur. Conteneurs propres à
 * cette classe, jamais ceux partagés.
 */
@Tag("resilience")
@Timeout(value = 3, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
@Testcontainers
class NotificationSmtpPauseResilienceIntegrationTests extends ResilienceTestSupport {

    @Container @ServiceConnection
    private static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse("apache/kafka-native:4.4.0"));

    @Container @ServiceConnection
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

    @Container
    private static final GenericContainer<?> MAILPIT =
            new GenericContainer<>(DockerImageName.parse("axllent/mailpit:v1.34.1"))
                    .withExposedPorts(
                            TestcontainersConfiguration.MAILPIT_SMTP_PORT,
                            TestcontainersConfiguration.MAILPIT_HTTP_PORT)
                    .waitingFor(
                            Wait.forHttp("/livez")
                                    .forPort(TestcontainersConfiguration.MAILPIT_HTTP_PORT));

    @DynamicPropertySource
    static void proprietesMail(DynamicPropertyRegistry registry) {
        registry.add("spring.mail.host", MAILPIT::getHost);
        registry.add(
                "spring.mail.port",
                () -> MAILPIT.getMappedPort(TestcontainersConfiguration.MAILPIT_SMTP_PORT));
    }

    @BeforeAll
    static void avantTout() {
        creerTopics(KAFKA.getBootstrapServers());
    }

    private String adresseEmail(UUID customerId) {
        return "client-" + customerId + "@bankflow.test";
    }

    private List<String> sujetsRecus(String address) {
        try {
            var url =
                    "http://%s:%d/api/v1/messages"
                            .formatted(
                                    MAILPIT.getHost(),
                                    MAILPIT.getMappedPort(
                                            TestcontainersConfiguration.MAILPIT_HTTP_PORT));
            var response =
                    HttpClient.newHttpClient()
                            .send(
                                    HttpRequest.newBuilder(URI.create(url))
                                            .timeout(Duration.ofSeconds(5))
                                            .build(),
                                    HttpResponse.BodyHandlers.ofString());
            var sujets = new ArrayList<String>();
            for (var message :
                    new tools.jackson.databind.json.JsonMapper()
                            .readTree(response.body())
                            .path("messages")) {
                for (var to : message.path("To")) {
                    if (address.equals(to.path("Address").asString())) {
                        sujets.add(message.path("Subject").asString());
                    }
                }
            }
            return sujets;
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    @Test
    void uneNotificationResteEnAttentePendantLaPanneSmtpPuisPartALaReprise() throws Exception {
        var customerId = UUID.randomUUID();
        var subject = "Panne SMTP " + customerId;
        // Le serveur est suspendu avant l'insertion : aucune course avec un envoi réussi
        suspendreConteneur(MAILPIT.getContainerId());
        UUID id;
        try {
            insererContact(customerId);
            id = insererNotificationPendante(customerId, subject);

            // Le passe d'envoi échoue : la notification est gardée en attente, sans email
            attendreQue(() ->
                    jdbc.queryForObject(
                                    "SELECT attempts FROM notifications WHERE id = ?",
                                    Integer.class,
                                    id)
                            >= 1);
            assertThat(statutNotification(id)).isEqualTo("PENDING");
        } finally {
            relancerConteneur(MAILPIT.getContainerId());
        }

        // Aucun email parti pendant la panne. L'API de Mailpit ne répond qu'après la reprise, et le
        // prochain essai n'est prévu que dans 30 s
        assertThat(sujetsRecus(adresseEmail(customerId))).doesNotContain(subject);

        // Le serveur est de retour : la notification peut repartir tout de suite
        jdbc.update("UPDATE notifications SET next_attempt_at = now() WHERE id = ?", id);

        attendreQue(() -> "SENT".equals(statutNotification(id)));
        attendreQue(() -> sujetsRecus(adresseEmail(customerId)).contains(subject));
    }
}
