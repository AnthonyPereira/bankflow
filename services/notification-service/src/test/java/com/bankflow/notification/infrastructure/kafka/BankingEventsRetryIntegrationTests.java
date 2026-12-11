package com.bankflow.notification.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.bankflow.notification.NotificationTestSupport;
import com.bankflow.notification.application.notification.NotificationService;
import com.bankflow.notification.application.notification.model.BankingEvent;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Une erreur temporaire de la base est retentée, puis la notification est créée. */
class BankingEventsRetryIntegrationTests extends NotificationTestSupport {

    @MockitoSpyBean private NotificationService notificationService;

    @Test
    void uneErreurTemporaireEstRetenteePuisLaNotificationEstCreee() throws Exception {
        var customerId = UUID.randomUUID();
        var accountId = UUID.randomUUID();
        var failures = new AtomicInteger();
        doAnswer(
                        invocation -> {
                            BankingEvent event = invocation.getArgument(0);
                            if (customerId.equals(event.customerId())
                                    && failures.getAndIncrement() == 0) {
                                throw new TransientDataAccessResourceException("base indisponible");
                            }
                            return invocation.callRealMethod();
                        })
                .when(notificationService)
                .recordBankingEvent(any());
        send(
                "bank.transactions",
                accountId.toString(),
                depositMessage(UUID.randomUUID(), accountId, customerId));
        awaitTrue(() -> countNotifications(customerId) == 1);
        assertThat(failures.get()).isEqualTo(2);
    }
}
