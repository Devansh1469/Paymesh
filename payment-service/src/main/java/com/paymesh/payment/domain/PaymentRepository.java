package com.paymesh.payment.domain;

import java.util.Optional;
import java.util.UUID;
import java.time.Instant;
import java.util.List;

/** Port for payment storage. */
public interface PaymentRepository {

    void insert(Payment payment);

    /**
     * Stores {@code next} only if the row is still in {@code previous}'s status
     * (compare-and-set).
     *
     * @throws IllegalStateException if the stored status has moved, i.e. someone
     *                               else changed it
     */
    void update(Payment previous, Payment next);

    Optional<Payment> findById(UUID id);

    /**
     * Reads the payment and locks its row until the surrounding transaction ends,
     * so concurrent
     * refunds of one payment queue up behind each other. Must be called inside a
     * transaction.
     */
    Optional<Payment> lockById(UUID id);

    /** Payments still PROCESSING that were last touched before {@code cutoff}, oldest first. */
    List<Payment> findProcessingBefore(Instant cutoff, int limit);
}