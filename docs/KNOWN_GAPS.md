# Known gaps and deliberate scope boundaries

Written so that a reviewer finds the honest version here rather than by digging. Each item says what is missing, why it
matters, and how I would fix it.

## Not built, and the most important to know

| Gap | Why it matters | How I would fix it |
|---|---|---|
| **No authentication or authorization.** `merchantId` is asserted, not proven, and the admin endpoints (routing rules, reconciliation, verifier, webhooks) are open | Anyone who can reach the API can act as any merchant or operator. Webhooks make it worse: a registered endpoint receives that merchant's data | API keys per merchant, stored as salted hashes, with the merchant **derived from the credential** and never from the request body. A separate operator credential (or OAuth with scopes) for admin endpoints. Rate limiting per key |
| **Reconciliation is not scheduled.** It runs when asked, and one that has never run raises no alert | Silence is itself a failure | A daily scheduled fetch and run per provider for the previous window, and an alert on the last-run gauge that already exists |
| **A lost response still charges the customer** until an operator reverses it (ADR-0022) | The customer is out of pocket for a while | Ask the same provider again with the same reference before failing over. The simulator already deduplicates by reference. Designed, not built, because it needs a "provider deduplicates" capability so it cannot be applied to one that does not |

## Deliberately out of scope

| Item | Reason |
|---|---|
| **A real PSP integration (Razorpay)** | A real provider (I checked Razorpay's documentation) has no server-side "create a paid payment" call: the customer pays in a browser Checkout against an order, and we learn the outcome from a signed webhook. Our synchronous `charge()` cannot model that. A real integration needs an asynchronous flow: a new awaiting-customer state, webhook-driven settlement, and changes to idempotency replay, reconciliation and merchant webhooks. That is a subsystem, so I stopped and recorded why (ADR-0024) |
| Chaos and soak testing beyond the routing benchmark | Diminishing returns for the learning goal. The failure scenarios that matter each have an integration test and an end-to-end step |
| Multi-node infrastructure | Single-node Kafka, Redis and PostgreSQL. High availability is not part of what this project demonstrates |

## Known limits of what is built

- **Dead letters have no automated replay** (the Kafka dead-letter topic and DEAD outbox rows). Alerts fire, a person replays
- **A pending refund cannot be cancelled.** It retries until the provider answers
- **Webhook URL checks** happen at registration and before each send, but DNS can change in between. Production also needs network egress restrictions
- **Webhook secret encryption key** cannot be rotated without re-registering endpoints
- **The verifier's tamper evidence** is only as strong as its checkpoint volume. Production needs a write-once store (ADR-0015)
- **Reconciliation windows** for one provider must not overlap, and real provider files (fees, taxes, payout ids, their own reference formats) need a mapping layer
- **A `PROCESSING` payment is recovered by failing it, not resuming it** (ADR-0023)
- **Observability** is metrics and logs. There is no distributed tracing
- **CI** runs the unit and integration tests. It does not run the Docker end-to-end script or the benchmark
- The simulator is a test tool: in-memory, unbounded, and not a model of any real provider's behaviour