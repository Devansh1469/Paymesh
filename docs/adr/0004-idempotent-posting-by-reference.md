# ADR-0004: Idempotent posting by caller reference

Status: Accepted

## Context
Payment callers retry on timeouts, and webhooks are delivered more than once.
Posting the same movement twice would create money. Two retries can also arrive
at the same instant.

## Decision
Every journal entry carries a caller-supplied `reference` with a UNIQUE
constraint. The append is `INSERT ... ON CONFLICT DO NOTHING`. If nothing was
inserted, the stored entry is loaded: identical postings mean a harmless replay
(HTTP 200, original returned), different postings mean a conflict (HTTP 409).

## Consequences
- Duplicates are resolved by the database, so concurrent replays are safe
- A reused reference for a different movement fails loudly
- Callers must derive references deterministically (e.g. `payment:<id>:capture`)
- References are retained forever, since entries are never deleted