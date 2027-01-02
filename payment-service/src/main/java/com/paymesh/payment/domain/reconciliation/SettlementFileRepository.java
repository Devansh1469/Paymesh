package com.paymesh.payment.domain.reconciliation;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Port for settlement storage. There is deliberately no update or delete: the files are evidence. */
public interface SettlementFileRepository {

    /** @param created false if the provider had already imported a file with this checksum; nothing was written */
    record StoredFile(SettlementFile file, boolean created) {}

    /**
     * Stores the file and all its lines, or returns the file already stored with the same checksum for this
     * provider. Must be called inside a transaction, so a failure part-way leaves nothing behind.
     */
    StoredFile store(ParsedSettlement parsed, String checksum, UUID id, Instant now);

    Optional<SettlementFile> findById(UUID id);

    /** Newest first. @param provider null for every provider */
    List<SettlementFile> list(String provider, int limit);

    /** In the order the provider says they happened. */
    List<SettlementLine> lines(UUID fileId);
}