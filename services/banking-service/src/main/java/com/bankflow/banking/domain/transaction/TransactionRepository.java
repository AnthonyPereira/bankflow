package com.bankflow.banking.domain.transaction;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransactionRepository
        extends JpaRepository<Transaction, UUID>, JpaSpecificationExecutor<Transaction> {

    Optional<Transaction> findByCompensatesTransactionId(UUID compensatesTransactionId);

    List<Transaction> findByCompensatesTransactionIdIn(Collection<UUID> compensatesTransactionIds);

    boolean existsByCompensatesTransactionId(UUID compensatesTransactionId);

    /**
     * Écritures d'un compte pour un relevé, du plus ancien au plus récent (bornes incluses, le
     * créneau {@code end} est exclu) ; {@code pageable} sert seulement de limite.
     */
    @Query(
            """
            select t from Transaction t
            where t.accountId = :accountId and t.createdAt >= :start and t.createdAt < :end
            order by t.createdAt asc, t.id asc
            """)
    List<Transaction> findStatementEntries(
            @Param("accountId") UUID accountId,
            @Param("start") Instant start,
            @Param("end") Instant end,
            Pageable limit);
}
