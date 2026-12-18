# 4 · Services and business flows

What every service does, where it lives, and how a payment moves between them.
Endpoints marked *(workshop)* are not in the contracts yet: they are decided at the contracts workshop (Sprint 0).

## The map

```
                      Frontends (Angular)
        merchant-web (A)                    cardholder-app (C)
              │                                     │
              └──────────────┬──────────────────────┘
                             ▼
                 gateway-service 8080 ──── checks the JWT ──── user-service 8081
                             │                                  (login, roles)
       ┌─────────────────────┼──────────────────────────────┐
       ▼                     ▼                              ▼
  TEAM A                  TEAM B                         TEAM C
  acquirer 8082           switch 8084             issuer 8087
  ├ payment ──REST──────▶ ├ routing ──REST──────▶ ├ authorization ──REST──▶ card 8090
  └ merchant ──REST─────▶ │   └─▶ fraud 8089       │
    (refunds)             │      ├ detection      │
                          │      └ token          │
                          └ clearing ──file──────▶ └ reconciliation
                                    (evening)

  discovery-service 8761: every service registers here (Eureka)
  RabbitMQ: events between services   ·   PostgreSQL: one database per service
```

## Every service, by folder

### cartati-platform/services: the foundation (P7)

| Service | Port | DB | What it does |
|---|---|---|---|
| `discovery-service` | 8761 | none | Eureka registry. Each service registers by name, so others call `switch-service` instead of an IP |
| `gateway-service` | 8080 | none | Single entry point for the frontends. Validates the JWT, refuses the wrong role on reserved paths (fault mode, merchant space), removes any incoming `X-User-Id` and `X-User-Roles` and sets them from the token, adds `X-Correlation-Id`, starts the trace |
| `user-service` | 8081 | `users_db` | Users and roles (ADMIN, AGENT, CLIENT, MERCHANT, ENSEIGNANT). Login by phone. Issues the JWT (valid 30 min, see `services/README.md`) and blocks after 5 failed logins |

### cartati-team-a/backend: merchant + acquiring bank

| Service | Port | Owner | DB | What it does |
|---|---|---|---|---|
| `acquirer-service` · module `payment` | 8082 | P1 Hanane | `acquirer_db` | The merchant's bank. Creates each payment with a new `transactionId` (UUID), sends it to the switch, stores the status. No answer within 5 s → `EN_ATTENTE`, then asks again later. Cancel before capture, capture. Publishes `transaction.status.changed` |
| `acquirer-service` · module `merchant` | 8082 | P2 Mohamed | `acquirer_db` | The merchant's space. Merchants and terminals; transaction list built from `transaction.status.changed`. **The only module that starts refunds**: creates a `refundId` and checks refunded + amount ≤ captured. Daily statements |

Frontend `merchant-web`: the shop and payment page (P1 Hanane), the terminal for card or QR (P2 Mohamed), the merchant space (P2 Mohamed).

### cartati-team-b/backend: interbank switch

| Service | Port | Owner | DB | What it does |
|---|---|---|---|---|
| `switch-service` · module `routing` | 8084 | P3 Azar | `switch_db` | The hub. Finds the issuer from the card's BIN (first digits), asks fraud, forwards to the issuer, writes every message to the **journal**. Waits for the issuer 3 s at most, then sends a **reversal** (only the switch decides reversals). Forwards refunds. Fault mode for the teacher |
| `fraud-service` · module `detection` | 8089 | P4 Safia | `fraud_db` | Evaluates each payment: abnormal frequency, unusual amount, inconsistent country → `ALLOW` or `DENY` + reason. Works on `pan_hash`, never the card number |
| `fraud-service` · module `token` | 8089 | P4 Safia | `fraud_db` | Mobile wallet (bonus). Swaps a token for the real card number, checks the cryptogram is used only once (anti-replay) |
| `switch-service` · module `clearing` | 8084 | P4 Safia | `switch_db` | End of day. Reads the switch journal and builds the **clearing file** (captures + refunds per issuer), publishes `clearing.file.ready`, serves the file for download |

### cartati-team-c/backend: issuing bank

| Service | Port | Owner | DB | What it does |
|---|---|---|---|---|
| `issuer-service` · module `authorization` | 8087 | P5 Btissam | `issuer_db` | The cardholder's bank, and the only one that **holds the money**. Decides each authorization: card OK (asked live from card-service) + balance + limits, then debits, **in one locked transaction**. OTP, reversals, refunds (credit), top-ups for prepaid cards. Publishes `card.operation.recorded` |
| `card-service` | 8090 | P6 Soufiane | `card_db` | The cards. Issues them (Luhn number, CVV stored as HMAC, expiry), limits, blocking/opposition, virtual cards, prepaid cards. Answers the issuer's **live card-check**. Publishes `card.status.changed`; builds the card history from `card.operation.recorded` |
| `issuer-service` · module `reconciliation` | 8087 | P7 Mouad | `issuer_db` | Evening. Takes the clearing file and compares it line by line with the issuer's ledger → report of missing transactions and amount mismatches |

Frontend `cardholder-app` (P6 Soufiane): login, balance, operations, block a card, limits, virtual card, OTP entry, wallet (Ionic mobile).

## How services talk

| Kind | When | Examples |
|---|---|---|
| **REST, synchronous** | an answer is needed now | acquirer → switch → issuer → card (authorization) |
| **RabbitMQ event, asynchronous** | inform others, no answer needed | `transaction.status.changed`, `card.status.changed`, `card.operation.recorded`, `clearing.file.ready` (schemas in `contracts/events/`) |
| **File** | once a day | clearing file B → C |

Two IDs follow the money everywhere: **`transactionId`** (created by acquirer-service, the same in every service and every log line) and **`refundId`** (created by the merchant module, one per refund).

## Business flows

### 1. Login

```mermaid
sequenceDiagram
    participant F as Frontend
    participant G as gateway
    participant U as user-service
    F->>G: POST /api/auth/login (phone, password)
    G->>U: forward
    U->>U: check blocked → check password → failed_attempts (5 = blocked)
    U-->>F: JWT (sub = userId, roles), valid 30 min
    F->>G: any request + Authorization: Bearer JWT
    G->>G: validate JWT, remove incoming X-User-Id and X-User-Roles, set them from the token
```

### 2. Card payment, accepted, with OTP (the Sprint 1 milestone)

```mermaid
sequenceDiagram
    participant A as acquirer (A)
    participant S as switch (B)
    participant Fr as fraud (B)
    participant I as issuer (C)
    participant C as card (C)
    A->>A: create payment, transactionId = UUID, status EN_ATTENTE
    A->>S: POST /authorizations (transactionId, card, amountMinor)
    S->>S: journal + find issuer by BIN
    S->>Fr: evaluate (pan_hash, amount, country)
    Fr-->>S: ALLOW
    S->>I: POST /authorizations
    I->>C: live card-check (status, CVV, expiry)
    C-->>I: OK
    I-->>S: OTP_REQUIRED (workshop)
    S-->>A: OTP_REQUIRED
    Note over A: the customer types the OTP
    A->>S: same transactionId + otp
    S->>I: same transactionId + otp
    I->>I: check OTP hash, then in ONE transaction: balance + limits + debit
    I-->>S: AUTORISEE + authorizationCode
    I--)C: event card.operation.recorded (cardholder history)
    S-->>A: AUTORISEE
    A->>A: status AUTORISEE + outbox event
    A--)A: publish transaction.status.changed → merchant
```

The same path refuses a payment: `REFUSEE` + a refusal code, decided by whoever spots the problem.

| Refusal code | Decided by |
|---|---|
| `SUSPICION_FRAUDE` | switch (fraud-service said DENY) |
| `BANQUE_INDISPONIBLE` | switch (issuer too slow or down) |
| `CARTE_BLOQUEE`, `CARTE_EXPIREE` | issuer, from card-service's answer |
| `SOLDE_INSUFFISANT`, `PLAFOND_DEPASSE`, `OTP_INVALIDE` | issuer |

### 3. Timeout and automatic reversal (Sprint 2)

```mermaid
sequenceDiagram
    participant A as acquirer
    participant S as switch
    participant I as issuer
    A->>S: POST /authorizations
    S->>I: POST /authorizations
    Note over I: slow: debits after 3 s
    Note over S: 3 s passed → give up
    S->>I: POST /authorizations/{id}/reversal (retried until confirmed)
    I->>I: cancel the debit (or remember the reversal if the authorization is not there yet)
    S-->>A: REFUSEE / BANQUE_INDISPONIBLE
    Note over A: if A itself waited 5 s: EN_ATTENTE, then GET /authorizations/{id}
```

Nested timeouts: **issuer < 2 s < switch 3 s < acquirer 5 s**. A payment without an answer is **never** accepted by default.

### 4. Same request twice (idempotency)

Every service stores the `transactionId` with `UNIQUE`. When the same request arrives a second time, the service returns the **stored response** and does nothing else: there's no second debit. The same `transactionId` with **different** data → `409` (workshop).

### 5. Capture and cancel (Team A)

- **Cancel before capture:** acquirer → switch reversal → issuer releases the money → `ANNULEE`.
- **Capture:** acquirer marks the payment `CAPTUREE`. That's what the clearing file pays. How the switch learns about captures is decided at the workshop.

### 6. Refund, total or partial (Sprint 3)

```mermaid
sequenceDiagram
    participant M as merchant (A)
    participant S as switch (B)
    participant I as issuer (C)
    M->>M: lock merchant_transaction (version), check refunded + amount ≤ captured
    M->>M: create refundId (UUID)
    M->>S: POST /refunds (refundId, transactionId, amount) (workshop)
    S->>S: journal (switch_refunds)
    S->>I: POST /refunds (workshop)
    I->>I: credit the account, idempotent on refundId
    I-->>M: OK (through the switch)
    M->>M: refunded_cents += amount → REMBOURSEE when fully refunded
```

### 7. Block a card

The cardholder app calls card-service, and the card goes `BLOCKED` at once. The issuer asks card-service **live** for every authorization, so the next payment is refused (`CARTE_BLOQUEE`). card-service also publishes `card.status.changed`, which issuer uses only to update its cached **limits**.

### 8. Prepaid and virtual cards (Sprint 2, recommended)

- **Prepaid:** a top-up credits the card's own account (issuer `topups`, idempotent). It has **no overdraft**, and its limit depends on the identification level. A top-up and a payment at the same time must leave a correct balance (lock).
- **Virtual:** created from the cardholder app by card-service. It is single use or valid a few hours, with a maximum amount and optionally one merchant. The live card-check refuses it once it's expired or used.

### 9. End of day: clearing, then reconciliation (Sprint 3)

```mermaid
sequenceDiagram
    participant S as switch journal
    participant Cl as clearing (B)
    participant R as reconciliation (C)
    participant I as issuer (C)
    Cl->>S: read the day's captures and refunds
    Cl->>Cl: build the clearing file (one per date; asking twice = same file)
    Cl--)R: event clearing.file.ready
    R->>Cl: GET the file
    R->>I: GET the day's ledger entries
    R->>R: match on (operationId, type)
    R->>R: report: missing at clearing / missing at issuer / amount mismatch
```

`operationId` = `transactionId` for payments and reversals, = `refundId` for refunds.

### 10. Mobile wallet (Sprint 3, bonus)

The cardholder app asks card-service to add a card. The token module creates a **token**, and the phone stores only the token. The terminal (A) reads the wallet's QR code, which holds the token and a single-use cryptogram. The switch asks the token module for the real card number; a cryptogram seen twice is **refused** (replay).

### 11. Fault mode (for the teacher, Sprint 2)

The teacher (role `ENSEIGNANT`) calls `POST /api/admin/fault-mode` on the switch to inject a failure:
- **SLOW** issuer: timeout and reversal
- **DOWN**: `BANQUE_INDISPONIBLE`
- **LOST_RESPONSE**: the acquirer goes `EN_ATTENTE` and polls
- **DUPLICATE**: idempotency, no double debit

Each team must be able to show what its service did, in the logs (by `transactionId`) and in Zipkin.

## Payment status lifecycle

```
EN_ATTENTE ──▶ AUTORISEE ──▶ CAPTUREE ──▶ REMBOURSEE   (after one or more refunds)
    │              │
    │              └──▶ ANNULEE    (cancel before capture, or reversal)
    └──▶ REFUSEE   (+ refusal code)
        (OTP_REQUIRED between EN_ATTENTE and the decision: workshop)
```

## Where to look when something goes wrong

| What | Where |
|---|---|
| A payment end to end | Zipkin `localhost:9411`, search by trace; every log line has the `transactionId` |
| Metrics, errors, latency | Grafana `localhost:3000` |
| A service's API | `http://localhost:<port>/swagger-ui.html` |
| What an event carried | RabbitMQ `localhost:15672` |
