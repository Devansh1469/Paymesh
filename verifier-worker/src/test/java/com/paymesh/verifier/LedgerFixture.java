package com.paymesh.verifier;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A private ledger database per test, built from the ledger's real migrations. The verifier checks
 * the whole database, so tests cannot share one: a test that tampers would break every other.
 * Tampering is done as a superuser with the ledger's own guards switched off, which is exactly
 * the situation the verifier exists for.
 */
public final class LedgerFixture implements AutoCloseable {

    private final String jdbcUrl;
    private final DriverManagerDataSource adminSource;
    private final JdbcClient admin;
    private final TransactionTemplate tx;
    private final List<HikariDataSource> pools = new ArrayList<>();
    private final UUID clearing = UUID.randomUUID();
    private final UUID merchant = UUID.randomUUID();
    private final UUID platformFee = UUID.randomUUID();

    private LedgerFixture(String jdbcUrl) {
        this.jdbcUrl = jdbcUrl;
        this.adminSource = new DriverManagerDataSource(jdbcUrl, user(), password());
        this.admin = JdbcClient.create(adminSource);
        this.tx = new TransactionTemplate(new DataSourceTransactionManager(adminSource));
        account(clearing, "PSP_CLEARING");
        account(merchant, "MERCHANT");
        account(platformFee, "PLATFORM_FEE");
    }

    public static LedgerFixture create() {
        String database = "ledger_" + UUID.randomUUID().toString().replace("-", "");
        var server = new DriverManagerDataSource(TestPostgres.CONTAINER.getJdbcUrl(), user(), password());
        JdbcClient.create(server).sql("CREATE DATABASE " + database).update();
        String url = TestPostgres.CONTAINER.getJdbcUrl()
                .replace("/" + TestPostgres.CONTAINER.getDatabaseName(), "/" + database);
        Flyway.configure().dataSource(url, user(), password()).locations("classpath:ledger-schema").load().migrate();
        return new LedgerFixture(url);
    }

    public static String user() {
        return TestPostgres.CONTAINER.getUsername();
    }

    public static String password() {
        return TestPostgres.CONTAINER.getPassword();
    }

    public String jdbcUrl() {
        return jdbcUrl;
    }

    /** What the verifier itself uses: read-only for the whole session. */
    public DataSource readOnlyDataSource() {
        return readOnlyDataSource("UTC");
    }

    public DataSource readOnlyDataSource(String timeZone) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl);
        config.setUsername(user());
        config.setPassword(password());
        config.setMaximumPoolSize(2);
        config.setReadOnly(true);
        config.setConnectionInitSql("SET SESSION CHARACTERISTICS AS TRANSACTION READ ONLY; SET TIME ZONE '" + timeZone + "'");
        HikariDataSource pool = new HikariDataSource(config);
        pools.add(pool);
        return pool;
    }

    // ---- honest data -------------------------------------------------------------------------

    /** A captured payment as the ledger books it: debit provider clearing, credit merchant and platform fee. */
    public void capture(String reference, Instant createdAt, long gross, long fee) {
        tx.executeWithoutResult(status -> {
            UUID entry = UUID.randomUUID();
            admin.sql("INSERT INTO journal_entries (id, reference, description, created_at) VALUES (:id, :ref, 'fixture', :at)")
                    .param("id", entry)
                    .param("ref", reference)
                    .param("at", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC))
                    .update();
            posting(entry, clearing, "DEBIT", gross);
            posting(entry, merchant, "CREDIT", gross - fee);
            posting(entry, platformFee, "CREDIT", fee);
        });
    }

    public long seqOf(String reference) {
        return admin.sql("SELECT seq FROM journal_entries WHERE reference = :ref")
                .param("ref", reference)
                .query(Long.class)
                .single();
    }

    // ---- tampering, with the ledger's own guards switched off --------------------------------

    /** Edits the first {@code postings} postings of an entry by {@code delta} paise each. */
    public void adjustPostings(String reference, int postings, long delta) {
        withUserTriggersOff(() -> admin.sql("""
                        UPDATE postings SET amount_paise = amount_paise + :delta
                         WHERE id IN (SELECT p.id FROM postings p
                                        JOIN journal_entries e ON e.id = p.journal_entry_id
                                       WHERE e.reference = :ref ORDER BY p.id LIMIT :n)
                        """)
                .param("delta", delta)
                .param("ref", reference)
                .param("n", postings)
                .update());
    }

    /** Removes the last {@code count} postings of an entry. */
    public void removePostings(String reference, int count) {
        withUserTriggersOff(() -> admin.sql("""
                        DELETE FROM postings
                         WHERE id IN (SELECT p.id FROM postings p
                                        JOIN journal_entries e ON e.id = p.journal_entry_id
                                       WHERE e.reference = :ref ORDER BY p.id DESC LIMIT :n)
                        """)
                .param("ref", reference)
                .param("n", count)
                .update());
    }

    public void deleteEntry(String reference) {
        withUserTriggersOff(() -> {
            admin.sql("DELETE FROM postings WHERE journal_entry_id IN (SELECT id FROM journal_entries WHERE reference = :ref)")
                    .param("ref", reference)
                    .update();
            admin.sql("DELETE FROM journal_entries WHERE reference = :ref").param("ref", reference).update();
        });
    }

    /** A posting that points at an entry that does not exist. Needs the foreign-key checks off, so a superuser. */
    public void addOrphanPosting() {
        admin.sql("ALTER TABLE postings DISABLE TRIGGER ALL").update();
        try {
            admin.sql("INSERT INTO postings (journal_entry_id, account_id, direction, amount_paise) VALUES (:e, :a, 'DEBIT', 10)")
                    .param("e", UUID.randomUUID())
                    .param("a", clearing)
                    .update();
        } finally {
            admin.sql("ALTER TABLE postings ENABLE TRIGGER ALL").update();
        }
    }

    /** Drops the positive-amount rule, then writes a zero amount. */
    public void breakAmountRule(String reference) {
        admin.sql("ALTER TABLE postings DROP CONSTRAINT postings_amount_positive").update();
        adjustFirstPostingTo(reference, 0);
    }

    private void adjustFirstPostingTo(String reference, long amount) {
        withUserTriggersOff(() -> admin.sql("""
                        UPDATE postings SET amount_paise = :amount
                         WHERE id = (SELECT p.id FROM postings p
                                       JOIN journal_entries e ON e.id = p.journal_entry_id
                                      WHERE e.reference = :ref ORDER BY p.id LIMIT 1)
                        """)
                .param("amount", amount)
                .param("ref", reference)
                .update());
    }

    private void withUserTriggersOff(Runnable action) {
        admin.sql("ALTER TABLE postings DISABLE TRIGGER USER").update();
        admin.sql("ALTER TABLE journal_entries DISABLE TRIGGER USER").update();
        try {
            action.run();
        } finally {
            admin.sql("ALTER TABLE postings ENABLE TRIGGER USER").update();
            admin.sql("ALTER TABLE journal_entries ENABLE TRIGGER USER").update();
        }
    }

    private void account(UUID id, String type) {
        admin.sql("INSERT INTO accounts (id, owner_ref, type, created_at) VALUES (:id, :owner, :type, :at)")
                .param("id", id)
                .param("owner", id.toString())
                .param("type", type)
                .param("at", OffsetDateTime.now())
                .update();
    }

    private void posting(UUID entry, UUID account, String direction, long amount) {
        if (amount == 0) {
            return;
        }
        admin.sql("INSERT INTO postings (journal_entry_id, account_id, direction, amount_paise) VALUES (:e, :a, :d, :amount)")
                .param("e", entry)
                .param("a", account)
                .param("d", direction)
                .param("amount", amount)
                .update();
    }

    @Override
    public void close() {
        pools.forEach(HikariDataSource::close);
    }
}