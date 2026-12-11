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

One JSON Schema per message, in this folder (`<routing-key>.schema.json`). Every event carries:

| Field | Why |
|---|---|
| `eventId` (UUID) | RabbitMQ can deliver the same message twice. The consumer stores `eventId` in `processed_events` and ignores duplicates. |
| `occurredAt` (UTC) | When it happened, ISO 8601. |
| `transactionId` | When the event concerns a payment, so it can be followed in the logs. |

- **Publish with the outbox pattern:** write the business change and an `outbox_events` row in the **same** database transaction, then a job publishes the row. This way an event is never lost and never sent for a change that was rolled back.
- **Never** put a PAN, CVV or OTP in an event. Use the masked PAN only.

## Planned events

The database design v2 and the work-split PDF use these names. **To define in Sprint 0–1:**

| Exchange / routing key | Producer | Consumers | Meaning |
|---|---|---|---|
| `payments` / `transaction.status.changed` | acquirer-service | merchant-service, card-service | A payment changed status. Feeds the merchant's transaction list and the cardholder's operations. |
| `cards` / `card.status.changed` | card-service | issuer-auth-service | Card limits changed. Updates `card_snapshots`. Blocking is checked live, not through this event. |
| `clearing` / `clearing.file.ready` | clearing-service | reconciliation-service | The evening clearing file is ready to download. |
| `notifications` / `cardholder.notify` | issuer-auth-service | cardholder-app (via push/websocket) | Tell the cardholder about a payment (optional). |

**Older draft names, to remove at the contracts workshop:**

- `transaction.authorized` and `transaction.reversed`: clearing now reads the switch journal through its API.
- `clearing.file.available`: renamed `clearing.file.ready`.
