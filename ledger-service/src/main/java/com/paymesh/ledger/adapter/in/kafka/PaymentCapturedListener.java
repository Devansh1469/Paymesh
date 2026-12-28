package com.paymesh.ledger.adapter.in.kafka;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.events.PaymentCapturedCodec;
import com.paymesh.common.events.Topics;
import com.paymesh.ledger.application.CaptureService;
import com.paymesh.ledger.application.PostingResult;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Translation only: bytes in, use case call. The payload arrives as a string and is decoded here,
 * so a malformed message fails inside the listener, where the error handler can classify it and
 * send it to the dead-letter topic instead of getting stuck in the deserialiser.
 */
@Component
class PaymentCapturedListener {

    private static final Logger log = LoggerFactory.getLogger(PaymentCapturedListener.class);

    private final CaptureService captures;
    private final Counter booked;
    private final Counter alreadyBooked;

    PaymentCapturedListener(CaptureService captures, MeterRegistry registry) {
        this.captures = captures;
        this.booked = counter(registry, "booked");
        this.alreadyBooked = counter(registry, "already_booked");
    }

    private static Counter counter(MeterRegistry registry, String result) {
        return Counter.builder("paymesh.ledger.captures")
                .description("Captures handled by the consumer: newly booked, or already booked (a redelivery)")
                .tag("result", result)
                .register(registry);
    }

    @KafkaListener(topics = Topics.PAYMENT_CAPTURED)
    void onMessage(String payload) {
        PaymentCaptured event = PaymentCapturedCodec.decode(payload);
        PostingResult result = captures.record(event);
        (result.created() ? booked : alreadyBooked).increment();
        // Redelivery is normal (at-least-once); the ledger absorbed it, so it is worth a line but not a warning.
        log.debug("capture {} for payment {}: {}", event.eventId(), event.paymentId(),
                result.created() ? "booked" : "already booked");
    }
}