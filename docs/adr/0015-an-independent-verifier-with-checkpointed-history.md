# ADR-0015: An independent verifier with checkpointed history

Status: Accepted

## Context
The ledger enforces its rules itself: constraint triggers reject unbalanced entries, and
append-only triggers reject edits. Those guards sit in the same database, and in the same
deployment, as the data they protect. Someone with enough access can switch them off, and
arithmetic checks alone cannot see a rewrite that keeps every entry balanced (for example,
two postings of one entry both raised by the same amount).

## Decision
- A separate process, `verifier-worker`, checks the ledger's data every few seconds and
  publishes the result as metrics, a REST endpoint and log lines on status changes.
- It reads the ledger database directly, which is the one deliberate exception to "services
  never share tables". An independent check must not depend on the code it checks. The
  session is made read-only (the PostgreSQL driver only enforces `setReadOnly` inside explicit
  transactions, so the whole session is set read-only). Production should also give it a role
  with only SELECT.
- Six checks: global balance, per-entry balance, at least two postings per entry, no orphan
  postings, valid postings, and history intact.
- History uses checkpoints: a digest (a sum of per-entry fingerprints of id, reference,
  creation time and postings) over all entries up to a sequence number, taken once those
  entries are older than a settle margin. Each run recomputes the digest of the checkpointed
  range and compares. A difference means an entry was edited, removed, or inserted behind the
  checkpoint.
- The settle margin exists because a transaction can hold a low sequence number and commit
  later. Checkpointing too early would turn that ordinary delay into a false alarm.
- Checkpoints live in a file on a separate volume, written atomically. Tamper evidence must
  not live in the database it protects. An unreadable file is an ERROR, never a fresh start.
- After a failure the checkpoint is not overwritten, so the alarm persists until the data is
  restored or someone deliberately deletes the file after investigating.
- A check that cannot run is ERROR, never PASS, and a violation outranks an ERROR.
- No endpoint touches the checkpoint.

## Consequences
- Tampering that keeps the books balanced is detected, not only tampering that breaks them
- The verifier is only as trustworthy as its checkpoint. Someone who can write both the ledger
  database and the checkpoint volume can erase the trail; production needs a write-once store
  (object storage with retention, or a separate team's database) for checkpoints
- Each run recomputes a digest over every checkpointed entry. That is fine at this scale; the
  production answer is a digest per fixed-size segment, so only recent segments are rechecked
- After restoring the ledger from a backup, the checkpoint must be deleted by hand, which is
  a deliberate and auditable act
- Cross-checking the ledger against the payment database (reconciliation) is separate work,
  planned for Phase 3