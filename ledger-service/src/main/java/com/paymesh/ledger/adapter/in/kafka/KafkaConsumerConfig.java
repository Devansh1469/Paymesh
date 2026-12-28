package com.paymesh.ledger.adapter.in.kafka;

import com.paymesh.common.events.MalformedEventException;
import com.paymesh.common.events.Topics;
import com.paymesh.ledger.domain.ConflictException;
import com.paymesh.ledger.domain.LedgerValidationException;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration
class KafkaConsumerConfig {

    /**
     * Two kinds of failure, treated differently (ADR-0013):
     * <ul>
     *   <li>Poison (the message can never succeed): straight to the dead-letter topic, so it
     *       cannot block the partition.</li>
     *   <li>Everything else (typically the database being unavailable): retried with growing
     *       pauses for up to five minutes, so a valid capture survives a short outage. If it is
     *       still failing after that, it is dead-lettered rather than lost.</li>
     * </ul>
     * Every dead letter is counted by the exception that caused it, so an alert can fire on it.
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<Object, Object> template, MeterRegistry meters) {
        // Partition -1 lets the producer choose, so the dead-letter topic need not match the source's partition count.
        DeadLetterPublishingRecoverer toDeadLetters = new DeadLetterPublishingRecoverer(
                template, (record, exception) -> new TopicPartition(Topics.PAYMENT_CAPTURED_DLT, -1));

        ConsumerRecordRecoverer countedRecoverer = (record, exception) -> {
            // The listener's own exception is wrapped by the container; the cause is what went wrong.
            Throwable cause = exception.getCause() != null ? exception.getCause() : exception;
            meters.counter("paymesh.ledger.dead.letters", "reason", cause.getClass().getSimpleName()).increment();
            toDeadLetters.accept(record, exception);
        };

        ExponentialBackOff backOff = new ExponentialBackOff(1_000L, 2.0);
        backOff.setMaxInterval(30_000L);
        backOff.setMaxElapsedTime(300_000L);

        DefaultErrorHandler handler = new DefaultErrorHandler(countedRecoverer, backOff);
        handler.addNotRetryableExceptions(
                MalformedEventException.class, // not a valid event
                LedgerValidationException.class, // the ledger's own rules reject it
                ConflictException.class); // the payment was already booked with different amounts
        return handler;
    }

    // Single-node broker, so replication factor 1. Each service declares the topics it depends on;
    // identical declarations are idempotent, and the consumer's topic exists before it subscribes.
    @Bean
    NewTopic paymentCapturedTopic() {
        return TopicBuilder.name(Topics.PAYMENT_CAPTURED).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic paymentCapturedDeadLetterTopic() {
        return TopicBuilder.name(Topics.PAYMENT_CAPTURED_DLT).partitions(1).replicas(1).build();
    }
}