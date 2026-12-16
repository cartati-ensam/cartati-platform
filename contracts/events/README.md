# Event schemas (RabbitMQ)

## What is an event?

A **message** a service publishes to say "something happened", without waiting for an answer.
The REST contracts (`*.yaml`) are for questions that need an answer right away, like an authorization.
Events are for **informing** other services, like "this payment changed status".

```text
producer ──publish──▶ RabbitMQ (exchange + routing key) ──▶ queue ──▶ consumer
```

- **Exchange**: the "post office" a message is sent to (e.g. `payments`).
- **Routing key**: the "address" on the envelope (e.g. `transaction.status.changed`). Each consumer binds its queue to the keys it cares about.

## Rules for every event

One JSON Schema per message, in this folder: `<routing-key>.schema.json`. The CI validates every schema.

**The envelope**: the same 4 fields at the top of every event:

| Field | Why |
|---|---|
| `eventId` (UUID) | RabbitMQ can deliver the same message twice. The consumer stores `eventId` in `processed_events` and ignores duplicates. |
| `eventType` | The routing key, repeated in the body (useful in logs and in the dead-letter queue). |
| `schemaVersion` | `"1.0"`, `"1.1"` … see Versioning below. |
| `occurredAt` (UTC) | When it happened (not when it was sent), ISO 8601 ending with `Z`. |

Plus `transactionId` whenever the event is about a payment, so it can be followed in the logs and in Zipkin.

- **Publish with the outbox pattern:** write the business change and an `outbox_events` row in the **same** database transaction, then a job publishes the row. This way an event is never lost and never sent for a change that was rolled back.
- **Consume idempotently:** insert `eventId` into `processed_events` in the same transaction as the change. If the insert fails because the key already exists, the event was already handled: acknowledge it and do nothing.
- **Order is not guaranteed.** Events that describe the state of one object carry a `sequence` (the row's `version`). A consumer ignores an event whose `sequence` is not greater than the one it already has.
- **Never** put a PAN, CVV or OTP in an event. Use `maskedPan`, `cardId` or ids only.
- Amounts in **cents** (`…Minor`, integer), with a `currency` (ISO 4217).

## RabbitMQ setup

| Item | Rule |
|---|---|
| Exchange | one per business area (`payments`, `cards`, `issuer`, `clearing`), type **topic**, **durable** |
| Queue | one per consumer and routing key, named `<consumer-service>.<routing-key>` (the Spring application name, e.g. `issuer-service`, not the module), durable, bound to its exchange with the routing key |
| Message | JSON, `content_type=application/json`, persistent (delivery mode 2), header `x-correlation-id` = `transactionId` when there is one |
| Failure | 3 attempts, then the message goes to the dead-letter exchange `cartati.dlx` → queue `<queue>.dlq`, to inspect by hand. Never lose it silently |
| Ack | only after the DB transaction is committed |

## The events (contracts-v1.0)

| Exchange / routing key | Producer | Consumers (queue) | Meaning | Schema |
|---|---|---|---|---|
| `payments` / `transaction.status.changed` | acquirer-service, module payment (P1) | acquirer-service, module merchant (P2): `acquirer-service.transaction.status.changed` | A payment changed status at the acquirer. Feeds the merchant's transaction list | [schema](transaction.status.changed.schema.json) |
| `cards` / `card.status.changed` | card-service (P6) | issuer-service, module authorization (P5): `issuer-service.card.status.changed` | A card was issued, or its status or limits changed. Updates `card_snapshots` (limits). **Blocking is checked live, not through this event** | [schema](card.status.changed.schema.json) |
| `issuer` / `card.operation.recorded` | issuer-service, module authorization (P5) | card-service (P6): `card-service.card.operation.recorded` | An operation was recorded on a card (authorization, reversal, refund, top-up). Feeds `card_transactions` and the cardholder app's history | [schema](card.operation.recorded.schema.json) |
| `clearing` / `clearing.file.ready` | switch-service, module clearing (P4) | issuer-service, module reconciliation (P7): `issuer-service.clearing.file.ready` | The end-of-day file is ready. The event carries the path, totals and SHA-256; the file itself is downloaded from switch-service | [schema](clearing.file.ready.schema.json) |

**Why `card.operation.recorded`?** The first draft sent `transaction.status.changed` to card-service too. But the acquirer only knows the masked PAN, so card-service could not tell which card a payment belongs to. The issuer knows the `cardId`, so it publishes the cardholder side.

**Two modules, one service (ADR-0004).** `transaction.status.changed` now goes from one module of acquirer-service to another. It stays an event on RabbitMQ on purpose: the merchant module never reads the payment tables, and the outbox keeps the status change and the event in one transaction.

**Optional (bonus), no schema yet:** `notifications` / `cardholder.notify`, from issuer-service to the cardholder app (push or websocket). Add its schema through a change request if the team builds it.

## Versioning

- `schemaVersion` `1.x`: **compatible** changes only, such as adding an **optional** field or a new enum value that consumers can ignore. Bump the minor (`1.0` → `1.1`). Consumers must ignore fields they don't know.
- **Breaking** change (remove or rename a field, change its type or meaning, make it required): open a "contract change" issue, get approval from the producer and every consumer, and publish on a **new routing key** (`transaction.status.changed.v2`) while the old one is still produced, until every consumer has moved.
- Each approved state of this folder is part of the `contracts-vX.Y` tag, like the REST contracts.

## Removed names

- `transaction.authorized` and `transaction.reversed`: the clearing module reads the switch journal directly (same service, through the routing module's `service` package).
- `clearing.file.available`: renamed `clearing.file.ready`.
- `transaction.status.changed` → card-service: replaced by `card.operation.recorded`.
