# ADR-0008: Route on rolling provider statistics

Status: Accepted

## Context
A fixed provider order sends every payment to the first provider until it fails outright,
and keeps doing so while it is only degraded. Failover repairs each payment but not the
routing: every payment pays the cost of the failed attempt first.

## Decision
- Each call's outcome and latency are recorded in Redis, in 10-second buckets per provider
  that expire after 10 minutes. Routing reads a recent window (about 1 minute) and an
  extended window (about 5 minutes) in one pipelined round trip.
- Only unavailability counts as a failure. A decline means the provider answered.
- Score = availability^4 / (1 + averageLatency / 500 ms), floored at 0.01. The recent window
  is used when it has at least 10 calls, otherwise the extended one. A provider with neither
  is unmeasured and gets the maximum score, so it is tried.
- Providers are ordered by weighted random sampling on the score instead of picking the top
  one. The complete order is the failover order.

## Consequences
- A degraded provider is starved within seconds, yet keeps about 1% probe traffic, so
  recovery is noticed without a manual reset
- Healthy providers share load in proportion to speed, and no instance herds onto one provider
- Each payment adds one Redis round trip to routing, and one more to record the outcome
- The statistics are shared across instances; clock skew between instances only blurs
  bucket edges
- The scoring constants are guesses until the Week 7 benchmark; they are configuration so
  they can be tuned from data
- Redis being unreachable must not fail payments; that fallback is the next step (ADR-0009)