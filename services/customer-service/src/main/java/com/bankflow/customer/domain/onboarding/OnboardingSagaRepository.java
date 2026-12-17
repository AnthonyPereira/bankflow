package com.bankflow.customer.domain.onboarding;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Accès aux sagas d'initialisation client. */
public interface OnboardingSagaRepository extends JpaRepository<OnboardingSaga, UUID> {

    Optional<OnboardingSaga> findByCustomerId(UUID customerId);

    /** Sagas non terminales sans progrès depuis {@code deadline}. */
    @Query(
            "select s from OnboardingSaga s where s.state not in"
                + " (com.bankflow.customer.domain.onboarding.OnboardingSagaState.COMPLETED,"
                + " com.bankflow.customer.domain.onboarding.OnboardingSagaState.COMPENSATED,"
                + " com.bankflow.customer.domain.onboarding.OnboardingSagaState.MANUAL_REVIEW) and"
                + " s.updatedAt < :deadline")
    List<OnboardingSaga> findStalled(@Param("deadline") Instant deadline);
}
