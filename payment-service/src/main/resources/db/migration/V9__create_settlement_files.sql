-- Provider settlement files. These are evidence of what a provider says happened, so once stored they are
-- never edited: the tables reject UPDATE, DELETE and TRUNCATE, like the ledger.

CREATE TABLE settlement_files (
    id                 UUID        PRIMARY KEY,
    provider           VARCHAR(32) NOT NULL,
    window_from        TIMESTAMPTZ NOT NULL,
    window_to          TIMESTAMPTZ NOT NULL,
    generated_at       TIMESTAMPTZ NOT NULL,
    -- SHA-256 of the exact bytes imported, so the same file imported twice is recognised.
    checksum           CHAR(64)    NOT NULL,
    line_count         INT         NOT NULL,
    charge_total_paise BIGINT      NOT NULL,
    refund_total_paise BIGINT      NOT NULL,
    imported_at        TIMESTAMPTZ NOT NULL,
    CONSTRAINT settlement_files_window_valid CHECK (window_to > window_from),
    CONSTRAINT settlement_files_totals_not_negative CHECK (
        line_count >= 0 AND charge_total_paise >= 0 AND refund_total_paise >= 0),
    CONSTRAINT settlement_files_checksum_unique UNIQUE (provider, checksum)
);

CREATE INDEX settlement_files_provider_idx ON settlement_files (provider, imported_at DESC);

CREATE TABLE settlement_lines (
    id                 BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    file_id            UUID         NOT NULL REFERENCES settlement_files (id),
    record_type        VARCHAR(8)   NOT NULL,
    -- Our reference: <paymentId>:<attempt> for a charge, the refund id for a refund. The provider echoes it.
    merchant_reference VARCHAR(128) NOT NULL,
    psp_reference      VARCHAR(128) NOT NULL,
    amount_paise       BIGINT       NOT NULL,
    occurred_at        TIMESTAMPTZ  NOT NULL,
    CONSTRAINT settlement_lines_type_valid CHECK (record_type IN ('CHARGE', 'REFUND')),
    CONSTRAINT settlement_lines_amount_positive CHECK (amount_paise > 0),
    -- A provider that lists the same charge twice would be double-counted, so a file cannot.
    CONSTRAINT settlement_lines_reference_unique UNIQUE (file_id, record_type, merchant_reference)
);

CREATE INDEX settlement_lines_reference_idx ON settlement_lines (merchant_reference);

CREATE FUNCTION reject_settlement_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% on % is not allowed: settlement data is evidence and is never edited', TG_OP, TG_TABLE_NAME
        USING ERRCODE = 'restrict_violation';
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER settlement_files_immutable
    BEFORE UPDATE OR DELETE ON settlement_files
    FOR EACH ROW EXECUTE FUNCTION reject_settlement_mutation();

CREATE TRIGGER settlement_lines_immutable
    BEFORE UPDATE OR DELETE ON settlement_lines
    FOR EACH ROW EXECUTE FUNCTION reject_settlement_mutation();

CREATE TRIGGER settlement_files_no_truncate
    BEFORE TRUNCATE ON settlement_files
    FOR EACH STATEMENT EXECUTE FUNCTION reject_settlement_mutation();

CREATE TRIGGER settlement_lines_no_truncate
    BEFORE TRUNCATE ON settlement_lines
    FOR EACH STATEMENT EXECUTE FUNCTION reject_settlement_mutation();