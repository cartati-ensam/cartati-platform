# Contracts — source of truth

Nobody writes code for an endpoint that another service or app calls until it is in its contract file here **and the sprint tag exists**.

## One file per provider → consumer pair

File name: `<provider>.provides-to.<consumer>.yaml`. The provider implements it, the consumer calls it. If two services call each other, that's two files.

| File | Provider (implements) | Consumer (calls) |
| --- | --- | --- |
| `switch-service.provides-to.acquirer-service.yaml` | switch-service, module `routing` (B, P3 Azar) | acquirer-service, modules `payment` (P1 Hanane) and `merchant` (P2 Mohamed) |
| `switch-service.provides-to.teacher.yaml` | switch-service, module `routing` (B, P3 Azar) | the fault-mode admin page and the scenarios, role ENSEIGNANT |
| `fraud-service.provides-to.switch-service.yaml` | fraud-service, modules `detection` and `token` (B, P4 Safia) | switch-service, module `routing` (B, P3 Azar) |
| `fraud-service.provides-to.card-service.yaml` | fraud-service, module `token` (B, P4 Safia) | card-service (C, P6 Soufiane): wallet tokens |
| `issuer-service.provides-to.switch-service.yaml` | issuer-service, module `authorization` (C, P5 Btissam) | switch-service, module `routing` (B, P3 Azar) |
| `issuer-service.provides-to.cardholder-app.yaml` | issuer-service, modules `authorization` (C, P5 Btissam) and `reconciliation` (C, P7 Mouad) | cardholder-app (C, P6 Soufiane) |
| `issuer-service.provides-to.card-service.yaml` | issuer-service, module `authorization` (C, P5 Btissam) | card-service (C, P6 Soufiane) |
| `card-service.provides-to.issuer-service.yaml` | card-service (C, P6 Soufiane) | issuer-service, module `authorization` (C, P5 Btissam) |
| `acquirer-service.provides-to.merchant-web.yaml` | acquirer-service, modules `merchant` (P2 Mohamed) and `payment` (P1 Hanane) | merchant-web (A) |
| `acquirer-service.provides-to.cardholder-app.yaml` | acquirer-service, module `merchant` (A, P2 Mohamed) | cardholder-app (C, P6 Soufiane): shop name |
| `switch-service.provides-to.issuer-service.yaml` | switch-service, module `clearing` (B, P4 Safia) | issuer-service, module `reconciliation` (C, P7 Mouad): download of the clearing file |
| `clearing-file.schema.json` | switch-service, module `clearing` (B, P4 Safia) | issuer-service, module `reconciliation` (C, P7 Mouad) |
| `events/` | message schemas on RabbitMQ (producer and consumers in [events/README.md](events/README.md)) | |
| `common/` | statuses, refusal codes, money, error format, referenced by all | |

Only endpoints that another service or app calls go here. An app calling its own team's backend, written by the same person, uses that service's Swagger.

Service names follow ADR-0004 (8 services, some with two modules). A contract names the **service**
that is called (its Eureka name and port) and, in brackets, the **module** that owns the code.

Former names (before Sprint 2): `acquirer-switch.yaml`, `switch-issuer.yaml`, `issuer-card.yaml`, `merchant-service.yaml`, `switch-fraud.yaml`, `switch-token.yaml`.

## One sprint = one git tag

- Each operation carries `x-sprint` (the sprint where it is coded) and `x-tickets` (the Jira tickets).
- Before a sprint starts, its endpoints are added here, approved by provider and consumer, merged, then tagged: `contracts-sprint-2`, `contracts-sprint-3`…
- What each person must expose in a sprint: [docs/sprints/](../docs/sprints/).
- Team repos reference the tag in `pom.xml` (`contracts.version`) and generate code from
  `https://raw.githubusercontent.com/cartati-ensam/cartati-platform/<tag>/contracts/<file>`.
- Backward-compatible change (new optional field, new endpoint) → minor bump of `info.version`.
  Breaking change → major bump, and every consumer agrees in the change request.

## Shared rules (cahier §5)

- Amounts: `amountMinor` integer **cents** in messages; `BigDecimal` in code; never `double`.
- `transactionId`: UUID created by Team A, unchanged end to end, in every log line.
- Same request twice → one debit, same response (idempotency key = `transactionId`, `refundId`, or the `Idempotency-Key` header).
- A timeout triggers a reversal, never a second debit.
- PAN masked everywhere except at the issuer; never PAN / CVV / OTP in logs.
- Dates: ISO 8601, UTC (`2027-01-15T10:00:00Z`).
- Errors: RFC 7807 `application/problem+json` with a stable `code`.
