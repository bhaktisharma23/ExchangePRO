package com.exchangepro.audit;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface AuditEventRepository extends JpaRepository<AuditEvent, UUID> {

    Page<AuditEvent> findByAccountIdOrderByOccurredAtDesc(UUID accountId, Pageable pageable);

    Page<AuditEvent> findAllByOrderByOccurredAtDesc(Pageable pageable);

    Page<AuditEvent> findByEntityIdOrderByOccurredAtDesc(UUID entityId, Pageable pageable);
}
