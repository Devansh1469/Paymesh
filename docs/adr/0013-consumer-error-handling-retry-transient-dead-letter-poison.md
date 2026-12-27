# ADR-0013: Consumer errors: retry transient failures, dead-letter poison

Status: Accepted

## Context
A consumer can fail on a message because the message is bad (it can never succeed) or because
something it depends on is briefly unavailable (it will succeed later). Treating both the same
either blocks a partition behind a bad message forever, or drops valid money movements during
a short database outage.

## Decision
- The message is decoded inside the listener, so every failure reaches one error handler.
- Poison goes straight to `payments.captured.v1.dlt`: unparseable or invalid events,
  ledger rule violations, and a payment already booked with different amounts.
- Anything else is retried in place with exponential backoff (1 s doubling to 30 s) for up
  to 5 minutes, then dead-lettered. A valid capture survives a short outage, and is kept on
  the dead-letter topic if the outage is long.
- Retries are blocking (the consumer pauses on the record) rather than separate retry topics.
- Offsets are committed per record, after it has been handled.

## Consequences
- A bad message never blocks the partition, and a valid one is never discarded silently
- During a long outage the affected partition is stalled for up to 5 minutes per record
- Dead letters need an operator and a replay procedure; an alert on the dead-letter topic's
  depth belongs with the Phase 3 dashboards
- Delivery is at-least-once, so duplicates will occur and are absorbed by ADR-0012's idempotency