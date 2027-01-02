package com.paymesh.payment.application.reconciliation;

import com.paymesh.payment.domain.provider.ProviderDirectory;
import com.paymesh.payment.domain.reconciliation.ParsedSettlement;
import com.paymesh.payment.domain.reconciliation.SettlementFile;
import com.paymesh.payment.domain.reconciliation.SettlementFileRepository;
import com.paymesh.payment.domain.reconciliation.SettlementFileRepository.StoredFile;
import com.paymesh.payment.domain.reconciliation.SettlementFormatException;
import com.paymesh.payment.domain.reconciliation.SettlementParser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Imports a provider's settlement file, all or nothing, and at most once: the same bytes imported again are
 * recognised by their checksum and change nothing, even when two requests arrive at the same moment.
 */
@Service
public class SettlementImportService {

    private final SettlementFileRepository files;
    private final ProviderDirectory providers;
    private final SettlementMetrics metrics;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final SettlementParser parser = new SettlementParser();

    public SettlementImportService(
            SettlementFileRepository files,
            ProviderDirectory providers,
            SettlementMetrics metrics,
            TransactionTemplate tx,
            Clock clock) {
        this.files = files;
        this.providers = providers;
        this.metrics = metrics;
        this.tx = tx;
        this.clock = clock;
    }

    public ImportResult importFile(String content) {
        return importFile(content, null);
    }

    /** @param expected what was asked for, or null for a file someone sent us; a file for anything else is refused */
    public ImportResult importFile(String content, ExpectedWindow expected) {
        ParsedSettlement parsed = parseAndCheck(content, expected);
        String checksum = sha256(content);

        StoredFile stored = tx.execute(status -> files.store(parsed, checksum, UUID.randomUUID(), clock.instant()));
        if (stored.created()) {
            metrics.imported();
        } else {
            metrics.duplicate();
        }
        return new ImportResult(stored.file(), stored.created());
    }

    public SettlementFile get(UUID id) {
        return files.findById(id).orElseThrow(() -> new SettlementNotFoundException(id));
    }

    public List<SettlementFile> list(String provider, int limit) {
        return files.list(provider, Math.max(1, Math.min(limit, 200)));
    }

    private ParsedSettlement parseAndCheck(String content, ExpectedWindow expected) {
        try {
            ParsedSettlement parsed = parser.parse(content);
            if (providers.find(parsed.provider()).isEmpty()) {
                throw SettlementFormatException.of("provider '%s' is not one of ours".formatted(parsed.provider()));
            }
            if (expected != null && !(parsed.provider().equals(expected.provider())
                    && parsed.windowFrom().equals(expected.from())
                    && parsed.windowTo().equals(expected.to()))) {
                throw SettlementFormatException.of("the file is for %s from %s to %s, but %s from %s to %s was requested".formatted(
                        parsed.provider(), parsed.windowFrom(), parsed.windowTo(), expected.provider(), expected.from(), expected.to()));
            }
            return parsed;
        } catch (SettlementFormatException e) {
            metrics.rejected();
            throw e;
        }
    }

    private static String sha256(String content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is guaranteed by the JDK", e);
        }
    }
}