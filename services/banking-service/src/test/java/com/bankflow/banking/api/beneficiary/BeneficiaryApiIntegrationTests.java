package com.bankflow.banking.api.beneficiary;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.banking.BankingApiTestSupport;
import com.bankflow.banking.domain.customer.CustomerStatus;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class BeneficiaryApiIntegrationTests extends BankingApiTestSupport {

    @Autowired private JdbcTemplate jdbc;

    private record Holder(String token, String iban) {}

    /** Client actif avec un compte ouvert, dont l'IBAN servira de bénéficiaire. */
    private Holder createHolder() throws Exception {
        var userId = UUID.randomUUID();
        createCustomerRef(userId, CustomerStatus.ACTIVE);
        var token = createToken(userId, CLIENT);
        var account = parseJson(send("POST", "/accounts", token, "{\"currency\":\"EUR\"}"));
        return new Holder(token, account.get("accountNumber").asString());
    }

    private HttpResponse<String> createBeneficiary(String token, String label, String iban)
            throws Exception {
        return send(
                "POST",
                "/beneficiaries",
                token,
                "{\"label\":\"" + label + "\",\"iban\":\"" + iban + "\"}");
    }

    @Test
    void leCycleCompletDuCarnetFonctionne() throws Exception {
        var holder = createHolder();
        var other = createHolder();
        var token = holder.token();

        var created = createBeneficiary(token, "  Maman  ", holder.iban());
        assertThat(created.statusCode()).isEqualTo(201);
        var beneficiary = parseJson(created);
        assertThat(beneficiary.get("label").asString()).isEqualTo("Maman");
        assertThat(beneficiary.get("iban").asString()).isEqualTo(holder.iban());
        var id = beneficiary.get("id").asString();
        assertThat(created.headers().firstValue("Location").orElseThrow())
                .endsWith("/beneficiaries/" + id);

        // Un IBAN d'un autre client convient aussi : c'est un compte actif de la banque
        assertThat(createBeneficiary(token, "Zoé", other.iban()).statusCode()).isEqualTo(201);
        assertThat(createBeneficiary(token, "Alice", other.iban()).statusCode()).isEqualTo(409);

        var list = parseJson(send("GET", "/beneficiaries", token, null));
        assertThat(list.valueStream().map(node -> node.get("label").asString()))
                .containsExactly("Maman", "Zoé");

        var renamed =
                send(
                        "PUT",
                        "/beneficiaries/" + id,
                        token,
                        "{\"label\":\"Mamie\",\"iban\":\"" + holder.iban() + "\"}");
        assertThat(renamed.statusCode()).isEqualTo(200);
        assertThat(parseJson(renamed).get("label").asString()).isEqualTo("Mamie");

        assertThat(send("DELETE", "/beneficiaries/" + id, token, null).statusCode()).isEqualTo(204);
        assertThat(send("DELETE", "/beneficiaries/" + id, token, null).statusCode()).isEqualTo(404);
        var after = parseJson(send("GET", "/beneficiaries", token, null));
        assertThat(after.valueStream().map(node -> node.get("label").asString()))
                .containsExactly("Zoé");
    }

    @Test
    void libelleObligatoireDe80Maximum() throws Exception {
        var token = createHolder().token();

        var empty = createBeneficiary(token, "", "FR7630006000011234567890189");
        assertThat(empty.statusCode()).isEqualTo(400);
        assertThat(parseJson(empty).get("errors").get("label").asString()).isNotBlank();
        var tooLong = createBeneficiary(token, "x".repeat(81), "FR7630006000011234567890189");
        assertThat(tooLong.statusCode()).isEqualTo(400);
    }

    @Test
    void unIbanInconnuOuClotureEstRefuse() throws Exception {
        var userId = UUID.randomUUID();
        createCustomerRef(userId, CustomerStatus.ACTIVE);
        var token = createToken(userId, CLIENT);
        var accountId =
                parseJson(send("POST", "/accounts", token, "{\"currency\":\"EUR\"}"))
                        .get("id")
                        .asString();
        jdbc.update(
                "UPDATE accounts SET status = 'CLOSED', closed_at = now(), balance = 0"
                        + " WHERE id = ?::uuid",
                accountId);
        var closedIban =
                jdbc.queryForObject(
                        "SELECT account_number FROM accounts WHERE id = ?::uuid",
                        String.class,
                        accountId);

        assertThat(createBeneficiary(token, "Inconnu", "FR7630006000011234567890189").statusCode())
                .isEqualTo(422);
        var closed = createBeneficiary(token, "Clôturé", closedIban);
        assertThat(closed.statusCode()).isEqualTo(422);
        assertThat(parseJson(closed).get("code").asString())
                .isEqualTo("BENEFICIARY_ACCOUNT_NOT_FOUND");
    }

    @Test
    void lIbanEstNormaliseSansEspacesEtEnMajuscules() throws Exception {
        var holder = createHolder();
        var spaced = holder.iban().substring(0, 4) + " " + holder.iban().substring(4).toLowerCase();

        var created = createBeneficiary(holder.token(), "Normalisé", spaced);

        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(parseJson(created).get("iban").asString()).isEqualTo(holder.iban());
        // Le bénéficiaire normalisé est bien le doublon du même IBAN
        var again = createBeneficiary(holder.token(), "Autre", holder.iban());
        assertThat(again.statusCode()).isEqualTo(409);
        assertThat(parseJson(again).get("code").asString()).isEqualTo("BENEFICIARY_ALREADY_EXISTS");
    }

    @Test
    void leVingtEtUniemeBeneficiaireEstRefuse() throws Exception {
        var userId = UUID.randomUUID();
        var customer = createCustomerRef(userId, CustomerStatus.ACTIVE);
        var token = createToken(userId, CLIENT);
        for (int i = 0; i < 21; i++) {
            jdbc.update(
                    "INSERT INTO accounts (id, customer_id, account_number, label, currency,"
                            + " balance, status, version, created_at, held_amount) VALUES (?::uuid,"
                            + " ?::uuid, ?, NULL, 'EUR', 0, 'ACTIVE', 0, now(), 0)",
                    UUID.randomUUID().toString(),
                    customer.getCustomerId().toString(),
                    "FR" + String.format("%026d", i));
        }
        for (int i = 0; i < 20; i++) {
            assertThat(
                            createBeneficiary(
                                            token,
                                            "Bénéficiaire " + i,
                                            "FR" + String.format("%026d", i))
                                    .statusCode())
                    .isEqualTo(201);
        }
        var tooMany = createBeneficiary(token, "Trop", "FR" + String.format("%026d", 20));
        assertThat(tooMany.statusCode()).isEqualTo(409);
        assertThat(parseJson(tooMany).get("code").asString())
                .isEqualTo("BENEFICIARY_LIMIT_REACHED");
    }

    @Test
    void leBeneficiaireDunAutreClientEstIntrouvable() throws Exception {
        var owner = createHolder();
        var stranger = createHolder();
        var id =
                parseJson(createBeneficiary(owner.token(), "Maman", owner.iban()))
                        .get("id")
                        .asString();

        for (var request :
                new String[][] {
                    {"PUT", "/beneficiaries/" + id},
                    {"DELETE", "/beneficiaries/" + id}
                }) {
            var body =
                    "PUT".equals(request[0])
                            ? "{\"label\":\"X\",\"iban\":\"" + owner.iban() + "\"}"
                            : null;
            var response = send(request[0], request[1], stranger.token(), body);
            assertThat(response.statusCode()).as(request[1]).isEqualTo(404);
            assertThat(parseJson(response).get("code").asString())
                    .isEqualTo("BENEFICIARY_NOT_FOUND");
        }
        var list = send("GET", "/beneficiaries", stranger.token(), null);
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.body()).isEqualTo("[]");
    }

    @Test
    void unAdminEstRefuse() throws Exception {
        var holder = createHolder();
        var adminToken = createToken(UUID.randomUUID(), ADMIN);

        assertThat(send("GET", "/beneficiaries", adminToken, null).statusCode()).isEqualTo(403);
        assertThat(createBeneficiary(adminToken, "X", holder.iban()).statusCode()).isEqualTo(403);
    }

    @Test
    void unClientSansReferenceEstRefuse() throws Exception {
        var response = send("GET", "/beneficiaries", createToken(UUID.randomUUID(), CLIENT), null);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(parseJson(response).get("code").asString()).isEqualTo("CUSTOMER_NOT_READY");
    }

    @Test
    void uneRouteSansJwtEstRefusee() throws Exception {
        assertThat(send("GET", "/beneficiaries", null, null).statusCode()).isEqualTo(401);
    }
}
