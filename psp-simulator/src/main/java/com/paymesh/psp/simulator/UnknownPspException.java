package com.paymesh.psp.simulator;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.NOT_FOUND)
public class UnknownPspException extends RuntimeException {

    public UnknownPspException(String psp) {
        super("unknown PSP '" + psp + "'");
    }
}