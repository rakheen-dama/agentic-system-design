# problem-breakdowns/support-agent

Plan: `tasks/support-agent-plan.md` (agreed 2026-12-13: static demo page, router kept, qwen3.5:4b judge).
Branch `problem-breakdowns/support-agent`. App 127.0.0.1:8088; compose `asd-support-agent` (pgvector pg18 on
127.0.0.1:25437, Temporal dev server 27234 / UI 28234). Local commits on the branch; no push until asked.

## Build

- [x] WP0 skeleton, schema, contracts, gateway, Temporal wiring, world, stores, test support
- [x] WP-A resolution + judge (C6, C7, C8, C9)
- [x] WP-B policy search (C5)
- [x] WP-C conversation (C2, C4, C10, C11, C12, C13)
- [x] WP-D web (C1, C3)
- [x] WP6 integration: fakes deleted, rep holds as Resolution status, scenario suite (C14), static page, demo.sh

## Verify

- [x] `./gradlew :problem-breakdowns:support-agent:build` green (14 core, 14 hardening)
- [x] liveTest: Haiku (env opt-in, $0.006) and Ollama qwen3.5:4b: passed (structural asserts), 2/3 graded correct
- [x] demo.sh every step against the jar; compose project `asd-support-agent`; suite 9 scenarios x 2
- [x] code-reviewer agent: 6 findings + 5 doc mismatches, all fixed (893b1c9); security review: trials cap, SSE
      lifetime bound by token expiry, role rules tested (C14)
- [x] /rep/** needs REP and /evals/** REP or EXPERT; draft approval EXPERT only (C14)

## Docs

- [x] module README (reading map, guarantees, laptop vs production, measured results)
- [x] root README row, CLAUDE.md current state, memory, lessons (no builds during live runs)

## Review

- Built as WP0 (contracts + store ports) and four parallel work packages, then integration. Integration changes: the
  rep's hold moved from workflow state into the Resolution Service's status; C3 writes its log directly.
- Live: 0 unauthorized and 0 double refunds in every run. The 4B's strong route is slow on this laptop (~41 s to first
  token, ~400 reasoning tokens): 4 of 27 suite turns hit the 3-minute limit. Laptop sleep cut three runs.
- Mistakes of mine: a liveTest ran on Claude because the shell exports AGENT_MODEL_PROVIDER=anthropic; two builds ran
  during a live demo (lesson added); `git branch -D` on stale worktree branches also removed five merged evals branches
  (checked: all in main).
