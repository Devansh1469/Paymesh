package com.paymesh.payment.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.PaymentRepository;
import com.paymesh.payment.domain.PaymentStatus;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PaymentRepositoryTest extends PostgresTestSupport {

    @Autowired
    private PaymentRepository repository;

    @Autowired
    private Clock clock;

    private Payment processing() {
        return Payment.create("m-1", Money.ofRupees(499), PaymentMethod.CARD, clock).startProcessing(clock);
    }

    @Test
    void roundTripsAPayment() {
        Payment payment = processing();

        repository.insert(payment);

        assertThat(repository.findById(payment.id())).contains(payment);
    }

    @Test
    void updateIsRejectedOnceTheStoredStatusHasMoved() {
        Payment payment = processing();
        repository.insert(payment);
        repository.update(payment, payment.succeed("alpha", clock));

        assertThatThrownBy(() -> repository.update(payment, payment.fail("late", clock)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("modified concurrently");
        assertThat(repository.findById(payment.id())).get()
                .extracting(Payment::status).isEqualTo(PaymentStatus.SUCCEEDED);
    }
}