package com.bankflow.banking.api.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.banking.BankingApiTestSupport;
import com.bankflow.banking.domain.customer.CustomerStatus;
import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class StatementApiIntegrationTests extends BankingApiTestSupport {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    @Autowired private JdbcTemplate jdbc;

    /** Client actif avec un compte EUR ; renvoie son jeton et l'identifiant du compte. */
    private record Holder(String token, String accountId) {}

    private Holder createHolder() throws Exception {
        var userId = UUID.randomUUID();
        createCustomerRef(userId, CustomerStatus.ACTIVE);
        var token = createToken(userId, CLIENT);
        var accountId =
                parseJson(send("POST", "/accounts", token, "{\"currency\":\"EUR\"}"))
                        .get("id")
                        .asString();
        return new Holder(token, accountId);
    }

    private String statementPath(String accountId, LocalDate from, LocalDate to, String format) {
        var path = "/accounts/" + accountId + "/statement";
        var params = new ArrayList<String>();
        if (from != null) {
            params.add("from=" + from);
        }
        if (to != null) {
            params.add("to=" + to);
        }
        if (format != null) {
            params.add("format=" + format);
        }
        return params.isEmpty() ? path : path + "?" + String.join("&", params);
    }

    private String codeOf(HttpResponse<String> response) {
        return parseJson(response).get("code").asString();
    }

    private void insertTransaction(
            String accountId,
            String type,
            String amount,
            String balanceAfter,
            String description,
            Instant createdAt) {
        jdbc.update(
                "INSERT INTO transactions (id, account_id, type, amount, currency, balance_after,"
                        + " description, performed_by_user_id, performed_by_role, created_at)"
                        + " VALUES (?::uuid, ?::uuid, ?, ?, 'EUR', ?, ?, ?::uuid, 'CLIENT', ?)",
                UUID.randomUUID(),
                UUID.fromString(accountId),
                type,
                new BigDecimal(amount),
                new BigDecimal(balanceAfter),
                description,
                UUID.randomUUID(),
                java.sql.Timestamp.from(createdAt));
    }

    @Test
    void leReleveCsvContientLesOperationsDansLOrdreChronologique() throws Exception {
        var holder = createHolder();
        var today = LocalDate.now(PARIS);
        send(
                "POST",
                "/accounts/" + holder.accountId() + "/deposits",
                holder.token(),
                "{\"amount\":\"150.50\",\"description\":\"Salaire\"}");
        send(
                "POST",
                "/accounts/" + holder.accountId() + "/withdrawals",
                holder.token(),
                "{\"amount\":\"40.00\",\"description\":\"Courses\"}");

        var response =
                send(
                        "GET",
                        statementPath(holder.accountId(), today, today, "csv"),
                        holder.token(),
                        null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow())
                .startsWith("text/csv");
        var disposition = response.headers().firstValue("Content-Disposition").orElseThrow();
        assertThat(disposition)
                .contains("attachment")
                .contains("releve-" + today + "-" + today + ".csv");
        var body = response.body();
        assertThat(body.charAt(0)).isEqualTo('\uFEFF');
        assertThat(body).contains("date;type;libellé;montant;solde après");
        assertThat(body.indexOf("Dépôt")).isLessThan(body.indexOf("Retrait"));
        assertThat(body).contains("150.50");
        assertThat(body).contains("-40.00");
        assertThat(body).contains("110.50");
    }

    @Test
    void lesLibellesSusceptiblesDInsererUneFormuleSontNeutralises() throws Exception {
        var holder = createHolder();
        var today = LocalDate.now(PARIS);
        insertTransaction(
                holder.accountId(),
                "DEPOSIT",
                "10.00",
                "10.00",
                "=CMD(\"calc\")",
                Instant.now().minusSeconds(60));
        insertTransaction(holder.accountId(), "DEPOSIT", "5.00", "15.00", "@risque", Instant.now());

        var response =
                send(
                        "GET",
                        statementPath(holder.accountId(), today, today, "csv"),
                        holder.token(),
                        null);

        var body = response.body();
        assertThat(body).contains("'=CMD(\"calc\")");
        assertThat(body).contains("'@risque");
        assertThat(body.contains("=CMD(\"calc\")")).isFalse();
    }

    @Test
    void leRelevePdfCommenceParLEnTeteDuFormat() throws Exception {
        var holder = createHolder();
        var today = LocalDate.now(PARIS);
        insertTransaction(
                holder.accountId(), "DEPOSIT", "80.00", "80.00", "Dépôt initial", Instant.now());

        var response =
                send(
                        "GET",
                        statementPath(holder.accountId(), today, today, "pdf"),
                        holder.token(),
                        null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow())
                .isEqualTo("application/pdf");
        var disposition = response.headers().firstValue("Content-Disposition").orElseThrow();
        assertThat(disposition)
                .contains("attachment")
                .contains("releve-" + today + "-" + today + ".pdf");
        assertThat(response.body()).startsWith("%PDF");
    }

    @Test
    void leReleveSuitLaMemeRegleDAppartenanceQueLaConsultation() throws Exception {
        var holder = createHolder();
        var intruder = createHolder();
        var today = LocalDate.now(PARIS);

        var denied =
                send(
                        "GET",
                        statementPath(holder.accountId(), today, today, "csv"),
                        intruder.token(),
                        null);
        assertThat(denied.statusCode()).isEqualTo(404);

        var adminId = UUID.randomUUID();
        var admin =
                send(
                        "GET",
                        statementPath(holder.accountId(), today, today, "csv"),
                        createToken(adminId, ADMIN),
                        null);
        assertThat(admin.statusCode()).isEqualTo(200);
    }

    @Test
    void lesParametresInvalidesSontRefuses() throws Exception {
        var holder = createHolder();
        var today = LocalDate.now(PARIS);
        var far = today.plusDays(400);
        var tomorrow = today.plusDays(1);
        var cases =
                List.of(
                        statementPath(holder.accountId(), null, today, "csv"),
                        statementPath(holder.accountId(), today, null, "csv"),
                        statementPath(holder.accountId(), today, today, null),
                        statementPath(holder.accountId(), today, today, "xlsx"),
                        statementPath(holder.accountId(), tomorrow, today, "csv"),
                        statementPath(holder.accountId(), today, far, "csv"));
        for (var path : cases) {
            var response = send("GET", path, holder.token(), null);
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(codeOf(response)).isEqualTo("VALIDATION_ERROR");
        }
    }

    @Test
    void lesBornesDePeriodeSontInclusesEnEuropeParis() throws Exception {
        var holder = createHolder();
        var from = LocalDate.of(2030, 1, 5);
        var to = LocalDate.of(2030, 1, 6);
        insertTransaction(
                holder.accountId(),
                "DEPOSIT",
                "1.00",
                "1.00",
                "Avant",
                Instant.parse("2030-01-04T22:00:00Z"));
        insertTransaction(
                holder.accountId(),
                "DEPOSIT",
                "2.00",
                "3.00",
                "Premier jour",
                Instant.parse("2030-01-04T23:00:00Z"));
        insertTransaction(
                holder.accountId(),
                "DEPOSIT",
                "4.00",
                "7.00",
                "Dernier jour",
                Instant.parse("2030-01-06T22:59:59Z"));
        insertTransaction(
                holder.accountId(),
                "DEPOSIT",
                "8.00",
                "15.00",
                "Après",
                Instant.parse("2030-01-06T23:00:00Z"));

        var response =
                send(
                        "GET",
                        statementPath(holder.accountId(), from, to, "csv"),
                        holder.token(),
                        null);

        assertThat(response.statusCode()).isEqualTo(200);
        var body = response.body();
        assertThat(body).contains("Premier jour").contains("Dernier jour");
        assertThat(body).doesNotContain("Avant").doesNotContain("Après");
    }

    @Test
    void unReleveDePlusDeCinqMilleLignesEstRefuse() throws Exception {
        var holder = createHolder();
        var today = LocalDate.now(PARIS);
        var base = Instant.now().minusSeconds(600);
        var batch = new ArrayList<Object[]>();
        for (int i = 0; i < 5001; i++) {
            batch.add(
                    new Object[] {
                        UUID.randomUUID(),
                        UUID.fromString(holder.accountId()),
                        "DEPOSIT",
                        new BigDecimal("1.0000"),
                        new BigDecimal(String.valueOf(i)),
                        null,
                        UUID.randomUUID(),
                        java.sql.Timestamp.from(base.plusSeconds(i))
                    });
        }
        jdbc.batchUpdate(
                "INSERT INTO transactions (id, account_id, type, amount, currency, balance_after,"
                        + " description, performed_by_user_id, performed_by_role, created_at)"
                        + " VALUES (?::uuid, ?::uuid, ?, ?, 'EUR', ?, ?, ?::uuid, 'CLIENT', ?)",
                batch);

        var response =
                send(
                        "GET",
                        statementPath(holder.accountId(), today.minusDays(1), today, "csv"),
                        holder.token(),
                        null);

        assertThat(response.statusCode()).isEqualTo(422);
        assertThat(codeOf(response)).isEqualTo("STATEMENT_TOO_LARGE");
    }

    @Test
    void unCompteSansOperationProduitUnEnTeteSeul() throws Exception {
        var holder = createHolder();
        var today = LocalDate.now(PARIS);

        var response =
                send(
                        "GET",
                        statementPath(holder.accountId(), today, today, "csv"),
                        holder.token(),
                        null);

        assertThat(response.statusCode()).isEqualTo(200);
        var body = response.body();
        assertThat(body).isEqualTo("\uFEFFdate;type;libellé;montant;solde après\r\n");
    }
}
