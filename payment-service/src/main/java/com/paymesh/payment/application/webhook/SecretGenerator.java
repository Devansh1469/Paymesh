package com.paymesh.payment.application.webhook;

/** Port for making new signing secrets, so tests can use predictable ones. */
@FunctionalInterface
public interface SecretGenerator {

    String generate();
}