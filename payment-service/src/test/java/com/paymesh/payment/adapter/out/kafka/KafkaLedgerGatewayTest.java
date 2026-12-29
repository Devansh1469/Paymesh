package com.paymesh.payment.adapter.out.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.events.PaymentCapturedCodec;
import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.common.events.PaymentRefundedCodec;
import com.paymesh.common.events.Topics;
import com.paymesh.payment.domain.ledger.LedgerOutcome;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.testcontainers.kafka.KafkaContainer;

class KafkaLedgerGatewayTest {

    // One broker for the class. Each test uses its own payment id, so nothing needs cleaning up.
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.1");

    static {
        KAFKA.start();
    }

    private static KafkaTemplate<Object, Object> template(String bootstrapServers, Map<String, Object> overrides) {
        Map<String, Object> config = new HashMap<>();
        config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.ACKS_CONFIG, "all");
        config.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, 3_000);
        config.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 4_000);
        config.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 8_000);
        config.putAll(overrides);
        return new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(config));
    }

    private static PaymentCaptured capture() {
        return PaymentCaptured.of(UUID.randomUUID(), "merchant-1", "alpha", 49_900, 998, Instant.parse("2026-01-01T10:00:00Z"));
    }

    private static PaymentRefunded refund() {
        return PaymentRefunded.of(
                UUID.randomUUID(), UUID.randomUUID(), "merchant-1", "alpha", 10_000, 200, Instant.parse("2026-01-02T10:00:00Z"));
    }

    private static ConsumerRecord<String, String> awaitRecordWithKey(String topic, String key) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
            while (System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (key.equals(record.key())) {
                        return record;
                    }
                }
            }
        }
        return fail("no record with key " + key + " arrived on " + topic);
    }

    private KafkaLedgerGateway workingGateway() {
        return new KafkaLedgerGateway(template(KAFKA.getBootstrapServers(), Map.of()), Duration.ofSeconds(10));
    }

    @Test
    void publishesACaptureToTheCaptureTopicKeyedByThePaymentId() {
        PaymentCaptured event = capture();

        LedgerOutcome outcome = workingGateway().recordCapture(event);

        assertThat(outcome).isInstanceOf(LedgerOutcome.Delivered.class);
        ConsumerRecord<String, String> record = awaitRecordWithKey(Topics.PAYMENT_CAPTURED, event.paymentId().toString());
        assertThat(PaymentCapturedCodec.decode(record.value())).isEqualTo(event);
    }

    @Test
    void publishesARefundToTheRefundTopicKeyedByThePaymentId() {
        PaymentRefunded event = refund();

        LedgerOutcome outcome = workingGateway().recordRefund(event);

        assertThat(outcome).isInstanceOf(LedgerOutcome.Delivered.class);
        ConsumerRecord<String, String> record = awaitRecordWithKey(Topics.PAYMENT_REFUNDED, event.paymentId().toString());
        assertThat(PaymentRefundedCodec.decode(record.value())).isEqualTo(event);
    }

    @Test
    void anUnreachableBrokerIsUnavailableAndFailsFast() {
        Map<String, Object> quickGiveUp = Map.of(
                ProducerConfig.MAX_BLOCK_MS_CONFIG, 500,
                ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 1_000,
                ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 2_000);
        // Port 1 refuses connections.
        KafkaLedgerGateway gateway = new KafkaLedgerGateway(template("localhost:1", quickGiveUp), Duration.ofSeconds(5));
        long startedAt = System.nanoTime();

        assertThat(gateway.recordCapture(capture())).isInstanceOf(LedgerOutcome.Unavailable.class);
        assertThat(gateway.recordRefund(refund())).isInstanceOf(LedgerOutcome.Unavailable.class);

        assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(20));
    }

    @Test
    void aRecordThatCanNeverBeSentIsRejectedNotRetried() {
        // A limit smaller than the event itself, against a working broker.
        Map<String, Object> tinyLimit = Map.of(ProducerConfig.MAX_REQUEST_SIZE_CONFIG, 64);
        KafkaLedgerGateway gateway = new KafkaLedgerGateway(
                template(KAFKA.getBootstrapServers(), tinyLimit), Duration.ofSeconds(10));

        assertThat(gateway.recordCapture(capture())).isInstanceOf(LedgerOutcome.Rejected.class);
        assertThat(gateway.recordRefund(refund())).isInstanceOf(LedgerOutcome.Rejected.class);
    }
}