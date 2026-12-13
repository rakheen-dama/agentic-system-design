---
id: deploy-pipeline
title: Deploy pipeline overview
kind: architecture
groups: [engineering]
contextualize: false
---
# Deploy pipeline overview

## From merge to production

Every service at Fernway ships through the same pipeline. A merge to `main` starts a build, the build produces an image and a release tag, the tag is deployed to staging, and after the staging checks pass it is deployed to production in waves. Engineers drive the production steps with `shipctl`; nobody deploys by hand with container commands. The pipeline runs about 60 production deploys a week across all services, most of them small.

## Builds and tags

The build runs unit tests, the service's integration tests and a dependency scan. A green build gets a release tag of the form `<service>-<date>-<n>`, for example `billing-2026.12.09-1`, where `n` counts builds of that service on that day. The tag is immutable: it always names the same image and the same config bundle. Tags that fail in production are not deleted; their health result is stored with them, which is what `shipctl history --healthy` reads.

## Staging

Staging runs every service with synthetic merchants and a copy of last week's anonymised traffic, replayed at a tenth of the volume. A release must pass its health checks and the staging smoke suite before the pipeline offers it for production. Schema migrations run in staging first, against a recent snapshot, so their duration in production can be estimated. If a migration takes more than ten minutes in staging, the pipeline flags the release and asks for a migration review.

## Production waves

Production deploys go out in three waves: one zone, then half the fleet, then the rest, with a health check gate between each. A wave that fails its gate stops the deploy and pages the service's on-call. The deploy is not rolled back automatically, because some failures (a schema migration in progress, for example) make an automatic rollback unsafe; the on-call engineer decides, using the service's runbook.

## Health checks

Each service defines its own health checks: an HTTP readiness probe, a dependency check and a few business probes, such as "a test invoice can be created" for billing. A release is marked healthy when all checks pass for five minutes after the last wave. A release marked failed keeps that mark even if it recovers later.

## Rollbacks

The pipeline can move any service back to an earlier tag with `shipctl rollback`, but it never chooses the tag for you and never rolls back on its own. Every service keeps a rollback runbook that says which flags are safe and when a rollback is the wrong move. Rollbacks skip the staging step and the approval step, and they are allowed during a freeze, because getting back to a known healthy release is the safest change available. They still go out in waves with health gates, unless the runbook for that service says otherwise.

## Freezes and approvals

During a deploy freeze the pipeline refuses production deploys unless the request carries an approved exception. Exceptions are approved by the on-call incident commander and logged with the release. The freeze dates are in the deploy freeze calendar. Outside freezes, a production deploy needs one approval from the owning team, given in the pipeline UI.

## Where to look

- Deploy log: the pipeline UI, per release tag.
- Live release: `shipctl status --service <name>`.
- Release history with health results: `shipctl history --service <name>`.
- Rollback steps: each service's own rollback runbook.
- Freeze dates: the deploy freeze calendar.

If a deploy behaves in a way this page does not explain, ask in `#deploys`; the platform team watches it during working hours.
