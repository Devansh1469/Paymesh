package com.paymesh.payment.application;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.PaymentValidationException;
import java.util.Objects;
import java.util.regex.Pattern;

public record CreatePaymentCommand(String idempotencyKey, String merchantId, Money amount, PaymentMethod method) {

    private static final Pattern VALID_KEY = Pattern.compile("[A-Za-z0-9:._-]{1,128}");

    public CreatePaymentCommand {
        if (idempotencyKey == null || !VALID_KEY.matcher(idempotencyKey).matches()) {
            throw new PaymentValidationException("Idempotency-Key must be 1-128 characters of A-Z a-z 0-9 : . _ -");
        }
        Objects.requireNonNull(merchantId, "merchantId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(method, "method");
    }

    String fingerprint() {
        return Fingerprint.of(merchantId, Long.toString(amount.paise()), method.name());
    }
}