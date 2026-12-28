# ADR-0016: Observability and how routing is benchmarked

Status: Accepted

## Context
Correctness and resilience were built in, but nothing showed them working. Claims such as "traffic
moves away from a failing provider" or "payments survive Kafka being down" need evidence an
outsider can see and repeat.

## Decision
- Metrics are published with Micrometer and scraped by Prometheus. Business and resilience signals
  come first: payments by outcome, calls per provider by outcome, circuit state, queued and
  dead-lettered captures, consumer outcomes, and the verifier's status. Counters are registered at
  startup so `rate()` and alerts work before the first event.
- Declines are not failures in any metric or alert, matching routing and the circuit breaker.
- Gauges that read the database are cached for a few seconds, and an unreadable source reports NaN,
  never zero.
- The dashboard and the alert rules are files in the repository and provisioned at startup, so they
  are reviewed and reproducible. No Alertmanager is wired in; the rules show what would page.
- The routing benchmark holds everything constant except the strategy: the same constant arrival
  rate, the same fault at the same time, a recreated service (fresh breakers) and cleared Redis
  statistics for each run. Alpha is degraded to slower than the client timeout, the most common
  real failure. After each run the benchmark waits for the outbox to drain and asks the verifier
  whether the books balanced.
- Per-phase figures come from k6 tags, with the fault window fixed in advance (30 s to 90 s).

## Consequences
- Every resilience claim in the README can be shown on the dashboard
- The numbers are from simulated providers on one laptop. They show the shape of the difference,
  not production performance, and they vary from run to run
- Adaptive routing recovers conservatively by design: a provider's recent failures stay in the
  five-minute window, so after it heals traffic returns gradually. The "recovered" phase shows
  this honestly. If it proves too slow, half-open providers can be given a probing boost (ADR-0010)
- Gaps: no distributed tracing, no per-merchant metrics, and a metrics outage is only visible as
  missing data