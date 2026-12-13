---
id: postgres-maintenance
title: Postgres maintenance windows
kind: runbook
groups: [sre]
contextualize: false
---
# Postgres maintenance windows

## When maintenance runs

Routine database maintenance (minor version upgrades, index rebuilds, storage moves) runs on Tuesdays between 02:00 and 04:00 UTC, outside freeze windows. SRE announces each window in `#deploys` two days ahead.

## Before the window

1. Check no deploy carrying a schema migration is scheduled for the same window.
2. Confirm the replicas are in sync: lag under one second.
3. Tell the on-call engineers of every service using the database.

## During the window

Index rebuilds use `CREATE INDEX CONCURRENTLY` and never take a table lock for longer than a second. Minor upgrades fail over to a replica, which drops open connections once; services reconnect through their pools. Watch the ledger's lock dashboard during any ledger database work, because batch close may still be running at 02:00.

## Abort criteria

Stop and roll the change back if replica lag passes 30 seconds, if any service's error rate doubles, or if a lock wait lasts more than a minute. Post the abort and the reason in `#deploys`.
