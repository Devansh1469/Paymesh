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
(Diagram to be added in Phase 1.)

## 7. Key design decisions
See `docs/adr/`.

## 8. Failure scenarios (to be filled as we build)
- Provider times out after charging the customer
- Service crashes between provider call and ledger write
- Duplicate request while the first is still in flight

## 9. Open questions
- Sharding strategy for the ledger at scale