# ADR-0014: Kafka as the ledger transport, with the outbox kept

Status: Accepted. Builds on ADR-0007 (transactional outbox) and ADR-0012 (business events).

## Context
The outbox relay called the ledger over HTTP, which tied the ledger's availability to the
relay's, made the payment service describe bookkeeping, and gave no buffer when the ledger
was slow or down.

## Decision
- The relay publishes `PaymentCaptured` to Kafka, keyed by payment id. The outbox stays:
  it is what makes "the payment is settled" and "the capture will be published" one atomic
  fact, which a direct Kafka write after the commit cannot be.
- An outbox row is DONE once the broker has acknowledged the write (`acks=all`, idempotent
  producer). Booking is the consumer's job (ADR-0013).
- Failures are Unavailable (retry with backoff) unless the record can never be sent (too
  large, not serialisable): then the row is dead-lettered. Stored amounts that cannot form a
  valid event are dead-lettered at once.
- Every producer wait is bounded (3 s to obtain metadata, 4 s request, 8 s delivery, 10 s
  overall), and a relay batch stops at the first Unavailable and reschedules the rest. A broker
  outage then costs one slow probe per poll, not fifty, and cannot outlast the row lease.
- `paymesh.ledger.transport` selects `kafka` or `http`. The HTTP transport posts the same
  event to `POST /captures`, so both end in the same ledger use case.

## Consequences
- The ledger can be down or slow without affecting payments, and Kafka can be down without
  affecting payments: captures queue in the outbox or the topic
- The ledger lags the payment database by the relay interval plus consumer lag
- Delivery is at-least-once end to end; the ledger's entry reference makes the effect exactly-once
- Producer idempotence only covers retries inside one producer session, so it does not replace
  the ledger's own duplicate protection
- Dead letters (outbox DEAD rows, and the dead-letter topic) need an operator