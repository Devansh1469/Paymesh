-- The outbox now carries refunds as well as captures. A capture row holds the fee that was fixed at
-- approval; a refund row refers to its refund, which holds everything else.

-- The one UNIQUE constraint was on payment_id (one capture per payment). It is replaced below by a
-- uniqueness that applies to captures only. Found by lookup, not by name, so it does not depend on
-- how PostgreSQL named it.
DO $$
DECLARE
    c TEXT;
BEGIN
    FOR c IN SELECT conname FROM pg_constraint WHERE conrelid = 'ledger_outbox'::regclass AND contype = 'u' LOOP
        EXECUTE format('ALTER TABLE ledger_outbox DROP CONSTRAINT %I', c);
    END LOOP;
END $$;

ALTER TABLE ledger_outbox ALTER COLUMN fee_paise DROP NOT NULL;
ALTER TABLE ledger_outbox ADD COLUMN kind VARCHAR(16) NOT NULL DEFAULT 'CAPTURE';
ALTER TABLE ledger_outbox ALTER COLUMN kind DROP DEFAULT; -- existing rows are captures; new rows must say what they are
ALTER TABLE ledger_outbox ADD COLUMN refund_id UUID REFERENCES refunds (id);

ALTER TABLE ledger_outbox ADD CONSTRAINT ledger_outbox_kind_valid CHECK (kind IN ('CAPTURE', 'REFUND'));
ALTER TABLE ledger_outbox ADD CONSTRAINT ledger_outbox_shape CHECK (
    (kind = 'CAPTURE' AND fee_paise IS NOT NULL AND refund_id IS NULL)
 OR (kind = 'REFUND' AND fee_paise IS NULL AND refund_id IS NOT NULL));

CREATE UNIQUE INDEX ledger_outbox_capture_unique ON ledger_outbox (payment_id) WHERE kind = 'CAPTURE';
CREATE UNIQUE INDEX ledger_outbox_refund_unique ON ledger_outbox (refund_id) WHERE kind = 'REFUND';