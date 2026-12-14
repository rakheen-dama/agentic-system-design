# problem-breakdowns/incident-investigation-agent

Plan: `tasks/incident-investigation-agent-plan.md` (agreed 2026-12-14: Haiku 5.5 lead + verifier, 4B elsewhere;
delegate tool; sandbox kept; fake sources by default with a Prometheus + Loki switch).
Branch `problem-breakdowns/incident-investigation-agent`. App 127.0.0.1:8091; compose `asd-incident-investigation-agent`
(Postgres 25439, Temporal 27236 / UI 28236, Prometheus 29090 + Loki 23100 in profile `observability`).
Local commits on the branch; no push until asked.

## Build

- [x] WP0 skeleton (eae435d; 4.8k lines; + wave-1 contracts 912aae5), schemas, contracts, gateway (roles/profiles), Temporal wiring, world + 2 scenarios, fake sources,
      catalog, evidence store, slack fake, test support
- [x] Wave 1 (worktrees from 912aae5): [x] WP-A tools (91cd03b, + security fixes 247db30) · [x] WP-B investigation (e70b491) · [x] WP-W world + sandbox (d6d6866)
- [x] Wave 2 (worktrees from 50a6af9; merged 5eaf9ad/WP-O, WP-D, WP-C; security fixes 5cdd734, 15a4b69): WP-C responders (C1, C6, H2) · WP-D evals + feedback (C13, C14) · WP-O observability (H4)
- [x] WP-E part 1 (b70b57a): evidence once per call, onset metric per scenario, demo budget knob, realm per demo incident, demo.sh, liveTest
- [ ] Simplification pass (running), code review, fixes

## Integration notes (collected from WP reports)

- [x] Evidence append idempotent across activity retries: `evidence.call_key` (`<author>/<call id>`, head start
      `harness/head-start/<tool>`, timeline `harness/timeline/p<n>`), unique per investigation; guard EvidenceOncePerCallTest
- [x] demo.sh pulls `eclipse-temurin:25-jdk-alpine` first (the sandbox runs with `--pull never`)
- [x] Faults are per realm: a demo start now gets a fresh live world (`live-<epoch s>`); webhook alerts land in the
      newest one (`World.currentLiveRealm`). Also fixes demo incidents overlaying each other's 2 h of backfilled
      signals and changes in one realm (and Learning's preserved window cut from a mixed realm)
- [ ] (README known limit) Anthropic adapter drops thinking after a loop's first call (turns don't keep signed thinking blocks): keep or document
- [ ] Size: 8.3k main lines after wave 1 (budget 8k): simplification pass after integration
- [x] C12 waited ~45 s for a hung call: `agent.temporal.heartbeat-throttle` (WorkerOptions max heartbeat throttle),
      1s in TightLimitsSupport: C12 now ~11 s; heartbeat timeouts unchanged
- [x] Onset read from the alert's metric (`alert.metric` in every scenario, `alerts.metric`, default http_error_ratio):
      injection-logs had no onset at all (notifications has no error ratio); guard ScenarioOnsetTest
- [x] Demo budget knob: `POST /demo/incidents/{s}/start?budget_usd=` (loopback, at most the configured cap)
- [x] demo.sh (smoke-tested to the first alerts with all-local) and IncidentInvestigationLiveTest (not run yet)

## Verify

- [ ] `./gradlew :problem-breakdowns:incident-investigation-agent:build` green (core + hardening)
- [ ] liveTest (mixed profile), demo.sh against the jar, live eval run (3 versions)
- [ ] code-reviewer agent; all findings assessed

## Docs

- [ ] module README (reading map, guarantees, laptop vs production, measured results)
- [ ] root README row, CLAUDE.md current state, memory

## Review
