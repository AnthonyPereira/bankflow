package com.bankflow.banking.domain.welcome;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WelcomeAccountRepository extends JpaRepository<WelcomeAccount, UUID> {

    /** Lecture verrouillée par l'identifiant de saga : les commandes concurrentes s'attendent. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM WelcomeAccount w WHERE w.sagaId = :sagaId")
    Optional<WelcomeAccount> findByIdForUpdate(@Param("sagaId") UUID sagaId);

    /** Lecture verrouillée par client : une seule saga de bienvenue par client. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM WelcomeAccount w WHERE w.customerId = :customerId")
    Optional<WelcomeAccount> findByCustomerIdForUpdate(@Param("customerId") UUID customerId);
}
