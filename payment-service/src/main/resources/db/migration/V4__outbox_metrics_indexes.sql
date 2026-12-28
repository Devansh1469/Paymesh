-- The outbox gauges count pending and dead rows and look for the oldest pending one, every few
-- seconds. These partial indexes keep that cheap however many DONE rows pile up.
CREATE INDEX ledger_outbox_pending_created_idx ON ledger_outbox (created_at) WHERE status = 'PENDING';
CREATE INDEX ledger_outbox_dead_idx ON ledger_outbox (id) WHERE status = 'DEAD';