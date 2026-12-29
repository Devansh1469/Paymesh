package com.paymesh.payment.adapter.out.kafka;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.events.PaymentCapturedCodec;
import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.common.events.PaymentRefundedCodec;
import com.paymesh.common.events.Topics;
import com.paymesh.payment.domain.ledger.LedgerGateway;
import com.paymesh.payment.domain.ledger.LedgerOutcome;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.springframework.kafka.core.KafkaOperations;

/**
 * Publishes each event keyed by its payment id, so one payment's events stay together. "Delivered"
 * means the broker acknowledged the write; booking it is the ledger consumer's job. Only a record
 * that can never be sent is Rejected; every other failure is Unavailable, so the outbox keeps the
 * event and retries.
 */
public final class KafkaLedgerGateway implements LedgerGateway {

    /** Guards against a cause chain that loops back on itself. */
    private static final int MAX_CAUSE_DEPTH = 10;

    private final KafkaOperations<Object, Object> kafka;
    private final Duration sendTimeout;

    public KafkaLedgerGateway(KafkaOperations<Object, Object> kafka, Duration sendTimeout) {
        this.kafka = kafka;
        this.sendTimeout = sendTimeout;
    }

    @Override
    public LedgerOutcome recordCapture(PaymentCaptured event) {
        return publish(Topics.PAYMENT_CAPTURED, event.paymentId().toString(), () -> PaymentCapturedCodec.encode(event));
    }

    @Override
    public LedgerOutcome recordRefund(PaymentRefunded event) {
        return publish(Topics.PAYMENT_REFUNDED, event.paymentId().toString(), () -> PaymentRefundedCodec.encode(event));
    }

    private LedgerOutcome publish(String topic, String key, Supplier<String> encode) {
        String payload;
        try {
            payload = encode.get();
        } catch (RuntimeException e) {
            return new LedgerOutcome.Rejected("cannot serialise the event: " + e.getMessage());
        }
        try {
            kafka.send(topic, key, payload).get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
            return new LedgerOutcome.Delivered();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new LedgerOutcome.Unavailable("interrupted while publishing");
        } catch (ExecutionException e) {
            return failure(e.getCause() == null ? e : e.getCause());
        } catch (TimeoutException e) {
            return new LedgerOutcome.Unavailable("no acknowledgement within " + sendTimeout);
        } catch (RuntimeException e) {
            // The producer can also throw directly, for example while the broker cannot be reached.
            return failure(e);
        }
    }

    /**
     * Spring and the Kafka client wrap the real error (KafkaProducerException, KafkaException
     * "Send failed", ExecutionException), so the whole cause chain decides whether a retry can
     * ever help. The reason reports the innermost cause, which is the one worth reading.
     */
    private static LedgerOutcome failure(Throwable failure) {
        Throwable root = failure;
        boolean permanent = false;
        for (int depth = 0; depth < MAX_CAUSE_DEPTH && failure != null; depth++) {
            permanent |= failure instanceof RecordTooLargeException || failure instanceof SerializationException;
            root = failure;
            failure = failure.getCause();
        }
        String reason = root.getClass().getSimpleName() + ": " + root.getMessage();
        return permanent ? new LedgerOutcome.Rejected(reason) : new LedgerOutcome.Unavailable(reason);
    }
}