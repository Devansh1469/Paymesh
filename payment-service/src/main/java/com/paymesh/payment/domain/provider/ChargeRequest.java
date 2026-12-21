package com.paymesh.payment.domain.provider;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import java.util.UUID;

/** {@code reference} identifies one attempt, so a retry of the same attempt is safe at the PSP. */
public record ChargeRequest(String reference, UUID paymentId, Money amount, PaymentMethod method) {

    public static ChargeRequest forAttempt(Payment payment, int attemptNumber) {
        return new ChargeRequest(
                payment.id() + ":" + attemptNumber, payment.id(), payment.amount(), payment.method());
    }
}