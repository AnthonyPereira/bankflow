package com.bankflow.banking.application.statement.model;

/** Relevé rendu, prêt à être renvoyé : contenu du fichier, nom suggéré et type de média. */
public record StatementDocument(byte[] content, String fileName, String mediaType) {}
