package com.paymesh.common.events;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** The one place the event is turned into JSON and back, so producer and consumer cannot drift apart. */
public final class PaymentCapturedCodec {

    private static final JsonMapper MAPPER = JsonMapper.builder()
            // Consumers ignore fields they do not know, so producers can add fields without a new topic version.
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private PaymentCapturedCodec() {}

    public static String encode(PaymentCaptured event) {
        try {
            return MAPPER.writeValueAsString(event);
        } catch (RuntimeException e) {
            throw new IllegalStateException("cannot serialise " + event.eventId(), e);
        }
    }

    /** @throws MalformedEventException for anything that is not a complete, valid event */
    public static PaymentCaptured decode(String json) {
        if (json == null || json.isBlank()) {
            throw new MalformedEventException("empty message");
        }
        try {
            return MAPPER.readValue(json, PaymentCaptured.class);
        } catch (RuntimeException e) {
            // Bad JSON, a missing field, or a value the event's own validation rejects.
            throw new MalformedEventException("not a valid PaymentCaptured event", e);
        }
    }
}