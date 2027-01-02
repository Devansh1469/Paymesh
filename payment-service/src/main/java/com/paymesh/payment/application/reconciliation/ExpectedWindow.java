package com.paymesh.payment.application.reconciliation;

import java.time.Instant;

/** What a fetch asked a provider for, so a file for something else is refused. */
public record ExpectedWindow(String provider, Instant from, Instant to) {}