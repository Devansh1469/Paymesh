-- Transactional outbox: a succeeded payment and its pending ledger posting commit together.
-- PENDING rows are retried; DEAD rows were rejected for good and need a human.
CREATE TABLE ledger_outbox (
    id              BIGINT      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    payment_id      UUID        NOT NULL UNIQUE REFERENCES payments (id),
    -- Fixed at approval time, so a later fee change cannot alter an entry the ledger may already hold.
    fee_paise       BIGINT      NOT NULL,
    status          VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempts        INT         NOT NULL DEFAULT 0,
    -- Doubles as the lease: claiming pushes it forward, and a crashed relay's claim simply expires.
    next_attempt_at TIMESTAMPTZ NOT NULL,
    last_error      VARCHAR(255),
    created_at      TIMESTAMPTZ NOT NULL,
    completed_at    TIMESTAMPTZ,
    CONSTRAINT ledger_outbox_status_valid CHECK (status IN ('PENDING', 'DONE', 'DEAD')),
    CONSTRAINT ledger_outbox_fee_not_negative CHECK (fee_paise >= 0),
    CONSTRAINT ledger_outbox_done_iff_completed CHECK ((status = 'DONE') = (completed_at IS NOT NULL))
);

-- Only the rows the relay scans.
CREATE INDEX ledger_outbox_due_idx ON ledger_outbox (next_attempt_at) WHERE status = 'PENDING';