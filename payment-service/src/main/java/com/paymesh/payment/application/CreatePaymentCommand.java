package com.paymesh.payment.application;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.PaymentValidationException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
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

    /**
     * Hash of the fields that define the request. It tells a harmless retry (same key, same
     * request) from a different request that reuses the key. The tail fields have fixed
     * formats, so the joined string cannot be ambiguous.
     */
    String fingerprint() {
        String canonical = String.join("|", merchantId, Long.toString(amount.paise()), method.name());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is guaranteed by the JDK", e);
        }
    }
}