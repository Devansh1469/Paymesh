# ADR-0017: Refunds are separate events, booked as proportional reversals

Status: Accepted. Builds on ADR-0012 (business events, the ledger owns the accounting).

## Context
A payment can be refunded in parts, several times, long after it was captured. Each refund must
reach the provider and the ledger exactly once, however many retries and redeliveries happen, and
the ledger must stay balanced and auditable.

## Decision
- A refund is its own event, `PaymentRefunded`, on its own topic (`payments.refunded.v1`), with its
  own entry reference `refund:<refundId>`. A payment's status never changes because of a refund.
- The event states how much went back to the customer and how much of that the platform returned
  out of its fee. The ledger books the exact reverse of a capture in proportion: the merchant and
  the platform fee give back their shares, and the provider owes less. Zero legs are omitted.
- The payment service decides the split, because it knows the original fee and earlier refunds. The
  ledger books any balanced split it is given, and stays a bookkeeper.
- The ledger does not check a refund against its capture. The payment service is the authority on
  how much may be refunded, and reconciliation compares the two sides afterwards. Booking is
  additive, so a refund that arrives before its capture gives the same final balances (briefly
  negative): the two events travel on different topics, so this can really happen, and a test pins
  it down.
- Merchant balances may be negative. There are no payouts yet, and a merchant that has been paid
  out and then refunded really does owe money.
- A refund goes to the provider that captured the payment, never through routing. It uses the same
  circuit breaker as charges, since it is the same provider, but is not part of the charge
  statistics, which exist to rank providers for charging.
- `PaymentProvider.refund` has its own sealed outcome (Refunded, Rejected, Unavailable). The
  default is a permanent refusal, so a provider that cannot refund fails the refund loudly instead
  of being retried for ever. Every decorator must delegate, and each has a test that checks it.
- Every listener shares one error handler, and a dead letter goes to the source topic plus `.dlt`.

## Consequences
- Many refunds per payment are natural, and each is retried and deduplicated on its own
- The ledger can be asked "what is this merchant owed?" at any time, refunds included
- Nothing in the ledger stops a bad refund event from over-refunding. The guard lives in the
  payment service (Part B) and is verified by reconciliation (Week 10)
- A new decorator that forgets to delegate `refund` would turn every refund into a rejection;
  the default makes that visible in tests rather than silent