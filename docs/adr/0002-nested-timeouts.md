# ADR-0002 — Nested timeouts and reversal ownership

- Status: proposed
- Date: 2026-12-11

## Context

If the acquirer gives up before the switch, the acquirer shows "pending" while the issuer
may still approve and debit.

## Decision

Issuer < 2 s, switch timeout 3 s → switch sends the reversal, acquirer timeout 5 s →
EN_ATTENTE, then `GET /authorizations/{transactionId}` for the final status.
The switch alone decides reversals. Reversals are idempotent on `transactionId`;
a reversal received before the authorization is recorded, and the late authorization is refused.

## Consequences

The acquirer never shows AUTORISEE without a confirmed answer; no double debit on retry.


## Addendum (CFL-25): calls made by the switch before the issuer

The switch also calls fraud-service and, for wallet payments, token-service
before calling the issuer.

| Call | Timeout |
|---|---|
| switch → fraud `/evaluate` | 500 ms |
| switch → token `/resolve` (wallet only) | 500 ms |
| card-service → token create / revoke (not on the payment path) | 1000 ms |

Worst case (wallet): 500 + 500 + 3000 = 4000 ms, under the 5000 ms acquirer
timeout, leaving 1000 ms for routing and journal. Classic card: 500 + 3000 = 3500 ms.

On timeout, 5xx or network error the switch refuses the payment
(`SUSPICION_FRAUDE`): never accepted by default, never a debit.

Why not 1000 ms: fraud 1000 + token 1000 + issuer 3000 = 5000 ms, no margin
left before the acquirer gives up (it would show EN_ATTENTE for a payment the
switch is still processing).

fraud-service targets < 100 ms, so 500 ms is a safety limit.
Contracts: `switch-fraud.yaml`, `switch-token.yaml`.
