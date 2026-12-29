package com.paymesh.payment.domain.refund;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Port for refund storage. */
public interface RefundRepository {

    /** Stores a new PENDING refund, already leased until {@code leaseUntil} and counted as attempt 1. */
    void insertPending(Refund refund, Instant leaseUntil);

    Optional<Refund> findById(UUID id);

    /** Oldest first. */
    List<Refund> findByPaymentId(UUID paymentId);

    /** Paise held by refunds that are pending or succeeded: what is no longer available to refund. */
    long reservedFor(UUID paymentId);

    /** Paise refunded successfully. */
    long refundedFor(UUID paymentId);

    /**
     * Claims up to {@code limit} due refunds by leasing them: they will not be due again for
     * {@code lease}. Safe to call from several instances at once; no refund is handed out twice.
     */
    List<ClaimedRefund> claimDue(Instant now, Duration lease, int limit);

    /** Compare-and-set: stores {@code next} only if the refund is still PENDING. @return false if someone else settled it. */
    boolean settle(Refund previous, Refund next);

    void reschedule(UUID id, Instant nextAttemptAt, String error);

    RefundStats stats();
}