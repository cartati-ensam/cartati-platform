# 1 · Local setup and how to work

## Install once

| Tool | Version | Why |
|---|---|---|
| Git | any recent | clone, branches |
| Java (Temurin) | 21 | services |
| Docker Desktop | running | PostgreSQL, RabbitMQ, stubs, tests (Testcontainers) |
| Node | 20 | Angular frontends (Team A, Team C) |

You don't need Maven. Every repo has `./mvnw` (Windows: `mvnw.cmd`).

## Clone the 4 repos side by side

```bash
mkdir cartati && cd cartati
git clone https://github.com/cartati-ensam/cartati-platform.git
git clone https://github.com/cartati-ensam/cartati-team-a.git
git clone https://github.com/cartati-ensam/cartati-team-b.git
git clone https://github.com/cartati-ensam/cartati-team-c.git
```

`cartati/` itself is not a repo. It just keeps the 4 repos together.

## What each repo contains

### The big picture

```
cartati/                     ← your local folder (not a git repo)
├── cartati-platform/        ← what belongs to everyone: contracts, starter, deploy, docs
├── cartati-team-a/          ← Team A: merchant + acquiring bank
├── cartati-team-b/          ← Team B: interbank switch
└── cartati-team-c/          ← Team C: issuing bank + reconciliation
```

A payment goes **A → B → C** and the decision comes back **C → B → A**. In the evening, B builds the clearing file and C reconciles it.
The teams never call each other's code directly: they talk only through the **contracts** in `cartati-platform/contracts/`.

### cartati-platform: shared by everyone

```
cartati-platform/
├── contracts/                       ← THE agreement between teams. Code must follow it
│   ├── switch-service.provides-to.acquirer-service.yaml ← API Team A calls on Team B (authorize, status, reversal, refund)
│   ├── issuer-service.provides-to.switch-service.yaml   ← API Team B calls on Team C
│   ├── common/common.yaml           ← shared pieces: statuses, refusal codes, money, error format
│   ├── clearing-file.schema.json    ← format of the end-of-day file (B produces it, C reads it)
│   ├── events/README.md             ← RabbitMQ events: names and content
│   └── README.md                    ← contract rules (versioning, how to request a change)
├── services/                        ← the teacher's starter, adapted (P7)
│   ├── discovery-service/  (8761)   ← Eureka: every service registers here so others can find it
│   ├── gateway-service/    (8080)   ← single entry point for the frontends; will check the JWT
│   ├── user-service/       (8081)   ← users, login by phone, roles. Example of a well-layered service
│   └── README.md                    ← Sprint 0 tickets on the starter (2 of them graded)
├── deploy/                          ← how to run the system (PM)
│   ├── README.md                    ← step by step: start, check, update, pin versions, fix problems
│   ├── docker-compose.infra.yml     ← infra only: PostgreSQL, RabbitMQ, Zipkin, Prometheus, Grafana
│   ├── docker-compose.yml           ← the whole system from the GHCR images (shared environment)
│   ├── .env.example                 ← every variable/password. Copy to .env, never commit .env
│   └── postgres/init-databases.sh   ← creates the 6 databases and one role per service
├── observability/                   ← monitoring config (PM)
│   ├── prometheus/prometheus.yml    ← which services to scrape for metrics (/actuator/prometheus)
│   └── grafana/                     ← datasources and dashboards loaded automatically
├── docs/
│   ├── guides/                      ← these 3 guides: setup, Jira, database
│   ├── conventions.md               ← THE rules: versions, git, code, timeouts, ports, Definition of Done
│   ├── database/                    ← CARTATI_database_v2.pdf (tables per person) + the script that builds it
│   ├── adr/                         ← Architecture Decision Records: why we chose X (copy 0000-template.md)
│   ├── ai-usage-log.md              ← every AI use: what was asked, kept, corrected, why (graded)
│   ├── github-setup.md              ← GitHub org, teams, rulesets, secrets (PM)
│   ├── reference/                   ← put the cahier des charges and the work-split PDF here (same version for all)
│   └── report/                      ← the final technical report
├── .github/
│   ├── workflows/contracts.yml      ← CI: lints the contracts on every PR
│   ├── workflows/platform-services.yml ← CI: builds and tests the 3 starter services, pushes images
│   ├── workflows/deploy.yml         ← deployment to the shared environment (PM)
│   ├── CODEOWNERS                   ← who must review which folder
│   ├── ISSUE_TEMPLATE/              ← "bug" and "contract change" forms
│   └── pull_request_template.md     ← checklist shown in every PR
├── pom.xml                          ← parent Maven build of the 3 starter services
├── mvnw, mvnw.cmd, .mvn/            ← Maven wrapper: use ./mvnw, no Maven install needed
├── .spectral.yaml                   ← lint rules for the contracts
└── .editorconfig, .gitattributes, .gitignore ← formatting, LF line endings, files git ignores
```

**Look at `services/user-service/` before you code.** Every team service copies its structure:

```
user-service/src/main/java/com/bankati/user/
├── web/          ← REST controllers: receive the HTTP request, validate the DTO, call the service. No logic here
├── service/      ← business logic and @Transactional
├── domain/       ← JPA entities (= tables) and enums
├── repository/   ← Spring Data interfaces: DB access
├── dto/          ← what goes in and out of the API (never return an entity)
├── mapper/       ← entity ↔ DTO conversion
├── security/     ← password hashing, current user
├── exception/    ← business exceptions + one global handler → standard error format
└── config/       ← Spring beans and configuration
```

The starter is still in package `com.bankati.*`. Renaming it is a Sprint 0 ticket.

### cartati-team-a / -b / -c: one repo per team, same layout

Since ADR-0004, one Spring Boot service can hold **two modules**, one per person. Each module is a
top-level package with its own layers.

```
cartati-team-x/
├── backend/                                ← everything Java
│   ├── pom.xml                             ← parent Maven build: lists the services, pins the versions
│   ├── mvnw, mvnw.cmd, .mvn/               ← run ./mvnw from backend/
│   └── <name>-service/                     ← one folder = one Spring Boot service = one Maven module
│       ├── src/main/java/com/cartati/<name>/
│       │   ├── <Name>ServiceApplication.java   ← main class (starts Spring)
│       │   ├── shared/              ← configuration used by every module (clock, logging …)
│       │   └── <module>/            ← one per person (for example payment/ and merchant/)
│       │       ├── web/         ← REST controllers (your endpoints from the contract)
│       │       ├── service/     ← business logic, @Transactional. The ONLY package another module may use
│       │       ├── domain/      ← JPA entities (your tables from the database PDF)
│       │       ├── repository/  ← Spring Data repositories
│       │       ├── dto/         ← request/response objects
│       │       ├── client/      ← calls to other teams (RestClient + timeout + Resilience4j)
│       │       ├── messaging/   ← RabbitMQ: publish (outbox) and consume (processed_events) events
│       │       ├── exception/   ← business errors + a handler scoped to the module (basePackages)
│       │       └── config/      ← beans: RestClient, RabbitMQ, security …
│       ├── src/main/resources/
│       │   ├── application.yml          ← port, database, Eureka, Zipkin, flyway.locations. Secrets come from env variables
│       │   └── db/migration/<module>/   ← Flyway SQL of one module: first module V1–V99, second module V100+
│       ├── src/test/java/…              ← tests, including ModuleBoundariesTest (ArchUnit). Real PostgreSQL (Testcontainers)
│       ├── Dockerfile                   ← copies target/app.jar into a JRE image (the jar is built by CI)
│       └── pom.xml                      ← dependencies of this service
├── frontend/                ← Team A: merchant-web (Angular), Team C: cardholder-app (Ionic + Angular + Capacitor).
│                              Not in Docker: hosted on Vercel. Team B has none
├── stubs/                   ← fakes of the other teams so you can work alone
│   ├── docker-compose.stubs.yml         ← starts WireMock
│   └── <team>/mappings/*.json           ← one file = one fake answer (approved, refused, slow …)
├── .github/workflows/       ← backend.yml: one job per service (matrix) + one file per frontend
└── README.md, .gitignore, .gitattributes, .editorconfig
```

Class names below (`PaymentController` …) are suggestions. The endpoints and fields come from the contracts.

### Team A: cartati-team-a (merchant + acquiring bank)

```
cartati-team-a/
├── backend/acquirer-service/  (8082)        ← the merchant's bank, database acquirer_db
│   ├── src/main/java/com/cartati/acquirer/
│   │   ├── payment/   (P1 Hanane)           ← receives the payment, asks the switch
│   │   │   ├── web/         ← POST /payments, GET /payments/{transactionId}, cancel before capture, capture
│   │   │   ├── service/     ← create the payment (generates transactionId), status changes, 5 s timeout → EN_ATTENTE, polling
│   │   │   ├── domain/      ← Payment, PaymentStatusHistory, OutboxEvent
│   │   │   ├── client/      ← SwitchClient: calls switch-service.provides-to.acquirer-service.yaml (authorize, status, reversal)
│   │   │   └── messaging/   ← publishes transaction.status.changed (read by the merchant module)
│   │   └── merchant/  (P2 Mohamed)          ← the merchant's space: transactions, refunds, statements
│   │       ├── web/         ← merchants, terminals, transactions list, POST refunds, daily statement
│   │       ├── service/     ← refund rule: refunded + amount ≤ captured (under a version lock), creates refund_id
│   │       ├── domain/      ← Merchant, Terminal, MerchantTransaction, Refund, DailyStatement
│   │       └── messaging/   ← consumes transaction.status.changed → fills merchant_transactions
│   └── src/main/resources/db/migration/payment/ (V1–V99) and merchant/ (V100+)
├── frontend/merchant-web/                   ← one Angular app, 3 parts
│                                              shop + payment page (P1 Hanane) · terminal: card or QR, merchant space (P2 Mohamed)
├── stubs/
│   ├── docker-compose.stubs.yml             ← starts a fake switch on http://localhost:9001
│   └── switch/mappings/                     ← fake switch answers
└── .github/workflows/                       ← backend.yml, frontend-merchant-web.yml
```

Point `acquirer-service` at the stub (`localhost:9001`) until Team B's switch is ready.
**Rule:** a payment without an answer stays `EN_ATTENTE`. It is never accepted by default.

### Team B: cartati-team-b (interbank switch)

```
cartati-team-b/
├── backend/
│   ├── switch-service/  (8084)              ← the heart, database switch_db
│   │   ├── src/main/java/com/cartati/switching/   ← "switching", because "switch" is a Java keyword
│   │   │   ├── routing/   (P3 Azar)         ← routes every request from A to the right issuer C
│   │   │   │   ├── web/         ← implements switch-service.provides-to.acquirer-service.yaml: authorizations, status, reversals, refunds
│   │   │   │   │                  + POST /api/admin/fault-mode (ENSEIGNANT role only)
│   │   │   │   ├── service/     ← BIN routing, journal, idempotency, 3 s timeout → automatic reversal, fault rules
│   │   │   │   ├── domain/      ← Issuer, BinRoute, SwitchTransaction (journal), Reversal, SwitchRefund, FaultRule
│   │   │   │   └── client/      ← IssuerClient (issuer-service.provides-to.switch-service.yaml, Resilience4j), FraudClient
│   │   │   └── clearing/  (P4 Safia)        ← end of day: builds the clearing file from the journal
│   │   │                                      batch per date, items, publishes clearing.file.ready, download endpoint
│   │   └── src/main/resources/db/migration/routing/ (V1–V99) and clearing/ (V100+)
│   └── fraud-service/   (8089)              ← database fraud_db
│       ├── src/main/java/com/cartati/fraud/
│       │   ├── detection/ (P4 Safia)        ← evaluates each payment: ALLOW / DENY + reason (rules on pan_hash)
│       │   └── token/     (P4 Safia, bonus) ← mobile wallet: token → real card, cryptograms UNIQUE(token, nonce)
│       └── src/main/resources/db/migration/detection/ (V1–V99) and token/ (V100+)
├── stubs/
│   ├── docker-compose.stubs.yml             ← starts a fake issuer on http://localhost:9002
│   └── issuer/mappings/                     ← fake issuer answers
└── .github/workflows/                       ← backend.yml
```

No `frontend/` folder: the small fault-mode admin page and journal view (Sprint 2) can be added as `frontend/switch-admin`, if the team wants.
**Rule:** only the switch decides reversals, and it never stores a card number (only `card_bin` and `pan_masked`).

### Team C: cartati-team-c (issuing bank + reconciliation)

```
cartati-team-c/
├── backend/
│   ├── issuer-service/  (8087)              ← the cardholder's bank, database issuer_db
│   │   ├── src/main/java/com/cartati/issuer/
│   │   │   ├── authorization/  (P5 Btissam) ← accepts or refuses, holds the money
│   │   │   │   ├── web/         ← implements issuer-service.provides-to.switch-service.yaml: authorizations, OTP resubmit, reversals, refunds, top-ups
│   │   │   │   ├── service/     ← decision: card OK + balance + limits, then debit, in ONE locked transaction; OTP; reversals
│   │   │   │   ├── domain/      ← Account, Authorization, LedgerEntry, OtpChallenge, DailySpend, Topup, CardSnapshot
│   │   │   │   ├── client/      ← CardClient: live card check (status, CVV, expiry) for each authorization
│   │   │   │   └── messaging/   ← consumes card.status.changed → card_snapshots (limits); publishes card.operation.recorded
│   │   │   └── reconciliation/ (P7 Mouad)   ← evening: compares the clearing file with the issuer's ledger
│   │   │                                      consumes clearing.file.ready, matches on (operation_id, type), discrepancy report
│   │   └── src/main/resources/db/migration/authorization/ (V1–V99) and reconciliation/ (V100+)
│   └── card-service/  (8090, P6 Soufiane)   ← the cards, database card_db. Kept alone: it holds the encrypted PAN
│       ├── src/main/java/com/cartati/card/
│       │   ├── web/         ← cards for the cardholder app + internal card-check endpoint for issuer-service
│       │   ├── service/     ← Luhn number, CVV (stored as cvv_hmac), expiry, opposition, virtual card rules
│       │   ├── domain/      ← CardHolder, Card, CardLimit, VirtualCard, PrepaidCard …
│       │   └── messaging/   ← publishes card.status.changed, consumes card.operation.recorded (card history)
│       └── src/main/resources/db/migration/
├── frontend/cardholder-app/                 ← Ionic + Angular + Capacitor (P6 Soufiane): login, balance, operations,
│                                              block a card, limits, virtual card, OTP page, wallet QR (bonus)
├── stubs/clearing-file/                     ← a fake clearing file to test reconciliation
└── .github/workflows/                       ← backend.yml + frontend-cardholder-app.yml
```

**Rule:** the issuer answers in under 2 s. Check the balance and debit in one transaction (`version` or `FOR UPDATE`), so there's never a double debit.
P7 Mouad also works in `cartati-platform/services/` (user-service, gateway) and `cartati-platform/libs/cartati-common`.

## Who works where

| Person | Repo | Folder |
|---|---|---|
| P1 Hanane | cartati-team-a | `backend/acquirer-service` (8082), module `payment`; `frontend/merchant-web` (shop) |
| P2 Mohamed | cartati-team-a | `backend/acquirer-service` (8082), module `merchant`; `frontend/merchant-web` (terminal, merchant space) |
| P3 Azar | cartati-team-b | `backend/switch-service` (8084), module `routing` |
| P4 Safia | cartati-team-b | `backend/switch-service`, module `clearing`; `backend/fraud-service` (8089), modules `detection` and `token` |
| P5 Btissam | cartati-team-c | `backend/issuer-service` (8087), module `authorization` |
| P6 Soufiane | cartati-team-c | `backend/card-service` (8090), `frontend/cardholder-app` |
| P7 Mouad | cartati-platform + cartati-team-c | `services/user-service`, `gateway-service`, `libs/cartati-common`; `backend/issuer-service`, module `reconciliation` |
| PM (Soufiane) | cartati-platform | `deploy/`, `observability/`, review of every workflow |

Every team changes `contracts/` together during the contracts workshop.

## Run locally

```bash
# 1. Shared infra (PostgreSQL with one DB per service, RabbitMQ, Zipkin)
cd cartati-platform/deploy
cp .env.example .env                    # keep change-me locally; never commit .env
docker compose -f docker-compose.infra.yml up -d
# add --profile observability to also start Prometheus and Grafana

# 2. Fakes of the other teams (Team A: switch on 9001, Team B: issuer on 9002)
cd ../../cartati-team-b
docker compose -f stubs/docker-compose.stubs.yml up -d

# 3. Your service
cd backend
./mvnw -pl switch-service spring-boot:run

# 4. Tests (Docker must be running)
./mvnw verify
```

| Check | URL |
|---|---|
| Swagger of a service | `http://localhost:<port>/swagger-ui.html` |
| Health | `http://localhost:<port>/actuator/health` |
| RabbitMQ / Zipkin / Grafana | `localhost:15672` / `:9411` / `:3000` |

## How to work: one Jira ticket → one branch → one PR

1. Take a ticket on your board in Jira and move it to **In Progress**.
2. Create a branch from `main` with the ticket key in its name:
   `git checkout -b feature/CFL-42-automatic-reversal` (or `fix/CFL-57-...`)
3. Commit with the key: `git commit -m "CFL-42 add automatic reversal"`. Jira then shows the commit on the ticket.
4. `git push -u origin feature/CFL-42-automatic-reversal`, then open a PR whose title starts with `CFL-42`.
5. Another member reviews it, CI must be green, then **squash merge**. Nobody pushes directly to `main`.
6. Move the ticket to **Done** only when it meets the Definition of Done: *code reviewed · tests green · contract respected · deployed on the shared environment · ticket updated*.

## Rules that cost points at the defense

- Money in `Long` cents (DTO) or `BigDecimal` (logic). **Never `double`.**
- **Never log a card number, CVV or OTP.**
- The same request twice must not debit twice: `UNIQUE (transaction_id)` plus returning the stored response.
- `@Transactional` only on public methods called from another bean.
- Need to change a contract? Open a "contract change" issue in `cartati-platform`, and the other team must approve it.
- Every member must be able to explain their team's code.

Full rules: [`../conventions.md`](../conventions.md). API rules: [`../../contracts/README.md`](../../contracts/README.md).
