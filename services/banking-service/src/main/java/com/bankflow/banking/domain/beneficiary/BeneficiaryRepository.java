package com.bankflow.banking.domain.beneficiary;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BeneficiaryRepository extends JpaRepository<Beneficiary, UUID> {

    /** Liste d'un client, triée par libellé puis par identifiant pour un ordre stable. */
    List<Beneficiary> findByCustomerIdOrderByLabelAscIdAsc(UUID customerId);

    long countByCustomerId(UUID customerId);

    /** Vrai si le client a déjà ce bénéficiaire, hors celui dont l'identifiant est exclu. */
    boolean existsByCustomerIdAndIbanAndIdNot(UUID customerId, String iban, UUID id);

    /**
     * Insère le bénéficiaire sauf si le couple (client, IBAN) est déjà pris. Une collision renvoie
     * 0 sans faire échouer la transaction en cours.
     */
    @Modifying
    @Query(
            value =
                    """
                    INSERT INTO beneficiaries (id, customer_id, label, iban, created_at, updated_at)
                    VALUES (:id, :customerId, :label, :iban, :createdAt, :updatedAt)
                    ON CONFLICT (customer_id, iban) DO NOTHING
                    """,
            nativeQuery = true)
    int insertIfCustomerIbanFree(
            @Param("id") UUID id,
            @Param("customerId") UUID customerId,
            @Param("label") String label,
            @Param("iban") String iban,
            @Param("createdAt") Instant createdAt,
            @Param("updatedAt") Instant updatedAt);

    /** Insère le bénéficiaire tel quel, sauf s'il existe déjà (renvoie alors {@code false}). */
    default boolean insertIfAbsent(Beneficiary beneficiary) {
        return insertIfCustomerIbanFree(
                        beneficiary.getId(),
                        beneficiary.getCustomerId(),
                        beneficiary.getLabel(),
                        beneficiary.getIban(),
                        beneficiary.getCreatedAt(),
                        beneficiary.getUpdatedAt())
                == 1;
    }
}
