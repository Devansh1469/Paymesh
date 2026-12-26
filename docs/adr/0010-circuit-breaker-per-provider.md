# ADR-0010: Circuit breaker per provider

Status: Accepted

## Context
Failover repairs one payment at a time, and the statistics shift traffic over a minute or
more. Between the two, a provider that has just died still receives a share of payments,
and every one of them wastes an attempt (and a timeout) before failing over.

## Decision
- Each provider is wrapped in a Resilience4j circuit breaker (core library, no Spring
  integration), as a decorator: breaker outside, statistics recorder inside, adapter at the
  centre. The recorder stays innermost so calls the breaker refuses are not counted as
  provider failures.
- The breaker is driven explicitly (`tryAcquirePermission`, `onSuccess`, `onError`) because
  providers return a sealed outcome and do not throw. Only unavailability, and exceptions,
  count as failures. Declines never do.
- Count-based window of 20 calls. The circuit opens when at least 10 calls are seen and half
  of them failed, stays open for 10 seconds, then admits 3 probes. All of this is configuration.
- The transition from open to half-open is timer-driven. Routing stops sending calls to an
  open provider, so a lazily triggered transition would never fire and nothing would recover.
- `PaymentProvider.isAvailable()` lets routing skip an open circuit. A health-filtering
  selector removes such providers from the candidate list. An empty list fails the payment
  at once with "no provider available".

## Consequences
- A dead provider costs about one window of calls (10) per instance, then none
- Breakers are local to an instance. The Redis statistics are shared. Together: the breaker
  reacts in seconds, the statistics decide how much traffic a recovering provider deserves
- Recovery speed depends on probe traffic. The scoring floor sends a provider about 1% of
  payments, so three probes can take a while at low volume. If the benchmark shows this is
  too slow, half-open providers can be given a probing boost
- A provider that fails slowly but never outright is not caught by this failure-rate window;
  a slow-call threshold can be added if the benchmark shows it matters