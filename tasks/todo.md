# problem-breakdowns/incident-investigation-agent

Plan: `tasks/incident-investigation-agent-plan.md` (agreed 2026-12-14: Haiku 5.5 lead + verifier, 4B elsewhere;
delegate tool; sandbox kept; fake sources by default with a Prometheus + Loki switch).
Branch `problem-breakdowns/incident-investigation-agent`. App 127.0.0.1:8091; compose `asd-incident-investigation-agent`
(Postgres 25439, Temporal 27236 / UI 28236, Prometheus 29090 + Loki 23100 in profile `observability`).
Local commits on the branch; no push until asked.

## Build

- [x] WP0 skeleton (eae435d; 4.8k lines; + wave-1 contracts 912aae5), schemas, contracts, gateway (roles/profiles), Temporal wiring, world + 2 scenarios, fake sources,
      catalog, evidence store, slack fake, test support
- [ ] Wave 1 (running in worktrees from 912aae5): WP-A tools (C2-C5, H3) · WP-B investigation (C7-C10, C12, H1) · WP-W world + sandbox (C11)
- [ ] Wave 2: WP-C responders (C1, C6, H2) · WP-D evals + feedback (C13, C14) · WP-O observability (H4)
- [ ] WP-E integration, demo.sh

## Verify

- [ ] `./gradlew :problem-breakdowns:incident-investigation-agent:build` green (core + hardening)
- [ ] liveTest (mixed profile), demo.sh against the jar, live eval run (3 versions)
- [ ] code-reviewer agent; all findings assessed

## Docs

- [ ] module README (reading map, guarantees, laptop vs production, measured results)
- [ ] root README row, CLAUDE.md current state, memory

## Review
