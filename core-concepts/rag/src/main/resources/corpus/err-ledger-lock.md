---
id: err-ledger-lock
title: "Error reference: journal write lock"
kind: reference
groups: [engineering]
contextualize: false
---
# Error reference: journal write lock

## What it means

`ERR_LEDGER_LOCK` is returned by the journal API when a write arrives while the journal write lock is held by someone else. Only one process may hold that lock at a time. Most of the time the holder is a schema migration that is still running, or a batch close (the end-of-day job that seals the day's journal) that got stuck. Callers see HTTP 423 with this code in the body, and the request is safe to retry later because nothing was written.

## What to check

1. Look at the deploy log for the service that writes the journal. A migration step without a finish line means the lock belongs to the migration; follow the schema recovery guide and do not roll anything back while it holds the lock.
2. If no migration is running, check the batch close dashboard. A close that has been running for more than twenty minutes is probably stuck.
3. If neither explains it, take a lock holder dump with `shipctl locks show --service ledger` and post it in the on-call channel.
