package com.paymesh.common.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The golden JSON is the contract. If it has to change, this is a breaking change to a published topic. */
class PaymentCapturedCodecTest {

    private static final String GOLDEN = """
            {"eventId":"00000000-0000-0000-0000-000000000001",
             "paymentId":"00000000-0000-0000-0000-000000000002",
             "merchantId":"merchant-1",
             "provider":"alpha",
             "grossPaise":49900,
             "feePaise":998,
             "occurredAt":"2026-01-01T10:00:00Z"}
            """;

    private static final PaymentCaptured GOLDEN_EVENT = new PaymentCaptured(
            UUID.fromString("00000000-0000-0000-0000-000000000001"),
            UUID.fromString("00000000-0000-0000-0000-000000000002"),
            "merchant-1",
            "alpha",
            49_900,
            998,
            Instant.parse("2026-01-01T10:00:00Z"));

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void producesExactlyTheDocumentedContract() {
        // Compared as trees, so property order (which a serialiser may change) cannot break it.
        assertThat(json.readTree(PaymentCapturedCodec.encode(GOLDEN_EVENT))).isEqualTo(json.readTree(GOLDEN));
    }

    @Test
    void readsTheDocumentedContract() {
        assertThat(PaymentCapturedCodec.decode(GOLDEN)).isEqualTo(GOLDEN_EVENT);
    }

    @Test
    void roundTrips() {
        PaymentCaptured event = PaymentCaptured.of(UUID.randomUUID(), "m-9", "bravo", 100, 2, Instant.now());

        assertThat(PaymentCapturedCodec.decode(PaymentCapturedCodec.encode(event))).isEqualTo(event);
    }

    @Test
    void ignoresFieldsAddedByALaterVersion() {
        String withExtra = GOLDEN.replace("\"provider\":\"alpha\",", "\"provider\":\"alpha\",\"currency\":\"INR\",");

        assertThat(PaymentCapturedCodec.decode(withExtra)).isEqualTo(GOLDEN_EVENT);
    }

    @Test
    void rejectsAMessageMissingARequiredField() {
        String withoutPayment = GOLDEN.replace("\"paymentId\":\"00000000-0000-0000-0000-000000000002\",", "");

        assertThatThrownBy(() -> PaymentCapturedCodec.decode(withoutPayment))
                .isInstanceOf(MalformedEventException.class);
    }

    @Test
    void rejectsAMessageThatBreaksTheEventsOwnRules() {
        String feeTooBig = GOLDEN.replace("\"feePaise\":998", "\"feePaise\":99999");

        assertThatThrownBy(() -> PaymentCapturedCodec.decode(feeTooBig)).isInstanceOf(MalformedEventException.class);
    }

    @Test
    void rejectsGarbageAndEmptyInput() {
        assertThatThrownBy(() -> PaymentCapturedCodec.decode("not json")).isInstanceOf(MalformedEventException.class);
        assertThatThrownBy(() -> PaymentCapturedCodec.decode("")).isInstanceOf(MalformedEventException.class);
        assertThatThrownBy(() -> PaymentCapturedCodec.decode(null)).isInstanceOf(MalformedEventException.class);
    }
}