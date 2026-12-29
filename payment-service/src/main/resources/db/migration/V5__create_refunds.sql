-- Refunds. A PENDING refund reserves its amount against the payment, so concurrent and slow refunds
-- can never add up to more than was paid. The CHECK constraints mirror the invariants in the Refund
-- constructor, so a bug or a manual SQL session cannot store an inconsistent refund.
CREATE TABLE refunds (
    id               UUID         PRIMARY KEY,
    payment_id       UUID         NOT NULL REFERENCES payments (id),
    merchant_id      VARCHAR(64)  NOT NULL,
    -- The provider that captured the payment, and its own reference for the charge being refunded.
    provider         VARCHAR(32)  NOT NULL,
    charge_reference VARCHAR(128) NOT NULL,
    amount_paise     BIGINT       NOT NULL,
    status           VARCHAR(16)  NOT NULL,
    psp_reference    VARCHAR(128),
    -- Decided when the refund succeeds (see ADR-0018), so it is NULL until then.
    fee_refund_paise BIGINT,
    failure_reason   VARCHAR(255),
    -- Retry bookkeeping, like the outbox: next_attempt_at doubles as the lease while a refund is being processed.
    attempts         INT          NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ,
    last_error       VARCHAR(255),
    created_at       TIMESTAMPTZ  NOT NULL,
    updated_at       TIMESTAMPTZ  NOT NULL,
    CONSTRAINT refunds_amount_positive CHECK (amount_paise > 0),
    CONSTRAINT refunds_status_valid CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    CONSTRAINT refunds_reference_iff_succeeded CHECK ((status = 'SUCCEEDED') = (psp_reference IS NOT NULL)),
    CONSTRAINT refunds_fee_iff_succeeded CHECK ((status = 'SUCCEEDED') = (fee_refund_paise IS NOT NULL)),
    CONSTRAINT refunds_fee_within_refund CHECK (fee_refund_paise IS NULL OR (fee_refund_paise >= 0 AND fee_refund_paise <= amount_paise)),
    CONSTRAINT refunds_reason_iff_failed CHECK ((status = 'FAILED') = (failure_reason IS NOT NULL)),
    CONSTRAINT refunds_due_iff_pending CHECK ((status = 'PENDING') = (next_attempt_at IS NOT NULL))
);

CREATE INDEX refunds_payment_idx ON refunds (payment_id);
-- Only the rows the worker scans, and the ones the queue metrics count.
CREATE INDEX refunds_due_idx ON refunds (next_attempt_at) WHERE status = 'PENDING';

-- Backstop for the application's check: refunds that are pending or succeeded can never add up to more
-- than the payment. Deferred, so it runs at commit, after every row of the transaction is in place.
CREATE FUNCTION assert_refunds_within_payment() RETURNS trigger AS $$
DECLARE
    paid     BIGINT;
    reserved BIGINT;
BEGIN
    SELECT amount_paise INTO paid FROM payments WHERE id = NEW.payment_id;
    SELECT COALESCE(SUM(amount_paise), 0) INTO reserved
      FROM refunds WHERE payment_id = NEW.payment_id AND status IN ('PENDING', 'SUCCEEDED');
    IF reserved > paid THEN
        RAISE EXCEPTION 'refunds of payment % (% paise) exceed its amount (% paise)', NEW.payment_id, reserved, paid
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER refunds_within_payment
    AFTER INSERT OR UPDATE ON refunds
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION assert_refunds_within_payment();

-- Refund keys are scoped to the operation, so they are independent of the payment keys.
CREATE TABLE refund_idempotency_keys (
    merchant_id  VARCHAR(64)  NOT NULL,
    idem_key     VARCHAR(128) NOT NULL,
    request_hash CHAR(64)     NOT NULL,
    refund_id    UUID         NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (merchant_id, idem_key),
    CONSTRAINT refund_idempotency_refund_unique UNIQUE (refund_id),
    -- Deferred: the key is claimed before the refund row is inserted, in the same transaction.
    CONSTRAINT refund_idempotency_refund_fk FOREIGN KEY (refund_id)
        REFERENCES refunds (id) DEFERRABLE INITIALLY DEFERRED
);