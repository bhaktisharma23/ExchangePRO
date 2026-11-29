package com.exchangepro.infrastructure.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

/** Ordering, failure and retry behaviour of one relay step. */
@SuppressWarnings("unchecked")
class OutboxPublisherTest {

    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final OutboxRepository repository = mock(OutboxRepository.class);
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final OutboxProperties properties = new OutboxProperties(true, Duration.ofMillis(100), 10,
            Duration.ofSeconds(1), Duration.ofSeconds(60), Duration.ofDays(7), Duration.ofMinutes(1));
    private final OutboxPublisher publisher =
            new OutboxPublisher(repository, kafka, properties, CLOCK, new SimpleMeterRegistry());

    private static OutboxEvent event(String key) {
        return new OutboxEvent(UUID.randomUUID(), "OrderPlaced", 1, "exchangepro.orders", key, "ORDER",
                UUID.randomUUID().toString(), "{\"x\":1}", NOW.minusSeconds(5));
    }

    private static CompletableFuture<SendResult<String, String>> ok() {
        return CompletableFuture.completedFuture(null);
    }

    private static CompletableFuture<SendResult<String, String>> failed() {
        return CompletableFuture.failedFuture(new IllegalStateException("broker down"));
    }

    @Test
    void publishesEveryDueEventInOrderWithIdentifyingHeaders() {
        OutboxEvent a = event("acc-1");
        OutboxEvent b = event("acc-1");
        when(repository.claimDue(NOW, 10)).thenReturn(List.of(a, b));
        when(kafka.send(any(ProducerRecord.class))).thenReturn(ok());

        assertThat(publisher.publishBatch()).isEqualTo(2);

        ArgumentCaptor<ProducerRecord<String, String>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka, times(2)).send(sent.capture());
        assertThat(sent.getAllValues()).extracting(ProducerRecord::key).containsExactly("acc-1", "acc-1");
        assertThat(new String(sent.getAllValues().getFirst().headers().lastHeader("eventId").value()))
                .isEqualTo(a.getId().toString());
        assertThat(a.getPublishedAt()).isEqualTo(NOW);
        assertThat(b.getPublishedAt()).isEqualTo(NOW);
    }

    @Test
    void stopsAtTheFirstFailureSoLaterEventsAreNeverPublishedFirst() {
        OutboxEvent a = event("k");
        OutboxEvent b = event("k");
        OutboxEvent c = event("k");
        when(repository.claimDue(NOW, 10)).thenReturn(List.of(a, b, c));
        when(kafka.send(any(ProducerRecord.class))).thenReturn(ok(), failed(), ok());

        assertThat(publisher.publishBatch()).isEqualTo(1);

        verify(kafka, times(2)).send(any(ProducerRecord.class)); // c was never sent
        assertThat(a.getPublishedAt()).isNotNull();
        assertThat(b.getPublishedAt()).isNull();
        assertThat(b.getAttempts()).isEqualTo(1);
        assertThat(b.getLastError()).contains("broker down");
        assertThat(b.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(1));
        assertThat(c.getPublishedAt()).isNull();
        assertThat(c.getAttempts()).isZero();
    }

    @Test
    void retryDelayGrowsExponentiallyUpToTheMaximum() {
        OutboxEvent e = event("k");
        long[] expected = {1, 2, 4, 8, 16, 32, 60, 60};
        for (long seconds : expected) {
            e.markFailed(NOW, "x", Duration.ofSeconds(60));
            assertThat(e.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(seconds));
        }
        assertThat(e.getAttempts()).isEqualTo(expected.length);
    }

    @Test
    void nothingDueMeansNothingSent() {
        when(repository.claimDue(any(), anyInt())).thenReturn(List.of());
        assertThat(publisher.publishBatch()).isZero();
        verify(kafka, times(0)).send(any(ProducerRecord.class));
    }
}
