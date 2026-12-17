package com.bankflow.banking.api.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.banking.BankingApiTestSupport;
import com.bankflow.banking.domain.customer.CustomerStatus;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Opérations du tableau de bord administrateur (BF-018-05) : réservée aux administrateurs, de la
 * plus récente à la plus ancienne, filtrée pour {@code demo.admin} et filtrable par type.
 */
class AdminTransactionApiIntegrationTests extends BankingApiTestSupport {

    @Autowired private JdbcTemplate jdbc;

    /** Client avec un compte EUR crédité de 500,00 ; {@code demo} le range parmi les démos. */
    private record Holder(String accountId, List<String> transactionIds) {}

    private Holder createHolder(boolean demo, String... deposits) throws Exception {
        var userId = UUID.randomUUID();
        var token = createToken(userId, CLIENT);
        var customer = createCustomerRef(userId, CustomerStatus.ACTIVE, demo);
        var account = parseJson(send("POST", "/accounts", token, "{\"currency\":\"EUR\"}"));
        var accountId = account.get("id").asString();
        jdbc.update(
                "UPDATE accounts SET customer_id = ?::uuid WHERE id = ?::uuid",
                customer.getCustomerId(),
                accountId);
        var ids = new java.util.ArrayList<String>();
        for (var deposit : deposits) {
            send(
                    "POST",
                    "/accounts/" + accountId + "/deposits",
                    token,
                    "{\"amount\":\"" + deposit + "\"}");
            ids.add(lastTransactionId(accountId));
        }
        return new Holder(accountId, ids);
    }

    private String lastTransactionId(String accountId) {
        return jdbc.queryForObject(
                "SELECT id::text FROM transactions WHERE account_id = ?::uuid"
                        + " ORDER BY created_at DESC, id DESC LIMIT 1",
                String.class,
                accountId);
    }

    /**
     * Toutes les pages réunies : d'autres tests insèrent des opérations datées dans le futur, qui
     * occupent le haut de la liste triée par date.
     */
    private JsonNode allPages(String query, String token) throws Exception {
        var merged = tools.jackson.databind.json.JsonMapper.builder().build().createObjectNode();
        var items = merged.putArray("items");
        for (var page = 0; page < 200; page++) {
            var current =
                    parseJson(
                            send(
                                    "GET",
                                    "/admin/transactions?" + query + "size=100&page=" + page,
                                    token,
                                    null));
            if (current.get("items") == null || current.get("items").isEmpty()) {
                break;
            }
            items.addAll((tools.jackson.databind.node.ArrayNode) current.get("items"));
        }
        return merged;
    }

    /** Éléments de la page limités aux opérations des comptes donnés, par identifiant. */
    private List<JsonNode> itemsOf(JsonNode page, String... accountIds) {
        var result = new java.util.ArrayList<JsonNode>();
        for (var item : page.get("items")) {
            for (var accountId : accountIds) {
                if (item.get("accountId").asString().equals(accountId)) {
                    result.add(item);
                }
            }
        }
        return result;
    }

    @Test
    void unClientOuUneRequeteSansJetonSontRefuses() throws Exception {
        assertThat(send("GET", "/admin/transactions", null, null).statusCode()).isEqualTo(401);
        assertThat(
                        send(
                                        "GET",
                                        "/admin/transactions",
                                        createToken(UUID.randomUUID(), CLIENT),
                                        null)
                                .statusCode())
                .isEqualTo(403);
    }

    @Test
    void laListeEstTrieeDeLaPlusRecenteALaPlusAncienneEtFiltrableParType() throws Exception {
        var holder = createHolder(false, "150.00", "30.00");
        var admin = createToken(UUID.randomUUID(), ADMIN);

        var all = send("GET", "/admin/transactions?size=100", admin, null);
        var mine = itemsOf(allPages("", admin), holder.accountId());
        assertThat(all.statusCode()).isEqualTo(200);
        assertThat(mine).hasSize(2);
        // Tri du plus récent au plus ancien, vérifié sur les opérations de ce client
        var newest = mine.get(0);
        assertThat(newest.get("id").asString()).isEqualTo(holder.transactionIds().getLast());
        assertThat(newest.get("type").asString()).isEqualTo("DEPOSIT");
        assertThat(newest.get("amount").asString()).isEqualTo("30.00");
        assertThat(newest.get("currency").asString()).isEqualTo("EUR");
        assertThat(newest.get("accountId").asString()).isEqualTo(holder.accountId());
        assertThat(newest.get("createdAt").asString()).isNotEmpty();

        var deposits = allPages("type=DEPOSIT&", admin);
        var myDeposits = itemsOf(deposits, holder.accountId());
        assertThat(myDeposits).hasSize(2);
        assertThat(myDeposits.stream().map(item -> item.get("type").asString()))
                .containsOnly("DEPOSIT");

        var withdrawals = allPages("type=WITHDRAWAL&", admin);
        assertThat(itemsOf(withdrawals, holder.accountId())).isEmpty();
    }

    @Test
    void laPaginationRespecteLaTailleDemandee() throws Exception {
        var holder = createHolder(false, "10.00", "20.00", "30.00");
        var admin = createToken(UUID.randomUUID(), ADMIN);

        var firstPage =
                parseJson(
                        send("GET", "/admin/transactions?type=DEPOSIT&size=1&page=0", admin, null));
        assertThat(firstPage.get("items").size()).isEqualTo(1);
        assertThat(firstPage.get("page").asInt()).isEqualTo(0);
        assertThat(firstPage.get("size").asInt()).isEqualTo(1);
        // Les trois dépôts du client sont étalés sur plusieurs pages
        assertThat(itemsOf(firstPage, holder.accountId()).size()).isLessThanOrEqualTo(1);

        var secondPage =
                parseJson(
                        send("GET", "/admin/transactions?type=DEPOSIT&size=1&page=1", admin, null));
        assertThat(secondPage.get("items").get(0).get("id").asString())
                .isNotEqualTo(firstPage.get("items").get(0).get("id").asString());
    }

    @Test
    void unAdminDemoNeVoitQueLesOperationsDeDemonstration() throws Exception {
        var demo = createHolder(true, "50.00");
        var real = createHolder(false, "500.00");
        var restricted = createDemoToken(UUID.randomUUID(), ADMIN);
        var realAdmin = createToken(UUID.randomUUID(), ADMIN);

        var forDemoAdmin = send("GET", "/admin/transactions?size=100", restricted, null);
        assertThat(forDemoAdmin.statusCode()).isEqualTo(200);
        var demoPage = allPages("", restricted);
        assertThat(itemsOf(demoPage, real.accountId())).isEmpty();
        var myDemoItems = itemsOf(demoPage, demo.accountId());
        assertThat(myDemoItems).isNotEmpty();
        assertThat(myDemoItems.get(0).get("amount").asString()).isEqualTo("50.00");

        var forRealAdmin = allPages("", realAdmin);
        assertThat(itemsOf(forRealAdmin, real.accountId())).isNotEmpty();
        assertThat(itemsOf(forRealAdmin, demo.accountId())).isNotEmpty();
    }

    @Test
    void uneTailleHorsBornesEstRefusee() throws Exception {
        var admin = createToken(UUID.randomUUID(), ADMIN);

        var refused = send("GET", "/admin/transactions?size=101", admin, null);
        assertThat(refused.statusCode()).isEqualTo(400);
        assertThat(parseJson(refused).get("code").asString()).isEqualTo("VALIDATION_ERROR");

        var zeroPage = send("GET", "/admin/transactions?page=-1", admin, null);
        assertThat(zeroPage.statusCode()).isEqualTo(400);
    }
}
