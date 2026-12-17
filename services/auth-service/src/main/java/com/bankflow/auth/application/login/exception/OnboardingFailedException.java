package com.bankflow.auth.application.login.exception;

/** L'ouverture du compte de l'utilisateur n'a pas abouti : l'inscription est en échec. */
public class OnboardingFailedException extends RuntimeException {

    public static final String CODE = "ONBOARDING_FAILED";

    public OnboardingFailedException() {
        super("L'ouverture de votre compte n'a pas abouti. Contactez un conseiller.");
    }
}
