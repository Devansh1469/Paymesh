package com.paymesh.payment.application.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.ChargeRequest;
import com.paymesh.payment.domain.provider.PaymentProvider;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;

class HealthFilteringSelectorTest {

    private static PaymentProvider provider(String name, boolean available) {
        return new PaymentProvider() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public ChargeOutcome charge(ChargeRequest request) {
                return new ChargeOutcome.Approved("ref");
            }

            @Override
            public boolean isAvailable() {
                return available;
            }
        };
    }

    private final Payment payment = Payment.create("m-1", Money.ofRupees(1), PaymentMethod.UPI, Clock.systemUTC());

    private HealthFilteringSelector over(PaymentProvider... providers) {
        return new HealthFilteringSelector(p -> List.of(providers));
    }

    @Test
    void dropsUnavailableProvidersAndKeepsTheChosenOrder() {
        PaymentProvider alpha = provider("alpha", true);
        PaymentProvider bravo = provider("bravo", false);
        PaymentProvider charlie = provider("charlie", true);

        assertThat(over(charlie, bravo, alpha).candidates(payment)).containsExactly(charlie, alpha);
    }

    @Test
    void leavesAHealthyListUntouched() {
        PaymentProvider alpha = provider("alpha", true);
        PaymentProvider bravo = provider("bravo", true);

        assertThat(over(bravo, alpha).candidates(payment)).containsExactly(bravo, alpha);
    }

    @Test
    void offersNothingWhenEveryProviderIsUnavailable() {
        assertThat(over(provider("alpha", false), provider("bravo", false)).candidates(payment)).isEmpty();
    }
}