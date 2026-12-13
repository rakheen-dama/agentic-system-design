---
id: payment-events
title: Payment event delivery
kind: architecture
groups: [engineering]
contextualize: false
---
# Payment event delivery

## Delivery guarantee

The payments service tells other services about payments by sending events such as `payment.confirmed`, `payment.failed` and `refund.issued`. Delivery is at-least-once: every event is sent until the receiver acknowledges it, so a receiver may see the same event twice and must treat the event id as an idempotency key. The billing service receives these events on its `billing-webhooks` endpoint.

## Retries

If the receiver returns an error or times out, the payments service retries with exponential backoff. An event gets 5 delivery attempts in all: the first at once, then after 2, 4, 8 and 16 minutes, so the attempts span about 30 minutes. Each attempt is recorded with its time, its result and the error the receiver returned.

## The dead-letter queue

After the fifth failed attempt the event is parked in the dead-letter queue `payments.dlq` and no further attempts are made. A parked event stays there until someone replays it; it does not expire. An alert fires in the payments on-call channel when the queue holds more than ten events for more than fifteen minutes.

## Checking one invoice

To see what happened to the events for a single invoice, use the payments delivery API (`GET /deliveries?invoice=<id>`). It returns the charge result, every delivery attempt with its error, and the current state: `delivered`, `retrying` or `dead_lettered`. The engineering assistant has a tool that calls this API for you. Replaying a parked event is a payments on-call task; see the replay runbook.
