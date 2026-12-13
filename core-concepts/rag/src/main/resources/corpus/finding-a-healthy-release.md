---
id: finding-a-healthy-release
title: Finding a healthy ledger release
kind: runbook
groups: [engineering]
contextualize: false
---
# Finding a healthy ledger release

## Why the previous tag is not enough

The release just before a failing one is not always safe. Two releases can go out within an hour, and the earlier one may also have failed its health checks before anyone noticed. Moving back to it only swaps one broken build for another. What you want is the newest release whose health checks passed before the failing release went out.

## Find the tag

List recent releases that passed their health checks:

```
shipctl history --service ledger --healthy --limit 5
```

The output is newest first. Each line shows the tag, when it was deployed, its health result and whether it carried a schema migration. Take the top tag that was deployed before the failing release. If that release itself carried a migration, check with the ledger owner before you move back to it, because the schema may no longer match.
