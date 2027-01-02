package com.paymesh.payment.domain.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import java.time.Instant;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SettlementParserTest {

    /** The documented file format. Keep identical to the golden sample in the simulator's SettlementWriterTest. */
    private static final String GOLDEN = """
            #paymesh-settlement,v1,provider=alpha,from=2026-12-31T00:00:00Z,to=2027-01-01T00:00:00Z,generated=2026-12-31T12:00:00Z
            record_type,merchant_reference,psp_reference,amount_paise,occurred_at
            CHARGE,11111111-1111-1111-1111-111111111111:1,sim_aaa,49900,2026-12-31T09:58:12.123Z
            REFUND,22222222-2222-2222-2222-222222222222,simref_bbb,5000,2026-12-31T09:59:00Z
            END,2,49900,5000
            """;

    private static final String HEADER = "#paymesh-settlement,v1,provider=alpha,from=2026-12-31T00:00:00Z,to=2027-01-01T00:00:00Z,generated=2026-12-31T12:00:00Z\n";
    private static final String COLUMNS = "record_type,merchant_reference,psp_reference,amount_paise,occurred_at\n";

    private final SettlementParser parser = new SettlementParser();

    private static String rejects(String content) {
        try {
            new SettlementParser().parse(content);
        } catch (SettlementFormatException e) {
            return String.join("\n", e.problems()) + (e.omitted() > 0 ? "\n(+" + e.omitted() + " more)" : "");
        }
        throw new AssertionError("the file was accepted but should have been rejected:\n" + content);
    }

    private static String file(String... rows) {
        return HEADER + COLUMNS + String.join("\n", rows) + "\n";
    }

    // ---- what is accepted ---------------------------------------------------------------------

    @Test
    void parsesTheDocumentedSample() {
        ParsedSettlement parsed = parser.parse(GOLDEN);

        assertThat(parsed.provider()).isEqualTo("alpha");
        assertThat(parsed.windowFrom()).isEqualTo(Instant.parse("2026-12-31T00:00:00Z"));
        assertThat(parsed.windowTo()).isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
        assertThat(parsed.generatedAt()).isEqualTo(Instant.parse("2026-12-31T12:00:00Z"));
        assertThat(parsed.lines()).containsExactly(
                new SettlementLine(SettlementRecordType.CHARGE, "11111111-1111-1111-1111-111111111111:1", "sim_aaa",
                        Money.ofPaise(49_900), Instant.parse("2026-12-31T09:58:12.123Z")),
                new SettlementLine(SettlementRecordType.REFUND, "22222222-2222-2222-2222-222222222222", "simref_bbb",
                        Money.ofPaise(5_000), Instant.parse("2026-12-31T09:59:00Z")));
        assertThat(parsed.chargeTotal()).isEqualTo(Money.ofPaise(49_900));
        assertThat(parsed.refundTotal()).isEqualTo(Money.ofPaise(5_000));
    }

    @Test
    void acceptsAFileWithNoRows() {
        assertThat(parser.parse(file() .replace("\n\n", "\n") + "END,0,0,0\n").lines()).isEmpty();
    }

    @Test
    void acceptsWindowsLineEndingsAndAMissingFinalNewline() {
        String windows = GOLDEN.replace("\n", "\r\n");
        String noFinalNewline = GOLDEN.stripTrailing();

        assertThat(parser.parse(windows).lines()).hasSize(2);
        assertThat(parser.parse(noFinalNewline).lines()).hasSize(2);
    }

    @Test
    void aRowAtTheStartOfTheWindowIsInAndOneAtTheEndIsOut() {
        assertThat(parser.parse(file("CHARGE,a:1,sim_1,100,2026-12-31T00:00:00Z", "END,1,100,0")).lines()).hasSize(1);
        assertThat(rejects(file("CHARGE,a:1,sim_1,100,2027-01-01T00:00:00Z", "END,1,100,0"))).contains("outside the file's own window");
    }

    // ---- the file as a whole ------------------------------------------------------------------

    @Test
    void anEmptyOrBlankFileIsRejected() {
        assertThat(rejects("")).contains("empty");
        assertThat(rejects("   \n  \n")).contains("empty");
        assertThatThrownBy(() -> parser.parse(null)).isInstanceOf(SettlementFormatException.class);
    }

    @Test
    void aFileThatIsTooLargeIsRejectedBeforeAnythingElseIsLookedAt() {
        assertThat(rejects("x".repeat(SettlementParser.MAX_CHARACTERS + 1))).contains("larger than");
    }

    @Test
    void aFileWithoutATrailerIsTruncated() {
        assertThat(rejects(file("CHARGE,a:1,sim_1,100,2026-12-31T10:00:00Z"))).contains("truncated").contains("END trailer");
    }

    @Test
    void aTrailerThatDisagreesWithTheRowsIsReportedForEachDisagreement() {
        String rows = "CHARGE,a:1,sim_1,100,2026-12-31T10:00:00Z\nREFUND,r-1,simref_1,40,2026-12-31T10:01:00Z\n";

        assertThat(rejects(HEADER + COLUMNS + rows + "END,3,100,40\n")).contains("says 3 rows but the file has 2");
        assertThat(rejects(HEADER + COLUMNS + rows + "END,2,999,40\n")).contains("charges total 999 paise but the rows add up to 100");
        assertThat(rejects(HEADER + COLUMNS + rows + "END,2,100,41\n")).contains("refunds total 41 paise but the rows add up to 40");
    }

    @ParameterizedTest
    @ValueSource(strings = {"END", "END,2", "END,2,100", "END,2,100,40,9", "END,two,100,40", "END,02,100,40", "END,2,-1,40", "END,2,1.5,40"})
    void aMalformedTrailerIsRejected(String trailer) {
        String rows = "CHARGE,a:1,sim_1,100,2026-12-31T10:00:00Z\nREFUND,r-1,simref_1,40,2026-12-31T10:01:00Z\n";

        assertThat(rejects(HEADER + COLUMNS + rows + trailer + "\n")).contains("END trailer");
    }

    @Test
    void anythingAfterTheTrailerIsRejected() {
        assertThat(rejects(GOLDEN + "CHARGE,late:1,sim_9,100,2026-12-31T10:00:00Z\n")).contains("line 6").contains("after the END trailer");
    }

    // ---- the header ---------------------------------------------------------------------------

    @Test
    void aFileThatIsNotOursIsRejected() {
        assertThat(rejects("hello,world\nthis,is,not,it\n")).contains("not a Paymesh settlement file");
        assertThat(rejects("#paymesh-settlement,v1,provider=alpha\n" + COLUMNS)).contains("not a Paymesh settlement file");
    }

    @Test
    void aFileWithOnlyOneLineHasNoHeader() {
        assertThat(rejects(HEADER)).contains("no header");
    }

    @Test
    void anotherVersionIsRefusedRatherThanGuessedAt() {
        assertThat(rejects(GOLDEN.replace(",v1,", ",v2,"))).contains("unsupported version 'v2'");
    }

    @ParameterizedTest
    @ValueSource(strings = {"provider=Alpha", "provider=al pha", "provider=", "provider=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "vendor=alpha"})
    void aBadProviderIsRejected(String field) {
        assertThat(rejects(GOLDEN.replace("provider=alpha", field))).containsAnyOf("provider must be", "'provider=' is missing");
    }

    @Test
    void aBadWindowIsRejected() {
        assertThat(rejects(GOLDEN.replace("from=2026-12-31T00:00:00Z", "from=yesterday"))).contains("from is not an ISO-8601 instant");
        assertThat(rejects(GOLDEN.replace("to=2027-01-01T00:00:00Z", "to=2026-12-30T00:00:00Z"))).contains("must end after it starts");
        assertThat(rejects(GOLDEN.replace("to=2027-01-01T00:00:00Z", "to=2027-03-01T00:00:00Z"))).contains("longer than 31 days");
    }

    @Test
    void theColumnHeaderMustBeExact() {
        assertThat(rejects(GOLDEN.replace("amount_paise", "amount"))).contains("line 2").contains("column header");
    }

    // ---- the rows -----------------------------------------------------------------------------

    @Test
    void aRowWithTheWrongNumberOfFieldsIsRejectedWithItsLineNumber() {
        assertThat(rejects(file("CHARGE,a:1,sim_1,100", "END,1,100,0"))).contains("line 3: expected 5 fields but found 4");
        assertThat(rejects(file("CHARGE,a:1,sim_1,100,2026-12-31T10:00:00Z,extra", "END,1,100,0"))).contains("found 6");
    }

    @Test
    void aBlankLineInTheMiddleIsRejected() {
        assertThat(rejects(file("CHARGE,a:1,sim_1,100,2026-12-31T10:00:00Z", "", "END,1,100,0"))).contains("line 4").contains("found 1");
    }

    @Test
    void anUnknownRecordTypeIsRejected() {
        assertThat(rejects(file("CHARGEBACK,a:1,sim_1,100,2026-12-31T10:00:00Z", "END,1,100,0"))).contains("record_type must be CHARGE or REFUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"has space", "has;semicolon", "quote\"d", "emoji-💥", "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"})
    void aReferenceThatCouldBeAnythingButPlainIsRejected(String reference) {
        assertThat(rejects(file("CHARGE," + reference + ",sim_1,100,2026-12-31T10:00:00Z", "END,1,100,0"))).contains("merchant_reference must be");
        assertThat(rejects(file("CHARGE,a:1," + reference + ",100,2026-12-31T10:00:00Z", "END,1,100,0"))).contains("psp_reference must be");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "+5", "12.5", "1e3", "007", "abc", "", "99999999999999999999", "1,000"})
    void anAmountThatIsNotAPositiveWholeNumberOfPaiseIsRejected(String amount) {
        // "1,000" splits into an extra field, so it is rejected for that instead; every other case is the amount itself.
        String problem = rejects(file("CHARGE,a:1,sim_1," + amount + ",2026-12-31T10:00:00Z", "END,1,100,0"));

        assertThat(problem).containsAnyOf("amount_paise must be", "expected 5 fields");
    }

    @ParameterizedTest
    @ValueSource(strings = {"yesterday", "2026-12-31", "2026-12-31 10:00:00", "2026-12-31T10:00:00", "", "1767261600"})
    void aTimeThatIsNotAnIsoInstantIsRejected(String time) {
        assertThat(rejects(file("CHARGE,a:1,sim_1,100," + time, "END,1,100,0"))).contains("occurred_at is not an ISO-8601 instant");
    }

    @Test
    void aTimeBeforeTheWindowIsRejected() {
        assertThat(rejects(file("CHARGE,a:1,sim_1,100,2026-12-30T23:59:59Z", "END,1,100,0"))).contains("outside the file's own window");
    }

    @Test
    void theSameReferenceTwiceInAFileIsRejectedButTheSameReferenceAsAChargeAndARefundIsFine() {
        assertThat(rejects(file("CHARGE,a:1,sim_1,100,2026-12-31T10:00:00Z", "CHARGE,a:1,sim_2,100,2026-12-31T10:01:00Z", "END,2,200,0")))
                .contains("line 4").contains("duplicate CHARGE for reference a:1");
        assertThat(parser.parse(file("CHARGE,same,sim_1,100,2026-12-31T10:00:00Z", "REFUND,same,simref_1,40,2026-12-31T10:01:00Z", "END,2,100,40")).lines())
                .hasSize(2);
    }

    @Test
    void everyProblemInARowIsReportedTogether() {
        String problems = rejects(file("BOGUS,bad ref,bad ref,0,nonsense", "END,1,0,0"));

        assertThat(problems).contains("record_type").contains("merchant_reference").contains("psp_reference")
                .contains("amount_paise").contains("occurred_at");
    }

    @Test
    void whenRowsAreBadTheTrailerIsNotAlsoReportedBecauseItMeansNothingThen() {
        String problems = rejects(file("CHARGE,a:1,sim_1,0,2026-12-31T10:00:00Z", "END,1,100,0"));

        assertThat(problems).contains("amount_paise").doesNotContain("END trailer");
    }

    @Test
    void onlyTheFirstTwentyProblemsAreListedAndTheRestAreCounted() {
        String bad = IntStream.range(0, 30).mapToObj(i -> "CHARGE,a:" + i + ",sim_" + i + ",0,2026-12-31T10:00:00Z").collect(Collectors.joining("\n"));

        String problems = rejects(file(bad, "END,30,0,0"));

        assertThat(problems.lines().filter(line -> line.startsWith("line ")).count()).isEqualTo(20);
        assertThat(problems).contains("(+10 more)");
    }

    @Test
    void aFileWithTooManyRowsIsRejectedRatherThanHeldInMemory() {
        String row = "CHARGE,a:%d,sim_%d,1,2026-12-31T10:00:00Z";
        String rows = IntStream.rangeClosed(1, SettlementParser.MAX_DATA_ROWS + 1)
                .mapToObj(i -> row.formatted(i, i)).collect(Collectors.joining("\n"));

        assertThat(rejects(file(rows))).contains("more than " + SettlementParser.MAX_DATA_ROWS + " data rows");
    }

    @Test
    void aFileAtTheRowLimitIsAccepted() {
        String rows = IntStream.rangeClosed(1, 2_000)
                .mapToObj(i -> "CHARGE,a:" + i + ",sim_" + i + ",1,2026-12-31T10:00:00Z").collect(Collectors.joining("\n"));

        assertThat(parser.parse(file(rows, "END,2000,2000,0")).lines()).hasSize(2_000);
    }

    @Test
    void totalsThatWouldOverflowAreRejected() {
        String huge = "CHARGE,a:1,sim_1,900000000000000000,2026-12-31T10:00:00Z\n".repeat(0)
                + String.join("\n", IntStream.range(0, 11).mapToObj(i -> "CHARGE,a:" + i + ",sim_" + i + ",900000000000000000,2026-12-31T10:00:00Z").toList());

        assertThat(rejects(file(huge, "END,11,0,0"))).contains("64-bit");
    }
}