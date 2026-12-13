---
id: sre-capacity-planning
title: Capacity planning
kind: guide
groups: [sre]
contextualize: false
---
# Capacity planning

## The quarterly review

SRE reviews capacity every quarter with each service owner. The review compares peak usage over the last quarter with current limits for CPU, memory, database connections, disk and queue throughput, and sets targets for the next two quarters.

## Headroom targets

Every service should keep 40 % headroom at its monthly peak. Month-start renewals in billing and month-end payment bursts are the two peaks that matter. The ledger database gets 60 %, because batch close and migrations compete with posts for the same disk.

## Load tests

Before a known peak, run the service's load test in staging at 1.5x last year's peak. Load tests use synthetic merchants only. Do not load test production. Record the result in the service's capacity sheet, with the release tag and the date, so the next review can compare like with like.

## Database growth

The journal grows by about 4 % a month. Partitioning by month keeps queries fast, and old partitions move to cheaper storage after 18 months. Plan a disk expansion when the forecast shows less than six months of space.

## Requests

Ask for capacity in `#sre` with the service, the resource, the forecast and the date you need it. Database changes need two weeks' notice. Requests made during a deploy freeze are scheduled for the week after it ends unless they fix an active incident.
