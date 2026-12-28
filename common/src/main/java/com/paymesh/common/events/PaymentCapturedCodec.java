package com.paymesh.common.events;

/** The one place a PaymentCaptured event is turned into JSON and back. */
public final class PaymentCapturedCodec {

    private PaymentCapturedCodec() {}

    public static String encode(PaymentCaptured event) {
        return EventJson.write(event);
    }

    /** @throws MalformedEventException for anything that is not a complete, valid event */
    public static PaymentCaptured decode(String json) {
        return EventJson.read(json, PaymentCaptured.class);
    }
}