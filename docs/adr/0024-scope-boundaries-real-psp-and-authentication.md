# ADR-0024: Scope boundaries: a real PSP and authentication

Status: Accepted

## Context
The original plan ended with a real PSP sandbox adapter, and the API has never had authentication. Both were left out on
purpose, and the reasons are worth keeping.

## Decision
**Real PSP.** Razorpay, checked against its documentation, creates payments in the customer's browser against a server-side
order, and reports outcomes by signed webhook. There is no server-side "charge and get an answer" call, even in test mode.
Our `PaymentProvider.charge` is synchronous (Approved, Declined, Unavailable), so an adapter would have to pretend. It was not
built. Refunds, webhook signature checks and settlement reports do work server-side, but without a way to create a payment they
cannot be exercised end to end. A real integration would add an asynchronous flow: an awaiting-customer state, settlement driven
by verified provider webhooks (deduplicated by the provider's event id), idempotent replay that returns checkout details while
awaiting, and a reconciliation rule that does not treat an awaiting payment as a break.

**Authentication.** Not built. Every endpoint trusts the `merchantId` it is given. The fix is designed in docs/KNOWN_GAPS.md:
merchant API keys stored hashed, the merchant derived from the credential, a separate operator credential, and rate limits.

## Consequences
- The system is a complete orchestrator against a simulator and is honest about not being a payment processor
- It must not be exposed to an untrusted network as it stands
- Both items are the first things to build if the project continues