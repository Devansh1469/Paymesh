package com.paymesh.payment.application;

import java.time.Duration;

public record RefundSettings(Duration lease, int batchSize, Duration baseBackoff, Duration maxBackoff) {}