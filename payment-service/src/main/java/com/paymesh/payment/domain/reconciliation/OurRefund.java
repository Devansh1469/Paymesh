package com.paymesh.payment.domain.reconciliation;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.refund.RefundStatus;
import java.time.Instant;

/** @param reference a refund id, or {@code reversal:<breakId>} for a refund we made to undo a stray charge */
public record OurRefund(String reference, RefundStatus status, Money amount, Instant at, boolean reversal) {}