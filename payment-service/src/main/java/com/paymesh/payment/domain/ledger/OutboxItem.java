package com.paymesh.payment.domain.ledger;

import com.paymesh.common.money.Money;
import java.util.UUID;

/** A claimed outbox row. {@code attempts} already counts the attempt this claim represents. */
public sealed interface OutboxItem {

    long id();

    UUID paymentId();

    int attempts();

    /** A captured payment, with the fee that was fixed when it was approved. */
    record CaptureDelivery(long id, UUID paymentId, Money fee, int attempts) implements OutboxItem {}

    /** A succeeded refund. Everything else about it is read from the refund itself. */
    record RefundDelivery(long id, UUID paymentId, UUID refundId, int attempts) implements OutboxItem {}
}