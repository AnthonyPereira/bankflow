package com.bankflow.banking.domain.beneficiary;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Bénéficiaire d'un client : un libellé et un IBAN d'un compte actif de la banque. */
@Entity
@Table(name = "beneficiaries")
public class Beneficiary {

    @Id private UUID id;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Column(nullable = false, length = 80)
    private String label;

    @Column(nullable = false, length = 34)
    private String iban;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Beneficiary() {}

    private Beneficiary(UUID customerId, String label, String iban, Instant now) {
        this.id = UUID.randomUUID();
        this.customerId = customerId;
        this.label = label;
        this.iban = iban;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Crée un bénéficiaire pour un client. */
    public static Beneficiary create(UUID customerId, String label, String iban, Instant now) {
        return new Beneficiary(customerId, label, iban, now);
    }

    /** Met à jour le libellé et l'IBAN du bénéficiaire. */
    public void update(String newLabel, String newIban, Instant now) {
        this.label = newLabel;
        this.iban = newIban;
        this.updatedAt = now;
    }

    /** Vrai si le bénéficiaire appartient au client donné. */
    public boolean belongsTo(UUID customerId) {
        return this.customerId.equals(customerId);
    }

    public UUID getId() {
        return id;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public String getLabel() {
        return label;
    }

    public String getIban() {
        return iban;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
