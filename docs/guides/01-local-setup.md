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
│   ├── acquirer-switch.yaml         ← API Team A calls on Team B (authorize, status, reversal, refund)
│   ├── switch-issuer.yaml           ← API Team B calls on Team C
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
│   └── postgres/init-databases.sh   ← creates the 10 databases and one role per service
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

```
cartati-team-x/
├── services/                               ← one folder = one Spring Boot service = one Maven module
│   └── <name>-service/
│       ├── src/main/java/com/cartati/<name>/
│       │   ├── <Name>ServiceApplication.java   ← main class (starts Spring)
│       │   ├── web/         ← REST controllers (your endpoints from the contract)
│       │   ├── service/     ← business logic, @Transactional
│       │   ├── domain/      ← JPA entities (your tables from the database PDF)
│       │   ├── repository/  ← Spring Data repositories
│       │   ├── dto/         ← request/response objects (generated from the contract after contracts-v1.0)
│       │   ├── client/      ← calls to other teams (RestClient + timeout + Resilience4j)
│       │   ├── messaging/   ← RabbitMQ: publish (outbox) and consume (processed_events) events
│       │   ├── exception/   ← business errors + global handler
│       │   └── config/      ← beans: RestClient, RabbitMQ, security …
│       ├── src/main/resources/
│       │   ├── application.yml          ← port, database, Eureka, Zipkin. Secrets come from env variables
│       │   └── db/migration/            ← Flyway SQL: V1__baseline.sql exists, you add V2__ with your tables
│       ├── src/test/java/…              ← tests. The context test starts a real PostgreSQL (Testcontainers)
│       ├── Dockerfile                   ← builds the service image (used by CI)
│       └── pom.xml                      ← dependencies of this service
├── frontend/                ← Angular app (Team A: merchant-web, Team C: cardholder-app). Team B has none
├── stubs/                   ← fakes of the other teams so you can work alone
│   ├── docker-compose.stubs.yml         ← starts WireMock
│   └── <team>/mappings/*.json           ← one file = one fake answer (approved, refused, slow …)
├── .github/workflows/       ← CI: one file per service + one for the frontend. Runs only when that folder changes
├── pom.xml                  ← parent Maven build: lists the services, pins the versions
└── mvnw, .mvn/, README.md, .gitignore, .gitattributes, .editorconfig
```

The service folders are empty skeletons on purpose (only `.gitkeep`). You fill them, following the layers above.
Class names below (`PaymentController` …) are suggestions. The endpoints and fields come from the contracts.

### Team A: cartati-team-a (merchant + acquiring bank)

```
cartati-team-a/
├── services/
│   ├── acquirer-service/  (8082, P1)       ← the merchant's bank: receives the payment, asks the switch
│   │   ├── src/main/java/com/cartati/acquirer/
│   │   │   ├── web/         ← POST /payments, GET /payments/{transactionId}, cancel before capture, capture
│   │   │   ├── service/     ← create the payment (generates transactionId), status changes, 5 s timeout → EN_ATTENTE, polling
│   │   │   ├── domain/      ← Payment, PaymentStatusHistory, OutboxEvent (tables of acquirer_db)
│   │   │   ├── client/      ← SwitchClient: calls acquirer-switch.yaml (authorize, status, reversal)
│   │   │   └── messaging/   ← publishes transaction.status.changed (read by merchant-service)
│   │   └── src/main/resources/db/migration/   ← V2__: payments, payment_status_history, outbox_events
│   └── merchant-service/  (8083, P2)       ← the merchant's space: transactions, refunds, statements
│       ├── src/main/java/com/cartati/merchant/
│       │   ├── web/         ← merchants, terminals, transactions list, POST refunds, daily statement
│       │   ├── service/     ← refund rule: refunded + amount ≤ captured (under a version lock), creates refund_id
│       │   ├── domain/      ← Merchant, Terminal, MerchantTransaction, Refund, DailyStatement
│       │   ├── client/      ← SwitchClient (/refunds), AcquirerClient (cancel before capture)
│       │   └── messaging/   ← consumes transaction.status.changed → fills merchant_transactions
│       └── src/main/resources/db/migration/   ← V2__: merchants, terminals, merchant_transactions, refunds …
├── frontend/merchant-web/                   ← one Angular app, 3 parts
│                                              shop + payment page (P1) · terminal: card or QR (P2) · merchant space (P2)
├── stubs/
│   ├── docker-compose.stubs.yml             ← starts a fake switch on http://localhost:9001
│   └── switch/mappings/                     ← fake switch answers: authorize-approved.json (add refused, slow, OTP …)
└── .github/workflows/                       ← acquirer-service.yml, merchant-service.yml, frontend-merchant-web.yml
```

Point `acquirer-service` at the stub (`localhost:9001`) until Team B's switch is ready.
**Rule:** a payment without an answer stays `EN_ATTENTE`. It is never accepted by default.

### Team B: cartati-team-b (interbank switch)

```
cartati-team-b/
├── services/
│   ├── switch-service/  (8084, P3)          ← the heart: routes every request from A to the right issuer C
│   │   ├── src/main/java/com/cartati/switching/   ← "switching", because "switch" is a Java keyword
│   │   │   ├── web/         ← implements acquirer-switch.yaml: authorizations, status, reversals, refunds
│   │   │   │                  + POST /api/admin/fault-mode (ENSEIGNANT role only)
│   │   │   ├── service/     ← BIN routing, journal, idempotency, 3 s timeout → automatic reversal, fault rules
│   │   │   ├── domain/      ← Issuer, BinRoute, SwitchTransaction (journal), SwitchMessage, Reversal, SwitchRefund, FaultRule
│   │   │   └── client/      ← IssuerClient (switch-issuer.yaml, Resilience4j), FraudClient, TokenClient
│   │   └── src/main/resources/db/migration/   ← V2__: tables of switch_db
│   ├── fraud-service/   (8089, P4)          ← evaluates each payment: ALLOW / DENY + reason
│   │   └── …/fraud/         ← rules (frequency, amount, country) on pan_hash; tables of fraud_db
│   ├── token-service/   (8086, P4)          ← mobile wallet (bonus): token → real card, anti-replay cryptogram
│   │   └── …/token/         ← tokens (encrypted PAN), cryptograms UNIQUE(token, nonce); tables of token_db
│   └── clearing-service/ (8085, P4)         ← end of day: builds the clearing file from the switch journal
│       └── …/clearing/      ← batch per date, clearing items, publishes clearing.file.ready, download endpoint
├── stubs/
│   ├── docker-compose.stubs.yml             ← starts a fake issuer on http://localhost:9002
│   └── issuer/mappings/                     ← fake issuer answers: authorize-approved.json (add refused, slow …)
└── .github/workflows/                       ← one file per service (4 files)
```

No `frontend/` folder: the small fault-mode admin page and journal view (Sprint 2) can be added as `frontend/switch-admin`, if the team wants.
**Rule:** only the switch decides reversals, and it never stores a card number (only `card_bin` and `pan_masked`).

### Team C: cartati-team-c (issuing bank + reconciliation)

```
cartati-team-c/
├── services/
│   ├── issuer-auth-service/  (8087, P5)     ← the cardholder's bank: accepts or refuses, holds the money
│   │   ├── src/main/java/com/cartati/issuer/
│   │   │   ├── web/         ← implements switch-issuer.yaml: authorizations, OTP resubmit, reversals, refunds, top-ups
│   │   │   ├── service/     ← decision: card OK + balance + limits, then debit, in ONE locked transaction; OTP; reversals
│   │   │   ├── domain/      ← Account, Authorization, LedgerEntry, OtpChallenge, DailySpend, Topup, CardSnapshot
│   │   │   ├── client/      ← CardClient: live card check (status, CVV, expiry) for each authorization
│   │   │   └── messaging/   ← consumes card.status.changed → card_snapshots (limits); publishes card.operation.recorded
│   │   └── src/main/resources/db/migration/   ← V2__: tables of issuer_db
│   ├── card-service/  (8090, P6)            ← the cards: issue, block, limits, virtual and prepaid cards
│   │   ├── src/main/java/com/cartati/card/
│   │   │   ├── web/         ← cards for the cardholder app + internal card-check endpoint for issuer-auth
│   │   │   ├── service/     ← Luhn number, CVV (stored as cvv_hmac), expiry, opposition, virtual card rules
│   │   │   ├── domain/      ← CardHolder, Card, CardLimit, VirtualCard, PrepaidCard, WalletProvision …
│   │   │   └── messaging/   ← publishes card.status.changed, consumes card.operation.recorded (card history)
│   │   └── src/main/resources/db/migration/   ← V2__: tables of card_db
│   └── reconciliation-service/  (8088, P7)  ← evening: compares the clearing file with the issuer's ledger
│       ├── src/main/java/com/cartati/reconciliation/
│       │   ├── messaging/   ← consumes clearing.file.ready, then downloads the file
│       │   ├── service/     ← batch: match on (operation_id, type) → missing on one side, amount mismatch
│       │   └── web/         ← discrepancy report
│       └── src/main/resources/db/migration/   ← V2__: recon_runs, clearing_records, issuer_records, discrepancies
├── frontend/cardholder-app/                 ← Angular + Ionic/Capacitor (mobile) (P6): login, balance, operations,
│                                              block a card, limits, virtual card, OTP page, wallet QR (bonus)
├── stubs/clearing-file/                     ← sample-clearing-2027-01-15.json: a fake clearing file to test reconciliation
└── .github/workflows/                       ← one file per service + frontend-cardholder-app.yml
```

**Rule:** the issuer answers in under 2 s. Check the balance and debit in one transaction (`version` or `FOR UPDATE`), so there's never a double debit.
P7 also works in `cartati-platform/services/` (user-service, gateway) and creates `cartati-common`.

## Who works where

| Person | Repo | Folder |
|---|---|---|
| P1 Acquirer | cartati-team-a | `services/acquirer-service` (8082), `frontend/merchant-web` (shop) |
| P2 Merchant | cartati-team-a | `services/merchant-service` (8083), `frontend/merchant-web` (terminal, merchant space) |
| P3 Switch | cartati-team-b | `services/switch-service` (8084) |
| P4 Switch security | cartati-team-b | `services/fraud-service` (8089), `token-service` (8086), `clearing-service` (8085) |
| P5 Issuer | cartati-team-c | `services/issuer-auth-service` (8087) |
| P6 Cards | cartati-team-c | `services/card-service` (8090), `frontend/cardholder-app` |
| P7 Foundation | cartati-platform + cartati-team-c | `services/user-service`, `gateway-service`, `cartati-common` (to create in Sprint 0); `services/reconciliation-service` (8088) |
| PM | cartati-platform | `deploy/`, `observability/`, review of every workflow |

Every team changes `contracts/` together during the contracts workshop.

## Run locally

```bash
# 1. Shared infra (PostgreSQL with one DB per service, RabbitMQ, Zipkin, Prometheus, Grafana)
cd cartati-platform/deploy
cp .env.example .env                    # keep change-me locally; never commit .env
docker compose -f docker-compose.infra.yml up -d

# 2. Fakes of the other teams (Team A: switch on 9001, Team B: issuer on 9002)
cd ../../cartati-team-b
docker compose -f stubs/docker-compose.stubs.yml up -d

# 3. Your service
./mvnw -pl services/switch-service spring-boot:run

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
