package com.paymesh.ledger.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.ledger.Concurrently;
import com.paymesh.ledger.PostgresTestSupport;
import com.paymesh.ledger.domain.AccountType;
import com.paymesh.ledger.domain.ConflictException;
import com.paymesh.ledger.domain.NotFoundException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Fresh merchant and provider per test: the ledger is append-only, so data is isolated, not cleaned. */
class RefundServiceTest extends PostgresTestSupport {

    private static final Instant AT = Instant.parse("2026-01-02T10:00:00Z");

    @Autowired
    private CaptureService captures;

    @Autowired
    private RefundService refunds;

    @Autowired
    private LedgerService ledger;

    private final String merchant = "m-" + UUID.randomUUID();
    private final String provider = "psp-" + UUID.randomUUID().toString().substring(0, 8);

    private static PaymentCaptured capture(UUID paymentId, String merchant, String provider, long gross, long fee) {
        return PaymentCaptured.of(paymentId, merchant, provider, gross, fee, AT);
    }

    private static PaymentRefunded refund(
            UUID refundId, UUID paymentId, String merchant, String provider, long amount, long feeBack) {
        return PaymentRefunded.of(refundId, paymentId, merchant, provider, amount, feeBack, AT);
    }

    private PaymentCaptured capture(UUID paymentId, long gross, long fee) {
        return capture(paymentId, merchant, provider, gross, fee);
    }

    private PaymentRefunded refund(UUID refundId, UUID paymentId, long amount, long feeBack) {
        return refund(refundId, paymentId, merchant, provider, amount, feeBack);
    }

    private long balance(String owner, AccountType type) {
        return ledger.balance(ledger.findAccount(owner, type).id(), null).paise();
    }

    /** The platform fee account is shared by every test, so tests compare before and after. */
    private long platformFee() {
        try {
            return balance("paymesh", AccountType.PLATFORM_FEE);
        } catch (NotFoundException e) {
            return 0;
        }
    }

    @Test
    void aPartialRefundReversesItsShareOfTheCapture() {
        UUID payment = UUID.randomUUID();
        long feeBefore = platformFee();
        captures.record(capture(payment, 49_900, 998));

        PostingResult result = refunds.record(refund(UUID.randomUUID(), payment, 10_000, 200));

        assertThat(result.created()).isTrue();
        assertThat(balance(merchant, AccountType.MERCHANT)).isEqualTo(48_902 - 9_800);
        assertThat(balance(provider, AccountType.PSP_CLEARING)).isEqualTo(49_900 - 10_000);
        assertThat(platformFee() - feeBefore).isEqualTo(998 - 200);
    }

    @Test
    void refundingEverythingReturnsEveryAccountToWhereItStarted() {
        UUID payment = UUID.randomUUID();
        long feeBefore = platformFee();
        captures.record(capture(payment, 49_900, 998));

        refunds.record(refund(UUID.randomUUID(), payment, 49_900, 998));

        assertThat(balance(merchant, AccountType.MERCHANT)).isZero();
        assertThat(balance(provider, AccountType.PSP_CLEARING)).isZero();
        assertThat(platformFee() - feeBefore).isZero();
    }

    @Test
    void severalPartialRefundsAddUp() {
        UUID payment = UUID.randomUUID();
        captures.record(capture(payment, 10_000, 200));

        refunds.record(refund(UUID.randomUUID(), payment, 3_000, 60));
        refunds.record(refund(UUID.randomUUID(), payment, 3_000, 60));
        refunds.record(refund(UUID.randomUUID(), payment, 4_000, 80));

        assertThat(balance(merchant, AccountType.MERCHANT)).isZero();
        assertThat(balance(provider, AccountType.PSP_CLEARING)).isZero();
    }

    @Test
    void aRepeatReturnsTheOriginalAndBooksNothingMore() {
        UUID payment = UUID.randomUUID();
        UUID refundId = UUID.randomUUID();
        captures.record(capture(payment, 49_900, 998));
        PostingResult first = refunds.record(refund(refundId, payment, 10_000, 200));

        PostingResult repeat = refunds.record(refund(refundId, payment, 10_000, 200));

        assertThat(repeat.created()).isFalse();
        assertThat(repeat.entry().id()).isEqualTo(first.entry().id());
        assertThat(balance(merchant, AccountType.MERCHANT)).isEqualTo(48_902 - 9_800);
    }

    @Test
    void theSameRefundWithDifferentAmountsIsAConflict() {
        UUID payment = UUID.randomUUID();
        UUID refundId = UUID.randomUUID();
        captures.record(capture(payment, 49_900, 998));
        refunds.record(refund(refundId, payment, 10_000, 200));

        assertThatThrownBy(() -> refunds.record(refund(refundId, payment, 5_000, 100)))
                .isInstanceOf(ConflictException.class);
        assertThat(balance(merchant, AccountType.MERCHANT)).isEqualTo(48_902 - 9_800); // the first booking stands
    }

    @Test
    void theOrderACaptureAndItsRefundArriveInDoesNotChangeTheFinalBalances() {
        String merchantA = "m-a-" + UUID.randomUUID();
        String providerA = "psp-a-" + UUID.randomUUID().toString().substring(0, 8);
        String merchantB = "m-b-" + UUID.randomUUID();
        String providerB = "psp-b-" + UUID.randomUUID().toString().substring(0, 8);
        UUID paymentA = UUID.randomUUID();
        UUID paymentB = UUID.randomUUID();

        // Capture, then refund.
        captures.record(capture(paymentA, merchantA, providerA, 49_900, 998));
        refunds.record(refund(UUID.randomUUID(), paymentA, merchantA, providerA, 10_000, 200));
        // Refund, then capture: the two events travel on different topics, so this can really happen.
        refunds.record(refund(UUID.randomUUID(), paymentB, merchantB, providerB, 10_000, 200));
        assertThat(balance(merchantB, AccountType.MERCHANT)).isNegative(); // transiently, until the capture arrives
        captures.record(capture(paymentB, merchantB, providerB, 49_900, 998));

        assertThat(balance(merchantB, AccountType.MERCHANT)).isEqualTo(balance(merchantA, AccountType.MERCHANT));
        assertThat(balance(providerB, AccountType.PSP_CLEARING)).isEqualTo(balance(providerA, AccountType.PSP_CLEARING));
    }

    @Test
    void manyRefundsCreatingTheSameNewAccountsAtOnceAllSucceed() throws Exception {
        int threads = 16;

        Concurrently.run(threads, () ->
                refunds.record(refund(UUID.randomUUID(), UUID.randomUUID(), 10_000, 200)));

        assertThat(balance(merchant, AccountType.MERCHANT)).isEqualTo(-threads * 9_800L);
        assertThat(balance(provider, AccountType.PSP_CLEARING)).isEqualTo(-threads * 10_000L);
    }
}