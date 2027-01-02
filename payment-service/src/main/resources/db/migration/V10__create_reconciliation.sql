-- A break is one disagreement between a provider's settlement file, our records and the ledger. Breaks have a
-- lifecycle (OPEN -> RESOLVED or CLEARED), so they are mutable; runs and reversals are an audit trail and are not.

CREATE TABLE reconciliation_breaks (
    id              UUID         PRIMARY KEY,
    break_key       VARCHAR(300) NOT NULL UNIQUE,
    provider        VARCHAR(32)  NOT NULL,
    subject         VARCHAR(8)   NOT NULL,
    type            VARCHAR(32)  NOT NULL,
    reference       VARCHAR(140) NOT NULL,
    payment_id      UUID,
    -- The provider's own reference for the line, which a reversal needs.
    psp_reference   VARCHAR(128),
    our_state       VARCHAR(16),
    expected_paise  BIGINT,
    actual_paise    BIGINT,
    detail          VARCHAR(255) NOT NULL,
    status          VARCHAR(16)  NOT NULL DEFAULT 'OPEN',
    window_from     TIMESTAMPTZ  NOT NULL,
    window_to       TIMESTAMPTZ  NOT NULL,
    file_id         UUID         NOT NULL REFERENCES settlement_files (id),
    first_seen_at   TIMESTAMPTZ  NOT NULL,
    last_seen_at    TIMESTAMPTZ  NOT NULL,
    cleared_at      TIMESTAMPTZ,
    resolved_at     TIMESTAMPTZ,
    resolved_by     VARCHAR(64),
    resolution      VARCHAR(16),
    resolution_note VARCHAR(500),
    last_action     VARCHAR(16),
    last_action_at  TIMESTAMPTZ,
    CONSTRAINT breaks_status_valid CHECK (status IN ('OPEN', 'RESOLVED', 'CLEARED')),
    CONSTRAINT breaks_subject_valid CHECK (subject IN ('CHARGE', 'REFUND')),
    CONSTRAINT breaks_type_valid CHECK (type IN (
        'UNCONFIRMED', 'UNKNOWN', 'MISSING_AT_PROVIDER', 'AMOUNT_MISMATCH', 'MISSING_IN_LEDGER', 'LEDGER_AMOUNT_MISMATCH')),
    CONSTRAINT breaks_resolved_iff CHECK ((status = 'RESOLVED') = (resolved_at IS NOT NULL)),
    CONSTRAINT breaks_resolution_complete CHECK (
        (resolved_at IS NULL) = (resolved_by IS NULL) AND (resolved_at IS NULL) = (resolution IS NULL)),
    CONSTRAINT breaks_cleared_iff CHECK ((status = 'CLEARED') = (cleared_at IS NOT NULL)),
    CONSTRAINT breaks_action_pair CHECK ((last_action IS NULL) = (last_action_at IS NULL))
);

CREATE INDEX reconciliation_breaks_open_idx ON reconciliation_breaks (first_seen_at) WHERE status = 'OPEN';
CREATE INDEX reconciliation_breaks_scope_idx ON reconciliation_breaks (provider, window_from, window_to) WHERE status = 'OPEN';
CREATE INDEX reconciliation_breaks_listing_idx ON reconciliation_breaks (status, first_seen_at DESC);

CREATE TABLE reconciliation_runs (
    id             UUID        PRIMARY KEY,
    file_id        UUID        NOT NULL REFERENCES settlement_files (id),
    provider       VARCHAR(32) NOT NULL,
    window_from    TIMESTAMPTZ NOT NULL,
    window_to      TIMESTAMPTZ NOT NULL,
    margin_seconds INT         NOT NULL,
    ledger_checked BOOLEAN     NOT NULL,
    lines_checked  INT         NOT NULL,
    found          INT         NOT NULL,
    opened         INT         NOT NULL,
    reopened       INT         NOT NULL,
    cleared        INT         NOT NULL,
    started_at     TIMESTAMPTZ NOT NULL,
    finished_at    TIMESTAMPTZ NOT NULL
);

CREATE INDEX reconciliation_runs_provider_idx ON reconciliation_runs (provider, finished_at DESC);

-- A refund we made at a provider to undo a charge we never recorded. It is our record of that money, so the
-- provider's file does not look like a refund we know nothing about.
CREATE TABLE provider_reversals (
    reference            VARCHAR(140) PRIMARY KEY,
    break_id             UUID         NOT NULL UNIQUE REFERENCES reconciliation_breaks (id),
    provider             VARCHAR(32)  NOT NULL,
    psp_charge_reference VARCHAR(128) NOT NULL,
    psp_reference        VARCHAR(128) NOT NULL,
    amount_paise         BIGINT       NOT NULL,
    created_at           TIMESTAMPTZ  NOT NULL,
    CONSTRAINT provider_reversals_amount_positive CHECK (amount_paise > 0)
);

CREATE FUNCTION reject_reconciliation_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% on % is not allowed: reconciliation runs and reversals are an audit trail', TG_OP, TG_TABLE_NAME
        USING ERRCODE = 'restrict_violation';
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER reconciliation_runs_immutable BEFORE UPDATE OR DELETE ON reconciliation_runs
    FOR EACH ROW EXECUTE FUNCTION reject_reconciliation_mutation();
CREATE TRIGGER provider_reversals_immutable BEFORE UPDATE OR DELETE ON provider_reversals
    FOR EACH ROW EXECUTE FUNCTION reject_reconciliation_mutation();