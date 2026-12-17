# Contracts — source of truth

Nobody writes code for an inter-team endpoint until its contract is merged here **and tagged**.

| File | Provider → Consumer |
|---|---|
| `acquirer-switch.yaml` | switch-service, module `routing` (B) ← acquirer-service, modules `payment` and `merchant` (A) |
| `switch-issuer.yaml` | issuer-service, module `authorization` (C) ← switch-service, module `routing` (B) |
| `issuer-card.yaml` | card-service (C) ← issuer-service, module `authorization` (C): internal live card check, not exposed by the gateway |
| `merchant-service.yaml` | acquirer-service, module `merchant` (A) ← merchant-web, through the gateway: merchants and terminals |
| `clearing-file.schema.json` | switch-service, module `clearing` (B) → issuer-service, module `reconciliation` (C) |
| `events/` | message schemas on RabbitMQ |
| `common/` | statuses, refusal codes, money, error format — referenced by all |
| `switch-fraud.yaml` | fraud-service, module `detection` (B) ← switch-service, module `routing` (B) |
| `switch-token.yaml` | fraud-service, module `token` (B) ← switch-service (B), card-service (C) |

Service names follow ADR-0004 (8 services, some with two modules). A contract names the **service**
that is called (its Eureka name and port) and, in brackets, the **module** that owns the code.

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
