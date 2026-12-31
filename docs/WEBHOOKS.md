# Paymesh webhooks

Paymesh tells your server when a payment or a refund reaches a final state, so you do not have to poll.

## Events

| Event | When |
|---|---|
| `payment.succeeded` | A payment was captured |
| `payment.failed` | A payment could not be completed (declined, or no provider available) |
| `refund.succeeded` | A refund was paid out |
| `refund.failed` | The provider refused a refund for good |

A payment still being processed, and a refund still waiting on its provider, are not announced: you hear about them when they finish.

## Registering an endpoint

```
POST /webhooks/endpoints
{ "merchantId": "m-1", "url": "https://shop.example.com/paymesh", "eventTypes": ["payment.succeeded", "refund.succeeded"] }
```
Leave out `eventTypes` to receive every event. The response contains `secret`. **It is shown once and cannot be recovered**; store it like a password. The URL must use `https` and resolve to a public address.

## What you receive

```
POST /paymesh
Content-Type: application/json
Paymesh-Signature: t=1767261600,v1=5b3f...
Paymesh-Event-Id: 6f1c9e3a-...
Paymesh-Event-Type: payment.succeeded
Paymesh-Delivery-Attempt: 1

{"id":"6f1c9e3a-...","type":"payment.succeeded","version":1,"createdAt":"2026-12-31T10:00:00Z",
 "data":{"id":"...","merchantId":"m-1","amountPaise":49900,"method":"UPI","status":"SUCCEEDED",
         "createdAt":"...","updatedAt":"..."}}
```
Refund events carry `data.paymentId`. Failed events carry `data.failureReason`. New fields may be added within `version` 1: ignore fields you do not know.

Answer with any `2xx` within 10 seconds. Anything else, or no answer, means "try again".

## Verifying a webhook

**Always verify the signature, and always check the timestamp.** The signature is `HMAC-SHA256(secret, timestamp + "." + body)` in hex, over the **raw request body**, exactly as received. Do not parse and re-serialise it first.

The header is `t=<unix seconds>,v1=<hex>`. It can contain more than one `v1` while a secret is being rotated: accept the request if **any** of them matches. Reject a timestamp more than 5 minutes from your clock, so a captured request cannot be replayed later.

Python:
```python
import hashlib, hmac, time

def verify(secret: str, header: str, raw_body: bytes, tolerance: int = 300) -> bool:
    timestamp, signatures = None, []
    for part in header.split(","):
        key, _, value = part.partition("=")
        if key == "t":
            timestamp = int(value)
        elif key == "v1":
            signatures.append(value)
    if timestamp is None or not signatures or abs(time.time() - timestamp) > tolerance:
        return False
    expected = hmac.new(secret.encode(), f"{timestamp}.".encode() + raw_body, hashlib.sha256).hexdigest()
    return any(hmac.compare_digest(expected, s) for s in signatures)
```

Node.js (use the raw body, for example `express.raw({ type: 'application/json' })`):
```js
const crypto = require('crypto');

function verify(secret, header, rawBody, toleranceSeconds = 300) {
  let timestamp = null;
  const signatures = [];
  for (const part of header.split(',')) {
    const [key, value] = part.split('=');
    if (key === 't') timestamp = Number(value);
    else if (key === 'v1') signatures.push(value);
  }
  if (!Number.isFinite(timestamp) || signatures.length === 0) return false;
  if (Math.abs(Date.now() / 1000 - timestamp) > toleranceSeconds) return false;
  const expected = crypto.createHmac('sha256', secret).update(`${timestamp}.`).update(rawBody).digest('hex');
  return signatures.some((s) => s.length === expected.length &&
    crypto.timingSafeEqual(Buffer.from(s), Buffer.from(expected)));
}
```

## Delivery guarantees

- **At least once.** The same event can arrive more than once. Deduplicate on `Paymesh-Event-Id` (the same value as `id` in the body), and answer `200` for an event you already have.
- **In order, per payment.** A payment's events are sent one at a time: the next is not sent until the previous was delivered, or gave up. Events of different payments are independent and can interleave.
- **Retries.** After a failure Paymesh retries with growing pauses (5 seconds, doubling, up to an hour, with some randomness). Redirects are not followed.
- **Giving up.** After 24 hours without a success the delivery gives up (`DEAD`), and the payment's later events are released.
- **Replay.** `GET /webhooks/deliveries?merchantId=...&status=DEAD` shows what gave up and why (`lastStatusCode`, `lastError`). `POST /webhooks/deliveries/{id}/replay` with `{"merchantId": "..."}` sends the event again.

## Rotating the secret

`POST /webhooks/endpoints/{id}/rotate-secret` returns a new secret. For the next 24 hours (configurable, 1 minute to 7 days) every webhook is signed with **both** the new and the old secret, so you can deploy the new one with no downtime. After that only the new one signs.

## Pausing

`POST /webhooks/endpoints/{id}/disable` stops new events being queued for an endpoint. Events already queued wait until you enable it again.