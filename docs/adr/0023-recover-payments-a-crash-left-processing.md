# ADR-0023: Recover payments a crash left PROCESSING

Status: Accepted. Closes a gap recorded in ADR-0006 and ADR-0007.

## Context
A payment is stored PROCESSING, a provider is called (outside any transaction, ADR-0006), and the outcome is settled in a
second transaction. A crash between the provider's answer and that settlement leaves the payment PROCESSING for ever, and
the merchant's retries get "request in progress" for ever.

## Decision
- A sweeper finds payments still PROCESSING after a threshold (default 5 minutes, far above the seconds a live payment takes)
  and settles them through the same code the normal path uses, so the outbox and merchant notification behave identically.
- If an attempt was approved, the payment succeeded: the provider answered before the crash, and failing it would leave the
  customer charged. Otherwise it is failed with a reason, and **not** charged again.
- Settling is a compare-and-set on the status, so concurrent sweepers, or a sweeper and a slow live request, can never
  settle one payment twice. The loser's transaction rolls back.
- A recovery is counted and alerted on: it means something crashed, which deserves a look even though the data is now right.

## Consequences
- A crash can no longer strand a payment, and a merchant's retry with the same key returns the settled result
- A charge in flight when the crash hit, with no recorded outcome, may have charged the customer. The payment is failed and
  the charge is an "unrecorded attempt" that reconciliation reports and an operator can reverse (ADR-0022)
- A genuinely slow live payment past the threshold could be settled under it, and its own settle then fails. The threshold is
  set so this should not happen
- The sweeper re-tries nothing. Resuming an interrupted failover loop would be safer for the customer and more complex