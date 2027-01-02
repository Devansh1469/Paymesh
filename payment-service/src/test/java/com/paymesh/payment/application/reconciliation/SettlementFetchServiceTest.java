package com.paymesh.payment.application.reconciliation;

import static com.paymesh.payment.SettlementFiles.FROM;
import static com.paymesh.payment.SettlementFiles.TO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.paymesh.common.money.Money;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.application.ConfiguredProviderDirectory;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.reconciliation.SettlementFile;
import com.paymesh.payment.domain.reconciliation.SettlementFormatException;
import com.paymesh.payment.domain.reconciliation.SettlementSource;
import com.paymesh.payment.domain.reconciliation.SettlementSourceException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SettlementFetchServiceTest {

    private final SettlementSource source = mock(SettlementSource.class);
    private final SettlementImportService importer = mock(SettlementImportService.class);
    private final SettlementFetchService service = new SettlementFetchService(
            new ConfiguredProviderDirectory(List.of(ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("r")))), source, importer);

    private static ImportResult imported() {
        Instant at = Instant.parse("2026-12-31T12:00:00Z");
        return new ImportResult(new SettlementFile(UUID.randomUUID(), "alpha", FROM, TO, at, "c".repeat(64), 0,
                Money.ZERO, Money.ZERO, at), true);
    }

    @Test
    void asksTheProviderForTheWindowAndImportsWhatComesBackExpectingThatWindow() {
        ImportResult expected = imported();
        when(source.fetch("alpha", FROM, TO)).thenReturn("the file");
        when(importer.importFile("the file", new ExpectedWindow("alpha", FROM, TO))).thenReturn(expected);

        assertThat(service.fetch("alpha", FROM, TO)).isSameAs(expected);
    }

    @Test
    void aProviderWeDoNotHaveIsNeverAsked() {
        assertThatThrownBy(() -> service.fetch("ghost", FROM, TO)).isInstanceOf(ProviderNotFoundException.class);

        verifyNoInteractions(source, importer);
    }

    @Test
    void aWindowThatEndsBeforeItStartsIsRefusedWithoutAskingTheProvider() {
        assertThatThrownBy(() -> service.fetch("alpha", TO, FROM)).isInstanceOf(SettlementFormatException.class);

        verifyNoInteractions(source, importer);
    }

    @Test
    void aProviderThatCannotDeliverAFileIsReportedAndNothingIsImported() {
        when(source.fetch(eq("alpha"), any(), any())).thenThrow(new SettlementSourceException("the provider's settlement endpoint could not be reached"));

        assertThatThrownBy(() -> service.fetch("alpha", FROM, TO)).isInstanceOf(SettlementSourceException.class);

        verify(source).fetch("alpha", FROM, TO);
        verifyNoInteractions(importer);
    }
}