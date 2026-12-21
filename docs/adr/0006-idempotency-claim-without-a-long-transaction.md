# ADR-0006: Idempotency by claim row, without a transaction across PSP calls

Status: Accepted

## Context
Merchants retry on timeouts, and two retries can arrive at the same instant. A PSP call
can take seconds. Holding a database transaction open across it would tie up a connection
per in-flight payment.

## Decision
- `idempotency_keys` has a primary key on (merchant_id, key). The request claims it with
  `INSERT ... ON CONFLICT DO NOTHING`, in the same short transaction that inserts the
  payment. The foreign key is deferred, so the key can be written first.
- Each PSP attempt and the final state change are separate short transactions.
- A fingerprint of the request is stored with the key. A repeat with the same key and
  fingerprint returns the payment. A different fingerprint is rejected (422).
- A repeat while the payment is not terminal gets 409 with Retry-After.
- State changes are compare-and-set on the status column.

## Consequences
- Connections are held only for milliseconds, so concurrent payments are not limited by
  the pool size
- A crash between claim and settlement leaves a PROCESSING payment, so retries keep
  getting 409 until a recovery job settles it (planned together with reconciliation)
- A PSP timeout may hide a successful charge; per-attempt references and reconciliation
  exist to close that window