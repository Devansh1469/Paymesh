package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.refund.Refund;
import com.paymesh.payment.domain.webhook.WebhookEventType;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/**
 * The JSON a merchant receives. This is a published contract: only what a merchant needs is exposed, so there
 * is no provider name and no attempt history. Optional fields are left out rather than sent as null, and an
 * ordered map keeps the field order stable.
 */
final class WebhookPayloads {

    private static final int VERSION = 1;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    String payment(UUID eventId, WebhookEventType type, Payment payment) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", payment.id().toString());
        data.put("merchantId", payment.merchantId());
        data.put("amountPaise", payment.amount().paise());
        data.put("method", payment.method().name());
        data.put("status", payment.status().name());
        if (payment.failureReason() != null) {
            data.put("failureReason", payment.failureReason());
        }
        data.put("createdAt", payment.createdAt().toString());
        data.put("updatedAt", payment.updatedAt().toString());
        return envelope(eventId, type, payment.updatedAt(), data);
    }

    String refund(UUID eventId, WebhookEventType type, Refund refund) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", refund.id().toString());
        data.put("paymentId", refund.paymentId().toString());
        data.put("merchantId", refund.merchantId());
        data.put("amountPaise", refund.amount().paise());
        data.put("status", refund.status().name());
        if (refund.failureReason() != null) {
            data.put("failureReason", refund.failureReason());
        }
        data.put("createdAt", refund.createdAt().toString());
        data.put("updatedAt", refund.updatedAt().toString());
        return envelope(eventId, type, refund.updatedAt(), data);
    }

    private static String envelope(UUID eventId, WebhookEventType type, Instant occurredAt, Map<String, Object> data) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("id", eventId.toString());
        envelope.put("type", type.wireName());
        envelope.put("version", VERSION);
        envelope.put("createdAt", occurredAt.toString());
        envelope.put("data", data);
        return MAPPER.writeValueAsString(envelope);
    }
}