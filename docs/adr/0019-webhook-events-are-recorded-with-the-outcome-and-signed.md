# ADR-0019: Webhook events are recorded with the outcome, signed, and sent only to safe URLs

Status: Accepted. Builds on ADR-0007 (transactional outbox).

## Context
Merchants need to hear about payment and refund outcomes without polling. A notification that can be lost
(sent after the commit, from memory) or that can describe something that never committed (sent before) is
worse than none. We are also about to make HTTP requests to URLs that strangers type in, and merchants must
be able to tell a genuine notification from a forged one.

## Decision
- **Recorded with the outcome.** The use cases call a `MerchantNotifier` inside the transaction that settles a
  payment or a refund. It writes the event and one delivery per subscribed enabled endpoint in that transaction, so
  the outcome and its notification exist together or not at all. A merchant with no subscribed endpoint produces no rows.
- **Ordering.** Deliveries to one endpoint for one payment are sent one at a time in id order (Part B). The notifier
  locks the payment row before inserting, so ids of one payment's events are handed out in commit order.
- **Idempotent.** The event id is derived from the event type and the payment or refund id, so announcing an outcome
  twice cannot create a second event.
- **Payload.** A small versioned envelope (`id`, `type`, `version`, `createdAt`, `data`). It exposes nothing internal:
  no provider, no attempts, no provider references. Everything exposed is a promise we then have to keep.
- **Signing.** `HMAC-SHA256(secret, timestamp + "." + body)`, sent as `Paymesh-Signature: t=<unix>,v1=<hex>`. The
  timestamp lets a merchant reject a replayed capture, and is taken at each attempt, so a late retry still verifies.
  During a rotation the header carries one `v1` per secret in use.
- **Secrets.** Signing needs the secret itself, so it cannot be stored as a hash. It is shown once, and stored encrypted
  with AES-256-GCM, with the endpoint id as associated data so a ciphertext copied to another row does not decrypt.
  The key comes from configuration, not from the database.
- **Rotation.** The previous secret keeps signing for an overlap (default 24 hours, 1 minute to 7 days).
- **SSRF.** A URL must use https, carry no credentials, and resolve only to public addresses, with every resolved
  address checked, including ranges reserved for other uses (loopback, private, link-local, carrier-grade NAT,
  unique-local IPv6, NAT64). Plain http and private addresses are separate, explicit, off-by-default settings that
  compose and tests switch on, and the service logs a warning when they are on.

## Consequences
- A payment cannot succeed without its notification being queued, and a rolled-back payment queues nothing
- A merchant can verify authenticity and freshness with a few lines of code, and rotate secrets without downtime
- A database leak alone does not reveal secrets. A leak of the database and the key does. Rotating the key itself
  is not supported yet
- URL checks happen at registration and again before each delivery, but DNS can change in between. A determined
  attacker who controls DNS can still win that race, so production should also restrict this service's network egress
- **There is no authentication anywhere in the API: `merchantId` is asserted, not proven.** Webhooks make this
  more serious than before, because a registered endpoint receives that merchant's data. This must be fixed
  (API keys or OAuth, with the merchant derived from the credential) before any real use
- The endpoint limit is soft: two simultaneous registrations could both pass it