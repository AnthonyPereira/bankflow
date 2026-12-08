package com.bankflow.notification.application.contact;

import static org.assertj.core.api.Assertions.assertThat;

import com.bankflow.notification.NotificationTestSupport;
import com.bankflow.notification.domain.contact.CustomerContactRepository;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ContactSynchronizerIntegrationTests extends NotificationTestSupport {

    @Autowired private ContactSynchronizer synchronizer;
    @Autowired private CustomerContactRepository contacts;

    @Test
    void unEvenementPlusAncienNeRemplacePasLEmail() {
        var customerId = UUID.randomUUID();
        synchronizer.syncContact(customerId, "recent@bankflow.test", true, T1.plusSeconds(60));

        synchronizer.syncContact(customerId, "ancien@bankflow.test", null, T1);

        var contact = contacts.findById(customerId).orElseThrow();
        assertThat(contact.getEmail()).isEqualTo("recent@bankflow.test");
        assertThat(contact.getUpdatedAt()).isEqualTo(T1.plusSeconds(60));
    }

    @Test
    void unEvenementPlusRecentRemplaceLEmailEtUnDemoAbsentEstConserve() {
        var customerId = UUID.randomUUID();
        synchronizer.syncContact(customerId, "a@bankflow.test", true, T1);

        synchronizer.syncContact(customerId, "b@bankflow.test", null, T1.plusSeconds(1));

        var contact = contacts.findById(customerId).orElseThrow();
        assertThat(contact.getEmail()).isEqualTo("b@bankflow.test");
        assertThat(contact.isDemo()).isTrue();
        assertThat(contact.getUpdatedAt())
                .isEqualTo(T1.plusSeconds(1).truncatedTo(ChronoUnit.MICROS));
    }
}
