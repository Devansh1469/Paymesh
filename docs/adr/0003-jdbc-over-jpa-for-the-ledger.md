# ADR-0003: Spring JDBC over JPA for the ledger

Status: Accepted

## Context
The ledger only inserts immutable rows and runs aggregate queries. JPA's value
(entity state tracking, lazy loading, dirty checking) does not apply, and it
hides the SQL that matters most in a financial system.

## Decision
Use `JdbcClient` with explicit SQL behind repository interfaces owned by the
domain, so the persistence technology can change without touching business rules.

## Consequences
- Every query and lock is visible and reviewable
- Row mapping is written by hand
- The payment service may still use JPA where it fits