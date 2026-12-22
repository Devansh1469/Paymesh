package com.paymesh.payment.domain.ledger;

import com.paymesh.common.money.Money;
import java.util.UUID;

/** A claimed outbox row. {@code attempts} already counts the attempt this claim represents. */
public record OutboxItem(long id, UUID paymentId, Money fee, int attempts) {}