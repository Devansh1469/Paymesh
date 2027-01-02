# Paymesh Design Document

Status: Draft (Phase 0)

## 1. Problem
Merchants that depend on one payment provider lose revenue whenever it degrades.
Paymesh routes across several providers and keeps a provably correct record of
all money movement.

## 2. Goals
- Route each payment to the best available provider and fail over safely
- Never charge twice for the same request (idempotency)
- Never lose or create money (double-entry ledger, verified continuously)
- Be observable and testable under failure

## 3. Non-goals
- Moving real money, or handling real card data
- A merchant-facing UI (Swagger and Grafana are the interfaces)

## 4. Functional requirements (initial)
1. Create a payment with an idempotency key
2. Route to a provider, retry on a different one on failure
3. Record successful payments as balanced ledger entries
4. Query an account balance (and later, at a past time)
5. Refund a payment as reversing entries

## 5. Non-functional requirements (to be refined)
- Targets (throughput, p99 latency, availability) are set in Phase 2
  from load-test results.

## 6. High-level architecture
Two services, each with its own database, communicate only over HTTP:

- `payment-service` accepts payments, claims the idempotency key, routes across providers
  with failover, and settles the payment together with an outbox row.
- `ledger-service` records balanced, append-only journal entries and derives balances.
- `psp-simulator` stands in for the providers and can be degraded or killed at runtime.

A relay inside `payment-service` delivers outbox rows to the ledger with retries.
(See the diagram in the README.)

## 7. Key design decisions
See `docs/adr/`.

## 8. Failure scenarios
| Scenario | Behaviour |
|---|---|
| A provider is unavailable | Fail over to the next provider; every attempt is recorded |
| A provider declines | Final. No failover, so the customer cannot be charged twice |
| Duplicate request (retry) | Original payment returned (HTTP 200) |
| Duplicate while the first is running | Database arbitrates; the second gets 409 with Retry-After |
| Same key, different request | Rejected (HTTP 422) |
| Ledger is down | Payment succeeds; posting stays queued and is retried with backoff |
| Ledger rejects an entry for good | Row is marked DEAD and needs a person; never retried |
| Relay crashes after the ledger accepted | Redelivered; the ledger deduplicates by reference |
| Two relays run at once | Rows are leased with `SKIP LOCKED`, so none is delivered twice |
| Kafka is down | Payments succeed; captures stay in the outbox (bounded send waits, one probe per poll) and are published when Kafka returns |
| Ledger consumer is down | Events wait in the topic and are booked after it restarts |
| Duplicate event (relay retry, redelivery) | Booked once: the ledger's entry reference absorbs it |
| Poison event (unparseable, invalid, conflicting) | Dead-letter topic immediately; the partition keeps moving |
| Ledger database is down | Consumer retries with backoff for up to 5 minutes, then dead-letters the event |
| Provider is down when a refund is requested | Refund is accepted as PENDING (HTTP 202) and keeps its share reserved; a worker retries with backoff until the provider answers |
| Provider refuses a refund for good | Refund is FAILED with the reason, and releases its share |
| Concurrent refunds of one payment | Serialised by a row lock on the payment, so the total never exceeds it; a constraint trigger is the backstop |
| Duplicate refund request | Original refund returned (HTTP 200); the provider is not called again |
| A worker crashes after the provider refunded | The refund id is the provider's reference, so the retry is a repeat of an idempotent call |
| Refund event arrives at the ledger before its capture | Booking is additive, so the final balances are identical (briefly negative) |
| A merchant's server is down | Events wait and are retried with backoff for up to 24 hours, in order per payment; the merchant then receives all of them |
| A merchant's server is down for longer than 24 hours | The delivery gives up (DEAD), the payment's later events are released, and the merchant can replay |
| A delivery is sent twice (a crash after the merchant answered) | The merchant recognises the event id and acknowledges it without processing it again |
| A merchant cannot verify a signature | It answers 401 and Paymesh keeps retrying, so fixing the secret delivers the event |
| A merchant registers a URL that points inside our network | Refused at registration, and refused again just before every attempt |
| A merchant's server redirects | The redirect is not followed and counts as a failure |
| A provider charges a customer but its answer is lost | We record a failed attempt. Reconciliation finds the charge in the provider's file (`UNCONFIRMED`); an operator reverses it at the provider, idempotently |
| A provider's settlement file is incomplete or corrupt | Refused whole (HTTP 422, with the problems listed); nothing is imported and no run happens on it |
| A provider reports money we never asked for | `UNKNOWN` break; only a person can acknowledge it, because it may not be ours |
| A success we recorded never reached the ledger | `MISSING_IN_LEDGER` break; `REPUBLISH` queues the event again, and the next run clears it |
| The ledger cannot be read during a run | The run says `ledgerChecked: false` and neither raises nor clears a ledger break |
| Two reconciliation runs of one window at the same moment | Applied one after the other; exactly one break is ever created |

## 9. Observability
Metrics are scraped by Prometheus and shown on a provisioned Grafana dashboard. The signals that
matter most, and the alert each one drives:

| Signal | Alert |
|---|---|
| `paymesh_verifier_status` is 0 (a violation) | LedgerInvariantViolated, critical |
| the verifier status is unknown, or it stopped running | LedgerVerifierBlind, critical |
| oldest queued capture older than 5 minutes | CaptureOutboxStuck |
| dead-lettered captures (outbox rows or topic) | DeadLetters |
| a provider's circuit open for over a minute | ProviderCircuitOpen |
| routing statistics skipped (Redis down) for over 2 minutes | RoutingStatisticsDegraded |

A gauge that cannot read its source reports NaN, never zero. Distributed tracing is not implemented.


## 10. Open questions
- Sharding strategy for the ledger at scale

### Known gaps
- A crash after a provider approves but before the payment is settled leaves a PROCESSING
  payment (retries get 409). A recovery sweeper and reconciliation will close this.
- A provider timeout can hide a successful charge. Per-attempt references make the provider
  side safe to retry; reconciliation will detect the rest.
- Overdraft prevention is not implemented; it needs per-account serialisation.
- Dead letters (the dead-letter topic and DEAD outbox rows) have no automated replay. To inspect:
  `docker exec paymesh-kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic payments.captured.v1.dlt --from-beginning --timeout-ms 10000`.
  After fixing the cause, publish the payloads back to `payments.captured.v1`; the ledger absorbs any that were already booked.
- A pending refund cannot be cancelled. It is retried until the provider answers. A cancel operation and its
  reconciliation are future work.
- There is no authentication: `merchantId` is asserted, not proven (ADR-0019). Webhooks make this more serious, because
  a registered endpoint receives that merchant's data.
- DNS can change between a webhook URL check and the connection; production must also restrict network egress.