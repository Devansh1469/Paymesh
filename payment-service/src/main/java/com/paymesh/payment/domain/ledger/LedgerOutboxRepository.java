package com.paymesh.payment.domain.ledger;

import com.paymesh.common.money.Money;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface LedgerOutboxRepository {

    /** Must be called inside the transaction that settles the payment. */
    void enqueue(UUID paymentId, Money fee, Instant now);

    /**
     * Claims up to {@code limit} due items by leasing them: they will not be due again for
     * {@code lease}. Safe to call from several instances at once; no item is handed out twice.
     */
    List<OutboxItem> claimDue(Instant now, Duration lease, int limit);

    void markDone(long id, Instant now);

    void reschedule(long id, Instant nextAttemptAt, String error);

    void markDead(long id, String error);

    OutboxStats stats();
}