---
id: release-tags
title: Release tags and versioning
kind: reference
groups: [engineering]
contextualize: false
---
# Release tags and versioning

## Tag format

Every production build gets a tag `<service>-<yyyy.mm.dd>-<n>`. Examples: `ledger-2026.12.10-3`, `search-2026.12.08-1`. The date is the build date in UTC, and `n` starts at 1 each day. Tags are immutable and never reused, even when a build is broken.

## What a tag pins

A tag pins three things: the container image digest, the config bundle and the list of schema migrations the release will run. Deploying a tag twice gives the same result both times. If you need a config change, you need a new build and so a new tag.

## Health marks

After a deploy, the pipeline stores the tag's health result: `passed`, `failed` or `unknown` (deploy aborted before the checks ended). These marks never change afterwards. Tools that pick a target to go back to, such as `shipctl history --healthy`, read them.

## Reading a tag in a log

Logs and traces carry the tag in the `release` field. To see which release served a failing request, search the logs for the request id and read that field; do not guess from the deploy time, because waves overlap.
