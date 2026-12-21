# ADR-0005: Model provider outcomes explicitly

Status: Accepted

## Context
A PSP call can end in approval, an issuer decline, or a technical failure (timeout,
5xx). Treating all non-approvals as errors makes failover unsafe: retrying a decline on
another PSP can charge a customer twice or hammer the issuer.

## Decision
`PaymentProvider.charge` returns a sealed `ChargeOutcome` (Approved, Declined,
Unavailable) and does not throw for expected failures. Only Unavailable triggers
failover. Adapters map transport errors and timeouts to Unavailable.

## Consequences
- The compiler forces callers to handle every outcome
- Failover policy is one small, testable rule
- Unavailable after a timeout may hide a successful charge; Phase 2 reconciliation
  and per-attempt PSP references exist to close that window