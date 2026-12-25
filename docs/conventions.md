# Conventions

## Pinned versions (every repo uses exactly these)

| | Version |
|---|---|
| Java | 21 |
| Spring Boot | 3.3.5 |
| Spring Cloud | 2023.0.3 |
| springdoc-openapi | 2.6.0 |
| PostgreSQL | 16 |
| RabbitMQ | 3.13 |
| Angular | 17+ |
| Node (CI) | 20 |

Changing one is a ticket for the project manager (DevOps lead), applied to all repos at once.

## Git

Two long-lived branches in every repo (since 2026-12-25):

| Branch | Holds | Deployed |
|---|---|---|
| `develop` | the integration of finished tickets: every ticket branch is merged here | no: CI runs the tests on the PR, nothing goes to the server |
| `main` | what runs on the shared environment | yes: each merge pushes the images and deploys on the VPS (`deploy/vps/README.md`) |

- Start a ticket from an up-to-date `develop`: `git switch develop`, `git pull`, then
  `git switch -c feature/CFL-42-automatic-reversal` (or `fix/CFL-57-double-debit`).
- The ticket's PR targets **`develop`**, never `main`.
- When a piece of work is finished and tested together on `develop`, the project manager opens a PR
  **`develop` → `main`**, titled `Release: <what it brings>`. Merging it deploys.
- An urgent fix of the server: branch from `main`, PR into `main`, then merge `main` back into `develop`.
- Commit: `CFL-42 add automatic reversal`
- PR title starts with the Jira key. `main` and `develop` are protected: PR only, 1 approval, CI green, no
  force-push.
- Ticket PRs into `develop`: squash merge. `develop` → `main`: merge commit (keeps `develop` and `main` in step).

## Code

- Package `com.cartati.<service>`, layers `domain / dto / repository / service / web / client / messaging / exception / config` (same as the starter example).
- A service that holds several modules (ADR-0004) puts the layers under each module: `com.cartati.<service>.<module>.<layer>`, and shared configuration in `com.cartati.<service>.shared`. A module uses another only through its `service` package (checked by `ModuleBoundariesTest`). Flyway: one folder per module, `db/migration/<module>`; first module V1–V99, second module V100 and up.
- Money: `amountMinor` (Long, cents) in DTOs/messages, `BigDecimal` in domain logic. Never `double`/`float`.
- Every table keyed by a payment has a `UNIQUE (transaction_id)`.
- Balance updates: one local transaction, protected by `@Version` or `SELECT … FOR UPDATE`.
- `@Transactional` on public methods called from another bean — no self-invocation, no private methods.
- Put `transactionId` in the MDC at the entry of each request; it appears in every log line (`cartati-common`: `TransactionIdMdcFilter`, `TransactionMdc`).
- Never log PAN, CVV, OTP or request bodies containing them. Safety net: include `com/cartati/common/logging/console-appender.xml` in `logback-spring.xml` (masks them anyway).
- Errors: `Problem` + `ErrorCode` of `cartati-common` (RFC 7807, `application/problem+json`).
- `pan_hash` = HMAC-SHA256 of the PAN with a secret key (never a plain SHA-256: a PAN is guessable by brute force). Full PAN encrypted only in `card_db` and `fraud_db` (the `token` module).
- Dates: `Instant` / UTC everywhere.
- Schema changes only through Flyway; `ddl-auto: validate`.

## Tracing: find a payment by its transactionId (CFL-54)

One payment = one trace in Zipkin, searchable by `transactionId`. Every service on the payment path
(acquirer, switch, fraud, issuer, card) does these three things:

1. In `application.yml`, under `management.tracing` (next to `sampling`):

   ```yaml
   baggage:
     remote-fields: transactionId        # travels as the HTTP header "transactionId"
     tag-fields: transactionId           # Zipkin tag: search transactionId=<id>
     correlation:
       fields: transactionId             # copied into the MDC: logs print txn=<id>
   ```

2. Where the `transactionId` is first known in a request (usually the controller), put it in the trace:

   ```java
   try (BaggageInScope b = tracer.createBaggageInScope("transactionId", transactionId.toString())) {
       return service.handle(request);   // io.micrometer.tracing.Tracer, injected
   }
   ```

   Calls made inside that block carry it to the next service. A service that receives the header gets
   it without doing anything; step 2 still matters when the caller has no tracing config.

3. Build every HTTP client from the `RestClient.Builder` (or `WebClient.Builder`) **bean** that Spring
   injects. `RestClient.create()` or `new RestTemplate()` don't send the trace headers, so the trace stops there.

Only the `transactionId` goes in baggage and tags: **never** a PAN, CVV, OTP or balance (baggage is
sent as plain HTTP headers). Reference implementation: card-service, `InternalCardController` and
`TransactionTracingIntegrationTest`.

## Timeouts (nested — each longer than the one below)

| Call | Max |
|---|---|
| issuer must answer | < 2 s |
| switch → fraud-service (detection / token) timeout → refusal (`BANQUE_INDISPONIBLE`) | 300 ms / 500 ms |
| switch → issuer timeout → reversal | 3 s |
| acquirer → switch timeout → EN_ATTENTE, then poll status | 5 s |

## Ports

| Service | Port | Modules | Database |
|---|---|---|---|
| gateway | 8080 | | |
| discovery | 8761 | | |
| user | 8081 | | `users_db` |
| acquirer | 8082 | `payment`, `merchant` | `acquirer_db` |
| switch | 8084 | `routing`, `clearing` | `switch_db` |
| issuer | 8087 | `authorization`, `reconciliation` | `issuer_db` |
| fraud | 8089 | `detection`, `token` | `fraud_db` |
| card | 8090 | | `card_db` |

8083, 8085, 8086 and 8088 are no longer used (services merged, ADR-0004).

## Definition of Done

Code reviewed · tests green · contract respected · deployed on the shared environment · Jira ticket updated.
