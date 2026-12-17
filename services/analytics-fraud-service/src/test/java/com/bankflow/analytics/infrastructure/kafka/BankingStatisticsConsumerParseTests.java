package com.bankflow.analytics.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bankflow.analytics.infrastructure.kafka.exception.InvalidEventException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** Décodage unitaire des événements bancaires : types, montants, virement interne, jour Paris. */
class BankingStatisticsConsumerParseTests {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final BankingStatisticsConsumer consumer = new BankingStatisticsConsumer(null, MAPPER);

    @Test
    void unDepotDevientUneLigneDEPOSIT() {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        var event =
                consumer.parse(
                        """
                        {"eventId":"%s","eventType":"DepositCompleted","eventVersion":1,\
                        "occurredAt":"2026-12-01T23:30:00Z","producer":"banking-service","payload":{\
                        "transactionId":"%s","accountId":"%s","customerId":"%s","amount":"150.00",\
                        "currency":"EUR","balanceAfter":"650.00","performedByRole":"CLIENT"}}\
                        """
                                .formatted(
                                        UUID.randomUUID(),
                                        UUID.randomUUID(),
                                        accountId,
                                        customerId));

        assertThat(event.rows()).hasSize(1);
        var row = event.rows().getFirst();
        assertThat(row.customerId()).isEqualTo(customerId);
        assertThat(row.accountId()).isEqualTo(accountId);
        assertThat(row.type()).isEqualTo("DEPOSIT");
        assertThat(row.internal()).isFalse();
        assertThat(row.amount()).isEqualTo(new BigDecimal("150.00"));
        // 23h30 UTC tombe le 2 décembre en Europe/Paris
        assertThat(row.day()).isEqualTo(LocalDate.parse("2026-12-02"));
    }

    @Test
    void unRetraitDevientUneLigneWITHDRAWAL() {
        var event =
                consumer.parse(
                        """
                        {"eventId":"%s","eventType":"WithdrawalCompleted","eventVersion":1,\
                        "occurredAt":"2026-12-01T10:00:00Z","producer":"banking-service","payload":{\
                        "transactionId":"%s","accountId":"%s","customerId":"%s","amount":"30.00",\
                        "currency":"EUR","balanceAfter":"120.00","performedByRole":"CLIENT"}}\
                        """
                                .formatted(
                                        UUID.randomUUID(),
                                        UUID.randomUUID(),
                                        UUID.randomUUID(),
                                        UUID.randomUUID()));

        assertThat(event.rows().getFirst().type()).isEqualTo("WITHDRAWAL");
    }

    @Test
    void unVirementProduitUneLigneSortanteEtUneEntrante() {
        var sourceCustomer = UUID.randomUUID();
        var destinationCustomer = UUID.randomUUID();
        var sourceAccount = UUID.randomUUID();
        var destinationAccount = UUID.randomUUID();
        var event =
                consumer.parse(
                        """
                        {"eventId":"%s","eventType":"TransferCompleted","eventVersion":1,\
                        "occurredAt":"2026-12-01T10:00:00Z","producer":"banking-service","payload":{\
                        "transferId":"%s","sourceAccountId":"%s","sourceCustomerId":"%s",\
                        "destinationAccountId":"%s","destinationCustomerId":"%s","amount":"20.50",\
                        "currency":"EUR","performedByRole":"CLIENT"}}\
                        """
                                .formatted(
                                        UUID.randomUUID(),
                                        UUID.randomUUID(),
                                        sourceAccount,
                                        sourceCustomer,
                                        destinationAccount,
                                        destinationCustomer));

        assertThat(event.rows()).hasSize(2);
        var out = event.rows().get(0);
        var in = event.rows().get(1);
        assertThat(out.type()).isEqualTo("TRANSFER_OUT");
        assertThat(out.customerId()).isEqualTo(sourceCustomer);
        assertThat(out.accountId()).isEqualTo(sourceAccount);
        assertThat(in.type()).isEqualTo("TRANSFER_IN");
        assertThat(in.customerId()).isEqualTo(destinationCustomer);
        assertThat(in.accountId()).isEqualTo(destinationAccount);
        assertThat(out.internal()).isFalse();
        assertThat(in.internal()).isFalse();
    }

    @Test
    void unVirementInterneEstMarqueInternalDesDeuxCotes() {
        var customer = UUID.randomUUID();
        var sourceAccount = UUID.randomUUID();
        var destinationAccount = UUID.randomUUID();
        var event =
                consumer.parse(
                        """
                        {"eventId":"%s","eventType":"TransferCompleted","eventVersion":1,\
                        "occurredAt":"2026-12-01T10:00:00Z","producer":"banking-service","payload":{\
                        "transferId":"%s","sourceAccountId":"%s","sourceCustomerId":"%s",\
                        "destinationAccountId":"%s","destinationCustomerId":"%s","amount":"20.50",\
                        "currency":"EUR","performedByRole":"CLIENT"}}\
                        """
                                .formatted(
                                        UUID.randomUUID(),
                                        UUID.randomUUID(),
                                        sourceAccount,
                                        customer,
                                        destinationAccount,
                                        customer));

        assertThat(event.rows()).allMatch(row -> row.internal());
    }

    @Test
    void unMontantNonDecimalOuTypeInconnuEstInvalide() {
        assertThatThrownBy(() ->
                        consumer.parse(
                                """
                                {"eventId":"%s","eventType":"DepositCompleted","eventVersion":1,\
                                "occurredAt":"2026-12-01T10:00:00Z","producer":"banking-service",\
                                "payload":{"transactionId":"%s","accountId":"%s",\
                                "customerId":"%s","amount":"abc","currency":"EUR",\
                                "balanceAfter":"1.00","performedByRole":"CLIENT"}}\
                                """
                                        .formatted(
                                                UUID.randomUUID(),
                                                UUID.randomUUID(),
                                                UUID.randomUUID(),
                                                UUID.randomUUID())))
                .isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() ->
                        consumer.parse(
                                """
                                {"eventId":"%s","eventType":"AccountClosed","eventVersion":1,\
                                "occurredAt":"2026-12-01T10:00:00Z","producer":"banking-service",\
                                "payload":{}}\
                                """
                                        .formatted(UUID.randomUUID())))
                .isInstanceOf(InvalidEventException.class);
    }
}
