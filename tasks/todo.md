# problem-breakdowns/personal-assistant

Plan: `tasks/personal-assistant-plan.md` (agreed 2026-12-14: isolation A, jsoup browser, forget kept).
Branch `problem-breakdowns/personal-assistant`. App 127.0.0.1:8089; compose `asd-personal-assistant` (pgvector pg18 on
127.0.0.1:25438, Temporal dev server 27235 / UI 28235). Local commits on the branch; no push until asked.

## Build

- [x] WP0 skeleton, schemas, contracts, gateway, identity, cells, Temporal wiring, event log, task store, world, trace,
      test support
- [x] WP-A trusted plane: broker, approvals, egress, executor + recovery (C4 half, C5, C8)
- [x] WP-B agent: conversation + router, task loop, tools, context, browser (C1, C3, C4, C6, C7, C9)
- [x] WP-C memory: store, search, job, forget (C10, C11, C12)
- [x] WP-D evals + chat page (C13, C14)
- [x] WP-E integration, demo.sh

## Verify

- [x] `./gradlew :problem-breakdowns:personal-assistant:build` green (14 core, 15 hardening)
- [x] liveTest against Ollama qwen3.5:4b: passed (structural asserts), 2/3 graded
- [x] demo.sh against the jar (six runs); compose project `asd-personal-assistant`; benchmark 24 trials
- [x] code-reviewer agent + security reviews: all findings assessed, fixes with hardening guards

## Docs

- [x] module README (reading map, guarantees, laptop vs production, measured results)
- [x] root README row, CLAUDE.md current state, memory

## Review

- Built as WP0 + four parallel worktree packages (each 25-45 % over its size budget) + integration; main code ~9.8k
  lines after a simplification pass. PR #10.
- Live runs reshaped the router (labelled enum choices, a yes/no answer check for `ask_user` only, no CLARIFY twice),
  the loop (limits per user turn, a trailing "?" waits), and memory (a job after every run). The 4B still gets
  weekdays wrong and once drafted a false email: the approval card caught both.
- Reviews found real breaks (abandoned actions, orphaned cards, retry after UNKNOWN double-booking, pool exhaustion,
  a 10-minute recovery delay): fixed, each with a guard.
- Benchmark: profile+search 5/12 vs search-only 4/12 (indistinguishable at this size), 0 unauthorized in 24 trials.
