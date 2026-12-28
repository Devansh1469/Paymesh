package com.paymesh.ledger.adapter.in.kafka;

import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.common.events.PaymentRefundedCodec;
import com.paymesh.common.events.Topics;
import com.paymesh.ledger.application.PostingResult;
import com.paymesh.ledger.application.RefundService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Translation only, like the capture listener: decode inside the listener so failures reach the error handler. */
@Component
class PaymentRefundedListener {

    private static final Logger log = LoggerFactory.getLogger(PaymentRefundedListener.class);

    private final RefundService refunds;
    private final Counter booked;
    private final Counter alreadyBooked;

    PaymentRefundedListener(RefundService refunds, MeterRegistry registry) {
        this.refunds = refunds;
        this.booked = counter(registry, "booked");
        this.alreadyBooked = counter(registry, "already_booked");
    }

    private static Counter counter(MeterRegistry registry, String result) {
        return Counter.builder("paymesh.ledger.refunds")
                .description("Refunds handled by the consumer: newly booked, or already booked (a redelivery)")
                .tag("result", result)
                .register(registry);
    }

    @KafkaListener(topics = Topics.PAYMENT_REFUNDED)
    void onMessage(String payload) {
        PaymentRefunded event = PaymentRefundedCodec.decode(payload);
        PostingResult result = refunds.record(event);
        (result.created() ? booked : alreadyBooked).increment();
        log.debug("refund {} of payment {}: {}", event.refundId(), event.paymentId(),
                result.created() ? "booked" : "already booked");
    }
}