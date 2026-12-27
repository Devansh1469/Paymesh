# ADR-0012: Publish business events; the ledger owns the accounting

Status: Accepted

## Context
The payment service's HTTP gateway looked up ledger accounts and built debits and credits.
That put the ledger's bookkeeping rules in another service: a change to how a capture is
booked meant changing and releasing both.

## Decision
- The payment side publishes `PaymentCaptured` (payment, merchant, provider, gross, fee,
  time) and nothing about accounts or postings. The event type, its codec and the topic
  names live in the shared `common` module, guarded by a golden-JSON contract test.
- The ledger maps the event to accounts and postings (`CapturePostingPolicy`) and creates
  the accounts it needs. One use case serves both the Kafka consumer and `POST /captures`,
  so both transports behave identically.
- The topic name carries the contract version (`payments.captured.v1`). Consumers ignore
  unknown fields, so additive changes stay in v1; a breaking change gets a v2 topic.
- Idempotency is the ledger's unique entry reference (`payment:<id>:capture`). A duplicate
  with identical postings is absorbed; one with different amounts is a conflict. No separate
  event-id table is kept, because it would have to be updated atomically with the entry and
  the reference already is. `eventId` is derived from the payment and used for tracing.

## Consequences
- Accounting rules live in one place and can change without touching the payment service
- A shared contract module couples the two services at build time; the contract test is
  what keeps that coupling honest
- A conflicting redelivery is not silently accepted: it reaches the dead-letter topic
- Entry time is the time the ledger booked it; `occurredAt` is carried for information.
  Balances "as of" a time therefore reflect booking time, not capture time