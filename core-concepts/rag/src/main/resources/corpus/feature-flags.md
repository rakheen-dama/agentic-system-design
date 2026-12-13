---
id: feature-flags
title: Feature flags guide
kind: guide
groups: [engineering]
contextualize: false
---
# Feature flags guide

## When to use a flag

Use a flag when you want to ship code before you turn it on: a new invoice layout, a different retry policy, a migration of reads to a new table. A flag lets you turn a change off in seconds without a deploy or a rollback. Do not use flags for config that never changes, or for permissions; those belong in config and in the access service.

## Creating a flag

Flags live in the flag service and are created with:

```
flagctl create billing.new-proration --owner billing --expires 2027-03-01
```

Every flag needs an owner team and an expiry date. The flag service posts in the owner's channel a week before a flag expires.

## Rolling out

Turn a flag on for internal merchants first, then for 5 % of merchants, then for everyone. Watch the service dashboard between steps. Flags are read at request time, so a change takes effect within about 10 seconds.

## Cleaning up

Once a flag has been fully on for two weeks with no problems, remove the code path that reads it and delete the flag. Stale flags are the most common cause of "it works in staging but not in production" at Fernway, because staging and production drift apart.
