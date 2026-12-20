package com.paymesh.ledger.domain;

import com.paymesh.common.money.Money;
import java.util.Objects;
import java.util.UUID;

/** One leg of a journal entry. The amount is always positive; direction carries the sign. */
public record Posting(UUID accountId, Direction direction, Money amount) {

    public Posting {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(amount, "amount");
        if (amount.paise() == 0) {
            throw new LedgerValidationException("posting amount must be greater than zero");
        }
    }

    public static Posting debit(UUID accountId, Money amount) {
        return new Posting(accountId, Direction.DEBIT, amount);
    }

    public static Posting credit(UUID accountId, Money amount) {
        return new Posting(accountId, Direction.CREDIT, amount);
    }
}