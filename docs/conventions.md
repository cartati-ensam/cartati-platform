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

- Branch: `feature/CFL-42-automatic-reversal`, `fix/CFL-57-double-debit`
- Commit: `CFL-42 add automatic reversal`
- PR title starts with the Jira key. `main` is protected: PR only, 1 approval, CI green, no force-push.
- Squash merge.

## Code

- Package `com.cartati.<service>`, layers `domain / dto / repository / service / web / client / messaging / exception / config` (same as the starter example).
- Money: `amountMinor` (Long, cents) in DTOs/messages, `BigDecimal` in domain logic. Never `double`/`float`.
- Every table keyed by a payment has a `UNIQUE (transaction_id)`.
- Balance updates: one local transaction, protected by `@Version` or `SELECT … FOR UPDATE`.
- `@Transactional` on public methods called from another bean — no self-invocation, no private methods.
- Put `transactionId` in the MDC at the entry of each request; it appears in every log line (`cartati-common`: `TransactionIdMdcFilter`, `TransactionMdc`).
- Never log PAN, CVV, OTP or request bodies containing them. Safety net: include `com/cartati/common/logging/console-appender.xml` in `logback-spring.xml` (masks them anyway).
- Errors: `Problem` + `ErrorCode` of `cartati-common` (RFC 7807, `application/problem+json`).
- `pan_hash` = HMAC-SHA256 of the PAN with a secret key (never a plain SHA-256: a PAN is guessable by brute force). Full PAN encrypted only in `card_db` and `token_db`.
- Dates: `Instant` / UTC everywhere.
- Schema changes only through Flyway; `ddl-auto: validate`.

## Tracing: find a payment by its transactionId (CFL-54)

One payment = one trace in Zipkin, searchable by `transactionId`. Every service on the payment path
(acquirer, switch, fraud, issuer-auth, card, merchant) does these three things:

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
| switch → issuer timeout → reversal | 3 s |
| acquirer → switch timeout → EN_ATTENTE, then poll status | 5 s |

## Ports

| Service | Port |
|---|---|
| gateway | 8080 |
| discovery | 8761 |
| user | 8081 |
| acquirer | 8082 |
| merchant | 8083 |
| switch | 8084 |
| clearing | 8085 |
| token | 8086 |
| issuer-auth | 8087 |
| reconciliation | 8088 |
| fraud | 8089 |
| card | 8090 |

## Definition of Done

Code reviewed · tests green · contract respected · deployed on the shared environment · Jira ticket updated.
