package com.paymesh.psp.simulator;

/** Indirection over Thread.sleep so tests can run simulated latency instantly. */
@FunctionalInterface
public interface Sleeper {

    void sleep(long millis);
}