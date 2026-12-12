# 3 · Database structure

Full detail (every column, every link): [`../database/CARTATI_database_v2.pdf`](../database/CARTATI_database_v2.pdf).
To change it, edit the DATA section of `build_db_pdf.py` and run it again. Never edit the PDF by hand.

## Rules for every database

1. **One PostgreSQL database and one role per service.** A service can only open its own DB. There are no foreign keys across DBs: another service's data is referenced **by ID only**, or read through its API or events.
2. **Money = `BIGINT` cents** (`amount_cents`). `BigDecimal` in Java. Never `double` / `float`.
3. **`transaction_id`** is a UUID created by acquirer-service and copied unchanged everywhere. **`refund_id`** is a UUID created by merchant-service, one per (partial) refund.
4. **Idempotency:** every money operation has a `UNIQUE` key (`transaction_id`, `idempotency_key` or `operation_id`). A duplicate returns the stored response and is never applied twice.
5. **Concurrency:** a `version` column (or `SELECT … FOR UPDATE`) on balances, payments, refunds and cards.
6. **Card numbers:** stored encrypted only in `card_db` and `token_db`. Everywhere else, keep only `card_bin`, `pan_masked` or `pan_hash` (HMAC-SHA256 with a secret key). The CVV is stored only as `cvv_hmac`. The OTP is stored only as a hash.
7. **Events (RabbitMQ):** write to `outbox_events` in the same transaction as the business change. Consumers record handled events in `processed_events` so a message is never applied twice.
8. Every table has `created_at` (UTC). **Schema changes only through Flyway**; `ddl-auto: validate`.

## Databases per person

| Person | Database (role) | Tables |
|---|---|---|
| P1 | `acquirer_db` (acquirer) | `payments` (PK `transaction_id`, status, `version`), `payment_status_history`, `outbox_events` |
| P2 | `merchant_db` (merchant) | `merchants`, `terminals`, `merchant_transactions` (`refunded_cents`, `version`), `refunds` (PK = `refund_id`), `daily_statements`, `processed_events` |
| P3 | `switch_db` (switch) | `issuers`, `bin_routes`, `switch_transactions` (the journal), `switch_messages`, `reversals`, `switch_refunds`, `fault_rules` |
| P4 | `fraud_db` (fraud) | `fraud_rules`, `fraud_events`, `card_profiles` |
| P4 | `token_db` (token) | `tokens` (encrypted PAN), `cryptograms` (`UNIQUE(token, nonce)` = anti-replay), `token_usage_log` |
| P4 | `clearing_db` (clearing) | `clearing_batches` (one per date), `clearing_items` (`UNIQUE(operation_id, item_type)`) |
| P5 | `issuer_db` (issuer) | `accounts` (balance, hold, `version`), `authorizations`, `ledger_entries` (`UNIQUE(operation_id, entry_type)`), `otp_challenges`, `daily_spend`, `topups`, `card_snapshots` (limits only), `processed_events`, `outbox_events` |
| P6 | `card_db` (card) | `card_holders`, `cards` (encrypted PAN, `cvv_hmac`, status), `card_limits`, `virtual_cards`, `prepaid_cards`, `wallet_provisions`, `card_status_history`, `card_transactions` (PK `operation_id` + `type`), `outbox_events`, `processed_events` |
| P7 | `users_db` (users) | `users` (login by `phone_number`, role, `failed_attempts`, `locked_at`), `login_attempts`, `refresh_tokens` |
| P7 | `recon_db` (recon) | `recon_runs`, `clearing_records`, `issuer_records`, `discrepancies` |

## How the data moves between databases

| From → To | How | Carries |
|---|---|---|
| acquirer → switch → issuer | REST (authorize) | `transaction_id`, amount, card data (never stored in clear) |
| issuer → card-service | REST, **live** for each authorization | status, CVV and expiry check: a blocked card is never accepted |
| acquirer → merchant | event `transaction.status.changed` | status of each payment |
| issuer-auth → card | event `card.operation.recorded` | each operation on a card (`cardId`), for the cardholder history |
| card → issuer | event `card.status.changed` | limits copied into `card_snapshots` |
| merchant → switch → issuer | REST (refund) | `refund_id`, `transaction_id`, amount |
| switch → fraud / token | REST | `pan_hash` + amount / token + cryptogram |
| clearing → reconciliation | event `clearing.file.ready` + file download | the day's captures and refunds |
| issuer → reconciliation | REST (ledger of the day) | entries to compare with the clearing file |

`operation_id` = `transaction_id` for payments and reversals, = `refund_id` for refunds. Reconciliation matches on `(operation_id, type)`.

## Writing your migration

```
services/<your-service>/src/main/resources/db/migration/
  V1__baseline.sql      ← already there, don't touch it
  V2__init_schema.sql   ← your tables, from the PDF
  V3__...sql            ← every later change goes in a new file; never edit a migration that is already merged
```

Checklist: `BIGINT` for money · `UUID` ids · `UNIQUE` on the idempotency key · `version BIGINT` where there is concurrency · `created_at TIMESTAMPTZ DEFAULT now()` · no foreign key to another service's table. `./mvnw verify` starts a real PostgreSQL (Testcontainers) and fails if an entity doesn't match the schema.
