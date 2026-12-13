---
id: canary-releases
title: Canary releases
kind: guide
groups: [engineering]
contextualize: false
---
# Canary releases

## What a canary is

A canary release sends a small share of real traffic to a new release while the rest stays on the old one. If the canary's error rate or latency is worse than the baseline, the release goes no further. Fernway uses canaries for services where a broken release hurts everyone at once: the auth gateway, the public API edge and the notifications service.

## Starting a canary

```
shipctl deploy --service <name> --tag <tag> --canary 5
```

The number is the percentage of traffic. Start at 5, move to 25 after ten clean minutes, then promote. The pipeline compares the canary with the baseline on error rate, p95 latency and the service's business probes.

## When a canary fails

A failing canary is aborted, and the traffic it held goes back to the old release. That is cheaper than a full rollback because the old release never stopped serving. Write down what the canary showed in the release ticket; a canary that failed on latency often points at a missing index or a chatty dependency.

## Services without canaries

Services that own a write-heavy store, like the ledger, do not use canaries: two releases writing the same journal with different code is riskier than a short full deploy.
