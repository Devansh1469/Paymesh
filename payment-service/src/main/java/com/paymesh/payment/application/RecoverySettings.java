package com.paymesh.payment.application;

import java.time.Duration;

public record RecoverySettings(Duration staleAfter, int batchSize) {}