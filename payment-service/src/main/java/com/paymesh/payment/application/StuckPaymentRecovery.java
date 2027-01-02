package com.paymesh.payment.application;

import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Finds payments a crash left PROCESSING and settles them, so a merchant's retries stop getting "in progress" for ever.
 * Safe to run on several instances: settling is a compare-and-set on the status, so only one of them wins a payment.
 */
@Component
public class StuckPaymentRecovery {

    private static final Logger log = LoggerFactory.getLogger(StuckPaymentRecovery.class);

    private final PaymentRepository payments;
    private final PaymentService service;
    private final PaymentMetrics metrics;
    private final RecoverySettings settings;
    private final Clock clock;

    public StuckPaymentRecovery(
            PaymentRepository payments, PaymentService service, PaymentMetrics metrics, RecoverySettings settings, Clock clock) {
        this.payments = payments;
        this.service = service;
        this.metrics = metrics;
        this.settings = settings;
        this.clock = clock;
    }

    public int runOnce() {
        return runOnce(clock.instant());
    }

    /** Time is a parameter so tests can move past the threshold without sleeping. @return how many were settled */
    public int runOnce(Instant now) {
        List<Payment> stuck = payments.findProcessingBefore(now.minus(settings.staleAfter()), settings.batchSize());
        int settled = 0;
        for (Payment payment : stuck) {
            try {
                Payment result = service.recoverStuck(payment);
                metrics.recovered(result.status());
                settled++;
                log.warn("recovered payment {} left PROCESSING: now {}", payment.id(), result.status());
            } catch (IllegalStateException settledMeanwhile) {
                log.debug("payment {} was settled by someone else first", payment.id());
            } catch (RuntimeException e) {
                // One bad payment must not strand the rest of the batch; it is tried again on the next run.
                log.error("could not recover payment {}", payment.id(), e);
            }
        }
        return settled;
    }
}