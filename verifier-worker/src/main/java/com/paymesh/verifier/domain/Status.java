package com.paymesh.verifier.domain;

public enum Status {
    PASS,
    FAIL,
    /** The check could not run. This is never reported as a pass. */
    ERROR
}