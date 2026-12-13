# Contracts — source of truth

Nobody writes code for an inter-team endpoint until its contract is merged here **and tagged**.

| File | Provider → Consumer |
|---|---|
| `acquirer-switch.yaml` | switch-service (B) ← acquirer-service (A) |
| `switch-issuer.yaml` | issuer-auth-service (C) ← switch-service (B) |
| `issuer-card.yaml` | card-service (C) ← issuer-auth-service (C): internal live card check, not exposed by the gateway |
| `clearing-file.schema.json` | clearing-service (B) → reconciliation-service (C) |
| `events/` | message schemas on RabbitMQ |
| `common/` | statuses, refusal codes, money, error format — referenced by all |

## Versioning

- Tag every approved state: `contracts-v1.0`, `contracts-v1.1`…
- Team repos reference the tag in `pom.xml` (`contracts.version`) and generate code from
  `https://raw.githubusercontent.com/cartati-ensam/cartati-platform/<tag>/contracts/<file>`.
- Backward-compatible change (new optional field, new endpoint) → minor bump.
  Breaking change → major bump, and all impacted teams agree in the change request.

## Shared rules (cahier §5)

- Amounts: `amountMinor` integer **cents** in messages; `BigDecimal` in code; never `double`.
- `transactionId`: UUID created by Team A, unchanged end to end, in every log line.
- Same request twice → one debit, same response (idempotency key = `transactionId`).
- A timeout triggers a reversal, never a second debit.
- PAN masked everywhere except at the issuer; never PAN / CVV / OTP in logs.
- Dates: ISO 8601, UTC (`2027-01-15T10:00:00Z`).
- Errors: RFC 7807 `application/problem+json` with a stable `code`.
