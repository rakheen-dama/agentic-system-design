---
id: writing-migrations
title: Writing safe schema migrations
kind: guide
groups: [engineering]
contextualize: false
---
# Writing safe schema migrations

## The rule of two releases

A schema change that the old code cannot live with takes two releases. First ship a migration that only adds (a column, a table, an index) and code that works with both shapes. Then, once nothing reads the old shape, ship the release that removes it. This keeps a rollback to the previous release safe at every step.

## Locks

Most `ALTER TABLE` statements take a lock that blocks writes for as long as they run. Add columns without defaults that force a rewrite, build indexes concurrently and backfill in batches of a few thousand rows. Set `lock_timeout` in the migration so it fails fast instead of queueing behind a long transaction and blocking everything behind it.

## The ledger is special

Ledger migrations hold the journal write lock for their whole run, so posts to the journal fail while they run. Keep them short, test their duration on the staging snapshot, and never combine a ledger migration with other risky changes in one release.

## Testing

Run every migration against the latest staging snapshot and write its duration in the pull request. A migration over ten minutes needs a review from the database owner. Also run the previous release against the migrated schema in staging; if it fails, the migration breaks the rule of two releases.
