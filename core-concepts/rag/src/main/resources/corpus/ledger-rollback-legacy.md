---
id: ledger-rollback-legacy
title: Ledger rollback (legacy deployer)
kind: runbook
groups: [engineering]
contextualize: false
---
# Ledger rollback (legacy deployer)

_Last reviewed March 2024._

## When to roll back the ledger

Roll back a ledger deploy when the new release fails its health checks, when error rates on the journal API climb after a deploy, or when the ledger team asks for it in the deploy channel. Any engineer with deployer access can run a ledger rollback. You do not need to wait for the ledger owner if the deploy is clearly broken.

## Rolling back with the deployer

1. Find the deploy you want to leave with `deployer list ledger`.
2. Revert the ledger to the last good build:

   ```
   deployer revert ledger --last-good
   ```

3. The deployer picks the previous build that was marked good and redeploys it to every ledger node, one node at a time.

A ledger rollback with the deployer normally takes three to five minutes.

## If health checks fail after the rollback

If the ledger health checks are still failing after the revert, always run it again with `--force-drain`:

```
deployer revert ledger --last-good --force-drain
```

This closes open connections at once so the old ledger build can start cleanly. It is safe to use at any time and is the quickest way to finish a stuck ledger deploy rollback.

## Afterwards

Tell the deploy channel which build is live and file a ticket for the ledger team so they can look at the failed deploy. Include the build number you reverted to and the time of the ledger rollback, so the team can match it against the ledger logs.
