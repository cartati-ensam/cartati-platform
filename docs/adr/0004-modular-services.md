# ADR-0004 — Modular services: 12 services become 8

- Status: accepted
- Date: 2026-12-16

## Context

The first split (from the work-split PDF) gave 12 Spring Boot services: 3 platform services and
9 business services, one per person or nearly. Two problems showed up in Sprint 1:

- **Resources.** Each service is a JVM with its own connection pool, its own Eureka client and its
  own container. Twelve JVMs need more than 8 GB of memory for Docker, which is more than most of
  the team's laptops can give, and a VPS that size costs more.
- **Business logic.** Several services were split by person, not by business boundary. They share
  data and run in the same moment of the flow:
  - merchant-service and acquirer-service both serve the merchant's bank (the acquirer);
  - clearing only reads what the switch journaled during the day;
  - token-service only exists for the wallet bonus, next to the fraud checks done before routing;
  - reconciliation compares the clearing file with the issuer's own debits, which live in
    issuer-auth-service.

## Decision

8 services. Each merged service keeps one **module** (a top-level package) per former service, so
each person still owns their code.

| Service | Port | Modules (owner) |
|---|---|---|
| discovery-service, gateway-service, user-service | 8761, 8080, 8081 | platform (P7 Mouad) |
| acquirer-service | 8082 | `payment` (P1 Hanane), `merchant` (P2 Mohamed) |
| switch-service | 8084 | `routing` (P3 Azar), `clearing` (P4 Safia) |
| fraud-service | 8089 | `detection` (P4 Safia), `token` (P4 Safia, bonus) |
| issuer-service | 8087 | `authorization` (P5 Btissam), `reconciliation` (P7 Mouad) |
| card-service | 8090 | (P6 Soufiane) |

**card-service stays alone** on purpose: it is the only service that holds the encrypted PAN and the
CVV secret. Keeping it in its own process and database keeps that data away from every other module,
and issuer-service still has to call it for status, CVV and expiry during an authorization.

### Module rules

1. Package: `com.cartati.<service>.<module>.<layer>` (for example
   `com.cartati.issuer.reconciliation.service`). Code used by every module goes in
   `com.cartati.<service>.shared` (configuration only).
2. A module uses another module **only through its `service` package**, never its repository,
   entities or controllers. `shared` depends on no module.
3. These two rules are checked by `ModuleBoundariesTest` (ArchUnit) in each merged service: a build
   that breaks them is red.
4. Each module has its own Flyway folder, `db/migration/<module>`, listed in
   `spring.flyway.locations`. The first module uses versions **V1 to V99**, the second **V100 and
   up**, so the two never take the same version number. Both write to the service's one database.
5. A `@RestControllerAdvice` is scoped to its module (`basePackages`), so two modules never handle the
   same exception twice.

### DevOps that goes with it

- Each team repo has `backend/` (parent pom, `mvnw`, one folder per service) and `frontend/`.
- One CI workflow per repo (`backend.yml`), a matrix over the repo's services. The jar is built and
  tested in CI; the Dockerfile only copies `target/app.jar` into a JRE image. No Maven and no secret
  inside Docker.
- Each container is capped at 512 MB (`mem_limit`), and the JVM uses at most 75% of it
  (`-XX:MaxRAMPercentage=75`). Each image has its own `HEALTHCHECK`.
- Prometheus and Grafana start only with `--profile observability`. Zipkin always runs.
- The frontends (`merchant-web`, `cardholder-app`) are not in Docker: they are hosted on Vercel and
  call the gateway.

## Consequences

- 8 JVMs instead of 12: the whole system runs with 6 GB for Docker.
- 6 databases instead of 10: `users_db acquirer_db switch_db fraud_db issuer_db card_db`.
- One payment crosses fewer network hops, and some cross-service events become local calls (for
  example reconciliation can read the issuer's debits through `authorization.service`).
- A module can no longer be deployed alone: a bug in one module restarts its neighbour too. The
  boundary test keeps the modules separate enough to split them again later if needed.
- The event names and their schemas in `contracts/events/` are unchanged. Some of them now travel
  between two modules of the same service; they still go through RabbitMQ until a team decides
  otherwise with a contract change request.
