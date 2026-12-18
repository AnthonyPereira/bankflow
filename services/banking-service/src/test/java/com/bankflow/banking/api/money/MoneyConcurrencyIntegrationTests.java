package com.bankflow.banking.api.money;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.banking.BankingApiTestSupport;
import com.bankflow.banking.domain.customer.CustomerStatus;
import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * L'argent sous concurrence (BF-019-09 à 11) : virements croisés, clé d'idempotence partagée,
 * retraits au-delà du solde et opérations mêlées. Chaque scénario vérifie la conservation du total,
 * l'absence de solde négatif et les invariants du ledger.
 */
class MoneyConcurrencyIntegrationTests extends BankingApiTestSupport {

    @Autowired private JdbcTemplate jdbc;

    private final SecureRandom hasard = new SecureRandom();

    private record Compte(String token, String accountId, String iban) {}

    /** Client actif avec un compte EUR crédité du montant donné. */
    private Compte nouveauCompte(String depotInitial) throws Exception {
        var userId = UUID.randomUUID();
        createCustomerRef(userId, CustomerStatus.ACTIVE);
        var token = createToken(userId, CLIENT);
        var compte = parseJson(send("POST", "/accounts", token, "{\"currency\":\"EUR\"}"));
        var accountId = compte.get("id").asString();
        var depot =
                send(
                        "POST",
                        "/accounts/" + accountId + "/deposits",
                        token,
                        "{\"amount\":\"" + depotInitial + "\"}");
        assertThat(depot.statusCode()).isEqualTo(201);
        return new Compte(token, accountId, compte.get("accountNumber").asString());
    }

    private HttpResponse<String> virement(Compte de, Compte vers, String montant) throws Exception {
        return send(
                "POST",
                "/transfers",
                de.token(),
                "{\"sourceAccountId\":\""
                        + de.accountId()
                        + "\",\"destinationIban\":\""
                        + vers.iban()
                        + "\",\"amount\":\""
                        + montant
                        + "\"}",
                Map.of("Idempotency-Key", UUID.randomUUID().toString()));
    }

    private HttpResponse<String> retrait(Compte compte, String montant) throws Exception {
        return send(
                "POST",
                "/accounts/" + compte.accountId() + "/withdrawals",
                compte.token(),
                "{\"amount\":\"" + montant + "\"}");
    }

    private BigDecimal solde(String accountId) {
        return jdbc.queryForObject(
                "SELECT balance FROM accounts WHERE id = ?::uuid", BigDecimal.class, accountId);
    }

    private long nombreDeVirements(String... accountIds) {
        var conditions = new StringBuilder();
        var parametres = new ArrayList<String>();
        for (var accountId : accountIds) {
            if (conditions.length() > 0) {
                conditions.append(" OR ");
            }
            conditions.append("source_account_id = ?::uuid OR destination_account_id = ?::uuid");
            parametres.add(accountId);
            parametres.add(accountId);
        }
        return jdbc.queryForObject(
                "SELECT count(*) FROM transfers WHERE " + conditions,
                Long.class,
                parametres.toArray());
    }

    /** Montant aléatoire entre 1,00 et 9,99 EUR, toujours couvert par le solde initial. */
    private String montantAuHasard() {
        return "%d.%02d".formatted(1 + hasard.nextInt(9), hasard.nextInt(100));
    }

    /** Lance tous les appels en même temps, sur des threads virtuels. */
    private List<HttpResponse<String>> enParallele(List<Callable<HttpResponse<String>>> appels)
            throws Exception {
        var depart = new CountDownLatch(1);
        var reponses = new ArrayList<HttpResponse<String>>();
        try (var executeur = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<Future<HttpResponse<String>>>();
            for (var appel : appels) {
                futures.add(
                        executeur.submit(() -> {
                            depart.await();
                            return appel.call();
                        }));
            }
            depart.countDown();
            for (var future : futures) {
                reponses.add(future.get());
            }
        }
        return reponses;
    }

    @Test
    void quaranteVirementsSimultanesEntreQuatreComptesConserventLeTotal() throws Exception {
        var comptes =
                new ArrayList<>(
                        List.of(
                                nouveauCompte("1000.00"),
                                nouveauCompte("1000.00"),
                                nouveauCompte("1000.00"),
                                nouveauCompte("1000.00")));
        var appels = new ArrayList<Callable<HttpResponse<String>>>();
        for (int i = 0; i < 40; i++) {
            var de = comptes.get(hasard.nextInt(4));
            // Destination toujours différente de la source (virement vers soi-même refusé : 400)
            var vers = comptes.get((comptes.indexOf(de) + 1 + hasard.nextInt(3)) % 4);
            var montant = montantAuHasard();
            appels.add(() -> virement(de, vers, montant));
        }

        var reponses = enParallele(appels);

        assertThat(reponses.stream().map(HttpResponse::statusCode)).containsOnly(201);
        var total = BigDecimal.ZERO;
        for (var compte : comptes) {
            var solde = solde(compte.accountId());
            assertThat(solde.signum()).isNotNegative();
            total = total.add(solde);
        }
        assertThat(total).isEqualByComparingTo("4000.00");
        assertThat(
                        nombreDeVirements(
                                comptes.stream().map(Compte::accountId).toArray(String[]::new)))
                .isEqualTo(40L);
        assertLedgerInvariants(
                jdbc, comptes.stream().map(Compte::accountId).toArray(String[]::new));
    }

    @Test
    void vingtRequetesAvecLaMemeCleDidempotenceNeCreeQuUnVirement() throws Exception {
        var source = nouveauCompte("500.00");
        // Un dépôt de 0,00 est refusé (400) : la destination démarre à 1,00
        var destination = nouveauCompte("1.00");
        var cle = UUID.randomUUID().toString();
        var appels = new ArrayList<Callable<HttpResponse<String>>>();
        for (int i = 0; i < 20; i++) {
            appels.add(() ->
                    send(
                            "POST",
                            "/transfers",
                            source.token(),
                            "{\"sourceAccountId\":\""
                                    + source.accountId()
                                    + "\",\"destinationIban\":\""
                                    + destination.iban()
                                    + "\",\"amount\":\"20.00\"}",
                            Map.of("Idempotency-Key", cle)));
        }

        var reponses = enParallele(appels);

        // Toutes les réponses sont identiques, quel que soit l'appel qui a créé le virement
        assertThat(reponses.stream().map(HttpResponse::statusCode)).containsOnly(201);
        assertThat(reponses.stream().map(HttpResponse::body))
                .containsOnly(reponses.getFirst().body());
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM transfers WHERE source_account_id ="
                                        + " ?::uuid",
                                Long.class,
                                source.accountId()))
                .isEqualTo(1L);
        assertThat(solde(source.accountId())).isEqualByComparingTo("480.00");
        assertThat(solde(destination.accountId())).isEqualByComparingTo("21.00");
        assertLedgerInvariants(jdbc, source.accountId(), destination.accountId());
    }

    @Test
    void trenteRetraitsSimultanesSurUnCompteDeCentEnAcceptentExactementDix() throws Exception {
        var compte = nouveauCompte("100.00");
        var appels = new ArrayList<Callable<HttpResponse<String>>>();
        for (int i = 0; i < 30; i++) {
            appels.add(() -> retrait(compte, "10.00"));
        }

        var reponses = enParallele(appels);

        assertThat(reponses.stream().filter(r -> r.statusCode() == 201)).hasSize(10);
        assertThat(reponses.stream().filter(r -> r.statusCode() == 409)).hasSize(20);
        assertThat(reponses.stream().filter(r -> r.statusCode() == 409))
                .allSatisfy(r ->
                        assertThat(parseJson(r).get("code").asString())
                                .isEqualTo("INSUFFICIENT_FUNDS"));
        assertThat(solde(compte.accountId())).isEqualByComparingTo("0");
        assertLedgerInvariants(jdbc, compte.accountId());
    }

    @Test
    void desDepotsEtRetraitsSimultanesEquilibrentLeLedgerGlobal() throws Exception {
        var comptes =
                List.of(
                        nouveauCompte("2000.00"),
                        nouveauCompte("2000.00"),
                        nouveauCompte("2000.00"),
                        nouveauCompte("2000.00"));
        var appels = new ArrayList<Callable<HttpResponse<String>>>();
        for (var compte : comptes) {
            for (int i = 0; i < 10; i++) {
                appels.add(() ->
                        send(
                                "POST",
                                "/accounts/" + compte.accountId() + "/deposits",
                                compte.token(),
                                "{\"amount\":\"7.50\"}"));
                appels.add(() ->
                        send(
                                "POST",
                                "/accounts/" + compte.accountId() + "/withdrawals",
                                compte.token(),
                                "{\"amount\":\"2.50\"}"));
            }
        }

        var reponses = enParallele(appels);

        assertThat(reponses.stream().map(HttpResponse::statusCode)).containsOnly(201);
        for (var compte : comptes) {
            // 2000 + 10 × 7,50 − 10 × 2,50 = 2050
            assertThat(solde(compte.accountId())).isEqualByComparingTo("2050.00");
        }
        assertLedgerInvariants(
                jdbc, comptes.stream().map(Compte::accountId).toArray(String[]::new));
    }
}
