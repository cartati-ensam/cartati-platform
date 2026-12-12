# 2 · Working in Jira

Site: **cartati-ensam.atlassian.net** · space **CARTATI** · key **CFL**

## What is in Jira

| Item | What it is |
|---|---|
| **Epic** (CFL-2 … CFL-17) | a big topic of the cahier des charges: E1 socle, E5 paiement, E7 timeout … |
| **Ticket** (story / task) | at most 1 day of work for one person, in French, with acceptance criteria |
| **Component** | the team: `Equipe-A`, `Equipe-B`, `Equipe-C`, `DevOps` (shared foundation) |
| **Label P1 … P7 / PM** | the owner. Each ticket is already assigned to that person |
| **Label level** | `obligatoire` first, then `recommande`, then `bonus` |
| **Link "blocks"** | ticket X must be done before Y, often across teams. Check it before you start |
| **Sprint** | CFL Sprint 0 → 3, **2 days each** (8 days in total) |

## Boards

| Board | For |
|---|---|
| Board commun (encadrant) | everything: the supervisor and the PM follow the project here |
| Equipe-A / Equipe-B / Equipe-C / DevOps | one per team: your daily view |

Click **Only my issues** on your board to see only your own tickets.

## Daily routine

1. **Start of day (10 min, per team):** what I finished, what I do today, what blocks me.
2. Take your next ticket: highest level first (`obligatoire`), and **not blocked** by an unfinished ticket.
3. **To Do → In Progress**, then create the branch `feature/CFL-<n>-short-name`.
4. Put `CFL-<n>` in every commit and PR title. The ticket then shows the branch, commits and PR (GitHub for Jira).
5. **In Progress → Done** only once the Definition of Done is met: *code reviewed · tests green · contract respected · deployed on the shared environment*.
6. Blocked? Add a comment saying who or what you wait for, and tell your team. Don't wait silently.

**A sprint closes only when its goal works on the shared environment**, not just on your PC.

## Sprint goals

| Sprint | Goal |
|---|---|
| **0** | starter understood (graded) · contracts validated, tag `contracts-v1.0` · CI per team · Docker Compose |
| **1** | first payment A → B → C **with OTP** on the shared environment · JWT · tracing |
| **2** | timeout + reversal · idempotency · late responses · fault mode · prepaid and virtual cards |
| **3** | total and partial refunds · clearing · reconciliation · mobile wallet (bonus) · defense ready |

## Tasks per team and sprint

This is a summary. The exact tickets are on your board.

### Team A: acquirer + merchant (P1, P2)

| Sprint | P1 · acquirer-service + shop | P2 · merchant-service + terminal + merchant space |
|---|---|---|
| 0 | oral: path of a request + why `X-User-Id` is unsafe · Acquirer→Switch contract (with B) · team CI · `V2__` migration of `acquirer_db` | same oral · team CI (DevOps referent) · `V2__` migration of `merchant_db` · switch stub from the contract |
| 1 | create the payment (`transactionId` UUID) · call the switch · show accepted / refused + reason / pending · shop payment page · resubmit with OTP | simulated terminal (card entry) |
| 2 | no answer within 5 s → `EN_ATTENTE` + polling · idempotency at A | fault mode: Team A sheet (what A does, where to see it in the logs) |
| 3 | cancel before capture · capture | merchant space: transactions (event `transaction.status.changed`), total / partial refund (`refund_id`), statement, dashboard · wallet QR on the terminal (bonus) |

### Team B: switch (P3, P4)

| Sprint | P3 · switch-service | P4 · fraud / token / clearing |
|---|---|---|
| 0 | oral · contracts A→B and B→C (with A, C) · team CI · `V2__` migration of `switch_db` | clearing file format (with C) · `V2__` migrations of `fraud_db`, `token_db`, `clearing_db` · issuer stub |
| 1 | route by BIN to the issuer · transaction journal | simple fraud rules (frequency, amount, country) → ALLOW / DENY + reason |
| 2 | 3 s timeout → automatic reversal · idempotency · fault mode (slow, down, lost answer, duplicate) + admin page | advanced fraud (recommended) |
| 3 | route refunds to the issuer | end-of-day clearing file + event `clearing.file.ready` + download · tokenization / anti-replay (bonus) |

### Team C: issuer (P5, P6, P7)

| Sprint | P5 · issuer-auth-service | P6 · card-service + cardholder app | P7 · foundation + reconciliation |
|---|---|---|---|
| 0 | oral · contract B→C · `V2__` migration of `issuer_db` | team CI · `V2__` migration of `card_db` · internal card-check contract | **graded:** fix the planted AGENT bug, block after 5 failed logins · package rename · `cartati-common` |
| 1 | authorization decision (balance, limits, card checked live) in one locked transaction · OTP (hash, limited attempts) | issue card (Luhn, CVV, expiry), limits, blocking · card-check endpoint · app: login, balance, operations | JWT (user-service → gateway) · gateway routes + CORS · roles MERCHANT / ENSEIGNANT · login page |
| 2 | idempotent reversals (even before the authorization) · prepaid: top-ups, no overdraft | virtual card (single use / few hours, max amount) · prepaid card | Prometheus / Zipkin on the foundation |
| 3 | credit refunds (idempotent per `refund_id`) | add card to the wallet (QR) · Ionic mobile build | reconciliation: read the clearing file, batch, discrepancy report + page |

### DevOps (PM + one referent per team)

| Sprint | Work |
|---|---|
| 0 | repos, rulesets on `main`, CI template, Docker Compose, GitHub for Jira, name the 3 DevOps referents |
| 1 | shared environment, automatic deployment from each team's CI, secrets |
| 2 | health checks + restart, Grafana dashboards, end-to-end trace by `transactionId` |
| 3 | all integration scenarios green on the shared environment, demo rehearsal, report, AI usage log |

**Every team, Sprint 3:** each member explains their team's code and the path of a payment in another team (graded at the defense).
