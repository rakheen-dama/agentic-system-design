---
id: payments-refunds
title: Issuing refunds
kind: guide
groups: [engineering]
contextualize: false
---
# Issuing refunds

## How refunds work

A refund returns all or part of a charge to the customer's card or bank account. The payments service sends the refund to the processor, records it, posts the matching journal entries to the ledger and sends a `refund.issued` event. Billing uses that event to mark the invoice as refunded or partly refunded. Refunds usually reach the customer within five to ten business days, which we do not control.

## Issuing a refund

Use the internal refunds API, never the processor's API directly:

```
POST /internal/refunds
{ "charge_id": "ch_...", "amount": 1250, "reason": "duplicate", "idempotency_key": "<refund id>" }
```

The amount is in minor units. The idempotency key must be unique per refund; sending the same key again returns the first result instead of refunding twice.

## Limits

- A refund cannot exceed the charge minus earlier refunds.
- Refunds older than 180 days need finance approval.
- Refunds above €5,000 need a second person to approve in the support tool.

## When a refund fails

Failed refunds show up on the payments dashboard with the processor's reason. Most common: the card was closed. In that case finance pays the customer by bank transfer, and the support tool records it so the ledger stays balanced.
