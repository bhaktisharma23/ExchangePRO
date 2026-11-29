package com.exchangepro.notification;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface NotificationRepository extends JpaRepository<Notification, UUID> {

    Page<Notification> findByAccountIdOrderByCreatedAtDesc(UUID accountId, Pageable pageable);

    Page<Notification> findByAccountIdAndReadAtIsNullOrderByCreatedAtDesc(UUID accountId, Pageable pageable);

    long countByAccountIdAndReadAtIsNull(UUID accountId);

    Optional<Notification> findByIdAndAccountId(UUID id, UUID accountId);

    List<Notification> findByOrderIdOrderByCreatedAt(UUID orderId);
}
