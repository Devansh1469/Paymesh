package com.paymesh.verifier.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.verifier.LedgerFixture;
import com.paymesh.verifier.domain.LedgerAuditor.HistoryDigest;
import java.time.Instant;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcLedgerAuditorTest {

    private static final Instant T0 = Instant.parse("2026-01-01T10:00:00Z");

    private final LedgerFixture ledger = LedgerFixture.create();
    private final JdbcLedgerAuditor auditor = new JdbcLedgerAuditor(JdbcClient.create(ledger.readOnlyDataSource()));

    @AfterEach
    void closeFixture() {
        ledger.close();
    }

    @Test
    void anUntouchedLedgerShowsNoViolations() {
        ledger.capture("payment:1:capture", T0, 49_900, 998);
        ledger.capture("payment:2:capture", T0, 10_000, 200);

        assertThat(auditor.totals().debits()).isEqualByComparingTo(auditor.totals().credits());
        assertThat(auditor.unbalancedEntries(5)).isEqualTo(auditor.unbalancedEntries(5)).extracting("count").isEqualTo(0L);
        assertThat(auditor.entriesWithTooFewPostings(5).count()).isZero();
        assertThat(auditor.orphanPostings(5).count()).isZero();
        assertThat(auditor.invalidPostings(5).count()).isZero();
    }

    @Test
    void aTamperedLegShowsUpInTheTotalsAndInTheEntry() {
        ledger.capture("payment:1:capture", T0, 49_900, 998);

        ledger.adjustPostings("payment:1:capture", 1, 500);

        assertThat(auditor.totals().debits().subtract(auditor.totals().credits())).isEqualByComparingTo("500");
        assertThat(auditor.unbalancedEntries(5)).satisfies(v -> {
            assertThat(v.count()).isEqualTo(1);
            assertThat(v.examples().get(0)).contains("off by 500 paise");
        });
    }

    @Test
    void anEntryWithAMissingLegIsReported() {
        ledger.capture("payment:1:capture", T0, 49_900, 998);

        ledger.removePostings("payment:1:capture", 2); // one posting left

        assertThat(auditor.entriesWithTooFewPostings(5).count()).isEqualTo(1);
    }

    @Test
    void aPostingPointingAtNothingIsReported() {
        ledger.capture("payment:1:capture", T0, 49_900, 998);

        ledger.addOrphanPosting();

        assertThat(auditor.orphanPostings(5)).satisfies(v -> {
            assertThat(v.count()).isEqualTo(1);
            assertThat(v.examples().get(0)).contains("missing entry");
        });
    }

    @Test
    void aPostingThatBreaksTheAmountRuleIsReported() {
        ledger.capture("payment:1:capture", T0, 49_900, 998);

        ledger.breakAmountRule("payment:1:capture");

        assertThat(auditor.invalidPostings(5).count()).isEqualTo(1);
    }

    @Test
    void theSampleIsCappedButTheCountIsExact() {
        for (int i = 0; i < 4; i++) {
            ledger.capture("payment:" + i + ":capture", T0, 10_000, 200);
            ledger.adjustPostings("payment:" + i + ":capture", 1, 100);
        }

        assertThat(auditor.unbalancedEntries(2)).satisfies(v -> {
            assertThat(v.count()).isEqualTo(4);
            assertThat(v.examples()).hasSize(2);
        });
    }

    // ---- history digest ----------------------------------------------------------------------

    @Test
    void aRewriteThatKeepsEveryEntryBalancedChangesTheDigest() {
        ledger.capture("payment:1:capture", T0, 49_900, 998);
        HistoryDigest before = auditor.digestUpTo(Long.MAX_VALUE);

        // The debit and the merchant credit both grow by 100, so the entry still balances.
        ledger.adjustPostings("payment:1:capture", 2, 100);

        assertThat(auditor.totals().debits()).isEqualByComparingTo(auditor.totals().credits());
        assertThat(auditor.unbalancedEntries(5).count()).isZero();
        assertThat(auditor.digestUpTo(Long.MAX_VALUE)).isNotEqualTo(before);
    }

    @Test
    void restoringTheOriginalValuesRestoresTheDigest() {
        ledger.capture("payment:1:capture", T0, 49_900, 998);
        HistoryDigest before = auditor.digestUpTo(Long.MAX_VALUE);

        ledger.adjustPostings("payment:1:capture", 2, 100);
        ledger.adjustPostings("payment:1:capture", 2, -100);

        assertThat(auditor.digestUpTo(Long.MAX_VALUE)).isEqualTo(before);
    }

    @Test
    void deletingAnEntryChangesTheCountAndTheDigest() {
        ledger.capture("payment:1:capture", T0, 49_900, 998);
        ledger.capture("payment:2:capture", T0, 10_000, 200);
        HistoryDigest before = auditor.digestUpTo(Long.MAX_VALUE);

        ledger.deleteEntry("payment:1:capture");

        HistoryDigest after = auditor.digestUpTo(Long.MAX_VALUE);
        assertThat(before.entries()).isEqualTo(2);
        assertThat(after.entries()).isEqualTo(1);
        assertThat(after.digest()).isNotEqualTo(before.digest());
    }

    @Test
    void laterEntriesDoNotDisturbTheDigestOfEarlierOnes() {
        ledger.capture("payment:1:capture", T0, 49_900, 998);
        long firstSeq = ledger.seqOf("payment:1:capture");
        HistoryDigest before = auditor.digestUpTo(firstSeq);

        ledger.capture("payment:2:capture", T0, 10_000, 200);

        assertThat(auditor.digestUpTo(firstSeq)).isEqualTo(before);
        assertThat(auditor.digestUpTo(Long.MAX_VALUE).entries()).isEqualTo(2);
    }

    @Test
    void theDigestDoesNotDependOnTheSessionTimeZone() {
        ledger.capture("payment:1:capture", T0, 49_900, 998);
        DataSource kolkata = ledger.readOnlyDataSource("Asia/Kolkata");
        DataSource honolulu = ledger.readOnlyDataSource("Pacific/Honolulu");

        HistoryDigest inKolkata = new JdbcLedgerAuditor(JdbcClient.create(kolkata)).digestUpTo(Long.MAX_VALUE);
        HistoryDigest inHonolulu = new JdbcLedgerAuditor(JdbcClient.create(honolulu)).digestUpTo(Long.MAX_VALUE);

        assertThat(inKolkata).isEqualTo(inHonolulu).isEqualTo(auditor.digestUpTo(Long.MAX_VALUE));
    }

    @Test
    void settledUpToFindsTheNewestEntryAtOrBeforeTheCutoff() {
        ledger.capture("payment:1:capture", T0, 49_900, 998);
        ledger.capture("payment:2:capture", T0.plusSeconds(3_600), 10_000, 200);

        assertThat(auditor.settledUpTo(T0.minusSeconds(1))).isZero();
        assertThat(auditor.settledUpTo(T0.plusSeconds(1_800))).isEqualTo(ledger.seqOf("payment:1:capture"));
        assertThat(auditor.settledUpTo(T0.plusSeconds(7_200))).isEqualTo(ledger.seqOf("payment:2:capture"));
    }

    // ---- the verifier must not be able to change anything -------------------------------------

    @Test
    void theVerifiersConnectionCannotWrite() {
        JdbcClient readOnly = JdbcClient.create(ledger.readOnlyDataSource());

        assertThatThrownBy(() -> readOnly.sql("DELETE FROM postings").update())
                .hasStackTraceContaining("read-only");
        assertThatThrownBy(() -> readOnly.sql(
                        "INSERT INTO accounts (id, owner_ref, type, created_at) VALUES (gen_random_uuid(), 'x', 'MERCHANT', now())")
                        .update())
                .hasStackTraceContaining("read-only");
    }
}