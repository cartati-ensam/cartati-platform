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
