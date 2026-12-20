package com.paymesh.ledger.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.ledger.PostgresTestSupport;
import com.paymesh.ledger.domain.AccountType;
import com.paymesh.ledger.domain.Direction;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired; //automatically inject a dependency into a class.
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient; //Spring's convenient API for executing SQL queries using JDBC.
import org.springframework.transaction.support.TransactionTemplate; //execute multiple database operations inside a single transaction.

/**
 * Talks to the schema with raw SQL on purpose: these guards must hold even if
 * the Java domain layer is bypassed. Data is never cleaned up (the ledger is
 * append-only), so every test uses its own accounts and references.
 */
class SchemaConstraintsTest extends PostgresTestSupport {

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate tx;

    @Test
    void balancedEntryIsAccepted() {
        UUID entryId = postEntry(newAccount(AccountType.PSP_CLEARING), 100, newAccount(AccountType.MERCHANT), 100);

        Long postings = jdbc.sql("SELECT count(*) FROM postings WHERE journal_entry_id = :id")
                .param("id", entryId)
                .query(Long.class)
                .single();
        assertThat(postings).isEqualTo(2L);
    }

    @Test
    void unbalancedEntryIsRejectedAtCommit() {
        UUID debit = newAccount(AccountType.PSP_CLEARING);
        UUID credit = newAccount(AccountType.MERCHANT);

        assertThatThrownBy(() -> postEntry(debit, 100, credit, 90)).hasStackTraceContaining("unbalanced");
    }

    @Test
    void entryWithoutPostingsIsRejectedAtCommit() {
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> insertEntry(UUID.randomUUID(), newReference())))
                .hasStackTraceContaining("at least two postings");
    }

    @Test
    void duplicateReferenceIsRejected() {
        UUID debit = newAccount(AccountType.PSP_CLEARING);
        UUID credit = newAccount(AccountType.MERCHANT);
        String reference = newReference();
        postEntry(reference, debit, 100, credit, 100);

        assertThatThrownBy(() -> postEntry(reference, debit, 100, credit, 100))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void postingsCannotBeUpdated() {
        UUID entryId = postEntry(newAccount(AccountType.PSP_CLEARING), 100, newAccount(AccountType.MERCHANT), 100);

        assertThatThrownBy(() -> jdbc.sql("UPDATE postings SET amount_paise = 1 WHERE journal_entry_id = :id")
                        .param("id", entryId)
                        .update())
                .hasStackTraceContaining("append-only");
    }

    @Test
    void postingsCannotBeDeleted() {
        UUID entryId = postEntry(newAccount(AccountType.PSP_CLEARING), 100, newAccount(AccountType.MERCHANT), 100);

        assertThatThrownBy(() -> jdbc.sql("DELETE FROM postings WHERE journal_entry_id = :id")
                        .param("id", entryId)
                        .update())
                .hasStackTraceContaining("append-only");
    }

    @Test
    void postingsCannotBeTruncated() {
        assertThatThrownBy(() -> jdbc.sql("TRUNCATE postings").update()).hasStackTraceContaining("append-only");
    }

    private UUID postEntry(UUID debitAccount, long debitPaise, UUID creditAccount, long creditPaise) {
        return postEntry(newReference(), debitAccount, debitPaise, creditAccount, creditPaise);
    }

    private UUID postEntry(String reference, UUID debitAccount, long debitPaise, UUID creditAccount, long creditPaise) {
        UUID entryId = UUID.randomUUID();
        tx.executeWithoutResult(status -> {
            insertEntry(entryId, reference);
            insertPosting(entryId, debitAccount, Direction.DEBIT, debitPaise);
            insertPosting(entryId, creditAccount, Direction.CREDIT, creditPaise);
        });
        return entryId;
    }

    private UUID newAccount(AccountType type) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO accounts (id, owner_ref, type, created_at) VALUES (:id, :owner, :type, :at)")
                .param("id", id)
                .param("owner", id.toString())
                .param("type", type.name())
                .param("at", OffsetDateTime.now())
                .update();
        return id;
    }

    private void insertEntry(UUID id, String reference) {
        jdbc.sql("INSERT INTO journal_entries (id, reference, description, created_at) VALUES (:id, :ref, 'test', :at)")
                .param("id", id)
                .param("ref", reference)
                .param("at", OffsetDateTime.now())
                .update();
    }

    private void insertPosting(UUID entryId, UUID accountId, Direction direction, long paise) {
        jdbc.sql("INSERT INTO postings (journal_entry_id, account_id, direction, amount_paise) "
                        + "VALUES (:entry, :account, :direction, :amount)")
                .param("entry", entryId)
                .param("account", accountId)
                .param("direction", direction.name())
                .param("amount", paise)
                .update();
    }

    private static String newReference() {
        return "ref-" + UUID.randomUUID();
    }
}