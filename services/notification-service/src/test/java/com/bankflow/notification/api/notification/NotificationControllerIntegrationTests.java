package com.bankflow.notification.api.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.NotificationApiTestSupport;
import com.bankflow.notification.domain.notification.AdminInbox;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class NotificationControllerIntegrationTests extends NotificationApiTestSupport {

    private UUID userId;
    private UUID customerId;
    private String token;

    @BeforeEach
    void viderLesBoitesAdmin() {
        // Les boîtes admin sont partagées : elles sont vidées avant chaque test
        jdbc.update(
                "DELETE FROM notifications WHERE customer_id IN (?, ?)",
                AdminInbox.ALL,
                AdminInbox.DEMO);
    }

    private void givenKnownClient() {
        userId = UUID.randomUUID();
        customerId = UUID.randomUUID();
        insertContact(customerId, userId);
        token = clientToken(userId);
    }

    @Test
    void laListeEstPagineeTrieeEtLimiteeAuClient() throws Exception {
        givenKnownClient();
        var oldest = insertNotification(customerId, T1, false);
        var newest = insertNotification(customerId, T1.plusSeconds(120), true);
        var middle = insertNotification(customerId, T1.plusSeconds(60), false);
        var otherCustomer = UUID.randomUUID();
        insertContact(otherCustomer, UUID.randomUUID());
        insertNotification(otherCustomer, T1.plusSeconds(300), false);

        var response = call("GET", "/notifications?page=0&size=2", token);

        assertThat(response.statusCode()).isEqualTo(200);
        var body = json(response);
        assertThat(body.path("totalElements").asInt()).isEqualTo(3);
        assertThat(body.path("totalPages").asInt()).isEqualTo(2);
        assertThat(body.path("content")).hasSize(2);
        assertThat(body.path("content").get(0).path("id").asString()).isEqualTo(newest.toString());
        assertThat(body.path("content").get(0).path("read").asBoolean()).isTrue();
        assertThat(body.path("content").get(1).path("id").asString()).isEqualTo(middle.toString());
        assertThat(body.path("content").get(1).path("read").asBoolean()).isFalse();

        var second = json(call("GET", "/notifications?page=1&size=2", token));
        assertThat(second.path("content")).hasSize(1);
        assertThat(second.path("content").get(0).path("id").asString())
                .isEqualTo(oldest.toString());
        assertThat(second.path("content").get(0).path("type").asString())
                .isEqualTo("DEPOSIT_COMPLETED");
    }

    @Test
    void unClientInconnuObtientUnePageVideEtUnCompteurNul() throws Exception {
        var unknown = clientToken(UUID.randomUUID());

        var page = call("GET", "/notifications", unknown);
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(json(page).path("content")).isEmpty();
        assertThat(json(page).path("totalElements").asInt()).isZero();

        assertThat(json(call("GET", "/notifications/unread-count", unknown)).path("unread").asInt())
                .isZero();
        assertThat(call("POST", "/notifications/read-all", unknown).statusCode()).isEqualTo(204);
        assertThat(
                        call("PATCH", "/notifications/" + UUID.randomUUID() + "/read", unknown)
                                .statusCode())
                .isEqualTo(404);
    }

    @Test
    void lesBornesDePaginationSontVerifiees() throws Exception {
        givenKnownClient();

        assertThat(call("GET", "/notifications?size=0", token).statusCode()).isEqualTo(400);
        assertThat(call("GET", "/notifications?size=51", token).statusCode()).isEqualTo(400);
        assertThat(call("GET", "/notifications?page=-1", token).statusCode()).isEqualTo(400);
        assertThat(call("GET", "/notifications?size=50", token).statusCode()).isEqualTo(200);
    }

    @Test
    void uneRequeteSansJetonEstRefusee() throws Exception {
        assertThat(call("GET", "/notifications", null).statusCode()).isEqualTo(401);
        assertThat(call("GET", "/notifications/unread-count", null).statusCode()).isEqualTo(401);
        assertThat(call("POST", "/notifications/read-all", null).statusCode()).isEqualTo(401);
    }

    @Test
    void unAdministrateurNeVoitQueSaBoite() throws Exception {
        var allId = insertNotification(AdminInbox.ALL, T1, false);
        var demoId = insertNotification(AdminInbox.DEMO, T1, false);
        var clientId = insertNotification(UUID.randomUUID(), T1, false);
        var admin = createAdminToken(UUID.randomUUID(), false);

        var page = json(call("GET", "/notifications", admin));
        assertThat(page.path("totalElements").asInt()).isEqualTo(1);
        assertThat(page.path("content").get(0).path("id").asString()).isEqualTo(allId.toString());

        assertThat(json(call("GET", "/notifications/unread-count", admin)).path("unread").asInt())
                .isEqualTo(1);
        assertThat(call("PATCH", "/notifications/" + allId + "/read", admin).statusCode())
                .isEqualTo(204);
        assertThat(call("PATCH", "/notifications/" + clientId + "/read", admin).statusCode())
                .isEqualTo(404);

        assertThat(call("POST", "/notifications/read-all", admin).statusCode()).isEqualTo(204);
        assertThat(json(call("GET", "/notifications/unread-count", admin)).path("unread").asInt())
                .isZero();
        assertThat(
                        json(call(
                                        "GET",
                                        "/notifications/unread-count",
                                        createAdminToken(UUID.randomUUID(), true)))
                                .path("unread")
                                .asInt())
                .isEqualTo(1);
        assertThat(
                        json(call(
                                        "GET",
                                        "/notifications",
                                        createAdminToken(UUID.randomUUID(), true)))
                                .path("content")
                                .get(0)
                                .path("id")
                                .asString())
                .isEqualTo(demoId.toString());
    }

    @Test
    void lAdministrateurDeDemoNeVoitPasLesAlertesNonDemo() throws Exception {
        insertNotification(AdminInbox.ALL, T1, false);
        insertNotification(AdminInbox.DEMO, T1, false);
        var demoAdmin = createAdminToken(UUID.randomUUID(), true);

        var page = json(call("GET", "/notifications", demoAdmin));
        assertThat(page.path("totalElements").asInt()).isEqualTo(1);
        assertThat(
                        json(call("GET", "/notifications/unread-count", demoAdmin))
                                .path("unread")
                                .asInt())
                .isEqualTo(1);
    }

    @Test
    void marquerUneNotificationLueEstIdempotentEtDecompteLesNonLues() throws Exception {
        givenKnownClient();
        var first = insertNotification(customerId, T1, false);
        insertNotification(customerId, T1.plusSeconds(1), false);
        assertThat(json(call("GET", "/notifications/unread-count", token)).path("unread").asInt())
                .isEqualTo(2);

        assertThat(call("PATCH", "/notifications/" + first + "/read", token).statusCode())
                .isEqualTo(204);
        assertThat(json(call("GET", "/notifications/unread-count", token)).path("unread").asInt())
                .isEqualTo(1);
        assertThat(call("PATCH", "/notifications/" + first + "/read", token).statusCode())
                .isEqualTo(204);
        assertThat(json(call("GET", "/notifications/unread-count", token)).path("unread").asInt())
                .isEqualTo(1);
    }

    @Test
    void laNotificationDUnAutreClientEstIntrouvable() throws Exception {
        givenKnownClient();
        var otherCustomer = UUID.randomUUID();
        insertContact(otherCustomer, UUID.randomUUID());
        var foreign = insertNotification(otherCustomer, T1, false);

        var response = call("PATCH", "/notifications/" + foreign + "/read", token);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(json(response).path("detail").asString()).isEqualTo("Notification introuvable.");
        assertThat(json(response).path("code").asString()).isEqualTo("NOTIFICATION_NOT_FOUND");
    }

    @Test
    void toutMarquerCommeLuNeTouchePasLesAutresClients() throws Exception {
        givenKnownClient();
        insertNotification(customerId, T1, false);
        insertNotification(customerId, T1.plusSeconds(1), false);
        var otherUser = UUID.randomUUID();
        var otherCustomer = UUID.randomUUID();
        insertContact(otherCustomer, otherUser);
        insertNotification(otherCustomer, T1, false);

        assertThat(call("POST", "/notifications/read-all", token).statusCode()).isEqualTo(204);

        assertThat(json(call("GET", "/notifications/unread-count", token)).path("unread").asInt())
                .isZero();
        assertThat(
                        json(call("GET", "/notifications/unread-count", clientToken(otherUser)))
                                .path("unread")
                                .asInt())
                .isEqualTo(1);
    }
}
