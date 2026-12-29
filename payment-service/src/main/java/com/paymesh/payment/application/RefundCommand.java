package com.paymesh.payment.application;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.PaymentValidationException;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

public record RefundCommand(String idempotencyKey, UUID paymentId, String merchantId, Money amount) {

    private static final Pattern VALID_KEY = Pattern.compile("[A-Za-z0-9:._-]{1,128}");

    public RefundCommand {
        if (idempotencyKey == null || !VALID_KEY.matcher(idempotencyKey).matches()) {
            throw new PaymentValidationException("Idempotency-Key must be 1-128 characters of A-Z a-z 0-9 : . _ -");
        }
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(merchantId, "merchantId");
        Objects.requireNonNull(amount, "amount");
        if (amount.paise() == 0) {
            throw new PaymentValidationException("a refund must be for more than zero");
        }
    }

    String fingerprint() {
        return Fingerprint.of(merchantId, paymentId.toString(), Long.toString(amount.paise()));
    }
}   