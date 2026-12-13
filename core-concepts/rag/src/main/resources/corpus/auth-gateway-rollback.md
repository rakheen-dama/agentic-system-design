---
id: auth-gateway-rollback
title: Auth gateway rollback
kind: runbook
groups: [sre]
contextualize: false
---
# Auth gateway rollback

## Scope

The auth gateway checks every API and dashboard request for a valid session or API key. A bad gateway release locks everyone out, so this runbook is owned by SRE and has a stricter path than other services. Open an incident at SEV-2 or higher before you start.

## Steps

1. Check the live release and the error rate: `shipctl status --service auth-gateway`.
2. Roll back through a canary first, sending a tenth of traffic to the old release:

   ```
   shipctl rollback --service auth-gateway --to <tag> --canary 10
   ```

3. Watch login success and 401 rates for three minutes. If the canary looks healthy, promote it with `shipctl promote --service auth-gateway`.
4. If the canary is worse, abort with `shipctl rollback --abort --service auth-gateway` and escalate.

## Token caches

The gateway caches token checks for 60 seconds. After a rollback some users may keep seeing errors for up to a minute; that is expected. Do not flush the cache by hand unless the session store owner agrees, because a flush sends every request to the session store at once.
