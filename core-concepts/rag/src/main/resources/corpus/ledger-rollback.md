---
id: ledger-rollback
title: Ledger deploy rollback
kind: runbook
groups: [ledger-oncall]
contextualize: false
---
# Ledger deploy rollback

## Before you start

This runbook is for the ledger on-call engineer, or whoever the incident lead hands it to. Use it when a new ledger release fails its health checks, or when customers report wrong balances soon after a deploy. Open an incident channel first (`#inc-<date>-ledger`) and say in it that you are taking the rollback, so nobody starts a second one at the same time. Keep the deploy log open in another tab; you will need it in step 2.

## Standard rollback

1. Check which release is live:

   ```
   shipctl status --service ledger
   ```

2. Open the deploy log for that release and check whether a schema migration is running. If one is, stop here and follow the schema recovery guide (`schema-recovery`) instead of this runbook.
3. Roll back to the last healthy tag:

   ```
   shipctl rollback --service ledger --to <tag>
   ```

   To pick the tag, see `finding-a-healthy-release`. Do not simply take the tag before the live one; it may have failed too. Watch the ledger dashboard while the command runs; it usually finishes in under a minute, and the health checks turn green shortly after the old release takes traffic.

If health checks are still failing two minutes after the rollback, run it again with `--skip-drain`, which skips the graceful drain of open connections.

## After the rollback

Post the tag you moved to, and the time, in the incident channel, and confirm the health checks are green on the ledger dashboard. If customers saw wrong balances, failed payments or errors, open a postmortem within two working days and link the deploy log. Hand the release back to its owner before you close the channel.

## Exceptions

Never pass `--skip-drain` while a schema migration is pending. Skipping the drain cuts open connections mid-request, so journal writes that are in flight are dropped instead of committed. The entries they carried are lost and the books stop balancing: debits no longer match credits, and every affected account must be reconciled by hand. If health checks stay red, page the database owner and wait.
