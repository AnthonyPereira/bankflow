package com.bankflow.customer.domain.onboarding;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/** Saga d'initialisation client : ouverture du compte et bonus de bienvenue (ADR-010). */
@Entity
@Table(name = "onboarding_sagas")
public class OnboardingSaga {

    @Id private UUID id;

    @Column(name = "customer_id", nullable = false, unique = true, updatable = false)
    private UUID customerId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private OnboardingSagaState state;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Verrou optimiste : le planificateur n'écrase pas une saga avancée entre-temps. */
    @Version
    @Column(nullable = false)
    private long version;

    protected OnboardingSaga() {}

    public OnboardingSaga(UUID customerId, UUID userId, Instant now) {
        this.id = UUID.randomUUID();
        this.customerId = customerId;
        this.userId = userId;
        this.state = OnboardingSagaState.ACCOUNT_REQUESTED;
        this.attempts = 0;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public UUID getUserId() {
        return userId;
    }

    public OnboardingSagaState getState() {
        return state;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /** Passe dans l'état suivant et remet le compteur de tentatives à zéro. */
    public void transitionTo(OnboardingSagaState newState, Instant now) {
        this.state = newState;
        this.attempts = 0;
        this.updatedAt = now;
    }

    /** Note une republication sans progrès : une tentative de plus, horodatée maintenant. */
    public void markRetried(Instant now) {
        this.attempts++;
        this.updatedAt = now;
    }
}
