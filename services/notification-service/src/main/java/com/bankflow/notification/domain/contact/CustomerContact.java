package com.bankflow.notification.domain.contact;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Copie locale de l'adresse email d'un client, alimentée par {@code bank.customers}. */
@Entity
@Table(name = "customer_contacts")
public class CustomerContact {

    @Id
    @Column(name = "customer_id")
    private UUID customerId;

    @Column(name = "user_id")
    private UUID userId;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(nullable = false)
    private boolean demo;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CustomerContact() {}

    public UUID getCustomerId() {
        return customerId;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getEmail() {
        return email;
    }

    public boolean isDemo() {
        return demo;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
