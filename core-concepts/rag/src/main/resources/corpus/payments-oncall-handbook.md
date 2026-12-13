---
id: payments-oncall-handbook
title: Payments on-call handbook
kind: onboarding
groups: [payments-oncall]
contextualize: false
---
# Payments on-call handbook

## The rotation

Payments on-call runs in one-week shifts starting Monday 09:00, with a primary and a secondary. Because processors fail at any hour, payments pages are the most frequent at Fernway; expect two or three a week.

## Common pages

- **Processor error rate high**: usually the processor's own outage. Check their status page, then switch the affected card brands to the backup processor with `paymentsctl route --brand <brand> --to backup`.
- **Dead-letter queue growing**: events to a receiver keep failing. Find the receiver, check its health, then follow the replay runbook once it is fixed.
- **Reconciliation mismatch**: the nightly match against the processor's statement found a difference. Not urgent at night; hand it to the payments owner in the morning unless it is above €10,000.

## Tools

`paymentsctl` is the payments on-call tool: routing, dead-letter queue listing and replay, and charge lookup. Its write commands are allowed only for the `payments-oncall` group and are logged. Read-only commands such as charge lookup work for every engineer. Never run write commands from a shared terminal session or a script someone else wrote.

## Escalation

Secondary first, then the payments owner of the week, then the incident commander rota for anything customer-facing for more than fifteen minutes. Processor account managers are contacted only by the payments owner.
