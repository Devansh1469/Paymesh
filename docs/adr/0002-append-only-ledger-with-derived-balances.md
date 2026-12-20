# ADR-0002: Append-only ledger with derived balances

Status: Accepted

## Context
A stored balance column must be updated on every payment. Concurrent updates can
be lost, and an overwritten value leaves no history to audit.

## Decision
Money movements are immutable journal entries made of postings. Balances are
computed from postings. Append-only is enforced by database triggers, and
"debits equal credits" is enforced by a deferred constraint trigger at commit,
as well as in the domain model. Mistakes are corrected with reversing entries.

## Consequences
- No lost-update bug is possible on balances; time-travel queries come for free
- Reads cost O(postings per account); snapshots will be added if needed
- Rules hold even when the application layer is bypassed
- Overdraft prevention will need per-account serialisation, added when required