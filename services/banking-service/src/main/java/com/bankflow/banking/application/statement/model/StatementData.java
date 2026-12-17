package com.bankflow.banking.application.statement.model;

import java.time.LocalDate;
import java.util.List;

/** Données d'un relevé : compte (IBAN), période et lignes du plus ancien au plus récent. */
public record StatementData(String iban, LocalDate from, LocalDate to, List<StatementLine> lines) {}
