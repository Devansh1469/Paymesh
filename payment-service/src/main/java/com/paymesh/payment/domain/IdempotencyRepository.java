package com.paymesh.payment.domain;

import java.util.Optional;

public interface IdempotencyRepository {

    /** @return false, writing nothing, if the merchant has already used this key */
    boolean claim(IdempotencyRecord record);

    Optional<IdempotencyRecord> find(String merchantId, String key);
}