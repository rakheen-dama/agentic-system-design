---
id: observability-dashboards
title: Dashboards and alerts
kind: guide
groups: [engineering]
contextualize: false
---
# Dashboards and alerts

## Where things are

Each service has a dashboard named after it in the metrics tool, with the same four rows: traffic, errors, latency and saturation. Below those sit the service's own business panels, such as "invoices created per minute" for billing or "journal entries posted" for the ledger. The deploy markers on every chart show when a release tag went out.

## Reading a dashboard during an incident

Start with the deploy markers. If the errors start at a marker, suspect the deploy before anything else. Then check saturation: a pool pinned at its maximum or a queue that keeps growing usually explains latency better than code does. Compare with the same hour last week using the time-shift toggle.

## Alerts

Alerts page the owning team's on-call. Every alert must link a runbook; an alert without one is removed at the next alert review. Alerts can be silenced for up to four hours from the alert itself. Silences taken during a deploy window end with the window.

## Logs and traces

Logs are searchable for 14 days, traces for 7. Every log line and span carries `service`, `release` and `request_id`. To follow a request across services, search by `request_id` in the trace view.
