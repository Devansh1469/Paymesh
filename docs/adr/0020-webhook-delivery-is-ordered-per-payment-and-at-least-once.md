# ADR-0020: Webhook delivery is ordered per payment, at least once, and persistent

Status: Accepted. Builds on ADR-0019 (recording and signing).

## Context
Merchant servers are slow, down for deploys, and sometimes wrong. Events must reach them in an order that makes
sense, survive their outages, and never become a way to probe or attack our own network.

## Decision
- **Order.** A delivery is claimable only if no earlier delivery of the same payment to the same endpoint is
  still pending. One payment's events therefore go out one at a time, while different payments and endpoints
  proceed independently. Ids are assigned in commit order by the notifier's row lock.
- **At least once.** Claiming leases a delivery. A worker that dies mid-send simply lets the lease expire and
  the event is sent again. Merchants deduplicate on the event id. Exactly-once is not achievable over HTTP.
- **Persistent retries.** Every non-2xx answer, timeout or network error is retried with a doubling backoff
  (5 s to 1 h) with +-20% jitter. A merchant breaks its handler during a deploy, and giving up on a 404
  after a few tries would lose events for no good reason. After 24 hours from the outcome a delivery gives up
  (DEAD), which releases the payment's later events. The merchant can replay it.
- **Concurrency.** A batch is sent on virtual threads with a per-endpoint cap, and the lease is longer than the
  worst case (batch size / cap x request timeout), so one slow merchant can neither hog threads nor outlast it.
- **Safety.** Redirects are never followed. The URL policy is checked again immediately before connecting.
  The response body is discarded. Failures are stored from a fixed vocabulary, never with an exception message,
  because the merchant can read the stored reason through our API and a message could name internal addresses.
- **Replay** creates a new delivery with its own retries and its own 24 hours. A unique index allows only one
  pending delivery of an event per endpoint, so two replays cannot both succeed.
- A disabled endpoint is not claimed, and is re-checked after a claim in case it was disabled meanwhile.

## Consequences
- A merchant outage of up to 24 hours loses nothing, and what they receive afterwards arrives in order
- A merchant that is down for longer has to replay. The dead-letter alert says so
- A stuck first event delays a payment's later events for up to 24 hours. That is the price of ordering
- Merchants must be idempotent. The documentation says so and shows how
- DNS can change between the URL check and the connection. A determined attacker controlling DNS can still win
  that race, so production should restrict this service's network egress as well
- Deliveries are polled every second, so the first attempt follows the outcome by about a second