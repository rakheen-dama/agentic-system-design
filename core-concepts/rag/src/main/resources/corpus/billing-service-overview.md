---
id: billing-service-overview
title: Billing service overview
kind: architecture
groups: [engineering]
contextualize: false
---
# Billing service overview

## Responsibilities

The billing service owns plans, subscriptions and invoices. It turns subscriptions into invoices at each renewal, applies proration and discounts, sends invoices to customers through the notifications service and tracks each invoice until it is paid, voided or written off.

## Inputs and outputs

Billing reads plan and subscription changes from the merchant dashboard and the public API. It receives payment events from the payments service on its `billing-webhooks` endpoint and posts revenue entries to the ledger when an invoice is paid. It never talks to card processors.

## Data

Invoices, line items and subscriptions live in the billing database. Invoice numbers are allocated per merchant in sequence and never reused, even for void invoices, because tax rules in several countries require gapless numbering.

## Scaling

Most billing load arrives at the start of each month, when renewals run. The renewal job spreads invoices over the first six hours of the day in each merchant's time zone. The `billing-webhooks` endpoint scales separately from the rest of billing, because payment events arrive in bursts after processor outages.

## Owners

The billing team owns the service. Billing has no separate on-call group; its alerts go to the general engineering rota. Questions about plans and invoices go to `#billing`. Changes to proration, invoice numbering or the `billing-webhooks` endpoint need a billing reviewer, because each of them touches money or tax records.
