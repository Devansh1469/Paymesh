package com.paymesh.payment.application.reconciliation;

/** The provider could not be reached right now; nothing was changed and the action can be tried again. Mapped to HTTP 502. */
public class UpstreamUnavailableException extends RuntimeException {

    public UpstreamUnavailableException(String message) {
        super(message);
    }
}