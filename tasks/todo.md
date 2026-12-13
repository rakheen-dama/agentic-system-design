# problem-breakdowns/support-agent

Plan: `tasks/support-agent-plan.md` (agreed 2026-12-13: static demo page, router kept, qwen3.5:4b judge).
Branch `problem-breakdowns/support-agent`. App 127.0.0.1:8088; compose `asd-support-agent` (pgvector pg18 on
127.0.0.1:25437, Temporal dev server 27234 / UI 28234). Local commits on the branch; no push until asked.

## Build

- [x] WP0 skeleton, schema, contracts, gateway, Temporal wiring, world, stores, test support
- [ ] WP-A resolution + judge (C6, C7, C8, C9)
- [ ] WP-B policy search (C5)
- [ ] WP-C conversation (C2, C4, C10, C11, C12, C13)
- [ ] WP-D web (C1, C3)
- [ ] WP6 integration: wiring, delete test fakes, scenario suite (C14), static page, demo.http / demo.sh

## Verify

- [ ] `./gradlew :problem-breakdowns:support-agent:build` green
- [ ] liveTest against Ollama (qwen3.5:4b)
- [ ] demo end to end against the jar; compose project `asd-support-agent`
- [ ] code-reviewer agent

## Docs

- [ ] module README (reading map, guarantees, laptop vs production, measured results)
- [ ] root README row, CLAUDE.md current state, memory
- [ ] integration: test /rep/** needs REP and /evals/** needs REP or EXPERT (security review on EvalsController)
