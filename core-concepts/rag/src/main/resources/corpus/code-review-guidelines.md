---
id: code-review-guidelines
title: Code review guidelines
kind: guide
groups: [engineering]
contextualize: false
---
# Code review guidelines

## What review is for

Review catches bugs, spreads knowledge and keeps the codebase consistent. It is not a gate on style that a formatter could fix. Every change to production code gets one approval from someone who did not write it; changes to money-handling code (billing, payments, ledger) need an approval from the owning team.

## As an author

Keep changes small: under 400 lines of diff where you can. Say in the description what the change does, why, and how you tested it. Link the ticket. If the change includes a schema migration, say how long it took on the staging snapshot and whether it takes a lock.

## As a reviewer

Answer within one working day. Ask questions rather than give orders. Mark each comment as blocking or not. Look hardest at error handling, retries, idempotency and anything that runs during a deploy, such as migrations and start-up code.

## Disagreements

If you cannot agree after two rounds, talk instead of typing. If that fails, the owning team's lead decides, and the reason goes in the pull request. Nobody merges over an open blocking comment, even when the deadline is close; ask the reviewer to downgrade it instead.
