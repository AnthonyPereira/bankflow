package com.bankflow.analytics.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.analytics.AnalyticsTestSupport;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Série d'événements publiés sur Kafka : les agrégats attendus apparaissent, un rejeu ne duplique
 * rien, un message invalide part en DLT, les clients restent isolés.
 */
class StatisticsEventsIntegrationTests extends AnalyticsTestSupport {

    @Test
    void uneSerieDEvenementsProduitLesStatistiquesAttendues() throws Exception {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        var otherCustomer = UUID.randomUUID();
        var otherAccount = UUID.randomUUID();

        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, customerId, "150.00"));
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, customerId, "20.00"));
        send(
                "bank.transactions",
                accountId.toString(),
                withdrawalMessage(UUID.randomUUID(), accountId, customerId, "30.00"));
        send(
                "bank.transfers",
                accountId.toString(),
                transferMessage(
                        UUID.randomUUID(),
                        accountId,
                        customerId,
                        otherAccount,
                        otherCustomer,
                        "20.50"));

        awaitTrue(() -> statisticTotal(customerId, "DEPOSIT", false) == 17000L);
        assertThat(statisticTotal(customerId, "WITHDRAWAL", false)).isEqualTo(3000L);
        assertThat(statisticTotal(customerId, "TRANSFER_OUT", false)).isEqualTo(2050L);
        assertThat(statisticTotal(otherCustomer, "TRANSFER_IN", false)).isEqualTo(2050L);
        // Un dépôt et un retrait sur le même jour et le même compte : une ligne chacun
        var operations =
                jdbc.queryForObject(
                        "SELECT operation_count FROM daily_statistics WHERE customer_id = ?"
                                + " AND type = 'DEPOSIT'",
                        Long.class,
                        customerId);
        assertThat(operations).isEqualTo(2);
    }

    @Test
    void leMemeEventIdRejeteNeCreePasDeDoublon() throws Exception {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        var message = depositMessage(UUID.randomUUID(), accountId, customerId, "150.00");
        send("bank.transactions", accountId.toString(), message);
        send("bank.transactions", accountId.toString(), message);

        // Marqueur : un second événement distinct avec la même clé (même partition), publié après
        // le rejeu ; on attend son effet pour être sûr que le rejeu a été consommé
        var markerCustomer = UUID.randomUUID();
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, markerCustomer, "5.00"));
        awaitTrue(() -> countStatisticsRows(markerCustomer) == 1);

        awaitTrue(() -> countStatisticsRows(customerId) == 1);
        var operations =
                jdbc.queryForObject(
                        "SELECT operation_count FROM daily_statistics WHERE customer_id = ?",
                        Long.class,
                        customerId);
        assertThat(operations).isEqualTo(1);
        assertThat(statisticTotal(customerId, "DEPOSIT", false)).isEqualTo(15000L);
    }

    @Test
    void unMessageInvalideVaEnDltEtLeSuivantEstTraite() throws Exception {
        var key = UUID.randomUUID().toString();
        var garbage = "pas du json {" + key;
        send("bank.transactions", key, garbage);

        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, customerId, "150.00"));

        awaitTrue(() -> countStatisticsRows(customerId) == 1);
        awaitTrue(() -> readDlt("bank.transactions.DLT").contains(garbage));
    }

    @Test
    void uneCompensationDeduitLeMontantEtUneOperationDuJourDOrigine() throws Exception {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, customerId, "150.00"));
        awaitTrue(() -> countStatisticsRows(customerId) == 1);

        var message =
                compensationMessage(
                        UUID.randomUUID(), accountId, customerId, "DEPOSIT", T1, "150.00");
        send("bank.transactions", accountId.toString(), message);
        // Rejeu du même eventId : la déduction reste idempotente
        send("bank.transactions", accountId.toString(), message);

        // Marqueur : un second événement distinct avec la même clé (même partition), publié après
        // le rejeu ; on attend son effet pour être sûr que le rejeu a été consommé
        var markerCustomer = UUID.randomUUID();
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, markerCustomer, "5.00"));
        awaitTrue(() -> countStatisticsRows(markerCustomer) == 1);

        awaitTrue(() -> statisticTotal(customerId, "DEPOSIT", false) == 0L);
        var operations =
                jdbc.queryForObject(
                        "SELECT operation_count FROM daily_statistics WHERE customer_id = ?"
                                + " AND type = 'DEPOSIT'",
                        Long.class,
                        customerId);
        assertThat(operations).isZero();
        assertThat(statisticTotal(customerId, "WITHDRAWAL", false)).isZero();
    }

    @Test
    void uneCompensationSurUnAutreJourNeCreeRienEtNePassePasSousZero() throws Exception {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, customerId, "40.00"));
        awaitTrue(() -> countStatisticsRows(customerId) == 1);

        // Le jour d'origine est différent du jour du dépôt : rien n'est créé pour ce jour-là
        send(
                "bank.transactions",
                accountId.toString(),
                compensationMessage(
                        UUID.randomUUID(),
                        accountId,
                        customerId,
                        "DEPOSIT",
                        T1.minus(Duration.ofDays(1)),
                        "40.00"));
        // Une déduction plus grande que le total du jour reste à zéro
        send(
                "bank.transactions",
                accountId.toString(),
                compensationMessage(
                        UUID.randomUUID(), accountId, customerId, "DEPOSIT", T1, "90.00"));

        // Marqueur : traité après les compensations (même partition, même clé)
        var markerCustomer = UUID.randomUUID();
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, markerCustomer, "10.00"));
        awaitTrue(() -> countStatisticsRows(markerCustomer) == 1);

        assertThat(countStatisticsRows(customerId)).isEqualTo(1);
        assertThat(statisticTotal(customerId, "DEPOSIT", false)).isZero();
    }

    @Test
    void lesStatistiquesDeDeuxClientsRestentIsolees() throws Exception {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var firstAccount = UUID.randomUUID();
        var secondAccount = UUID.randomUUID();
        send(
                "bank.transactions",
                firstAccount.toString(),
                depositMessage(UUID.randomUUID(), firstAccount, first, "100.00"));
        send(
                "bank.transactions",
                secondAccount.toString(),
                depositMessage(UUID.randomUUID(), secondAccount, second, "50.00"));

        awaitTrue(() -> countStatisticsRows(first) == 1 && countStatisticsRows(second) == 1);
        assertThat(statisticTotal(first, "DEPOSIT", false)).isEqualTo(10000L);
        assertThat(statisticTotal(second, "DEPOSIT", false)).isEqualTo(5000L);
    }

    @Test
    void unVirementInterneEstAgregueDeuxFoisAvecInternalVrai() throws Exception {
        var customerId = UUID.randomUUID();
        var sourceAccount = UUID.randomUUID();
        var destinationAccount = UUID.randomUUID();
        send(
                "bank.transfers",
                sourceAccount.toString(),
                transferMessage(
                        UUID.randomUUID(),
                        sourceAccount,
                        customerId,
                        destinationAccount,
                        customerId,
                        "20.50"));

        awaitTrue(() -> countStatisticsRows(customerId) == 2);
        assertThat(statisticTotal(customerId, "TRANSFER_OUT", true)).isEqualTo(2050L);
        assertThat(statisticTotal(customerId, "TRANSFER_IN", true)).isEqualTo(2050L);
        assertThat(statisticTotal(customerId, "TRANSFER_OUT", false)).isZero();
    }

    @Test
    void unClientInconnuEstAggregeQuandMeme() throws Exception {
        // L'ordre entre bank.customers et bank.transactions n'est pas garanti
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, customerId, "10.00"));

        awaitTrue(() -> countStatisticsRows(customerId) == 1);
    }
}
