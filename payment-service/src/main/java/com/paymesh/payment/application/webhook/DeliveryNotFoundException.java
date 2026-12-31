package com.paymesh.payment.application.webhook;

/** No such delivery for this merchant. Another merchant's delivery looks exactly like one that does not exist. */
public class DeliveryNotFoundException extends RuntimeException {

    public DeliveryNotFoundException(long id) {
        super("webhook delivery " + id + " not found");
    }
}