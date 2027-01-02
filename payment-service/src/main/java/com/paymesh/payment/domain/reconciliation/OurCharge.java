package com.paymesh.payment.domain.reconciliation;

import com.paymesh.common.money.Money;
import java.time.Instant;
import java.util.UUID;

/** @param recordedAt when we recorded the attempt, or null for UNRECORDED */
public record OurCharge(
        String reference, UUID paymentId, int attempt, AttemptState state, Money paymentAmount, Instant recordedAt) {}