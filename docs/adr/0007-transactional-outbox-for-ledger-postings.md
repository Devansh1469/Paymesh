# ADR-0007: Transactional outbox for ledger postings

Status: Accepted

## Context
A payment is settled in the payment database, and its money movement must reach the
ledger, a separate service with its own database. No transaction spans both. Calling the
ledger inline would fail a payment that was already charged whenever the ledger is down,
and a crash between the two writes would leave them disagreeing.

## Decision
- Settling a payment as SUCCEEDED and inserting a `ledger_outbox` row happen in one local
  transaction. The fee is calculated and stored at that moment.
- A relay claims due rows by leasing them (`UPDATE ... FOR UPDATE SKIP LOCKED ... RETURNING`,
  committed before any remote call), delivers them, then marks them DONE, reschedules them
  with exponential backoff, or marks them DEAD when the ledger refuses for good.
- Delivery is at-least-once. The ledger deduplicates on the entry reference
  `payment:<id>:capture`, which makes the effect exactly-once.
- The ledger port returns a sealed outcome (Recorded, Rejected, Unavailable) and only
  Unavailable is retried.

## Consequences
- A ledger outage delays bookkeeping but never fails or loses a payment
- Several relay instances can run at once without double delivery
- The ledger lags the payment database by about one poll interval, so balances are
  eventually consistent with payments
- DEAD rows need an operator; an alert on their count belongs with the Phase 3 dashboards
- In Phase 2 the transport changes from HTTP to Kafka; the outbox table stays
- Still open: a crash between PSP approval and the settling transaction leaves a PROCESSING
  payment. Closing that window is the job of the recovery sweeper and reconciliation