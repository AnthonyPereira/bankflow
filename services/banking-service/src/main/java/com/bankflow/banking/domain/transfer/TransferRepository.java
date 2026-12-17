package com.bankflow.banking.domain.transfer;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransferRepository extends JpaRepository<Transfer, UUID> {

    /**
     * Statut lu depuis la base, sans passer par le cache de premier niveau : la décision est relue
     * sous le verrou des comptes, pour que la première d'entre elles gagne.
     */
    @Query("select t.status from Transfer t where t.id = :id")
    Optional<TransferStatus> findStatusById(@Param("id") UUID id);
}
