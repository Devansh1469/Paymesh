# ADR-0018: Refunds reserve under a row lock, and are never given up on

Status: Accepted. Builds on ADR-0017 (refunds as separate events) and ADR-0006/0007 (idempotency, outbox).

## Context
A refund can be slow (its provider is down), concurrent (several refunds of one payment at once), and
repeated (retries). It must never add up to more than the payment, never reach the provider twice,
and never be lost. Taking money back is as sensitive as taking it.

## Decision
- A refund is created in one short transaction, under `SELECT ... FOR UPDATE` on the payment row:
  claim the idempotency key, check the amount, insert the refund PENDING. The check counts every
  PENDING and SUCCEEDED refund as reserved, so concurrent refunds queue behind each other, and a
  refund waiting on a down provider keeps its share. If the check refuses, the transaction rolls
  back and the key is released.
- A deferred constraint trigger on `refunds` rejects, at commit, any set of refunds that adds up to
  more than the payment. The rule is therefore enforced twice, as it is in the ledger.
- The provider is called outside every transaction, and only the provider that captured the payment
  (a refund is never routed). The refund id is the provider's reference, so a retry, a crash, or two
  processors racing can only repeat a call the provider already deduplicates.
- Settling is atomic: SUCCEEDED, the fee share and the `PaymentRefunded` outbox row commit together,
  under the payment's row lock, as a compare-and-set on PENDING.
- The fee share is decided when the refund succeeds, from the refunds that have already succeeded.
  It is the difference between `round-half-up(fee x refunded / gross)` after and before this refund,
  so the shares telescope: over any series of refunds they sum to the cumulative figure, and a full
  refund in any number of parts returns exactly the original fee. A failed refund leaves no mark.
- A refund that cannot reach its provider stays PENDING and is retried by a worker with capped
  exponential backoff, leased with `SKIP LOCKED` like the outbox. After a failure, a provider is
  skipped for the rest of the batch, per provider, so one dead provider does not hold up the others.
- A refund is **never given up on automatically**. Giving up could leave a customer refunded at the
  provider but FAILED here. Stuck refunds raise an alert, and reconciliation compares both sides.
- The outbox is generalised with a `kind`: capture rows carry the fee fixed at approval, refund rows
  refer to their refund. One relay, one lease, one retry policy for every event, with a CHECK
  constraint on each shape and a unique index per kind.

## Consequences
- 16 concurrent refunds of one payment can never over-refund, and a test proves it
- A provider outage delays a refund and never loses or duplicates it
- A refund the provider refuses for good is FAILED with the reason and releases its reserved share
- There is no way to cancel a stuck PENDING refund. An operator can only fix the provider or the
  configuration, so a cancel operation (with reconciliation to check it) is future work
- Refunds hold the payment's row lock only for the short transactions around the provider call
- A refund for a provider that is no longer configured keeps retrying, loudly, instead of failing