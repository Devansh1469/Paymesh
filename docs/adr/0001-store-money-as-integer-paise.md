# ADR-0001: Store money as integer paise

Status: Accepted

## Context
Floating-point types (`double`) cannot represent most decimal fractions exactly,
which causes rounding errors in financial calculations.

## Decision
All amounts are stored as `long` paise. The `Money` value object enforces
non-negative values and overflow-safe arithmetic. The database uses `BIGINT`.

## Consequences
- Exact arithmetic, and simple equality checks for the ledger invariant
- Conversion to rupees happens only at display boundaries
- Single currency (INR) for now. Multi-currency would need a currency field