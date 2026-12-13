---
id: glossary
title: Fernway glossary
kind: reference
groups: [engineering]
contextualize: false
---
# Fernway glossary

## Money and accounting

- **Journal**: the ledger's append-only list of entries. Each entry has debits and credits that sum to zero.
- **Balance**: the sum of an account's journal entries. Balances are derived, never stored by hand.
- **Batch close**: the nightly job that seals a day's journal so it can no longer change.
- **Reconciliation**: matching our journal against processor and bank statements.
- **Proration**: charging part of a plan price for part of a billing period.
- **Dunning**: the reminder sequence for an unpaid invoice.

## Platform

- **shipctl**: the deploy tool. Deploys, rollbacks, history and migration status.
- **Release tag**: an immutable name for one build of one service.
- **Health checks**: the probes that decide whether a release is healthy.
- **Drain**: letting open connections finish before a release stops serving.
- **Write lock**: the lock that lets only one process change the journal schema or seal a batch at a time.
- **Dead-letter queue**: where events go after every delivery attempt has failed.

## People and process

- **Primary / secondary**: the two on-call roles for a service.
- **Incident commander**: the person who runs an incident and owns its level.
- **Postmortem**: the blameless write-up after a SEV-1, SEV-2 or repeated SEV-3.
