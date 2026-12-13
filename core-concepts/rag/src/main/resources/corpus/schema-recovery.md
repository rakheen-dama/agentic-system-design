---
id: schema-recovery
title: Schema migration recovery
kind: guide
groups: [ledger-oncall]
contextualize: false
---
# Schema migration recovery

## When you need this guide

Use this guide when a ledger deploy is stuck while its schema migration is still running: the deploy log shows a migration step without a finish line, health checks are red, and journal writes are slow or refused with a lock error. The main rule is simple: never roll back mid-migration. A rollback swaps the code under a schema that is half changed, and the old code will write rows the new schema can no longer read.

## Pause the writers

Stop new journal writes so the migration can finish without competing for the write lock:

```
shipctl writers pause --service ledger
```

Paused writers queue their requests for up to fifteen minutes. Payments keep being accepted; they are posted to the journal when writers resume. A request still queued at fifteen minutes is rejected with a retryable error, and the payments service retries it later, so nothing is lost. If the migration will clearly run past the window, tell payments on-call before it ends so they expect the retries.

## Check the migration

```
shipctl migrations status --service ledger
```

The status shows the current step, the number of steps, and how long the step has run. A step that is still making progress (its row count keeps moving) should be left alone. A step with no progress for ten minutes is stuck: page the database owner and do not try to kill it yourself.

## Resume

When the status reports the migration as done, resume the writers with `shipctl writers resume --service ledger` and watch the health checks. If the release is still unhealthy once the migration has finished, it is now safe to follow the normal ledger rollback runbook.
