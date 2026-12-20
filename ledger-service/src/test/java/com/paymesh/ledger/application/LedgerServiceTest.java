package com.paymesh.ledger.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import com.paymesh.ledger.PostgresTestSupport;
import com.paymesh.ledger.domain.Account;
import com.paymesh.ledger.domain.AccountType;
import com.paymesh.ledger.domain.ConflictException;
import com.paymesh.ledger.domain.LedgerValidationException;
import com.paymesh.ledger.domain.Posting;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Fresh accounts per test: the ledger is append-only, so data is isolated rather than cleaned. */
class LedgerServiceTest extends PostgresTestSupport {

    @Autowired
    private LedgerService ledger;

    @Autowired
    private Clock clock;

    private Account clearing;
    private Account merchant;
    private Account fee;

    @BeforeEach
    void openAccounts() {
        clearing = ledger.openAccount("psp-" + UUID.randomUUID(), AccountType.PSP_CLEARING);
        merchant = ledger.openAccount("m-" + UUID.randomUUID(), AccountType.MERCHANT);
        fee = ledger.openAccount("fee-" + UUID.randomUUID(), AccountType.PLATFORM_FEE);
    }

    // Rs 2 flat platform fee, so expected balances are exact and independent of rounding rules.
    private static final long FEE_PAISE = 200;

    private PostEntryCommand capture(String reference, long clearingPaise) {
        return new PostEntryCommand(reference, "capture", List.of(
                Posting.debit(clearing.id(), Money.ofPaise(clearingPaise)),
                Posting.credit(merchant.id(), Money.ofPaise(clearingPaise - FEE_PAISE)),
                Posting.credit(fee.id(), Money.ofPaise(FEE_PAISE))));
    }

    private long balanceOf(Account account, Instant asOf) {
        return ledger.balance(account.id(), asOf).paise();
    }

    @Test
    void postingMovesBalancesOnEverySide() {
        PostingResult result = ledger.post(capture(newRef(), 49_900));

        assertThat(result.created()).isTrue();
        assertThat(balanceOf(clearing, null)).isEqualTo(49_900);
        assertThat(balanceOf(merchant, null)).isEqualTo(49_700);
        assertThat(balanceOf(fee, null)).isEqualTo(200);
    }

    @Test
    void replayReturnsTheOriginalAndPostsOnce() {
        String reference = newRef();
        PostingResult first = ledger.post(capture(reference, 49_900));
        PostingResult replay = ledger.post(capture(reference, 49_900));

        assertThat(replay.created()).isFalse();
        assertThat(replay.entry().id()).isEqualTo(first.entry().id());
        assertThat(balanceOf(clearing, null)).isEqualTo(49_900);
    }

    @Test
    void reusingAReferenceForADifferentEntryIsAConflict() {
        String reference = newRef();
        ledger.post(capture(reference, 49_900));

        assertThatThrownBy(() -> ledger.post(capture(reference, 10_000))).isInstanceOf(ConflictException.class);
        assertThat(balanceOf(clearing, null)).isEqualTo(49_900);
    }

    @Test
    void unknownAccountIsRejected() {
        PostEntryCommand command = new PostEntryCommand(newRef(), "bad", List.of(
                Posting.debit(clearing.id(), Money.ofPaise(100)),
                Posting.credit(UUID.randomUUID(), Money.ofPaise(100))));

        assertThatThrownBy(() -> ledger.post(command))
                .isInstanceOf(LedgerValidationException.class)
                .hasMessageContaining("unknown account");
    }

    @Test
    void balanceCanBeReadAsOfAPastInstant() throws InterruptedException {
        ledger.post(capture(newRef(), 49_900));
        Thread.sleep(25);
        Instant between = clock.instant();
        Thread.sleep(25);
        ledger.post(capture(newRef(), 49_900));

        assertThat(balanceOf(clearing, between)).isEqualTo(49_900);
        assertThat(balanceOf(clearing, null)).isEqualTo(99_800);
    }

    @Test
    void secondAccountOfTheSameTypeForAnOwnerIsAConflict() {
        assertThatThrownBy(() -> ledger.openAccount(merchant.ownerRef(), AccountType.MERCHANT))
                .isInstanceOf(ConflictException.class);
    }

    private static String newRef() {
        return "test-" + UUID.randomUUID();
    }
}