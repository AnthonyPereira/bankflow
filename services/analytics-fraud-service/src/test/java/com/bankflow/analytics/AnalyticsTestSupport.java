package com.bankflow.analytics;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.awaitility.Awaitility;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;

/** Socle des tests d'intégration : Kafka et PostgreSQL réels, publication d'événements. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
public abstract class AnalyticsTestSupport {

    protected static final Instant T1 = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired protected KafkaTemplate<String, String> kafka;
    @Autowired protected JdbcTemplate jdbc;

    protected void publishCustomer(UUID customerId, UUID userId, Instant occurredAt)
            throws Exception {
        var envelope =
                """
                {"eventId":"%s","eventType":"CustomerCreated","eventVersion":1,"occurredAt":"%s",\
                "producer":"customer-service","payload":{"customerId":"%s","userId":"%s",\
                "email":"client-%s@bankflow.test","status":"ACTIVE"}}\
                """
                        .formatted(
                                UUID.randomUUID(),
                                occurredAt,
                                customerId,
                                userId,
                                customerId.toString().substring(0, 8));
        kafka.send("bank.customers", customerId.toString(), envelope).get(10, TimeUnit.SECONDS);
    }

    protected void send(String topic, String key, String value) throws Exception {
        kafka.send(topic, key, value).get(10, TimeUnit.SECONDS);
    }

    protected String depositMessage(UUID eventId, UUID accountId, UUID customerId, String amount) {
        return bankingTransactionMessage(
                eventId, "DepositCompleted", accountId, customerId, amount);
    }

    protected String withdrawalMessage(
            UUID eventId, UUID accountId, UUID customerId, String amount) {
        return bankingTransactionMessage(
                eventId, "WithdrawalCompleted", accountId, customerId, amount);
    }

    protected String compensationMessage(
            UUID eventId,
            UUID accountId,
            UUID customerId,
            String compensatedType,
            Instant originalOccurredAt,
            String amount) {
        return """
        {"eventId":"%s","eventType":"OperationCompensated","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transactionId":"%s","compensatedTransactionId":"%s","compensatedType":"%s",\
        "originalOccurredAt":"%s","accountId":"%s","customerId":"%s","amount":"%s",\
        "currency":"EUR","performedByRole":"ADMIN"}}\
        """
                .formatted(
                        eventId,
                        T1,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        compensatedType,
                        originalOccurredAt,
                        accountId,
                        customerId,
                        amount);
    }

    private static String bankingTransactionMessage(
            UUID eventId, String type, UUID accountId, UUID customerId, String amount) {
        return """
        {"eventId":"%s","eventType":"%s","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transactionId":"%s","accountId":"%s","customerId":"%s","amount":"%s",\
        "currency":"EUR","balanceAfter":"650.00","performedByRole":"CLIENT"}}\
        """
                .formatted(eventId, type, T1, UUID.randomUUID(), accountId, customerId, amount);
    }

    protected String transferMessage(
            UUID eventId,
            UUID sourceAccountId,
            UUID sourceCustomerId,
            UUID destinationAccountId,
            UUID destinationCustomerId,
            String amount) {
        return """
        {"eventId":"%s","eventType":"TransferCompleted","eventVersion":1,\
        "occurredAt":"%s","producer":"banking-service","payload":{\
        "transferId":"%s","sourceAccountId":"%s","sourceCustomerId":"%s",\
        "destinationAccountId":"%s","destinationCustomerId":"%s","amount":"%s",\
        "currency":"EUR","performedByRole":"CLIENT"}}\
        """
                .formatted(
                        eventId,
                        T1,
                        UUID.randomUUID(),
                        sourceAccountId,
                        sourceCustomerId,
                        destinationAccountId,
                        destinationCustomerId,
                        amount);
    }

    protected int countStatisticsRows(UUID customerId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM daily_statistics WHERE customer_id = ?",
                Integer.class,
                customerId);
    }

    protected long statisticTotal(UUID customerId, String type, boolean internal) {
        var rows =
                jdbc.queryForList(
                        "SELECT total FROM daily_statistics WHERE customer_id = ? AND type = ?"
                                + " AND internal = ?",
                        java.math.BigDecimal.class,
                        customerId,
                        type,
                        internal);
        return rows.stream()
                .mapToLong(value -> value.multiply(java.math.BigDecimal.valueOf(100)).longValue())
                .sum();
    }

    protected void awaitTrue(java.util.function.BooleanSupplier condition) {
        Awaitility.await()
                .atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(100))
                .until(condition::getAsBoolean);
    }

    protected List<String> readDlt(String topic) {
        var config =
                Map.<String, Object>of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        bootstrapServers(),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        "test-" + UUID.randomUUID(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest",
                        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class,
                        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class);
        try (var consumer = new KafkaConsumer<String, String>(config)) {
            consumer.subscribe(List.of(topic));
            var values = new ArrayList<String>();
            for (int i = 0; i < 5; i++) {
                consumer.poll(Duration.ofSeconds(1)).forEach(record -> values.add(record.value()));
            }
            return values;
        }
    }

    @Autowired
    @Qualifier("kafkaContainer")
    private org.testcontainers.kafka.KafkaContainer kafkaContainer;

    protected String bootstrapServers() {
        return kafkaContainer.getBootstrapServers();
    }
}
