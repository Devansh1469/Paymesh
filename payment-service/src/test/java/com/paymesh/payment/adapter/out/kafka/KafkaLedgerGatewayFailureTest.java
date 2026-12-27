package com.paymesh.payment.adapter.out.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.payment.domain.ledger.LedgerOutcome;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.errors.NetworkException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.core.KafkaProducerException;

/** Which failures are permanent and which are worth retrying, without needing a broker. */
class KafkaLedgerGatewayFailureTest {

    @SuppressWarnings("unchecked")
    private final KafkaOperations<Object, Object> kafka = mock(KafkaOperations.class);

    private final KafkaLedgerGateway gateway = new KafkaLedgerGateway(kafka, Duration.ofSeconds(5));

    private final PaymentCaptured event = PaymentCaptured.of(
            UUID.randomUUID(), "merchant-1", "alpha", 49_900, 998, Instant.parse("2026-01-01T10:00:00Z"));

    private void sendFailsAsynchronously(Throwable cause) {
        KafkaProducerException wrapped =
                new KafkaProducerException(new ProducerRecord<>("topic", "k", "v"), "Failed to send", cause);
        when(kafka.send(anyString(), any(), any())).thenReturn(CompletableFuture.failedFuture(wrapped));
    }

    private void sendThrows(RuntimeException thrown) {
        when(kafka.send(anyString(), any(), any())).thenThrow(thrown);
    }

    @Test
    void aTooLargeRecordReportedThroughTheFutureIsRejected() {
        sendFailsAsynchronously(new RecordTooLargeException("record is 90 bytes, limit is 64"));

        LedgerOutcome outcome = gateway.recordCapture(event);

        assertThat(outcome).isInstanceOf(LedgerOutcome.Rejected.class);
        assertThat(((LedgerOutcome.Rejected) outcome).reason()).contains("RecordTooLargeException");
    }

    @Test
    void aTooLargeRecordThrownDirectlyIsRejected() {
        sendThrows(new KafkaException("Send failed", new RecordTooLargeException("record is too large")));

        assertThat(gateway.recordCapture(event)).isInstanceOf(LedgerOutcome.Rejected.class);
    }

    @Test
    void aSerialisationFailureIsRejected() {
        sendThrows(new KafkaException("Send failed", new SerializationException("cannot serialise")));

        assertThat(gateway.recordCapture(event)).isInstanceOf(LedgerOutcome.Rejected.class);
    }

    @Test
    void aNetworkFailureIsRetryable() {
        sendFailsAsynchronously(new NetworkException("connection reset"));

        assertThat(gateway.recordCapture(event)).isInstanceOf(LedgerOutcome.Unavailable.class);
    }

    @Test
    void anUnclassifiedDirectFailureIsRetryableAndKeepsItsRootCause() {
        sendThrows(new KafkaException("Send failed", new IllegalStateException("producer is closed")));

        LedgerOutcome outcome = gateway.recordCapture(event);

        assertThat(outcome).isInstanceOf(LedgerOutcome.Unavailable.class);
        assertThat(((LedgerOutcome.Unavailable) outcome).reason()).contains("producer is closed");
    }
}