-- Payment schema. The CHECK constraints mirror the invariants in the Payment constructor,
-- so a bug or a manual SQL session cannot store an inconsistent payment.

CREATE TABLE payments (
    id             UUID         PRIMARY KEY,
    merchant_id    VARCHAR(64)  NOT NULL,
    amount_paise   BIGINT       NOT NULL,
    method         VARCHAR(16)  NOT NULL,
    status         VARCHAR(16)  NOT NULL,
    provider       VARCHAR(32),
    failure_reason VARCHAR(255),
    created_at     TIMESTAMPTZ  NOT NULL,
    updated_at     TIMESTAMPTZ  NOT NULL,
    CONSTRAINT payments_amount_positive CHECK (amount_paise > 0),
    CONSTRAINT payments_method_valid CHECK (method IN ('UPI', 'CARD', 'NETBANKING')),
    CONSTRAINT payments_status_valid CHECK (status IN ('CREATED', 'PROCESSING', 'SUCCEEDED', 'FAILED')),
    CONSTRAINT payments_provider_iff_succeeded CHECK ((status = 'SUCCEEDED') = (provider IS NOT NULL)),
    CONSTRAINT payments_reason_iff_failed CHECK ((status = 'FAILED') = (failure_reason IS NOT NULL))
);

CREATE INDEX payments_merchant_created_idx ON payments (merchant_id, created_at DESC);

-- One row per PSP call, written as it happens.
CREATE TABLE payment_attempts (
    id             BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    payment_id     UUID         NOT NULL REFERENCES payments (id),
    attempt_number INT          NOT NULL,
    provider       VARCHAR(32)  NOT NULL,
    outcome        VARCHAR(16)  NOT NULL,
    detail         VARCHAR(255),
    latency_millis BIGINT       NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL,
    CONSTRAINT payment_attempts_outcome_valid CHECK (outcome IN ('APPROVED', 'DECLINED', 'UNAVAILABLE')),
    CONSTRAINT payment_attempts_number_unique UNIQUE (payment_id, attempt_number)
);

-- A merchant's key can be used once. Claiming it and inserting the payment happen in one
-- transaction, with the key written first, so the foreign key is checked at commit.
CREATE TABLE idempotency_keys (
    merchant_id  VARCHAR(64)  NOT NULL,
    idem_key     VARCHAR(128) NOT NULL,
    request_hash CHAR(64)     NOT NULL,
    payment_id   UUID         NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (merchant_id, idem_key),
    CONSTRAINT idempotency_payment_unique UNIQUE (payment_id),
    CONSTRAINT idempotency_payment_fk FOREIGN KEY (payment_id)
        REFERENCES payments (id) DEFERRABLE INITIALLY DEFERRED
);