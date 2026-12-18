package com.bankflow.notification.api.notification.exception;

/** Le claim {@code sub} du jeton n'est pas un UUID : le jeton n'est pas exploitable. */
public class InvalidSubjectException extends RuntimeException {

    public InvalidSubjectException() {
        super("Le sujet du jeton n'est pas un identifiant valide.");
    }
}
