package com.paymesh.common.events;

/** A message could not be turned into a valid event. Retrying the same bytes can never help. */
public class MalformedEventException extends RuntimeException {

    public MalformedEventException(String message, Throwable cause) {
        super(message, cause);
    }

    public MalformedEventException(String message) {
        super(message);
    }
}