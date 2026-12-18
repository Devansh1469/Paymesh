# Paymesh

![CI](https://github.com/Devansh1469/paymesh/actions/workflows/ci.yml/badge.svg)

A payment orchestrator with a self-verifying ledger.

Paymesh sits in front of multiple payment providers (PSPs), routes each payment
to the best one using live health data, fails over automatically, and records
every rupee in an append-only double-entry ledger that continuously proves
its own correctness.

> **Status:** Phase 0 (foundation). Work in progress.

## Highlights (planned)
- Adaptive routing across multiple PSPs with circuit breakers and failover
- Idempotent payment APIs (safe retries, no double charges)
- Append-only double-entry ledger with event sourcing and time-travel queries
- Background invariant checker and provider reconciliation
- Chaos and load testing with published results

## Tech stack
Java 21, Spring Boot 3, PostgreSQL, Redis, Kafka, Resilience4j,
Docker, Prometheus/Grafana, Testcontainers, k6

## Repository layout
| Module | Purpose |
|---|---|
| `common` | Shared domain types (e.g. `Money`) |
| `payment-service` | Payment API, idempotency, routing, provider adapters |
| `ledger-service` | Accounts, journal entries, balances |
| `psp-simulator` | Fake payment providers with configurable failures |
| `infra` | Docker Compose and monitoring config |
| `docs` | Design doc and architecture decision records |

## Running locally
Prerequisites: JDK 21, Maven 3.9+, Docker.

    docker compose -f infra/docker-compose.yml up -d   # start PostgreSQL
    mvn verify                                         # build and test

## Documentation
- [Design document](docs/DESIGN.md)
- [Architecture decisions](docs/adr)

## Disclaimer
Paymesh is an engineering project. It uses simulated providers and virtual
money. It does not process real payments.