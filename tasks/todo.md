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
- [ ] Wave 2 (worktrees from 50a6af9, running): WP-C responders (C1, C6, H2) · WP-D evals + feedback (C13, C14) · WP-O observability (H4)
- [ ] WP-E integration, demo.sh

## Integration notes (collected from WP reports)

- [ ] Evidence append idempotent across activity retries (runTool and experiment re-save on retry): key by call id
- [ ] demo.sh pulls `eclipse-temurin:25-jdk-alpine` first (the sandbox runs with `--pull never`)
- [ ] Faults are per realm: `blip-logs-down` in the live realm takes logs down for every live incident (demo order)
- [ ] Anthropic adapter drops thinking after a loop's first call (turns don't keep signed thinking blocks): keep or document
- [ ] Size: 8.3k main lines after wave 1 (budget 8k): simplification pass after integration
- [ ] C12 waits ~45 s for a hung call (heartbeat cadence): shorten the model activity's heartbeat timeout in the tight-limits context?
- [ ] Onset is always read from the alerting service's http_error_ratio: check every scenario's alerting metric

## Verify

- [ ] `./gradlew :problem-breakdowns:incident-investigation-agent:build` green (core + hardening)
- [ ] liveTest (mixed profile), demo.sh against the jar, live eval run (3 versions)
- [ ] code-reviewer agent; all findings assessed

## Docs

- [ ] module README (reading map, guarantees, laptop vs production, measured results)
- [ ] root README row, CLAUDE.md current state, memory

## Review
