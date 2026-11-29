package com.exchangepro.infrastructure.outbox;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface OutboxRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * Claims the next batch of due events, oldest first, and row-locks them for this transaction.
     * {@code SKIP LOCKED} makes a second relay instance take different rows instead of waiting or publishing
     * the same rows twice.
     */
    @Query(value = """
            select * from outbox_events
            where published_at is null and next_attempt_at <= :now
            order by sequence_number
            limit :limit
            for update skip locked
            """, nativeQuery = true)
    List<OutboxEvent> claimDue(Instant now, int limit);

    @Query(value = "select count(*) from outbox_events where published_at is null", nativeQuery = true)
    long countPending();

    @Query(value = "select min(created_at) from outbox_events where published_at is null", nativeQuery = true)
    Instant oldestPendingCreatedAt();

    @Modifying
    @Query(value = "delete from outbox_events where published_at < :before", nativeQuery = true)
    int deletePublishedBefore(Instant before);

    List<OutboxEvent> findByAggregateIdOrderBySequenceNumber(String aggregateId);
}
