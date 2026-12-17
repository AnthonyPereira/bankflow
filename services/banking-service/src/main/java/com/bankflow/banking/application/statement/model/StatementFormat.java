package com.bankflow.banking.application.statement.model;

import java.time.LocalDate;

/** Format de relevé demandé. */
public enum StatementFormat {
    CSV("csv", "text/csv;charset=UTF-8"),
    PDF("pdf", "application/pdf");

    private final String extension;
    private final String mediaType;

    StatementFormat(String extension, String mediaType) {
        this.extension = extension;
        this.mediaType = mediaType;
    }

    public String extension() {
        return extension;
    }

    public String mediaType() {
        return mediaType;
    }

    /** Nom de fichier du relevé : {@code releve-<from>-<to>.<ext>}. */
    public String fileName(LocalDate from, LocalDate to) {
        return "releve-" + from + "-" + to + "." + extension;
    }
}
