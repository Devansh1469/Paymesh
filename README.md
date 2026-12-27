# Paymesh

![CI](https://github.com/Devansh1469/Paymesh/actions/workflows/ci.yml/badge.svg)

A payment orchestrator with a self-verifying ledger.

Paymesh sits in front of several payment providers (PSPs), fails over when one is
unavailable, never charges twice for the same request, and records every rupee in an
append-only double-entry ledger whose rules are enforced by the database itself.

> **Status:** Phase 1 (MVP) complete. Adaptive routing, circuit breakers and continuous
> verification are next (see the roadmap).

## What works today
- **Idempotent payments.** `POST /payments` needs an `Idempotency-Key`. A retry returns the original
  payment, a concurrent duplicate is resolved by the database, and reusing a key for a different
  request is rejected.
- **PSP failover.** Providers are tried in order. Only a technical failure moves to the next one;
  an issuer decline is final, because retrying it elsewhere could double-charge.
- **Append-only ledger.** Balanced entries only (checked in the domain and again by a deferred
  constraint trigger at commit). Updates, deletes and truncates are rejected by the database.
  Balances are derived from postings, and can be read as of a past instant.
- **No lost bookkeeping.**A succeeded payment and its capture are queued in one local
  transaction (transactional outbox) and published to Kafka as a business event. The ledger
  owns the accounting rules, books the event idempotently, retries transient failures, and
  dead-letters poison messages. Payments keep succeeding while the ledger, Kafka or both are down.
- **Tested against real infrastructure.** Integration tests run on PostgreSQL in Testcontainers,
  including 16-thread races on both idempotency paths, and an end-to-end script proves the
  whole flow on the running stack.
- **Adaptive routing.** Providers are ranked on rolling success rate and latency kept in Redis,
  with weighted-random ordering so a recovering provider gets noticed. Routing fails open when Redis is down.
- **Circuit breakers.** Each provider has a breaker that opens when most of its recent calls fail,
  stops receiving traffic, and is probed back in after a pause.
- **Routing rules.** Operators steer payments by merchant, method and amount (prefer or exclude a
  provider) through an API, without a deploy.

## Architecture

```mermaid
flowchart LR
    M([Merchant]) -- "POST /payments<br/>Idempotency-Key" --> P[payment-service]
    P -- "charge, ranked on live stats,<br/>circuit breaker per provider" --> S["psp-simulator<br/>alpha / bravo / charlie"]
    P --- R[("Redis<br/>rolling provider stats")]
    P --- PDB[("payments DB<br/>payments, attempts, idempotency keys,<br/>routing rules, outbox")]
    P -. "outbox relay publishes<br/>PaymentCaptured" .-> K{{"Kafka<br/>payments.captured.v1"}}
    K --> L[ledger-service]
    K -. "poison / long outage" .-> D{{"dead-letter topic"}}
    L --- LDB[("ledger DB<br/>accounts, entries, postings")]
```

Each service owns its database and they only talk over HTTP. Both services use ports and
adapters: the domain has no framework imports, and the database and HTTP clients sit behind
interfaces.

## Run it

Prerequisites: Docker. (JDK 21 and Maven 3.9+ only to build and test outside Docker.)

```bash
docker compose -f infra/docker-compose.yml --profile app up -d --build --wait
```

| | |
|---|---|
| Payment API (Swagger UI) | http://localhost:8080/swagger-ui.html |
| Ledger API (Swagger UI) | http://localhost:8081/swagger-ui.html |
| PSP simulator admin | http://localhost:8082/admin/psps |

Try the failover yourself (PowerShell):

```powershell
$body = '{"merchantId":"merchant-1","amountPaise":49900,"method":"UPI"}'
Invoke-RestMethod -Method Post -Uri http://localhost:8080/payments -ContentType application/json -Headers @{"Idempotency-Key"="demo-1"} -Body $body

# kill provider alpha, then pay again with a new key
Invoke-RestMethod -Method Put -Uri http://localhost:8082/admin/psps/alpha -ContentType application/json -Body '{"errorPercent":0,"declinePercent":0,"minLatencyMillis":0,"maxLatencyMillis":0,"mode":"DOWN"}'
Invoke-RestMethod -Method Post -Uri http://localhost:8080/payments -ContentType application/json -Headers @{"Idempotency-Key"="demo-2"} -Body $body
```

The second response shows `alpha UNAVAILABLE` followed by `bravo APPROVED` in `attempts`.

### End-to-end proof

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\e2e.ps1 -IncludeLedgerOutage
```

It pays, kills a provider, retries with the same key, checks the ledger balances and money
is conserved, then stops the ledger, pays, restarts it, and checks the queued posting arrives.

## Tests

```bash
mvn verify          # unit + integration tests (Docker must be running for Testcontainers)
```

## Design decisions

| ADR | Decision |
|---|---|
| [0001](docs/adr/0001-store-money-as-integer-paise.md) | Money is integer paise, never floating point |
| [0002](docs/adr/0002-append-only-ledger-with-derived-balances.md) | Append-only ledger, balances derived from postings |
| [0003](docs/adr/0003-jdbc-over-jpa-for-the-ledger.md) | Explicit SQL instead of JPA for the ledger |
| [0004](docs/adr/0004-idempotent-posting-by-reference.md) | Ledger entries are idempotent by caller reference |
| [0005](docs/adr/0005-model-provider-outcomes-explicitly.md) | PSP outcomes are a sealed type; only outages trigger failover |
| [0006](docs/adr/0006-idempotency-claim-without-a-long-transaction.md) | Idempotency by claim row, no transaction across PSP calls |
| [0007](docs/adr/0007-transactional-outbox-for-ledger-postings.md) | Transactional outbox for ledger postings |

See the [design document](docs/DESIGN.md) for failure scenarios and known gaps.

## Roadmap

- [x] **Phase 1, MVP:** ledger, idempotent payments, simulated PSPs with failover, outbox to the ledger
- [x] **Phase 2, core (in progress):** adaptive routing, circuit breakers, rule engine, Kafka transport for the outbox
- [ ] **Phase 2, remaining:** continuous invariant verifier, Prometheus and Grafana dashboards, routing benchmark (fixed vs adaptive)
- [ ] **Phase 3, polish:** webhooks, reconciliation, refunds, Grafana dashboards, a real PSP sandbox adapter, chaos and load tests with published numbers

## Tech stack
Java 21, Spring Boot 4, PostgreSQL 16, Redis, Kafka, Resilience4j, Flyway, Testcontainers, Docker.
Planned: Prometheus/Grafana, k6.

## Disclaimer
Paymesh is an engineering project. It uses simulated providers and virtual money. It does not
process real payments.