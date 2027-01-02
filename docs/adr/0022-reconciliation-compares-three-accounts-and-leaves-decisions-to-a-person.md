# ADR-0022: Reconciliation compares three accounts of the money and leaves the decisions to a person

Status: Accepted. Builds on ADR-0021 (settlement files) and closes the gap recorded in ADR-0005: a timeout can hide a
successful charge.

## Context
Three parties keep an account of the same money: the provider (its settlement file), us (payments, attempts and
refunds), and the ledger. Each can be internally consistent and still disagree with the others. The worst case is
quiet: a provider charges a customer, its answer is lost, and we record a failure.

## Decision
- **The join key is our own reference.** A charge is sent to the provider as `<paymentId>:<attempt>` and the provider
  echoes it in its file. A charge whose answer was lost has no provider reference on our side, so the only key we
  always hold is the one we invented. The format is a contract (`ChargeReferences`), and a test checks that the
  provider is sent exactly that.
- **One provider line corresponds to one attempt, not one payment.** A payment can have several attempts. The stray
  charge is exactly an attempt we recorded as failed that the provider says succeeded.
- **Two directions, two rules about time.** Provider to ours is a lookup by reference, with no window. Ours to provider
  expects only records inside the window shrunk by a margin at both ends, because we record an attempt after the provider
  call returns, so events within seconds of a boundary can fall on different days.
- **The ledger is a third account.** Our recorded successes older than a settle margin must have a ledger entry with the
  same total. If the ledger cannot be read, the run says so (`ledgerChecked: false`) and neither raises nor clears a
  ledger break. "I could not look" is not "all clear".
- **Breaks have a stable key and a lifecycle.** `provider|subject|type|reference` is unique. `OPEN` becomes `RESOLVED`
  (a person acted) or `CLEARED` (a later run no longer finds it). A cleared break that is found again reopens, and a
  resolved break is never touched. Runs over one scope are applied one after another (an advisory lock), so concurrent
  runs cannot duplicate a break.
- **Nothing moves money by itself.** There is no schedule and no auto-resolution.
- **Reversing, not adopting.** For a stray charge we refund it at the provider. We do not turn the failed payment into a
  success. The customer is made whole and the payment's recorded outcome stays true. The refund is idempotent on a
  reference derived from the break (`reversal:<breakId>`), so a retry, or two operators, reach the provider as one request.
  It is recorded in an immutable table, so the provider's next file does not show a refund we know nothing about.
- **Only what is certainly ours can be reversed.** An `UNCONFIRMED` charge has a payment behind it. An `UNKNOWN` charge might
  belong to another system and can only be acknowledged.
- **The reversal is not booked in the ledger.** The charge never was: the payment failed, so no capture was recorded. The
  money entered and left the provider without touching our books, and `provider_reversals` is the record of it.
- **Republishing is safe.** It puts an existing outbox event back in the queue. The event is byte-identical and the ledger
  books idempotently. The break stays open until the next run finds the entry.
- **Every action names a person and a reason.** `resolvedBy` and a note are stored. The API has no authentication yet,
  so the name is asserted, not proven.

## Consequences
- A lost response still charges the customer. Reconciliation finds it, and a person reverses it. Until then the customer
  is out of pocket, which the alerts are there to keep short
- A prevention is possible and not done: before failing over after "unavailable", ask the same provider again with the
  same reference (providers deduplicate by reference, and the simulator does). That would make most strays disappear
- Windows for one provider must not overlap, because a break belongs to one scope
- Reconciliation that has never run raises no alert, because its gauge is NaN. Schedule it
- Real provider files have fees, taxes, payout ids and their own reference formats. A real adapter needs a mapping layer,
  and the merchant reference we send must survive the provider's own length and character limits
- Refund breaks other than `UNCONFIRMED` and `MISSING_AT_PROVIDER` can only be acknowledged