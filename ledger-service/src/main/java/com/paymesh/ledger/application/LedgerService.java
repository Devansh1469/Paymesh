package com.paymesh.ledger.application;

import com.paymesh.ledger.domain.Account;
import com.paymesh.ledger.domain.AccountRepository;
import com.paymesh.ledger.domain.AccountType;
import com.paymesh.ledger.domain.ConflictException;
import com.paymesh.ledger.domain.JournalEntry;
import com.paymesh.ledger.domain.JournalRepository;
import com.paymesh.ledger.domain.LedgerValidationException;
import com.paymesh.ledger.domain.NotFoundException;
import com.paymesh.ledger.domain.Posting;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service; //tells Spring that this class is a service component, usually responsible for business logic.
import org.springframework.transaction.annotation.Transactional; //@Transactional tells Spring to execute a method within a database transaction.

/** Use cases of the ledger. Each public method is one atomic business operation. */
@Service
public class LedgerService {

    private final AccountRepository accounts;
    private final JournalRepository journal;
    private final Clock clock;

    public LedgerService(AccountRepository accounts, JournalRepository journal, Clock clock) {
        this.accounts = accounts;
        this.journal = journal;
        this.clock = clock;
    }

    @Transactional
    public Account openAccount(String ownerRef, AccountType type) {
        Account account = Account.open(ownerRef, type, clock);
        accounts.insert(account);
        return account;
    }

    @Transactional(readOnly = true)
    public Account getAccount(UUID id) {
        return accounts.findById(id).orElseThrow(() -> new NotFoundException("account " + id + " not found"));
    }

    @Transactional(readOnly = true)
    public JournalEntry getEntry(String reference) {
        return journal.findByReference(reference)
                .orElseThrow(() -> new NotFoundException("entry '" + reference + "' not found"));
    }

    /**
     * Idempotent on the reference. The first call records the entry. A repeat with the same
     * postings returns the original untouched; a repeat with different postings is a conflict.
     * The append is a single INSERT ... ON CONFLICT DO NOTHING, so concurrent duplicates
     * resolve in the database rather than in application code.
     */
    @Transactional
    public PostingResult post(PostEntryCommand command) {
        JournalEntry candidate = JournalEntry.create(
                command.reference(), command.description(), command.postings(), clock);
        requireKnownAccounts(candidate);

        if (journal.append(candidate)) {
            return new PostingResult(candidate, true);
        }
        JournalEntry existing = journal.findByReference(candidate.reference())
                .orElseThrow(() -> new IllegalStateException(
                        "reference reported as used but not found: " + candidate.reference()));
        if (!existing.hasSamePostingsAs(candidate)) {
            throw new ConflictException(
                    "reference '%s' was already used for a different entry".formatted(candidate.reference()));
        }
        return new PostingResult(existing, false);
    }

    /**
     * Balance as of a point in time, or now when {@code asOf} is null. Time is the app clock at
     * write time, so an entry still in flight when the query runs may not be counted.
     */
    @Transactional(readOnly = true)
    public Balance balance(UUID accountId, Instant asOf) {
        Account account = getAccount(accountId);
        Instant at = asOf != null ? asOf : clock.instant();
        JournalRepository.Totals totals = journal.totals(accountId, at);
        return new Balance(accountId, account.balance(totals.debits(), totals.credits()), at);
    }

    @Transactional(readOnly = true)
    public Account findAccount(String ownerRef, AccountType type) {
        return accounts.findByOwnerAndType(ownerRef, type).orElseThrow(
                () -> new NotFoundException("%s account for owner '%s' not found".formatted(type, ownerRef)));
    }

    private void requireKnownAccounts(JournalEntry entry) {
        Set<UUID> wanted = entry.postings().stream().map(Posting::accountId).collect(Collectors.toSet());
        Set<UUID> missing = new HashSet<>(wanted);
        missing.removeAll(accounts.findExistingIds(wanted));
        if (!missing.isEmpty()) {
            throw new LedgerValidationException("unknown account(s): " + missing);
        }
    }
}