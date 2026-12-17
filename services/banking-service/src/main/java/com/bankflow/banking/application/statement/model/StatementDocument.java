package com.bankflow.banking.application.statement.model;

/** Relevé rendu, prêt à être renvoyé : contenu du fichier, nom suggéré et type de média. */
public final class StatementDocument {

    private final byte[] content;
    private final String fileName;
    private final String mediaType;

    public StatementDocument(byte[] content, String fileName, String mediaType) {
        this.content = content.clone();
        this.fileName = fileName;
        this.mediaType = mediaType;
    }

    public byte[] content() {
        return content.clone();
    }

    public String fileName() {
        return fileName;
    }

    public String mediaType() {
        return mediaType;
    }
}
