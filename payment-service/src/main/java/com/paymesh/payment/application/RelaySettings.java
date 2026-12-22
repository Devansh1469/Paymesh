package com.paymesh.payment.application;

import java.time.Duration;

public record RelaySettings(Duration lease, int batchSize, Duration baseBackoff, Duration maxBackoff) {}