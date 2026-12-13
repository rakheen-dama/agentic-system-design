# core-concepts/evals

Plan: `tasks/evals-plan.md` (agreed 2026-12-13: Gemma 4 E2B judge, no Temporal, cases approved as a set).
Branch `core-concepts/evals`. App 127.0.0.1:8087; compose `asd-evals` (Postgres 18.7 on 127.0.0.1:25436).
Local commits on the branch as part of the agreed work-package flow; no push until asked.

## Build

- [x] WP0 contracts, schema, model registry, seed data (`75cc1bb`)
- [x] WP2 agent + worlds + refund guard (`847d515`)
- [x] WP4 judge + calibration (`d34b741`): C4, C5
- [x] WP5a pure rules (`1c3e5a9`): C3, C7, C8
- [x] WP3 eval set + runner + comparison service (`64833c7`): C1, C2, C9, C10
- [x] WP6 online + review (`a73c8a5`): C11, C12, C13
- [x] Judge rubric: live calibration of v1-lax / v2-evidence / v3-evidence; items val-08/09/12 moved to CALIBRATION
      (read during rubric work), val-13..18 added; fix CalibrationTest numbers; default rubric
- [x] Component evals service (`component/ComponentEvals`), C6
- [x] Integration: Fallbacks deleted, online helper renamed ProductionScripts, full build green
- [x] demo.sh + demo.http (offline story, then online)

## Verify

- [x] `./gradlew :core-concepts:evals:build` green (15 core + 74 hardening)
- [x] liveTest (agent smoke, judge calibration); run-0f1767a0: v1 v2 v3 v4 x 24 cases x 3 trials, judged; all BLOCK
- [x] demo.sh every step against the jar; compose project `asd-evals`
- [x] code-reviewer agent: 7 findings, 7 fixed (8b6dbd9)
- [x] simplification pass (user asked): 9,688 -> 8,710 main lines; interfaces with one implementation folded, dead code
      and duplicates removed, one error advice, comment pass; ids pinned by a hardening test; stored run still loads

## Docs

- [x] module README (reading map, guarantees, laptop vs production, measured results)
- [x] root README row, CLAUDE.md current state, memory

## Review

- Built in three rounds of work packages (5 sub-agents in worktrees) plus integration; all 14 components, C1-C13.
- Live: the lax judge passes every false refund claim; v3-evidence trusted on 2 of 3 checks. Every version, the
  baseline included, refunded the whole order when asked for a price difference: a guard can't see consent.
- Mistakes of mine: built the jar under the running app (the run's judge phase broke; the runner resumed after a
  restart); the demo's startup wait read an appended log. Both fixed in demo.sh.
