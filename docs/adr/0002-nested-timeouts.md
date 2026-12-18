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

The switch also calls fraud-service, module `detection`, and, for wallet payments,
fraud-service, module `token`, before calling the issuer (ADR-0004). The 3 s of the switch are
end to end (see `issuer-service.provides-to.switch-service.yaml`): the calls are sequential and add up.

| Call | Timeout |
|---|---|
| switch → fraud-service `/api/fraud/evaluate` (module detection) | 300 ms |
| switch → fraud-service `/api/tokens/resolve` (module token, wallet only) | 500 ms |
| switch overhead (routing, journal, network) | 200 ms |
| card-service → fraud-service `/api/tokens` create / revoke (not on the payment path) | 1000 ms |

Classic card: 300 + 2000 + 200 = 2500 ms. Wallet: 300 + 500 + 2000 + 200 = 3000 ms, the whole
3 s budget, with no retry inside the same authorization.

On timeout, 5xx or network error the switch refuses the payment (`BANQUE_INDISPONIBLE`): never
accepted by default, never a debit, no reversal (the issuer was not called). It is a technical
failure, not a suspicion: `SUSPICION_FRAUDE` is only for a `DENY` answer or a refused token
(changed after CFL-25, Sprint 2).

Why 300 ms for fraud and not 500 ms: with 500 ms a wallet payment would need 3200 ms, above the
3 s budget. fraud-service targets < 100 ms, so 300 ms is a safety limit.

Contracts: `fraud-service.provides-to.switch-service.yaml`, `fraud-service.provides-to.card-service.yaml`.
