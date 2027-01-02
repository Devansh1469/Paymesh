package com.paymesh.psp.simulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SettlementWriterTest {

    private static final Instant FROM = Instant.parse("2026-12-31T00:00:00Z");
    private static final Instant TO = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant GENERATED = Instant.parse("2026-12-31T12:00:00Z");

    private static final ProviderEvent CHARGE = new ProviderEvent(
            ProviderEvent.Type.CHARGE, "11111111-1111-1111-1111-111111111111:1", "sim_aaa", 49_900,
            Instant.parse("2026-12-31T09:58:12.123Z"));
    private static final ProviderEvent REFUND = new ProviderEvent(
            ProviderEvent.Type.REFUND, "22222222-2222-2222-2222-222222222222", "simref_bbb", 5_000,
            Instant.parse("2026-12-31T09:59:00Z"));

    /** The documented file format. Keep identical to the sample in the payment service's SettlementParserTest. */
    private static final String GOLDEN = """
            #paymesh-settlement,v1,provider=alpha,from=2026-12-31T00:00:00Z,to=2027-01-01T00:00:00Z,generated=2026-12-31T12:00:00Z
            record_type,merchant_reference,psp_reference,amount_paise,occurred_at
            CHARGE,11111111-1111-1111-1111-111111111111:1,sim_aaa,49900,2026-12-31T09:58:12.123Z
            REFUND,22222222-2222-2222-2222-222222222222,simref_bbb,5000,2026-12-31T09:59:00Z
            END,2,49900,5000
            """;

    private static String write(List<ProviderEvent> events, SettlementFaults faults) {
        return SettlementWriter.write("alpha", FROM, TO, GENERATED, events, faults);
    }

    @Test
    void producesTheDocumentedFormatExactly() {
        assertThat(write(List.of(REFUND, CHARGE), SettlementFaults.NONE)).isEqualTo(GOLDEN);
    }

    @Test
    void rowsAreOrderedByTimeWhateverOrderTheEventsHappenedToBeStoredIn() {
        assertThat(write(List.of(REFUND, CHARGE), SettlementFaults.NONE)).isEqualTo(write(List.of(CHARGE, REFUND), SettlementFaults.NONE));
    }

    @Test
    void anEmptyWindowIsAValidFileWithATrailerOfZeros() {
        assertThat(write(List.of(), SettlementFaults.NONE)).endsWith("END,0,0,0\n");
    }

    @Test
    void theWindowIsHalfOpen() {
        ProviderEvent atFrom = new ProviderEvent(ProviderEvent.Type.CHARGE, "at-from", "sim_1", 100, FROM);
        ProviderEvent atTo = new ProviderEvent(ProviderEvent.Type.CHARGE, "at-to", "sim_2", 100, TO);
        ProviderEvent before = new ProviderEvent(ProviderEvent.Type.CHARGE, "before", "sim_3", 100, FROM.minusMillis(1));

        String file = write(List.of(atFrom, atTo, before), SettlementFaults.NONE);

        assertThat(file).contains("at-from").doesNotContain("at-to").doesNotContain("before");
    }

    @Test
    void aDroppedReferenceIsMissingAndTheTrailerStillAddsUp() {
        String file = write(List.of(CHARGE, REFUND), new SettlementFaults(Set.of(CHARGE.merchantReference()), null, null, false));

        assertThat(file).doesNotContain("sim_aaa").contains("simref_bbb").endsWith("END,1,0,5000\n");
    }

    @Test
    void anOverriddenAmountIsWrittenInsteadOfTheRealOne() {
        String file = write(List.of(CHARGE), new SettlementFaults(null, Map.of(CHARGE.merchantReference(), 49_000L), null, false));

        assertThat(file).contains(",sim_aaa,49000,").doesNotContain("49900").endsWith("END,1,49000,0\n");
    }

    @Test
    void aPhantomIsWrittenAsMoneyWeNeverAskedFor() {
        SettlementFaults faults = new SettlementFaults(null, null,
                List.of(new SettlementFaults.Phantom(ProviderEvent.Type.CHARGE, "ghost-1", null, 777)), false);

        String file = write(List.of(), faults);

        assertThat(file).contains("CHARGE,ghost-1,phantom_ghost-1,777,2026-12-31T00:00:00Z").endsWith("END,1,777,0\n");
    }

    @Test
    void aTruncatedFileLosesItsLastRowAndItsTrailer() {
        String file = write(List.of(CHARGE, REFUND), new SettlementFaults(null, null, null, true));

        assertThat(file).contains("sim_aaa").doesNotContain("simref_bbb").doesNotContain("END,");
    }

    @Test
    void referencesThatCouldBreakTheFileAreRefusedWhereTheyEnter() {
        assertThatThrownBy(() -> new SettlementFaults(Set.of("a,b"), null, null, false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SettlementFaults(Set.of("a\nb"), null, null, false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SettlementFaults(null, Map.of("ok", 0L), null, false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SettlementFaults.Phantom(null, "bad ref", null, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SettlementFaults.Phantom(null, "ok", null, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}