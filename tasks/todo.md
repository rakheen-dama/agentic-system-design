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
- [ ] Judge rubric: live calibration of v1-lax / v2-evidence / v3-evidence; items val-08/09/12 moved to CALIBRATION
      (read during rubric work), val-13..18 added; fix CalibrationTest numbers; default rubric
- [ ] Component evals service (`component/ComponentEvals`), C6
- [ ] Integration: delete Fallbacks (done), one ScriptedSupport helper, full build green
- [ ] demo.sh + demo.http (offline story, then online)

## Verify

- [ ] `./gradlew :core-concepts:evals:build` green (core + hardening)
- [ ] liveTest on qwen3.5:4b + gemma4 judge; eval run v1 vs v2 / v3 / v4, comparison reports
- [ ] bootRun + demo.sh end to end; compose project `asd-evals` started
- [ ] code-reviewer agent on the module; simplification pass (main code 9.2k lines vs ~5.5k planned)

## Docs

- [ ] module README (reading map, guarantees, laptop vs production, live run notes, size note)
- [ ] root README row, CLAUDE.md current state, memory
