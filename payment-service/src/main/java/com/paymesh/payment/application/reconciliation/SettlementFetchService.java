package com.paymesh.payment.application.reconciliation;

import com.paymesh.payment.domain.provider.ProviderDirectory;
import com.paymesh.payment.domain.reconciliation.SettlementFormatException;
import com.paymesh.payment.domain.reconciliation.SettlementSource;
import java.time.Instant;
import org.springframework.stereotype.Service;

/** Asks a provider for its settlement file, and imports it through the same strict path as an uploaded one. */
@Service
public class SettlementFetchService {

    private final ProviderDirectory providers;
    private final SettlementSource source;
    private final SettlementImportService importer;

    public SettlementFetchService(ProviderDirectory providers, SettlementSource source, SettlementImportService importer) {
        this.providers = providers;
        this.source = source;
        this.importer = importer;
    }

    public ImportResult fetch(String provider, Instant from, Instant to) {
        if (providers.find(provider).isEmpty()) {
            throw new ProviderNotFoundException(provider);
        }
        if (!to.isAfter(from)) {
            throw SettlementFormatException.of("'to' must be after 'from'");
        }
        String content = source.fetch(provider, from, to);
        return importer.importFile(content, new ExpectedWindow(provider, from, to));
    }
}