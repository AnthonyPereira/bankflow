package com.bankflow.auth.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bankflow.auth.application.outbox.AuthEvents;
import com.bankflow.auth.domain.user.Role;
import com.bankflow.auth.domain.user.User;
import com.bankflow.auth.domain.user.UserRepository;
import com.bankflow.auth.domain.user.event.UserRegistered;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.SliceImpl;
import org.springframework.transaction.PlatformTransactionManager;

class UserRegisteredReplayerTests {

    private static final Instant CREATED_AT = Instant.parse("2026-01-02T03:04:05Z");

    private final UserRepository users = mock(UserRepository.class);
    private final AuthEvents events = mock(AuthEvents.class);

    @ParameterizedTest
    @ValueSource(ints = {0, 2, 3, 5})
    void chaqueUtilisateurEstMisEnOutboxUneSeuleFoisDansLOrdre(int total) {
        var all = createUsers(total);
        stubPages(all);
        var written = recordEvents();

        var count = createReplayer(true).replayAll();

        assertThat(count).isEqualTo(total);
        assertThat(written)
                .extracting(UserRegistered::email)
                .containsExactlyElementsOf(all.stream().map(User::getEmail).toList());
    }

    @Test
    void uneErreurDEcritureNEstPasPropageeParLeRejeuDeDemarrage() {
        stubPages(createUsers(5));
        doThrow(new IllegalStateException("base")).when(events).userRegistered(any());

        assertThatCode(createReplayer(true)::replaySafely).doesNotThrowAnyException();
    }

    @Test
    void uneExceptionDuRepositoryNEstPasPropagee() {
        when(users.findAllBy(any(Pageable.class))).thenThrow(new IllegalStateException("base"));

        assertThatCode(createReplayer(true)::replaySafely).doesNotThrowAnyException();

        verifyNoInteractions(events);
    }

    @Test
    void sansLaProprieteDeRejeuRienNEstLuNiEcrit() {
        createReplayer(false).startReplay();

        verifyNoInteractions(users, events);
    }

    @Test
    void lIndicateurDemoEtLaDateDeCreationSontTransmis() {
        var demo = User.registerDemo("demo@bankflow.local", "hash", Role.ROLE_CLIENT, CREATED_AT);
        stubPages(List.of(demo));
        var captor = ArgumentCaptor.forClass(UserRegistered.class);

        createReplayer(true).replayAll();

        org.mockito.Mockito.verify(events).userRegistered(captor.capture());
        assertThat(captor.getValue())
                .isEqualTo(
                        new UserRegistered(
                                demo.getId(),
                                "demo@bankflow.local",
                                true,
                                Role.ROLE_CLIENT,
                                CREATED_AT));
    }

    private UserRegisteredReplayer createReplayer(boolean enabled) {
        return new UserRegisteredReplayer(
                users, events, mock(PlatformTransactionManager.class), enabled, 2);
    }

    private static List<User> createUsers(int count) {
        return IntStream.range(0, count)
                .mapToObj(i ->
                        User.register(
                                "user" + i + "@bankflow.local",
                                "hash",
                                Role.ROLE_CLIENT,
                                CREATED_AT))
                .toList();
    }

    private void stubPages(List<User> all) {
        when(users.findAllBy(any(Pageable.class)))
                .thenAnswer(invocation -> {
                    Pageable pageable = invocation.getArgument(0);
                    var from = (int) Math.min(pageable.getOffset(), all.size());
                    var to = Math.min(from + pageable.getPageSize(), all.size());
                    return new SliceImpl<>(all.subList(from, to), pageable, to < all.size());
                });
    }

    /** Enregistre les événements écrits dans l'outbox, dans l'ordre. */
    private List<UserRegistered> recordEvents() {
        var written = new ArrayList<UserRegistered>();
        org.mockito.Mockito.doAnswer(
                        invocation -> {
                            written.add(invocation.getArgument(0));
                            return null;
                        })
                .when(events)
                .userRegistered(any());
        return written;
    }
}
