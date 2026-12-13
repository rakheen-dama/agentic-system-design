---
id: deploy-freeze-calendar
title: Deploy freeze calendar
kind: reference
groups: [engineering]
contextualize: false
---
# Deploy freeze calendar

## Why we freeze

Merchants send most of their invoices at month end and year end, and many of them run payroll in the same week. A broken deploy then costs far more than usual, so production deploys stop during the busiest windows.

## Freeze windows for 2026–2027

| Window | From | To |
|---|---|---|
| Year-end freeze | 18 December 2026, 18:00 UTC | 5 January 2027, 09:00 UTC |
| Month-end close, every month | last business day, 00:00 UTC | first business day, 12:00 UTC |
| Tax deadline, Q1 | 28 March 2027 | 2 April 2027 |

The end-of-year freeze runs from 18 December to 5 January. During it, only fixes for active incidents may ship.

## Getting an exception

Ask the on-call incident commander in `#deploys` with the release tag, the reason and the rollback plan. An approved exception is attached to the release in the pipeline, which then lets that one tag through. Rollbacks to a previous healthy tag never need an exception.
