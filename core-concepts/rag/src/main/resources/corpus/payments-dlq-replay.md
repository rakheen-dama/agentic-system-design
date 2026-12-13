---
id: payments-dlq-replay
title: Replaying parked payment events
kind: runbook
groups: [payments-oncall]
contextualize: false
---
# Replaying parked payment events

## Before you replay

Events land in `payments.dlq` because the receiver kept failing. Replaying them before the receiver is healthy just parks them again and burns another 30 minutes of retries. Check first:

1. The receiving service is healthy. For billing, its `billing-webhooks` endpoint should answer 200 on `/health`.
2. The cause of the failures is fixed. Look at the error on the last attempt.
3. Nobody else is replaying the same events. Say in the payments on-call channel that you are starting.

## Replay one event

List what is parked for an invoice, then replay by event id:

```
paymentsctl dlq list --invoice INV-88412
paymentsctl dlq replay --event <id>
```

A replay sends the event once, straight away. If it fails again it goes back to the queue with a fresh attempt record.

## Replay in bulk

For more than twenty events, replay by receiver instead, and limit the rate so the receiver is not flooded:

```
paymentsctl dlq replay --receiver billing --rate 5/s
```

## Safety notes

Receivers treat the event id as an idempotency key, so replaying an event that was in fact processed is harmless. Never edit an event's body before replaying it. If the amount or invoice looks wrong, stop and escalate to the payments owner instead.
