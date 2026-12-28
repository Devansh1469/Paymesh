package com.paymesh.common.events;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** The one JSON configuration behind every event codec, so they cannot drift apart. */
final class EventJson {

    private static final JsonMapper MAPPER = JsonMapper.builder()
            // Consumers ignore fields they do not know, so producers can add fields without a new topic version.
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private EventJson() {}

    static String write(Object event) {
        try {
            return MAPPER.writeValueAsString(event);
        } catch (RuntimeException e) {
            throw new IllegalStateException("cannot serialise " + event.getClass().getSimpleName(), e);
        }
    }

    static <T> T read(String json, Class<T> type) {
        if (json == null || json.isBlank()) {
            throw new MalformedEventException("empty message");
        }
        try {
            return MAPPER.readValue(json, type);
        } catch (RuntimeException e) {
            // Bad JSON, a missing field, or a value the event's own validation rejects.
            throw new MalformedEventException("not a valid " + type.getSimpleName() + " event", e);
        }
    }
}