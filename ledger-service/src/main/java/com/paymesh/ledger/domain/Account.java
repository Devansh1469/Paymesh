package com.paymesh.ledger.domain;

import com.paymesh.common.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record Account(UUID id, String ownerRef, AccountType type, Instant createdAt) {

    private static final int MAX_OWNER_REF_LENGTH = 64;

    public Account {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(createdAt, "createdAt");
        if (ownerRef == null || ownerRef.isBlank() || ownerRef.length() > MAX_OWNER_REF_LENGTH) {
            throw new LedgerValidationException(
                    "ownerRef must be 1-" + MAX_OWNER_REF_LENGTH + " characters");
        }
    }

    public static Account open(String ownerRef, AccountType type, Clock clock) {
        return new Account(UUID.randomUUID(), ownerRef, type, clock.instant());
    }

    /**
     * Signed on purpose: a balance can legitimately go negative, for example a
     * clearing account that has been credited before the PSP settles.
     */
    public long balance(Money debits, Money credits) {
        long net = debits.paise() - credits.paise(); // both are non-negative, so this cannot overflow
        return type.normalSide() == Direction.DEBIT ? net : -net;
    }
}