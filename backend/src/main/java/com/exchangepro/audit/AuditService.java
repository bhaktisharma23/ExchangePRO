package com.exchangepro.audit;

import com.exchangepro.common.web.CorrelationIdFilter;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Append-only audit history of financial actions.
 *
 * <p>Records are written in the SAME transaction as the change they describe ({@link Propagation#MANDATORY}),
 * so there is never an audited action that did not happen, nor an action without its audit record.
 */
@Service
public class AuditService {

    private final AuditEventRepository repository;
    private final Clock clock;

    public AuditService(AuditEventRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /**
     * @param actorUserId the user who asked for the action, or null for the system
     * @param details     small, non-sensitive facts (never passwords, tokens or personal data)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AuditAction action, UUID actorUserId, UUID accountId, String entityType, UUID entityId,
                       Map<String, ?> details) {
        Map<String, Object> copy = new LinkedHashMap<>();
        details.forEach((k, v) -> copy.put(k, v == null ? null : v instanceof Number || v instanceof Boolean
                ? v : v.toString()));
        repository.save(new AuditEvent(Instant.now(clock), actorUserId, accountId, action, entityType, entityId,
                MDC.get(CorrelationIdFilter.MDC_KEY), copy));
    }

    @Transactional(readOnly = true)
    public Page<AuditEventResponse> list(UUID accountId, UUID entityId, Pageable pageable) {
        Page<AuditEvent> page;
        if (entityId != null) {
            page = repository.findByEntityIdOrderByOccurredAtDesc(entityId, pageable);
        } else if (accountId != null) {
            page = repository.findByAccountIdOrderByOccurredAtDesc(accountId, pageable);
        } else {
            page = repository.findAllByOrderByOccurredAtDesc(pageable);
        }
        return page.map(AuditEventResponse::from);
    }
}
