package com.bankflow.notification.domain.notification;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {

    Page<Notification> findByCustomerIdOrderByCreatedAtDescIdDesc(
            UUID customerId, Pageable pageable);

    long countByCustomerIdAndReadAtIsNull(UUID customerId);

    Optional<Notification> findByIdAndCustomerId(UUID id, UUID customerId);

    @Modifying(clearAutomatically = true)
    @Query(
            "update Notification n set n.readAt = :now"
                    + " where n.customerId = :customerId and n.readAt is null")
    int markAllRead(@Param("customerId") UUID customerId, @Param("now") Instant now);
}
