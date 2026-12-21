package com.paymesh.psp.simulator;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The PSP failed technically. Callers see HTTP 503 and may fail over to another PSP. */
@ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
public class PspUnavailableException extends RuntimeException {

    public PspUnavailableException(String message) {
        super(message);
    }
}