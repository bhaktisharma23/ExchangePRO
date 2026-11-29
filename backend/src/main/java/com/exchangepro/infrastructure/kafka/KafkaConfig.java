package com.exchangepro.infrastructure.kafka;

import com.exchangepro.events.PoisonEventException;
import com.exchangepro.events.Topics;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * Topics and consumer error handling.
 *
 * <h2>What happens when a consumer fails</h2>
 * <ol>
 *   <li><b>Temporary problem</b> (database briefly unavailable, deadlock): the same message is retried with
 *       exponential back-off ({@link MessagingProperties#retryInitialInterval()}, x2, up to
 *       {@link MessagingProperties#retryAttempts()} retries). The partition waits meanwhile, so order is kept.</li>
 *   <li><b>Still failing</b>, or a <b>poison message</b> that can never succeed ({@link PoisonEventException}:
 *       bad JSON, unknown type or version): the message is copied to {@code <topic>.DLT} with headers saying
 *       why, its offset is committed, and the consumer moves on. Nothing is lost and nothing blocks the topic.</li>
 * </ol>
 */
@Configuration
class KafkaConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaConfig.class);

    @Bean
    KafkaAdmin.NewTopics exchangeProTopics(MessagingProperties props) {
        int p = props.partitions();
        short r = props.replicationFactor();
        return new KafkaAdmin.NewTopics(
                topic(Topics.ORDERS, p, r), topic(Topics.deadLetter(Topics.ORDERS), p, r),
                topic(Topics.TRADES, p, r), topic(Topics.deadLetter(Topics.TRADES), p, r),
                topic(Topics.BALANCES, p, r), topic(Topics.deadLetter(Topics.BALANCES), p, r),
                // Latest price per symbol is all that matters: compaction keeps the newest record per key.
                TopicBuilder.name(Topics.MARKET_PRICES).partitions(p).replicas(r).compact().build(),
                topic(Topics.deadLetter(Topics.MARKET_PRICES), p, r));
    }

    private static NewTopic topic(String name, int partitions, short replicas) {
        return TopicBuilder.name(name).partitions(partitions).replicas(replicas).build();
    }

    @Bean
    CommonErrorHandler kafkaErrorHandler(KafkaOperations<String, String> template, MessagingProperties props,
                                         MeterRegistry meters) {
        // Same partition number in the DLT as in the source topic (the DLTs have as many partitions).
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(template,
                (record, ex) -> new TopicPartition(Topics.deadLetter(record.topic()), record.partition()));
        ExponentialBackOff backOff = new ExponentialBackOff(props.retryInitialInterval().toMillis(), 2.0);
        backOff.setMaxAttempts(props.retryAttempts());
        DefaultErrorHandler handler = new DefaultErrorHandler((record, ex) -> {
            meters.counter("exchangepro.events.dead.lettered", "topic", record.topic()).increment();
            log.error("Sending message at {}-{}@{} to the dead-letter topic: {}", record.topic(), record.partition(),
                    record.offset(), rootMessage(ex));
            recoverer.accept(record, ex);
        }, backOff);
        // Retrying these can never help.
        handler.addNotRetryableExceptions(PoisonEventException.class, DeserializationException.class);
        handler.setCommitRecovered(true);
        return handler;
    }

    private static String rootMessage(Throwable ex) {
        Throwable t = ex;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getClass().getSimpleName() + ": " + t.getMessage();
    }
}
