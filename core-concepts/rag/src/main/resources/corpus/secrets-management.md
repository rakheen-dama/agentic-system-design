---
id: secrets-management
title: Handling secrets
kind: guide
groups: [engineering]
contextualize: false
---
# Handling secrets

## Where secrets live

All secrets (database passwords, processor API keys, signing keys) live in the secrets vault. Services read them at start-up through the platform sidecar. Secrets never go into the repository, config bundles, logs, tickets or chat, and never into prompts for the engineering assistant.

## Rotating a secret

1. Create the new version in the vault.
2. Deploy or restart the services that read it, so they pick up the new version.
3. Confirm on their dashboards that nothing is still using the old version.
4. Disable the old version.

Signing keys for session tokens follow a stricter order: publish the new key to verifiers first, then start signing with it. Getting the order wrong locks users out, as the auth gateway postmortem shows.

## If a secret leaks

Treat it as a SEV-2 at least. Rotate it first and investigate second. Tell security in `#security` with what leaked, where and when. Do not delete the message or commit that leaked it until security says so; they need the record.
