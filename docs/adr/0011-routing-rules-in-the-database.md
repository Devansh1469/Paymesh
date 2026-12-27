# ADR-0011: Routing rules stored in the database

Status: Accepted

## Context
Operators need to steer routing for specific merchants, payment methods or amount ranges
("UPI under Rs 500 prefers bravo", "never use charlie for merchant X") without a deploy.
These policies must combine predictably when several apply to one payment.

## Decision
- A rule has optional criteria (merchant, method, amount range), an effect (PREFER or
  EXCLUDE), a provider and a priority. Criteria are flat columns, validated by CHECK
  constraints, and compiled in memory into composable `Condition` objects (specification
  pattern).
- Evaluation is a pure function. EXCLUDE beats PREFER on the same provider. PREFER rules are
  ordered by priority, then by age, so the result never depends on storage order.
- Rules apply as a selector decorator between ranking and health filtering, so a preferred
  provider with an open circuit is still skipped. They apply under both routing strategies.
- Rules are read through an in-memory cache refreshed every few seconds. A failed refresh
  keeps the last good rules. A generation counter stops a reload that raced with a change from
  overwriting it.
- Rules are disabled, never deleted. A rule may only name a configured provider.

## Consequences
- No database query on the payment path, and a database blip does not change routing
- A rule change is visible on the instance that handled it at once, and on others within the
  refresh interval
- A rule excluding every provider makes matching payments fail fast. That is an operator
  decision, and the API accepts it
- Known gap: the rules API has no authentication or audit trail. Anyone who can reach it can
  change routing, so production use needs both
- Only conjunctions of criteria can be stored. `or` and `negate` exist on `Condition` for
  future use; a richer criteria model would need a JSON column
- Precedence is by priority alone; specificity is not considered. A broad high-priority rule overrides a narrow low-priority one, so operators must set priorities deliberately