package com.bankflow.banking.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bankflow.banking.BankingApiTestSupport;
import com.bankflow.banking.domain.customer.CustomerStatus;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Un crash après l'envoi mais avant le marquage provoque une republication avec le même eventId.
 */
@TestPropertySource(properties = "bankflow.outbox.poll-delay=1h")
class OutboxPublisherRedeliveryIntegrationTests extends BankingApiTestSupport {

    @MockitoBean private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired private OutboxPublisher publisher;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(null));
        jdbc.update("DELETE FROM outbox_events");
    }

    @Test
    void unCrashAvantLeMarquageRepublieLeMemeEventId() throws Exception {
        var userId = UUID.randomUUID();
        createCustomerRef(userId, CustomerStatus.ACTIVE);
        var token = createToken(userId, CLIENT);
        var accountId =
                parseJson(send("POST", "/accounts", token, "{\"currency\":\"EUR\"}"))
                        .get("id")
                        .asString();

        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    publisher.publishBatch();
                    status.setRollbackOnly(); // le processus « meurt » avant le commit
                });

        var statusApresCrash =
                jdbc.queryForObject(
                        "SELECT status FROM outbox_events"
                                + " WHERE event_type = 'AccountCreated' AND message_key = ?",
                        String.class,
                        accountId);
        assertThat(statusApresCrash).isEqualTo("PENDING");

        publisher.publishBatch();

        var statusFinal =
                jdbc.queryForObject(
                        "SELECT status FROM outbox_events"
                                + " WHERE event_type = 'AccountCreated' AND message_key = ?",
                        String.class,
                        accountId);
        assertThat(statusFinal).isEqualTo("PUBLISHED");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, String>> captor =
                ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate, times(2)).send(captor.capture());
        var eventIdLigne =
                jdbc.queryForObject(
                        "SELECT id::text FROM outbox_events"
                                + " WHERE event_type = 'AccountCreated' AND message_key = ?",
                        String.class,
                        accountId);
        var valeurs = captor.getAllValues().stream().map(ProducerRecord::value).toList();
        assertThat(valeurs).hasSize(2);
        var premierEventId = objectMapper.readTree(valeurs.get(0)).get("eventId").asString();
        var secondEventId = objectMapper.readTree(valeurs.get(1)).get("eventId").asString();
        assertThat(premierEventId).isEqualTo(secondEventId).isEqualTo(eventIdLigne);
    }
}
