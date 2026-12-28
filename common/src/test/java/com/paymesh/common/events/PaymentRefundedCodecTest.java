package com.paymesh.common.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The golden JSON is the contract. If it has to change, this is a breaking change to a published topic. */
class PaymentRefundedCodecTest {

    private static final String GOLDEN = """
            {"eventId":"00000000-0000-0000-0000-000000000011",
             "refundId":"00000000-0000-0000-0000-000000000012",
             "paymentId":"00000000-0000-0000-0000-000000000002",
             "merchantId":"merchant-1",
             "provider":"alpha",
             "refundPaise":10000,
             "feeRefundPaise":200,
             "occurredAt":"2026-01-02T10:00:00Z"}
            """;

    private static final PaymentRefunded GOLDEN_EVENT = new PaymentRefunded(
            UUID.fromString("00000000-0000-0000-0000-000000000011"),
            UUID.fromString("00000000-0000-0000-0000-000000000012"),
            UUID.fromString("00000000-0000-0000-0000-000000000002"),
            "merchant-1",
            "alpha",
            10_000,
            200,
            Instant.parse("2026-01-02T10:00:00Z"));

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void producesExactlyTheDocumentedContract() {
        assertThat(json.readTree(PaymentRefundedCodec.encode(GOLDEN_EVENT))).isEqualTo(json.readTree(GOLDEN));
    }

    @Test
    void readsTheDocumentedContract() {
        assertThat(PaymentRefundedCodec.decode(GOLDEN)).isEqualTo(GOLDEN_EVENT);
    }

    @Test
    void roundTrips() {
        PaymentRefunded event =
                PaymentRefunded.of(UUID.randomUUID(), UUID.randomUUID(), "m-9", "bravo", 100, 2, Instant.now());

        assertThat(PaymentRefundedCodec.decode(PaymentRefundedCodec.encode(event))).isEqualTo(event);
    }

    @Test
    void ignoresFieldsAddedByALaterVersion() {
        String withExtra = GOLDEN.replace("\"provider\":\"alpha\",", "\"provider\":\"alpha\",\"reason\":\"CUSTOMER_REQUEST\",");

        assertThat(PaymentRefundedCodec.decode(withExtra)).isEqualTo(GOLDEN_EVENT);
    }

    @Test
    void rejectsAMessageMissingARequiredField() {
        String withoutRefund = GOLDEN.replace("\"refundId\":\"00000000-0000-0000-0000-000000000012\",", "");

        assertThatThrownBy(() -> PaymentRefundedCodec.decode(withoutRefund)).isInstanceOf(MalformedEventException.class);
    }

    @Test
    void rejectsAMessageThatBreaksTheEventsOwnRules() {
        String feeTooBig = GOLDEN.replace("\"feeRefundPaise\":200", "\"feeRefundPaise\":99999");

        assertThatThrownBy(() -> PaymentRefundedCodec.decode(feeTooBig)).isInstanceOf(MalformedEventException.class);
    }

    @Test
    void rejectsGarbageAndEmptyInput() {
        assertThatThrownBy(() -> PaymentRefundedCodec.decode("not json")).isInstanceOf(MalformedEventException.class);
        assertThatThrownBy(() -> PaymentRefundedCodec.decode("")).isInstanceOf(MalformedEventException.class);
        assertThatThrownBy(() -> PaymentRefundedCodec.decode(null)).isInstanceOf(MalformedEventException.class);
    }
}