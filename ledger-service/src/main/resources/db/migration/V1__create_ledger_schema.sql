-- Ledger schema. Invariants enforced here, not only in Java:
--   1. journal_entries and postings are append-only.
--   2. A committed entry has at least two postings and sum(debits) = sum(credits).
--   3. Amounts are positive integer paise; direction carries the sign.

CREATE TABLE accounts (
    id         UUID        PRIMARY KEY,
    owner_ref  VARCHAR(64) NOT NULL,
    type       VARCHAR(32) NOT NULL,
    currency   CHAR(3)     NOT NULL DEFAULT 'INR',
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT accounts_type_valid CHECK (type IN ('CUSTOMER', 'MERCHANT', 'PLATFORM_FEE', 'PSP_CLEARING')),
    CONSTRAINT accounts_single_currency CHECK (currency = 'INR'),
    -- One account per owner per type, e.g. one MERCHANT account per merchant.
    CONSTRAINT accounts_owner_type_unique UNIQUE (owner_ref, type)
);

CREATE TABLE journal_entries (
    id          UUID         PRIMARY KEY,
    -- Allocation order, not commit order: consumers must tolerate small ordering gaps as Sequence values are not rolled back when a transaction fails or rolls back.
    seq         BIGINT       GENERATED ALWAYS AS IDENTITY UNIQUE,
    -- Caller-supplied idempotency key, e.g. 'payment:<id>:capture'.
    reference   VARCHAR(128) NOT NULL UNIQUE,
    description VARCHAR(255) NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL
);

CREATE TABLE postings (
    id               BIGINT     GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    journal_entry_id UUID       NOT NULL REFERENCES journal_entries (id),
    account_id       UUID       NOT NULL REFERENCES accounts (id),
    direction        VARCHAR(6) NOT NULL,
    amount_paise     BIGINT     NOT NULL,
    CONSTRAINT postings_direction_valid CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT postings_amount_positive CHECK (amount_paise > 0)
);

CREATE INDEX postings_account_idx ON postings (account_id);
CREATE INDEX postings_entry_idx ON postings (journal_entry_id);

-- Balance guards. Constraint triggers are DEFERRED(postpone the validation until the transaction commits) so they run at COMMIT, after every posting of the entry has been inserted.

CREATE FUNCTION assert_entry_balanced() RETURNS trigger AS $$
DECLARE
    imbalance BIGINT;
BEGIN
    SELECT COALESCE(SUM(CASE direction WHEN 'DEBIT' THEN amount_paise ELSE -amount_paise END), 0)
      INTO imbalance
      FROM postings
     WHERE journal_entry_id = NEW.journal_entry_id;

    IF imbalance <> 0 THEN
        RAISE EXCEPTION 'journal entry % is unbalanced by % paise', NEW.journal_entry_id, imbalance
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER postings_balanced
    AFTER INSERT ON postings
    DEFERRABLE INITIALLY DEFERRED --waits till commit 
    FOR EACH ROW EXECUTE FUNCTION assert_entry_balanced();

CREATE FUNCTION assert_entry_has_postings() RETURNS trigger AS $$
BEGIN
    IF (SELECT COUNT(*) FROM postings WHERE journal_entry_id = NEW.id) < 2 THEN
        RAISE EXCEPTION 'journal entry % needs at least two postings', NEW.id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER entries_have_postings
    AFTER INSERT ON journal_entries
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION assert_entry_has_postings();

-- Append-only guard. Corrections are made with new reversing entries.
CREATE FUNCTION reject_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% on % is not allowed: the ledger is append-only', TG_OP, TG_TABLE_NAME --Operation that triggered the function, Name of the table on which the operation occurred
        USING ERRCODE = 'restrict_violation';
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER journal_entries_append_only
    BEFORE UPDATE OR DELETE ON journal_entries
    FOR EACH ROW EXECUTE FUNCTION reject_mutation();

CREATE TRIGGER postings_append_only
    BEFORE UPDATE OR DELETE ON postings
    FOR EACH ROW EXECUTE FUNCTION reject_mutation();

CREATE TRIGGER journal_entries_no_truncate
    BEFORE TRUNCATE ON journal_entries
    FOR EACH STATEMENT EXECUTE FUNCTION reject_mutation();

CREATE TRIGGER postings_no_truncate
    BEFORE TRUNCATE ON postings
    FOR EACH STATEMENT EXECUTE FUNCTION reject_mutation();