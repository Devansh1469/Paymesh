package com.paymesh.ledger.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.events.PaymentCaptured;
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
class CaptureServiceTest extends PostgresTestSupport {

    @Autowired
    private CaptureService captures;

    @Autowired
    private LedgerService ledger;

    private final String merchant = "m-" + UUID.randomUUID();
    private final String provider = "psp-" + UUID.randomUUID().toString().substring(0, 8);

    private PaymentCaptured capture(UUID paymentId, long gross, long fee) {
        return PaymentCaptured.of(paymentId, merchant, provider, gross, fee, Instant.parse("2026-01-01T10:00:00Z"));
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
    void booksACaptureAndCreatesTheAccountsItNeeds() {
        long feeBefore = platformFee();

        PostingResult result = captures.record(capture(UUID.randomUUID(), 49_900, 998));

        assertThat(result.created()).isTrue();
        assertThat(balance(provider, AccountType.PSP_CLEARING)).isEqualTo(49_900);
        assertThat(balance(merchant, AccountType.MERCHANT)).isEqualTo(48_902);
        assertThat(platformFee() - feeBefore).isEqualTo(998);
    }

    @Test
    void aRepeatReturnsTheOriginalAndBooksNothingMore() {
        PaymentCaptured event = capture(UUID.randomUUID(), 49_900, 998);
        PostingResult first = captures.record(event);

        PostingResult repeat = captures.record(event);

        assertThat(repeat.created()).isFalse();
        assertThat(repeat.entry().id()).isEqualTo(first.entry().id());
        assertThat(balance(merchant, AccountType.MERCHANT)).isEqualTo(48_902);
    }

    @Test
    void laterCapturesReuseTheExistingAccounts() {
        captures.record(capture(UUID.randomUUID(), 10_000, 200));
        captures.record(capture(UUID.randomUUID(), 20_000, 400));

        assertThat(balance(merchant, AccountType.MERCHANT)).isEqualTo(9_800 + 19_600);
        assertThat(balance(provider, AccountType.PSP_CLEARING)).isEqualTo(30_000);
    }

    @Test
    void theSamePaymentWithDifferentAmountsIsAConflict() {
        UUID payment = UUID.randomUUID();
        captures.record(capture(payment, 49_900, 998));

        assertThatThrownBy(() -> captures.record(capture(payment, 10_000, 200))).isInstanceOf(ConflictException.class);
        assertThat(balance(merchant, AccountType.MERCHANT)).isEqualTo(48_902); // the first booking stands
    }

    @Test
    void aCaptureThatIsAllFeeCreditsOnlyThePlatform() {
        long feeBefore = platformFee();

        captures.record(capture(UUID.randomUUID(), 500, 500));

        assertThat(balance(merchant, AccountType.MERCHANT)).isZero();
        assertThat(platformFee() - feeBefore).isEqualTo(500);
    }

    @Test
    void manyCapturesCreatingTheSameNewAccountsAtOnceAllSucceed() throws Exception {
        int threads = 16;

        Concurrently.run(threads, () -> captures.record(capture(UUID.randomUUID(), 10_000, 200)));

        assertThat(balance(merchant, AccountType.MERCHANT)).isEqualTo(threads * 9_800L);
        assertThat(balance(provider, AccountType.PSP_CLEARING)).isEqualTo(threads * 10_000L);
    }
}