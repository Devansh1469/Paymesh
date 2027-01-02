package com.paymesh.payment.domain.ledger;

import com.paymesh.common.money.Money;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LedgerOutboxRepository {

    /** Queues a payment's capture. Must be called inside the transaction that settles the payment. */
    void enqueue(UUID paymentId, Money fee, Instant now);

    /** Queues a succeeded refund. Must be called inside the transaction that settles the refund. */
    void enqueueRefund(UUID refundId, UUID paymentId, Instant now);

    /** The fee fixed when the payment was approved, which a refund's fee share is worked out from. */
    Optional<Money> captureFee(UUID paymentId);

    /**
     * Claims up to {@code limit} due items by leasing them: they will not be due again for
     * {@code lease}. Safe to call from several instances at once; no item is handed out twice.
     */
    List<OutboxItem> claimDue(Instant now, Duration lease, int limit);

    void markDone(long id, Instant now);

    void reschedule(long id, Instant nextAttemptAt, String error);

    void markDead(long id, String error);

    OutboxStats stats();

    /** Puts a capture that was delivered or gave up back in the queue. @return false if it is not DONE or DEAD */
    boolean requeueCapture(UUID paymentId, Instant now);

    /** Same, for a refund's event. */
    boolean requeueRefund(UUID refundId, Instant now);
}