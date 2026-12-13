---
id: ledger-oncall-handbook
title: Ledger on-call handbook
kind: onboarding
groups: [ledger-oncall]
contextualize: false
---
# Ledger on-call handbook

## The rotation

Ledger on-call runs in one-week shifts, Wednesday 10:00 to Wednesday 10:00, with a primary and a secondary. The schedule lives in the pager tool under "ledger-primary". Swap shifts by posting in `#ledger-oncall` and updating the schedule yourself; a swap is not real until the pager tool shows it. New members shadow two shifts as secondary before they take a primary.

## When the pager goes off

Acknowledge within five minutes. If the page is about failing health checks right after a deploy, open the incident channel and start with the rollback runbook. If it is about journal balances or lock errors, check the deploy log for a running schema migration before you change anything. Write what you see and what you do in the channel as you go; it becomes the postmortem timeline.

## Escalation

1. Secondary on-call, if you need hands or a second opinion.
2. The ledger owner of the week (shown in the pager tool), for anything touching schema or balances.
3. The database owner, for stuck migrations or lock holders you cannot identify.
4. The incident commander rota, once customers are affected for more than fifteen minutes.

## Runbooks and guides

- Ledger deploy rollback (`ledger-rollback`)
- Finding a healthy ledger release (`finding-a-healthy-release`)
- Schema migration recovery (`schema-recovery`)
- Error reference: journal write lock (`err-ledger-lock`)

The legacy deployer runbook is kept for history only. Do not follow it.

## Handing over

At the end of a shift, post open issues, silenced alerts and anything half done in `#ledger-oncall`, and walk the next primary through them on a call. Note any runbook step that was wrong or unclear, and fix the runbook before the end of the week; the next person paged at night will follow it word for word.
