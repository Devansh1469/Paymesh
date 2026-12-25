# ADR-0009: Routing fails open when its statistics are unavailable

Status: Accepted

## Context
Adaptive routing reads and writes provider statistics in Redis on the payment path. If
Redis is unreachable, or merely slow, the router must not be the reason a payment fails or
slows down. A timeout on every call would add its full length to every payment, twice.

## Decision
- Statistics are recorded by a decorator around each provider, so the payment code is
  unchanged. The decorator wraps the real adapter directly, so calls refused before reaching
  the PSP (by a circuit breaker, later) are never counted as provider failures.
- Any failure to read statistics makes the selector return the configured order. Any
  failure to write them is logged and absorbed.
- A cooldown gate is shared by reads and writes. After a failure Redis is skipped for five
  seconds. Then exactly one caller probes it: success reopens the gate, failure starts
  another cooldown.
- Redis calls carry short timeouts, and Redis is excluded from the service's health check,
  so its outage does not take the payment service out of rotation.
- `paymesh.routing.strategy` switches between `fixed` and `adaptive`, so the baseline stays
  available for comparison.

## Consequences
- A dead Redis costs one slow probe per five seconds, not a delay on every payment
- While Redis is down every payment uses the configured order, which is today's behaviour
- Statistics recorded during an outage are lost; the windows refill within a minute of recovery
- A cooldown gate per instance means each instance finds out about an outage on its own