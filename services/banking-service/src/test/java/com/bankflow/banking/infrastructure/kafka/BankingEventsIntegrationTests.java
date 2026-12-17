package com.bankflow.banking.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.bankflow.banking.BankingApiTestSupport;
import com.bankflow.banking.domain.customer.CustomerStatus;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Les opérations écrivent leurs événements dans l'outbox, que le publisher envoie à Kafka. */
class BankingEventsIntegrationTests extends BankingApiTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private JdbcTemplate jdbc;
    @Autowired private KafkaTemplate<String, String> kafkaTemplate;

    private record Holder(UUID userId, String token, String accountId, String iban) {}

    private Holder createHolder() throws Exception {
        var userId = UUID.randomUUID();
        createCustomerRef(userId, CustomerStatus.ACTIVE);
        var token = createToken(userId, CLIENT);
        var account = parseJson(send("POST", "/accounts", token, "{\"currency\":\"EUR\"}"));
        return new Holder(
                userId,
                token,
                account.get("id").asString(),
                account.get("accountNumber").asString());
    }

    private void deposit(Holder holder, String amount) throws Exception {
        var response =
                send(
                        "POST",
                        "/accounts/" + holder.accountId() + "/deposits",
                        holder.token(),
                        "{\"amount\":\"" + amount + "\"}");
        assertThat(response.statusCode()).isEqualTo(201);
    }

    private int countEvents(String accountId, String eventType) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE message_key = ? AND event_type = ?",
                Integer.class,
                accountId,
                eventType);
    }

    /** Lit le topic depuis le début et renvoie les messages de la clé donnée, une fois attendus. */
    private List<JsonNode> readMessages(String topic, String key, int expected) {
        var bootstrap = kafkaTemplate.getProducerFactory().getConfigurationProperties();
        var props =
                Map.<String, Object>of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        bootstrap.get("bootstrap.servers"),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        "test-" + UUID.randomUUID(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest",
                        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class,
                        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class);
        var messages = new ArrayList<JsonNode>();
        try (var consumer = new KafkaConsumer<String, String>(props)) {
            consumer.subscribe(List.of(topic));
            await().atMost(Duration.ofSeconds(15))
                    .until(() -> {
                        for (ConsumerRecord<String, String> record :
                                consumer.poll(Duration.ofMillis(300))) {
                            if (key.equals(record.key())) {
                                messages.add(JSON.readTree(record.value()));
                            }
                        }
                        return messages.size() >= expected;
                    });
        }
        return messages;
    }

    @Test
    void unDepotPublieDepositCompletedSurBankTransactions() throws Exception {
        var holder = createHolder();

        deposit(holder, "150.00");

        var message = readMessages("bank.transactions", holder.accountId(), 1).getFirst();
        assertThat(message.get("eventType").asString()).isEqualTo("DepositCompleted");
        assertThat(message.get("producer").asString()).isEqualTo("banking-service");
        assertThat(message.get("payload").get("amount").asString()).isEqualTo("150.00");
        assertThat(message.get("payload").get("customerId").asString()).isNotBlank();
        var eventId = message.get("eventId").asString();
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() ->
                        assertThat(
                                        jdbc.queryForObject(
                                                "SELECT status FROM outbox_events"
                                                        + " WHERE id = ?::uuid",
                                                String.class,
                                                eventId))
                                .isEqualTo("PUBLISHED"));
    }

    @Test
    void unVirementPublieTransferCompletedAvecLesDeuxClients() throws Exception {
        var source = createHolder();
        var destination = createHolder();
        deposit(source, "100.00");
        var body =
                "{\"sourceAccountId\":\""
                        + source.accountId()
                        + "\",\"destinationIban\":\""
                        + destination.iban()
                        + "\",\"amount\":\"40.00\"}";
        var response =
                send(
                        "POST",
                        "/transfers",
                        source.token(),
                        body,
                        Map.of("Idempotency-Key", UUID.randomUUID().toString()));
        assertThat(response.statusCode()).isEqualTo(201);

        var message = readMessages("bank.transfers", source.accountId(), 1).getFirst();
        assertThat(message.get("eventType").asString()).isEqualTo("TransferCompleted");
        var payload = message.get("payload");
        assertThat(payload.get("sourceAccountId").asString()).isEqualTo(source.accountId());
        assertThat(payload.get("destinationAccountId").asString())
                .isEqualTo(destination.accountId());
        assertThat(payload.get("sourceCustomerId").asString()).isNotBlank();
        assertThat(payload.get("destinationCustomerId").asString())
                .isNotBlank()
                .isNotEqualTo(payload.get("sourceCustomerId").asString());
        assertThat(payload.get("amount").asString()).isEqualTo("40.00");
    }

    @Test
    void ouvrirUnCompteEcritUnEvenementAccountCreatedDansLOutbox() throws Exception {
        var holder = createHolder();

        assertThat(countEvents(holder.accountId(), "AccountCreated")).isEqualTo(1);
    }

    @Test
    void uneCompensationPublieOperationCompensatedSurBankTransactions() throws Exception {
        var holder = createHolder();
        deposit(holder, "150.00");
        var message = readMessages("bank.transactions", holder.accountId(), 1).getFirst();
        var depositTransactionId = message.get("payload").get("transactionId").asString();

        var adminToken = createToken(UUID.randomUUID(), ADMIN);
        var response =
                send(
                        "POST",
                        "/transactions/" + depositTransactionId + "/compensations",
                        adminToken,
                        "{\"reason\":\"Erreur de saisie\"}");
        assertThat(response.statusCode()).isEqualTo(201);

        var events =
                readMessages("bank.transactions", holder.accountId(), 2).stream()
                        .filter(m -> "OperationCompensated".equals(m.get("eventType").asString()))
                        .toList();
        assertThat(events).hasSize(1);
        var event = events.getFirst();
        assertThat(event.get("eventVersion").asInt()).isEqualTo(1);
        assertThat(event.get("producer").asString()).isEqualTo("banking-service");
        var payload = event.get("payload");
        assertThat(payload.get("transactionId").asString()).isNotEqualTo(depositTransactionId);
        assertThat(payload.get("compensatedTransactionId").asString())
                .isEqualTo(depositTransactionId);
        assertThat(payload.get("compensatedType").asString()).isEqualTo("DEPOSIT");
        assertThat(payload.get("originalOccurredAt").asString()).isNotBlank();
        assertThat(payload.get("accountId").asString()).isEqualTo(holder.accountId());
        assertThat(payload.get("customerId").asString()).isNotBlank();
        assertThat(payload.get("amount").asString()).isEqualTo("150.00");
        assertThat(payload.get("currency").asString()).isEqualTo("EUR");
        assertThat(payload.get("performedByRole").asString()).isEqualTo("ADMIN");
    }

    @Test
    void unRetraitRefuseParSoldeInsuffisantNEcritAucunEvenement() throws Exception {
        var holder = createHolder();

        var response =
                send(
                        "POST",
                        "/accounts/" + holder.accountId() + "/withdrawals",
                        holder.token(),
                        "{\"amount\":\"10.00\"}");

        assertThat(response.statusCode()).isGreaterThanOrEqualTo(400);
        assertThat(countEvents(holder.accountId(), "WithdrawalCompleted")).isZero();
    }
}
