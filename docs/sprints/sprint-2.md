# Sprint 2: who exposes what

Sprint goal: failures handled. That covers timeout + reversal, idempotency, late answers, fault mode, the balance lock, and prepaid and virtual cards.

Contracts: tag `contracts-sprint-2`, then `contracts-sprint-2.1` (CFL-128: `singleUse` in the card check, additive), then `contracts-sprint-2.2` (CFL-110: refund and reversal rules; CFL-115: download of the clearing file) ([contracts/README.md](../../contracts/README.md)). "Exposes" = you implement it. "Calls" = you call someone else's. A ticket with no endpoint is listed so nobody waits for a contract that does not exist.

## Per person

| Person | Ticket | Exposes / calls | Contract · operationId |
| --- | --- | --- | --- |
| **P1 Hanane** (acquirer · payment) | CFL-90 | calls `POST /api/switch/authorizations`, timeout 5 s → `EN_ATTENTE` | switch-service.provides-to.acquirer-service · `authorize` |
| | CFL-91 | calls `GET /api/switch/authorizations/{transactionId}` until a final status | switch-service.provides-to.acquirer-service · `getAuthorization` |
| | CFL-93 | exposes `POST /api/acquirer/payments` idempotent (no contract change) | Swagger of acquirer-service |
| | CFL-113 | exposes `POST /api/acquirer/payments/{transactionId}/capture` | acquirer-service.provides-to.merchant-web · `capturePayment` |
| | CFL-113 | calls `POST /api/switch/authorizations/{transactionId}/capture` | switch-service.provides-to.acquirer-service · `capture` |
| | CFL-113 | publishes `transaction.status.changed` (`CAPTUREE`) | events/transaction.status.changed |
| **P2 Mohamed** (acquirer · merchant) | CFL-105 | consumes `transaction.status.changed` | events/transaction.status.changed |
| | CFL-105 | exposes `GET /api/merchants/{merchantId}/transactions` and `…/transactions/{transactionId}` | acquirer-service.provides-to.merchant-web · `listMerchantTransactions`, `getMerchantTransaction` |
| | CFL-111 | exposes `GET /api/merchants/{merchantId}/statements?date=` and `…/dashboard` | acquirer-service.provides-to.merchant-web · `getDailyStatement`, `getMerchantDashboard` |
| | CFL-102 | no endpoint: fault sheets of Team A | — |
| **P3 Azar** (switch · routing) | CFL-85 | calls the issuer with a 3 s timeout + circuit breaker, no retry | issuer-service.provides-to.switch-service · `authorize` |
| | CFL-86 | calls the issuer reversal after a timeout, with retry | issuer-service.provides-to.switch-service · `reverse` |
| | CFL-86 | exposes `POST /api/switch/authorizations/{transactionId}/reversal` (cancel before capture) | switch-service.provides-to.acquirer-service · `reverse` |
| | CFL-87 | exposes `POST /api/switch/authorizations` idempotent, plus `GET …/{transactionId}` | switch-service.provides-to.acquirer-service · `authorize`, `getAuthorization` |
| | CFL-113 | exposes `POST /api/switch/authorizations/{transactionId}/capture` (proposal) | switch-service.provides-to.acquirer-service · `capture` |
| | CFL-100 | exposes `GET/DELETE /api/admin/fault-mode`, `PUT /api/admin/fault-mode/{faultType}` | switch-service.provides-to.teacher · `getFaultMode`, `resetFaultMode`, `setFault` |
| | CFL-101 | exposes `GET /api/admin/fault-mode/journal` + the admin page | switch-service.provides-to.teacher · `listJournal` |
| | CFL-125 | no endpoint: BIN ranges per product in `bin_routes` | — |
| **P4 Safia** (fraud · detection, token) | CFL-99 | exposes `POST /api/fraud/evaluate` (new rule = new `reason` value only) | fraud-service.provides-to.switch-service · `evaluate` |
| | CFL-131 | exposes `POST /api/tokens/resolve` (bonus) | fraud-service.provides-to.switch-service · `resolveToken` |
| | CFL-131 | exposes `POST /api/tokens` and `POST /api/tokens/{token}/revoke` (bonus) | fraud-service.provides-to.card-service · `createToken`, `revokeToken` |
| | CFL-103 | no endpoint: fault sheets of Team B | — |
| **P5 Btissam** (issuer · authorization) | CFL-89 | exposes `POST /api/issuer/authorizations` idempotent, < 2 s | issuer-service.provides-to.switch-service · `authorize` |
| | CFL-88 | exposes `POST /api/issuer/authorizations/{transactionId}/reversal` idempotent | issuer-service.provides-to.switch-service · `reverse` |
| | CFL-78 | no endpoint: balance lock, one local transaction | — |
| | CFL-122, CFL-129 | no new endpoint: rules inside `authorize` | issuer-service.provides-to.switch-service · `authorize` |
| | CFL-121 | exposes `POST /api/issuer/prepaid/{cardId}/topup` | issuer-service.provides-to.cardholder-app · `topUpPrepaid` |
| | CFL-120 (with P6) | exposes `POST /api/issuer/accounts` (open a PREPAID account) | issuer-service.provides-to.cardholder-app · `openAccount` |
| | CFL-123 (with P6) | exposes `POST /internal/v1/accounts/{accountId}/close` (proposal) | issuer-service.provides-to.card-service · `closeAccount` |
| | CFL-156 | exposes `POST /api/issuer/accounts/{accountId}/deposits` and `GET /api/issuer/cards/{cardId}/usage` | issuer-service.provides-to.cardholder-app · `depositCash`, `getCardUsage` |
| | all | publishes `card.operation.recorded` (REVERSAL, TOPUP), consumes `card.status.changed` | events/ |
| **P6 Soufiane** (card-service + app) | CFL-120 | exposes `POST /api/cards` with `productType: PREPAID` on an account from `openAccount` | Swagger of card-service |
| | CFL-123 | calls `closeAccount`, then closes the card and publishes `card.status.changed` (`CLOSED`) | issuer-service.provides-to.card-service · `closeAccount` |
| | CFL-126, CFL-127 | exposes `POST /api/cards/virtual` (CRD-03) + the app screen | Swagger of card-service |
| | CFL-128 | exposes the `VIRTUAL_*` results and `singleUse` of `POST /internal/v1/cards/verify` (0.2.1) | card-service.provides-to.issuer-service · `verifyCard` |
| | CFL-121 (app) | calls `topUpPrepaid` from the app | issuer-service.provides-to.cardholder-app · `topUpPrepaid` |
| | CFL-156 (app) | calls `depositCash` (agent screens G-03, G-04) and `getCardUsage` (C-03, C-04) | issuer-service.provides-to.cardholder-app · `depositCash`, `getCardUsage` |
| **P7 Mouad** (issuer · reconciliation, platform) | CFL-124 | no endpoint: test of a top-up and a payment at the same time | uses `topUpPrepaid` + `authorize` |
| | CFL-104 | no endpoint: fault sheets of Team C | — |
| **PM** (project manager) | CFL-94 | scenario "issuer timeout → automatic reversal" | switch-service.provides-to.teacher · `setFault` (`BANQUE_LENTE`) |
| | CFL-95 | scenario "same request twice" | switch-service.provides-to.teacher · `setFault` (`MESSAGE_DUPLIQUE`) |
| | CFL-55 | no endpoint: Prometheus and Grafana | — |

## To approve before the tag

| Item | Approves |
| --- | --- |
| `capture` on the switch (new) | P1 Hanane, P3 Azar (P4 Safia reads it in Sprint 3) |
| fault mode + journal (new file) | P3 Azar, PM |
| fraud and token: content already approved in CFL-25, only renamed. The switch code still sends a plain SHA-256 as `panHash`; the contract requires an HMAC (`PAN_HASH_KEY`) | P3 Azar, P4 Safia |
| merchant transactions, statement, dashboard, capture | P1 Hanane, P2 Mohamed |
| accounts, top-up, pending OTP (new file; adds an owner column to `accounts`) | P5 Btissam, P6 Soufiane |
| close a prepaid account (new file) | P5 Btissam, P6 Soufiane |
| cash deposit and card usage (CFL-156, version 0.2.0 of the accounts file) | P5 Btissam, P6 Soufiane |
| reversal and authorization rules (CFL-88, CFL-89, CFL-129) | P3 Azar, P5 Btissam |
