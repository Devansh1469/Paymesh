package com.paymesh.ledger.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.awaitility.Awaitility.await;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.events.PaymentCapturedCodec;
import com.paymesh.common.events.Topics;
import com.paymesh.ledger.PostgresTestSupport;
import com.paymesh.ledger.application.LedgerService;
import com.paymesh.ledger.domain.AccountType;
import com.paymesh.ledger.domain.NotFoundException;

import io.micrometer.core.instrument.MeterRegistry;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Each test uses its own merchant and its own message key. Messages with the same key share a
 * partition and are handled in order, which lets a test know that an earlier message was
 * processed once a later one has been.
 */
class PaymentCapturedListenerTest extends PostgresTestSupport {

    private static final Duration PATIENCE = Duration.ofSeconds(60);

    @Autowired
    private KafkaTemplate<Object, Object> kafka;

    @Autowired
    private LedgerService ledger;

    @Autowired private MeterRegistry meters;

    @Value("${spring.kafka.bootstrap-servers}")
    private String bootstrapServers;

    private final String merchant = "m-" + UUID.randomUUID();
    private final String provider = "psp-" + UUID.randomUUID().toString().substring(0, 8);
    private final String key = "key-" + UUID.randomUUID();

    private PaymentCaptured capture(UUID paymentId, long gross, long fee) {
        return PaymentCaptured.of(paymentId, merchant, provider, gross, fee, Instant.parse("2026-01-01T10:00:00Z"));
    }

    private void send(String payload) throws Exception {
        kafka.send(Topics.PAYMENT_CAPTURED, key, payload).get(10, TimeUnit.SECONDS);
    }

    private void send(PaymentCaptured event) throws Exception {
        send(PaymentCapturedCodec.encode(event));
    }

    private long merchantBalance() {
        try {
            return ledger.balance(ledger.findAccount(merchant, AccountType.MERCHANT).id(), null).paise();
        } catch (NotFoundException e) {
            return 0;
        }
    }

    /** Waits until the message with this key lands on the dead-letter topic, and returns its payload. */
    private String awaitDeadLetter() {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            consumer.subscribe(List.of(Topics.PAYMENT_CAPTURED_DLT));
            long deadline = System.nanoTime() + PATIENCE.toNanos();
            while (System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (key.equals(record.key())) {
                        return record.value();
                    }
                }
            }
        }
        return fail("nothing arrived on the dead-letter topic for key " + key);
    }

    @Test
    void aCaptureOnTheTopicIsBookedInTheLedger() throws Exception {
        send(capture(UUID.randomUUID(), 49_900, 998));

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(merchantBalance()).isEqualTo(48_902));
    }

    @Test
    void aRedeliveredCaptureIsBookedOnlyOnce() throws Exception {
        PaymentCaptured first = capture(UUID.randomUUID(), 49_900, 998);
        send(first);
        send(first); // the duplicate a broker retry or a relay restart would produce
        send(capture(UUID.randomUUID(), 10_000, 200)); // same key, so handled after the duplicate

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(merchantBalance()).isEqualTo(48_902 + 9_800));

        assertThat(meters.counter("paymesh.ledger.captures", "result", "already_booked").count()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void aMalformedMessageIsDeadLetteredAndDoesNotBlockTheNextOne() throws Exception {
        send("this is not an event");
        send(capture(UUID.randomUUID(), 49_900, 998));

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(merchantBalance()).isEqualTo(48_902));
        assertThat(awaitDeadLetter()).isEqualTo("this is not an event");
        assertThat(meters.counter("paymesh.ledger.dead.letters", "reason", "MalformedEventException").count())
                .isGreaterThanOrEqualTo(1);
    }

    @Test
    void aConflictingCaptureIsDeadLetteredAndTheOriginalStands() throws Exception {
        UUID payment = UUID.randomUUID();
        send(capture(payment, 49_900, 998));
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(merchantBalance()).isEqualTo(48_902));

        PaymentCaptured conflicting = capture(payment, 10_000, 200);
        send(conflicting);

        assertThat(awaitDeadLetter()).isEqualTo(PaymentCapturedCodec.encode(conflicting));
        assertThat(merchantBalance()).isEqualTo(48_902);
    }
}