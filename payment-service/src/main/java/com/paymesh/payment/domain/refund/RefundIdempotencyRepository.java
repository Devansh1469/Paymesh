package com.paymesh.payment.domain.refund;

import java.util.Optional;

public interface RefundIdempotencyRepository {

    /** @return false, writing nothing, if the merchant has already used this key */
    boolean claim(RefundIdempotencyRecord record);

    Optional<RefundIdempotencyRecord> find(String merchantId, String key);
}