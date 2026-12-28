package com.paymesh.common.events;

/** The one place a PaymentRefunded event is turned into JSON and back. */
public final class PaymentRefundedCodec {

    private PaymentRefundedCodec() {}

    public static String encode(PaymentRefunded event) {
        return EventJson.write(event);
    }

    /** @throws MalformedEventException for anything that is not a complete, valid event */
    public static PaymentRefunded decode(String json) {
        return EventJson.read(json, PaymentRefunded.class);
    }
}