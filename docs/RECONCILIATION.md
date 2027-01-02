# Reconciliation runbook

Reconciliation compares what a provider says it did (its settlement file) with what we recorded and with what the
ledger holds, and turns every disagreement into a **break**. It runs when asked; nothing schedules it yet. A cron job
or a scheduler that calls the two endpoints below, once a day per provider, is enough.

## Running it

```
POST /reconciliation/settlement-files/fetch   { "provider": "alpha", "from": "2026-12-31T00:00:00Z", "to": "2027-01-01T00:00:00Z" }
POST /reconciliation/runs                     { "settlementFileId": "<id from the fetch>" }
GET  /reconciliation/breaks?status=OPEN
```
Use consecutive, **non-overlapping** windows for one provider. A run that reports `"ledgerChecked": false` could not read
the ledger: it raised and cleared nothing about the ledger, so run it again when the ledger is back.

A file that is refused (HTTP 422) is never partly imported. The response lists what is wrong. Ask the provider for a
corrected file; do not edit one by hand.

## What each break means

| Break | Meaning | Usual cause | What to do |
|---|---|---|---|
| `UNCONFIRMED` charge | The provider moved money, and our record of that attempt is not a success | The provider charged the customer but its answer was lost, so we failed over or failed the payment | **`REVERSE_CHARGE`**: refunds the charge at that provider, so the customer is made whole |
| `UNKNOWN` | The provider moved money we have no record of | A charge from another system on the same account, or a bug | Find out what it is with the provider. Only **`ACKNOWLEDGE`** is offered: it may not be ours to reverse |
| `MISSING_AT_PROVIDER` | We recorded a success the provider does not list | The file is incomplete, or the provider never took the money | Ask the provider. `ACKNOWLEDGE` once understood |
| `AMOUNT_MISMATCH` | Both agree it happened, for different amounts | A provider-side fee or currency issue | Investigate with the provider. `ACKNOWLEDGE` once understood |
| `MISSING_IN_LEDGER` | We recorded a success the ledger has no entry for | The event was lost or dead-lettered | **`REPUBLISH`** (no note needed). The next run clears it if the ledger now has the entry |
| `LEDGER_AMOUNT_MISMATCH` | The ledger's entry has another total | A bug | Escalate: this is the ledger disagreeing with our own records |

A break that is no longer found by a later run becomes `CLEARED` by itself. A break a person resolved stays `RESOLVED`
even if the same disagreement is found again, so read the note before acting on it twice.

## Every action is attributable

`resolvedBy` and a note are required (the note is optional only for `REPUBLISH`), and both are stored with the break.
Until the API has authentication, `resolvedBy` is asserted and not proven (ADR-0022).

## What is not automatic

- Nothing runs by itself, and nothing moves money without a person choosing to
- A customer wrongly charged stays out of pocket until a person reverses the charge, so the alerts matter
- An unexpected provider refund line (`UNKNOWN` refund) needs a person: we never reverse a reversal