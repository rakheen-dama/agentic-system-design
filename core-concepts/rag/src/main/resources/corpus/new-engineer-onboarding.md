---
id: new-engineer-onboarding
title: Onboarding for new engineers
kind: onboarding
groups: [engineering]
contextualize: false
---
# Onboarding for new engineers

## Welcome

Welcome to Fernway engineering. We build invoicing and payments software for small and mid-sized businesses: merchants create invoices, their customers pay them by card or bank transfer, and every payment lands in a double-entry ledger. This page covers your first two weeks. Your onboarding buddy will walk you through it, but read it once on your own first.

## Week one: access and setup

On day one you get a laptop, an SSO account and membership of the `engineering` group, which lets you read most of this wiki and every service's dashboards. Request anything else through the access portal; on-call groups such as `ledger-oncall` and `payments-oncall` are granted by the owning team after you have shadowed a shift. Then set up your machine with the local development guide. Expect it to take most of a day. If any step fails, fix the guide in the same pull request as your fix; that is your first contribution.

## The services you will hear about

- **Billing** owns invoices, plans and proration. It turns subscriptions into invoices and marks them paid.
- **Payments** talks to card processors and banks, records charges and refunds, and sends payment events.
- **Ledger** records every movement of money as balanced journal entries. It is the source of truth for balances.
- **Notifications** sends emails, receipts and reminders.
- **Search** indexes invoices and customers for the dashboard.
- **Auth gateway** checks every request for a session or key.

## Week two: your first change

Pick a starter ticket from the `good-first-change` board. Ship it all the way: pull request, review, merge, staging, a production deploy with `shipctl`, and a look at the dashboard afterwards. Your buddy approves the deploy with you. Shipping something small in week two matters more than shipping something big in week six.

## Your first on-call shadow

Around week four you shadow an on-call shift as an extra secondary. You get the pages, join the incident channels and watch how the primary works, but you do not run commands against production. Read the on-call etiquette page and the incident severity levels before the shift starts. Afterwards, write down three things that surprised you and share them with your buddy; the questions new people ask are how our runbooks get better. Joining an on-call group such as `ledger-oncall` comes later and is the owning team's decision.

## How we work

We write design notes for changes that touch more than one service, review every pull request, and keep runbooks next to the services they cover. Postmortems are blameless: we look for the missing guard rail, not the person who hit it. Read three recent postmortems in your first week; they teach the system faster than any diagram. Pick at least one from the ledger and one from payments, since money incidents shape most of our rules.

## Getting help

Ask in `#eng-help` first; someone usually answers within the hour. The engineering assistant can search this wiki for you and shows which pages its answers come from. It only sees pages your groups allow, so if it says it found nothing, the page may exist but be restricted; ask the owning team. For anything about pay, leave or equipment, ask your lead or the people team, not the wiki.
