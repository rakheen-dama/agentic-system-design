---
id: ledger-architecture
title: Ledger service architecture
kind: architecture
groups: [engineering]
contextualize: false
---
# Ledger service architecture

## What the ledger owns

The ledger records every movement of money at Fernway as double-entry journal entries: each entry has lines that debit and credit accounts, and the lines sum to zero. Billing, payments and refunds all post to the ledger; nothing else may change a balance. Balances are computed from the journal, so if the journal is right, every balance is right.

## The journal

The journal is an append-only table in its own Postgres database. Entries are never updated or deleted; a mistake is corrected by a reversing entry. Each entry carries the idempotency key of the request that created it, so a retried post returns the existing entry instead of writing a second one.

## The write lock

Schema changes and the nightly batch close need the journal to stand still. They take the journal write lock, and while it is held, posts wait for a short time and then fail with a lock error that callers can retry. Most ledger incidents that look like "the ledger is down" are really "something is holding the write lock". The error reference for the lock explains what to check.

## Deploys

Ledger releases are deployed in full, without canaries, because two versions writing the same journal is riskier than a short deploy. A deploy drains open connections before the old release stops, so in-flight posts are committed rather than cut off. Releases that carry a schema migration run it before the new code takes traffic.

## Reading balances

Dashboards and the API read balances from a read replica that lags the primary by under a second. Reconciliation and batch close read from the primary. If the replica falls behind by more than ten seconds, the API switches balance reads to the primary and raises an alert, so merchants never see a balance that is minutes old.
