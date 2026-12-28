package com.paymesh.ledger.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.awaitility.Awaitility.await;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.common.events.PaymentRefundedCodec;
import com.paymesh.common.events.Topics;
import com.paymesh.ledger.PostgresTestSupport;
import com.paymesh.ledger.application.CaptureService;
import com.paymesh.ledger.application.LedgerService;
import com.paymesh.ledger.domain.AccountType;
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

/**
 * Each test uses its own merchant and message key. Messages with the same key share a partition and
 * are handled in order, which lets a test know an earlier message was processed once a later one has been.
 */
class PaymentRefundedListenerTest extends PostgresTestSupport {

    private static final Duration PATIENCE = Duration.ofSeconds(60);
    private static final Instant AT = Instant.parse("2026-01-02T10:00:00Z");

    @Autowired
    private KafkaTemplate<Object, Object> kafka;

    @Autowired
    private LedgerService ledger;

    @Autowired
    private CaptureService captures;

    @Autowired
    private MeterRegistry meters;

    @Value("${spring.kafka.bootstrap-servers}")
    private String bootstrapServers;

    private final String merchant = "m-" + UUID.randomUUID();
    private final String provider = "psp-" + UUID.randomUUID().toString().substring(0, 8);
    private final String key = "key-" + UUID.randomUUID();

    private PaymentRefunded refund(UUID paymentId, long amount, long feeBack) {
        return PaymentRefunded.of(UUID.randomUUID(), paymentId, merchant, provider, amount, feeBack, AT);
    }

    private void send(String payload) throws Exception {
        kafka.send(Topics.PAYMENT_REFUNDED, key, payload).get(10, TimeUnit.SECONDS);
    }

    private void send(PaymentRefunded event) throws Exception {
        send(PaymentRefundedCodec.encode(event));
    }

    private long merchantBalance() {
        return ledger.balance(ledger.findAccount(merchant, AccountType.MERCHANT).id(), null).paise();
    }

    /** Waits until the message with this key lands on the refund dead-letter topic, and returns its payload. */
    private String awaitDeadLetter() {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            consumer.subscribe(List.of(Topics.PAYMENT_REFUNDED_DLT));
            long deadline = System.nanoTime() + PATIENCE.toNanos();
            while (System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (key.equals(record.key())) {
                        return record.value();
                    }
                }
            }
        }
        return fail("nothing arrived on the refund dead-letter topic for key " + key);
    }

    @Test
    void aRefundOnTheTopicIsBookedInTheLedger() throws Exception {
        UUID payment = UUID.randomUUID();
        captures.record(PaymentCaptured.of(payment, merchant, provider, 49_900, 998, AT));

        send(refund(payment, 10_000, 200));

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(merchantBalance()).isEqualTo(48_902 - 9_800));
    }

    @Test
    void aRedeliveredRefundIsBookedOnlyOnce() throws Exception {
        UUID payment = UUID.randomUUID();
        captures.record(PaymentCaptured.of(payment, merchant, provider, 49_900, 998, AT));
        PaymentRefunded first = refund(payment, 10_000, 200);
        send(first);
        send(first); // the duplicate a broker retry or a relay restart would produce
        send(refund(payment, 5_000, 100)); // same key, so handled after the duplicate

        await().atMost(PATIENCE).untilAsserted(
                () -> assertThat(merchantBalance()).isEqualTo(48_902 - 9_800 - 4_900));
        assertThat(meters.counter("paymesh.ledger.refunds", "result", "already_booked").count())
                .isGreaterThanOrEqualTo(1);
    }

    @Test
    void aMalformedRefundIsDeadLetteredToItsOwnTopic() throws Exception {
        send("this is not a refund");

        assertThat(awaitDeadLetter()).isEqualTo("this is not a refund");
        assertThat(meters.counter("paymesh.ledger.dead.letters", "reason", "MalformedEventException").count())
                .isGreaterThanOrEqualTo(1);
    }
}