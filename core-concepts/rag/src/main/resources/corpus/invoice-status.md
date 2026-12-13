---
id: invoice-status
title: How invoice status changes
kind: architecture
groups: [engineering]
contextualize: false
---
# How invoice status changes

## Invoice states

Every invoice in the billing service has one status: `draft`, `pending`, `paid`, `void` or `uncollectible`. An invoice is `draft` while a merchant edits it and becomes `pending` when it is sent to the customer. From `pending` it can become `paid`, `void` (cancelled by the merchant) or `uncollectible` (written off after the dunning period ends).

## What moves an invoice to paid

An invoice moves from `pending` to `paid` only when the billing service receives a `payment.confirmed` event from the payments service for that invoice. The billing service never asks the card processor directly and never polls the payments service. The event carries the invoice id, the amount and the charge id; billing checks the amount, marks the invoice `paid` and posts the entry to the ledger.

## A charge is not a payment

A successful card charge alone does not change the invoice. The payments service records the charge first and sends the `payment.confirmed` event afterwards, as a separate step. If that event is delayed or never arrives, the customer has been charged but the invoice stays `pending`, and the merchant's dashboard shows it as unpaid. When someone reports "charged but still pending", check whether the event reached billing before looking anywhere else; the payment event delivery doc explains how.
