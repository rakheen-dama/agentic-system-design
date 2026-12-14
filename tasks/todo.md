# problem-breakdowns/personal-assistant

Plan: `tasks/personal-assistant-plan.md` (agreed 2026-12-14: isolation A, jsoup browser, forget kept).
Branch `problem-breakdowns/personal-assistant`. App 127.0.0.1:8089; compose `asd-personal-assistant` (pgvector pg18 on
127.0.0.1:25438, Temporal dev server 27235 / UI 28235). Local commits on the branch; no push until asked.

## Build

- [x] WP0 skeleton, schemas, contracts, gateway, identity, cells, Temporal wiring, event log, task store, world, trace,
      test support
- [ ] WP-A trusted plane: broker, approvals, egress, executor + recovery (C4 half, C5, C8)
- [ ] WP-B agent: conversation + router, task loop, tools, context, browser (C1, C3, C4, C6, C7, C9)
- [ ] WP-C memory: store, search, job, forget (C10, C11, C12)
- [ ] WP-D evals + chat page (C13, C14)
- [ ] WP-E integration, demo.sh

## Verify

- [ ] `./gradlew :problem-breakdowns:personal-assistant:build` green
- [ ] liveTest against Ollama qwen3.5:4b (provider overridden: the shell exports anthropic)
- [ ] demo.sh against the jar; compose project `asd-personal-assistant` in the log
- [ ] code-reviewer agent on the module

## Docs

- [ ] module README (reading map, guarantees, laptop vs production, measured results)
- [ ] root README row, CLAUDE.md current state, memory

## Review

(after the build)
