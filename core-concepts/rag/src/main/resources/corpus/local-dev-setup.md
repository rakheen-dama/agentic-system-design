---
id: local-dev-setup
title: Local development setup
kind: onboarding
groups: [engineering]
contextualize: false
---
# Local development setup

## Prerequisites

You need the company laptop image, Docker, a JDK from the toolchain file and access to the internal package registry. The laptop image installs `shipctl` and `flagctl`; check with `shipctl version`.

## Clone and build

```
git clone git@code.fernway.internal:platform/monorepo.git
cd monorepo
./gradlew build
```

The first build downloads dependencies and takes about ten minutes. Later builds take one to two, because the build cache is shared. If the build fails on a fresh clone, check that your JDK matches the toolchain file before anything else.

## Running services

Each service has a `compose.yaml` that starts its database and any queues it needs. Start a service with `./gradlew :services:<name>:bootRun`. Services find each other through the local service map, which points at fakes for anything you are not running. The fakes return canned payment events, so you can test billing without the payments service.

## Test data

`./gradlew seedLocal` creates three synthetic merchants with plans, invoices and a small journal. Never copy production data to your laptop, even anonymised. If you need a specific shape of data, add it to the seed script so everyone gets it, and reset your local data with `./gradlew resetLocal`.

## Common problems

- Port already in use: another service's compose project is still running. Stop it with `docker compose down`.
- Registry 401: your token expired; log in again through the SSO helper.
