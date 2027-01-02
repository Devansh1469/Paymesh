# ADR-0021: Settlement files are strict, all-or-nothing, immutable evidence

Status: Accepted. Prepares the reconciliation in Week 10, Part B, and closes the gap noted in ADR-0005.

## Context
Our own records can be internally consistent and still wrong about the outside world: a provider can charge a
customer while we record a timeout (ADR-0005), report a different amount, or hold money we never asked it to.
The only independent account of what a provider did is its own settlement file. Reconciliation is only as good as
the file it trusts.

## Decision
- A settlement file is validated completely before anything is stored: header and version, column header, every
  row's type, references, amount and time, no duplicate references, every row inside the file's own window, and an
  END trailer whose row count and totals agree with the rows. One problem rejects the whole file; up to twenty are
  reported with their line numbers. Importing "the good rows" would let half a file pass as a whole one, and the
  trailer exists precisely to catch a file that was cut short.
- References are restricted to `A-Z a-z 0-9 : . _ -`, amounts to positive whole paise without a sign, decimals or
  leading zeros. There are no quoting rules to get wrong, and a reference cannot carry anything but itself.
- Size is bounded (5,000,000 characters, 100,000 rows), so a broken or hostile upload cannot exhaust memory.
- Import is idempotent: the SHA-256 of the exact bytes, with the provider, is unique, so the same file imported
  twice (even by two requests at once) is stored once. Lines are written in the same transaction as the file.
- Stored files and lines are immutable. The tables reject UPDATE, DELETE and TRUNCATE, like the ledger, because they
  are evidence. A corrected file from the provider is a new file with a new checksum.
- A file is imported only for a provider we have, and a fetched file must be for exactly the window requested.
- A provider's file is obtained through a port. The simulator's adapter reports failures from a fixed vocabulary,
  because the message reaches API callers and an exception message could name an internal address.
- Our merchant reference, which the provider echoes, is the join key (Part B). The provider's own reference is
  compared, not trusted as the key: a charge that timed out has no provider reference on our side.

## Consequences
- A bad file stops reconciliation for that provider and day instead of producing a misleading result, and an alert
  says so
- The simulator can lie in the ways real files do (missing, altered, phantom lines, truncation), so every kind of
  break can be produced on demand
- Evidence cannot be tidied up after the fact, even by an operator with SQL access, short of disabling triggers
- Real provider files carry fees, taxes and payout ids that this format does not. Those need a richer format
  and a mapping per provider
- A provider that revises its file for a window produces a second stored file; deciding which one reconciliation
  uses is part of the next step