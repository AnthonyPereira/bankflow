package com.bankflow.auth.application.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bankflow.auth.application.login.exception.InvalidCredentialsException;
import com.bankflow.auth.domain.user.Role;
import com.bankflow.auth.domain.user.User;
import com.bankflow.auth.domain.user.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * BF-020-09 : la sortie de journal d'une connexion échouée ne doit jamais contenir le mot de passe,
 * un jeton ou un en-tête Authorization. Aucune donnée sensible ne doit fuiter, même par erreur.
 */
class LoginServiceLogTests {

    private static final Instant NOW = Instant.parse("2026-11-20T10:00:00Z");
    private static final String EMAIL = "client@bankflow.test";
    private static final String PASSWORD = "le-mot-de-passe-secret-123";
    private static final String TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJmMWExYTFlYSJ9.signature";

    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final LoginService service =
            new LoginService(
                    users,
                    passwordEncoder,
                    Clock.fixed(NOW, ZoneOffset.UTC),
                    5,
                    Duration.ofMinutes(15));

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Logger logger;

    @BeforeEach
    void capteLesJournaux() {
        logger = (Logger) LoggerFactory.getLogger(LoginService.class);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void detacheLeCapteur() {
        logger.detachAppender(logs);
        logs.stop();
    }

    @Test
    void uneConnexionEchoueeNeJournaliseAucuneDonneeSensible() {
        var user = User.register(EMAIL, "{bcrypt}hash-du-compte", Role.ROLE_CLIENT, NOW);
        when(users.findByEmail(anyString())).thenReturn(Optional.of(user));
        when(passwordEncoder.matches(PASSWORD, "{bcrypt}hash-du-compte")).thenReturn(false);

        assertThatThrownBy(() -> service.authenticate(EMAIL, PASSWORD))
                .isInstanceOf(InvalidCredentialsException.class);

        assertThat(journalJoint())
                .doesNotContain(PASSWORD)
                .doesNotContain(TOKEN)
                .doesNotContain("Bearer ")
                .doesNotContain(EMAIL)
                .doesNotContain("{bcrypt}hash-du-compte");
    }

    @Test
    void uneConnexionEchoueeSurUnCompteInconnuNeJournaliseRienNonPlus() {
        when(users.findByEmail(anyString())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.authenticate(EMAIL, PASSWORD))
                .isInstanceOf(InvalidCredentialsException.class);

        assertThat(journalJoint()).doesNotContain(PASSWORD, TOKEN, EMAIL);
    }

    private String journalJoint() {
        var builder = new StringBuilder();
        for (var event : logs.list) {
            builder.append(event.getFormattedMessage()).append('\n');
            for (var argument : event.getArgumentArray()) {
                builder.append(argument).append('\n');
            }
        }
        return builder.toString();
    }
}
