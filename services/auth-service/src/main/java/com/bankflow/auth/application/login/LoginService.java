package com.bankflow.auth.application.login;

import com.bankflow.auth.application.login.exception.InvalidCredentialsException;
import com.bankflow.auth.application.login.exception.OnboardingFailedException;
import com.bankflow.auth.domain.user.User;
import com.bankflow.auth.domain.user.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Vérifie les identifiants et verrouille temporairement un compte après trop d'échecs.
 *
 * <p>Aucun verrou de ligne ni aucune connexion à la base n'est tenu pendant le hachage du mot de
 * passe : une rafale de connexions sur un même compte ne peut pas saturer le pool de connexions.
 * Chaque tentative est d'abord réservée par un {@code UPDATE} atomique, qui la compte comme un
 * échec et refuse la réservation si le compte est verrouillé. Des tentatives simultanées ne peuvent
 * donc jamais vérifier plus de {@code max-attempts} mots de passe avant le verrouillage.
 *
 * <p>Les comptes de démonstration, aux identifiants publics, ne comptent jamais d'échec de
 * connexion et ne sont jamais verrouillés : n'importe quel visiteur ne doit pas pouvoir bloquer la
 * démo. Un mauvais mot de passe y reste refusé normalement ; la limite par IP de la Gateway reste
 * la protection contre le forçage massif.
 */
@Service
public class LoginService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;
    private final int maxAttempts;
    private final Duration lockDuration;
    private final String decoyHash;

    LoginService(
            UserRepository users,
            PasswordEncoder passwordEncoder,
            Clock clock,
            @Value("${bankflow.login.max-attempts}") int maxAttempts,
            @Value("${bankflow.login.lock-duration}") Duration lockDuration) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
        this.maxAttempts = maxAttempts;
        this.lockDuration = lockDuration;
        this.decoyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /**
     * Les trois cas d'échec (compte inconnu, compte verrouillé, mauvais mot de passe) répondent de
     * la même façon et dans un temps comparable, grâce au hachage leurre.
     */
    public User authenticate(String email, String password) {
        // Une seule lecture de l'horloge : le verrou est jugé à l'instant où il est posé
        var now = clock.instant();
        var user = users.findByEmail(User.normalizeEmail(email)).orElse(null);
        if (user == null) {
            throw createRejectionAfterDecoyHash(password);
        }
        // Un compte dont l'ouverture n'a pas abouti mérite un message explicite, mais seulement
        // avec le bon mot de passe et si le compte n'est pas verrouillé : la tentative passe par
        // la même réservation que la connexion normale, pour qu'on ne puisse pas tester des mots
        // de passe sans verrouillage.
        if (!user.isEnabled() && user.isDisabledForOnboardingFailure()) {
            if (user.isLockedAt(now)) {
                throw createRejectionAfterDecoyHash(password);
            }
            var onboardingReserved =
                    users.reserveLoginAttempt(
                            user.getId(), now, maxAttempts, now.plus(lockDuration));
            if (onboardingReserved == 0) {
                // Une requête concurrente vient de verrouiller le compte
                throw createRejectionAfterDecoyHash(password);
            }
            if (!passwordEncoder.matches(password, user.getPasswordHash())) {
                throw new InvalidCredentialsException();
            }
            // Le compteur est remis à zéro avant de lever l'exception : sans lui, cinq connexions
            // correctes verrouilleraient le compte. La méthode du dépôt est transactionnelle et
            // committe dans sa propre transaction, le reset survit donc à l'exception.
            users.resetFailedLogins(user.getId(), now);
            throw new OnboardingFailedException();
        }
        if (!user.isEnabled() || user.isLockedAt(now)) {
            throw createRejectionAfterDecoyHash(password);
        }

        // La tentative est comptée avant la vérification : un échec n'a plus rien à écrire. Sauf
        // pour un compte de démonstration, qui ne compte jamais d'échec et n'est jamais verrouillé.
        if (!user.isDemo()) {
            var reserved =
                    users.reserveLoginAttempt(
                            user.getId(), now, maxAttempts, now.plus(lockDuration));
            if (reserved == 0) {
                // Une requête concurrente vient de verrouiller ou de désactiver le compte
                throw createRejectionAfterDecoyHash(password);
            }
        }
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new InvalidCredentialsException();
        }
        users.resetFailedLogins(user.getId(), now);
        return user;
    }

    /** Le hachage inutile égalise le temps de réponse : il ne révèle pas si le compte existe. */
    private InvalidCredentialsException createRejectionAfterDecoyHash(String password) {
        passwordEncoder.matches(password, decoyHash);
        return new InvalidCredentialsException();
    }
}
