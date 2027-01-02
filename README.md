# Paymesh

![CI](https://github.com/Devansh1469/Paymesh/actions/workflows/ci.yml/badge.svg)

A payment orchestrator with a **self-verifying ledger**.

Paymesh sits in front of several payment providers (PSPs). It routes each payment on live health
data, fails over when a provider is unavailable, never charges twice for the same request, and
books every rupee in an append-only double-entry ledger that an independent process audits
continuously, including for tampering that keeps the books balanced.

> **Status:** feature-complete for its scope. The providers are simulated and the money is virtual: this is an
> engineering project, not a payment processor. What is still not built, and why, is in [docs/KNOWN_GAPS.md](docs/KNOWN_GAPS.md).

## What it does

- **Idempotent payments.** `POST /payments` needs an `Idempotency-Key`. A retry returns the original
  payment, a concurrent duplicate is resolved by the database, and reusing a key for a different
  request is rejected.
- **Adaptive routing.** Providers are ranked on rolling success rate and latency kept in Redis, with
  weighted-random ordering so a recovering provider gets noticed. It falls back to the configured
  order if Redis is down.
- **Circuit breakers.** Each provider has a breaker. When most of its recent calls fail it stops
  receiving traffic, and it is probed back in after a pause.
- **Routing rules.** Operators steer payments by merchant, method and amount (prefer or exclude a
  provider) through an API, without a deploy.
- **Failover that cannot double-charge.** Only a technical failure moves to the next provider. A
  decline is final.
- **An append-only ledger.** Entries must balance (checked in the domain and again by a deferred
  constraint trigger). Updates, deletes and truncates are rejected by the database. Balances are
  derived from postings and can be read as of a past instant.
- **No lost bookkeeping.** A succeeded payment and its capture are queued in one transaction (the
  transactional outbox), published to Kafka as a business event, and booked by the ledger, which
  owns the accounting rules. Payments keep succeeding while the ledger, Kafka or Redis are down.
- **An independent verifier.** A separate read-only process checks six invariants every few seconds
  and detects rewritten history with checkpointed digests, even when every entry still balances.
- **Observable.** Prometheus metrics, a Grafana dashboard provisioned from the repository, and alert
  rules for the failures that matter.
- **Refunds.** `POST /payments/{id}/refunds` refunds all or part of a payment, back through the provider
  that captured it. Concurrent refunds can never add up to more than was paid (a row lock, plus a
  constraint as a backstop). A provider that is down leaves the refund pending, and a worker retries it
  until it succeeds. The ledger books each refund as the exact reverse of the capture, and a full
  refund in any number of parts returns exactly the original fee.
- **Webhooks.** Merchants register endpoints and receive signed events for payment and refund outcomes: recorded
  in the same transaction as the outcome, sent in order per payment, retried for 24 hours, replayable, and
  verifiable with a few lines of code ([docs/WEBHOOKS.md](docs/WEBHOOKS.md)). Signing secrets are encrypted at
  rest and rotate with an overlap, and merchant URLs are checked so they cannot be used to reach our own network.
- **Reconciliation.** Each provider's settlement file is imported strictly (all or nothing, immutable) and compared
  with our payments, refunds and the ledger. Disagreements become typed breaks with a lifecycle, including the one no
  other check can see: a provider that charged a customer while we recorded a failure. An operator can reverse the
  stray charge at the provider, republish an event the ledger never got, or acknowledge a break with a note
  ([docs/RECONCILIATION.md](docs/RECONCILIATION.md)). Nothing moves money by itself.
- **Crash recovery.** A payment stranded by a crash between a provider's answer and its settlement is settled by a sweeper,
  so a merchant's retries stop being told "in progress".

## Architecture

```mermaid
flowchart LR
    M([Merchant]) -- "POST /payments<br/>Idempotency-Key" --> P[payment-service]
    P -- "charge: ranked on live stats,<br/>circuit breaker per provider" --> S["psp-simulator<br/>alpha / bravo / charlie"]
    P --- R[("Redis<br/>rolling provider stats")]
    P --- PDB[("payments DB<br/>payments, attempts, keys,<br/>routing rules, outbox")]
    P -. "outbox relay publishes<br/>PaymentCaptured" .-> K{{"Kafka<br/>payments.captured.v1"}}
    K --> L[ledger-service]
    K -. "poison or long outage" .-> D{{"dead-letter topic"}}
    L --- LDB[("ledger DB<br/>accounts, entries, postings")]
    V[verifier-worker] -. "reads, read-only" .-> LDB
    V --- C[/"checkpoint volume"/]
    PR[Prometheus] -. scrapes .-> P & L & V
    PR --> G[Grafana]
```

Each service owns its database. They talk over HTTP and Kafka, with one deliberate exception: the
verifier reads the ledger database directly and read-only, because an independent check must not
depend on the code it checks ([ADR-0015](docs/adr/0015-an-independent-verifier-with-checkpointed-history.md)).
Both main services use ports and adapters: the domain has no framework imports.

## Run it

Prerequisites: Docker, with about 5 GB of memory allowed for it. (JDK 21 and Maven 3.9+ only to build and test outside Docker.)

```bash
docker compose -f infra/docker-compose.yml --profile app up -d --build --wait                      # the system
docker compose -f infra/docker-compose.yml --profile app --profile monitoring up -d --wait         # plus Prometheus and Grafana
```

| | |
|---|---|
| Payment API (Swagger UI) | http://localhost:8080/swagger-ui.html |
| Ledger API (Swagger UI) | http://localhost:8081/swagger-ui.html |
| PSP simulator admin | http://localhost:8082/admin/psps |
| Verifier report | http://localhost:8083/verification |
| Dashboard | http://localhost:3000 |
| Prometheus (alerts) | http://localhost:9090/alerts |

### See it work

```powershell
powershell -File .\scripts\e2e.ps1 -IncludeLedgerOutage -IncludeRedisOutage -IncludeRules -IncludeKafka -IncludeVerifier
powershell -File .\scripts\routing-demo.ps1      # traffic leaving a failing provider
powershell -File .\scripts\verifier-demo.ps1     # rewriting history and being caught
```

The end-to-end script pays, kills providers, takes the ledger, Redis and Kafka down in turn, replays a
duplicate event, applies a routing rule, and finishes by asking the verifier whether the books are intact.

## Benchmark: fixed vs adaptive routing

Same load (20 payments/s for 120 s), same fault: at 30 s provider *alpha* becomes slower than the 2 s
client timeout, and at 90 s it recovers. Only the routing strategy differs between runs; each run
starts from a fresh service and empty routing statistics. After each run the benchmark waits for every
capture to reach the ledger and asks the verifier whether the books balanced.

```powershell
powershell -File .\scripts\benchmark.ps1
```

<!-- Paste the table printed by the script (also saved to loadtest/results/summary.md). -->
Load: 20 payments/s for 120 s. Alpha degradation: timeout (from 30 s to 90 s).

| Phase | Metric | fixed | adaptive |
|---|---|---|---|
| normal | payments | 601 | 575 |
| normal | success rate | 100.0% | 100.0% |
| normal | p95 latency | 286 ms | 4,298 ms |
| normal | p99 latency | 464 ms | 5,279 ms |
| normal | average latency | 131 ms | 897 ms |
| normal | wasted attempts / payment | 0.00 | 0.00 |
| normal | alpha tried first | 100.0% | 55.0% |
| degraded | payments | 1200 | 1200 |
| degraded | success rate | 100.0% | 100.0% |
| degraded | p95 latency | 2,203 ms | 1,079 ms |
| degraded | p99 latency | 2,326 ms | 2,869 ms |
| degraded | average latency | 2,115 ms | 260 ms |
| degraded | wasted attempts / payment | 1.00 | 0.04 |
| degraded | alpha tried first | 100.0% | 5.0% |
| recovered | payments | 599 | 599 |
| recovered | success rate | 100.0% | 100.0% |
| recovered | p95 latency | 202 ms | 378 ms |
| recovered | p99 latency | 267 ms | 543 ms |
| recovered | average latency | 109 ms | 135 ms |
| recovered | wasted attempts / payment | 0.00 | 0.00 |
| recovered | alpha tried first | 100.0% | 1.0% |

How to read it, and its limits:

- *wasted attempts / payment* is how many provider calls failed before a payment succeeded. It is the cost failover hides.
- The providers are simulated and everything runs on one machine. The numbers show the shape of the
  difference, not production performance, and they vary from run to run.
- Adaptive routing recovers **conservatively** by design: alpha's recent failures stay in the
  five-minute window, so traffic returns to it gradually. The *recovered* phase shows this.
  Method and trade-offs: [ADR-0016](docs/adr/0016-observability-and-benchmark-method.md).

## Tests

```bash
mvn verify          # unit and integration tests; Docker must be running for Testcontainers
```
Integration tests run on real PostgreSQL, Kafka and Redis in containers. They include 16-thread races on
both idempotency paths, a real Kafka consumer with poison messages and redelivery, and tampering with the
ledger behind its own guards to check that the verifier notices.

## Design decisions

| ADR | Decision |
|---|---|
| [0001](docs/adr/0001-store-money-as-integer-paise.md) | Money is integer paise, never floating point |
| [0002](docs/adr/0002-append-only-ledger-with-derived-balances.md) | Append-only ledger, balances derived from postings |
| [0003](docs/adr/0003-jdbc-over-jpa-for-the-ledger.md) | Explicit SQL instead of JPA for the ledger |
| [0004](docs/adr/0004-idempotent-posting-by-reference.md) | Ledger entries are idempotent by caller reference |
| [0005](docs/adr/0005-model-provider-outcomes-explicitly.md) | Provider outcomes are a sealed type; only outages trigger failover |
| [0006](docs/adr/0006-idempotency-claim-without-a-long-transaction.md) | Idempotency by claim row, no transaction across provider calls |
| [0007](docs/adr/0007-transactional-outbox-for-ledger-postings.md) | Transactional outbox for ledger postings |
| [0008](docs/adr/0008-route-on-rolling-provider-statistics.md) | Route on rolling provider statistics |
| [0009](docs/adr/0009-routing-fails-open-when-its-statistics-are-unavailable.md) | Routing fails open when its statistics are unavailable |
| [0010](docs/adr/0010-circuit-breaker-per-provider.md) | A circuit breaker per provider |
| [0011](docs/adr/0011-routing-rules-in-the-database.md) | Routing rules stored in the database |
| [0012](docs/adr/0012-publish-business-events-and-let-the-ledger-own-the-accounting.md) | Publish business events; the ledger owns the accounting |
| [0013](docs/adr/0013-consumer-error-handling-retry-transient-dead-letter-poison.md) | Consumer errors: retry transient failures, dead-letter poison |
| [0014](docs/adr/0014-kafka-as-the-ledger-transport-with-the-outbox-kept.md) | Kafka as the ledger transport, with the outbox kept |
| [0015](docs/adr/0015-an-independent-verifier-with-checkpointed-history.md) | An independent verifier with checkpointed history |
| [0016](docs/adr/0016-observability-and-benchmark-method.md) | Observability and how routing is benchmarked |
| [0017](docs/adr/0017-refunds-are-separate-events-booked-as-proportional-reversals.md) | Refunds are separate events, booked as proportional reversals |
| [0018](docs/adr/0018-refunds-reserve-under-a-row-lock-and-never-give-up.md) | Refunds reserve under a row lock, and are never given up on |
| [0019](docs/adr/0019-webhook-events-are-recorded-with-the-outcome-and-signed.md) | Webhook events are recorded with the outcome, signed, and sent only to safe URLs |
 | [0020](docs/adr/0020-webhook-delivery-is-ordered-per-payment-and-at-least-once.md) | Webhook delivery is ordered per payment, at least once, and persistent |
 | [0021](docs/adr/0021-settlement-files-are-strict-immutable-evidence.md) | Settlement files are strict, all-or-nothing, immutable evidence | 
| [0022](docs/adr/0022-reconciliation-compares-three-accounts-and-leaves-decisions-to-a-person.md) | Reconciliation compares three accounts and leaves decisions to a person |
| [0023](docs/adr/0023-recover-payments-a-crash-left-processing.md) | Recover payments a crash left PROCESSING |
| [0024](docs/adr/0024-scope-boundaries-real-psp-and-authentication.md) | Scope boundaries: a real PSP and authentication |

See the [design document](docs/DESIGN.md) for failure scenarios and known gaps.

## Known gaps

- Find them here: [docs/KNOWN_GAPS.md](docs/KNOWN_GAPS.md)
  
## Roadmap
- [x] **Phase 1, MVP:** ledger, idempotent payments, simulated providers with failover, outbox
- [x] **Phase 2, core:** adaptive routing, circuit breakers, rule engine, Kafka transport, invariant verifier, metrics, dashboard, benchmark
- [x] **Phase 3, polish:** refunds, merchant webhooks, reconciliation, recovery of payments a crash left unsettled

## Tech stack
Java 21, Spring Boot 4, PostgreSQL 16, Redis, Kafka, Resilience4j, Flyway, Micrometer, Prometheus,
Grafana, k6, Testcontainers, Docker.

## Disclaimer
Paymesh is an engineering project. It uses simulated providers and virtual money. It does not
process real payments.