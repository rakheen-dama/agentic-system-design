---
id: api-error-codes
title: Common API error codes
kind: reference
groups: [engineering]
contextualize: false
---
# Common API error codes

## Format

Every Fernway API returns errors as JSON with a stable `code`, a human `message` and a `request_id`. Codes never change meaning once published. Clients should branch on the code, never on the message.

## Billing and invoices

| Code | HTTP | Meaning |
|---|---|---|
| `ERR_INVOICE_LOCKED` | 409 | The invoice is paid or void and can no longer be edited. |
| `ERR_INVOICE_NOT_FOUND` | 404 | No invoice with that id for this merchant. |
| `ERR_PLAN_MISMATCH` | 422 | The subscription change refers to a plan in another currency. |

## Payments

| Code | HTTP | Meaning |
|---|---|---|
| `ERR_PAYMENT_DECLINED` | 402 | The processor declined the charge; see `decline_reason`. |
| `ERR_REFUND_EXCEEDS_CHARGE` | 422 | The refund is larger than what is left of the charge. |
| `ERR_IDEMPOTENCY_CONFLICT` | 409 | The key was used before with a different body. |

## Ledger

| Code | HTTP | Meaning |
|---|---|---|
| `ERR_LEDGER_UNBALANCED` | 422 | The entry's debits and credits do not sum to zero. |
| `ERR_LEDGER_TIMEOUT` | 504 | The journal did not answer in time; retry with the same key. |

Codes specific to one subsystem, such as the journal write lock error, have their own reference pages.
