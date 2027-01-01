# Course modules: the next 14

Start from `tasks/course-modules/HANDOVER.md` (mandate, process, ports); briefs in `tasks/course-modules/MODULES.md`. One
module and one pull request at a time. Started 2026-12-25.
Columns: P plan approved, B built, C code reviewed, L live run, V viewer review, M merged (PR). Claude spend so far: $4.12
of $45 (at most $3 per module on average).

- Paused after module 4 (2026-12-26), resumed with module 5 on 2026-12-29.
- [x] Modules 1 and 2 re-read as a pair: [`COURSE.md`](course-modules/COURSE.md)
- [x] Setup PR #35 (language rule, catalogue entries 13-18, these files)

| # | Module | P | B | C | L | V | M |
|---|---|---|---|---|---|---|---|
| 1 | prompt-chaining | x | x | x | x | x | #36 |
| 2 | data-analyst-agent | x | x | x | x | x | #37 |
| S | voice spike: [result](course-modules/voice-spike.md); whether to build a module is the user's decision | | x | | x | | no PR |
| 3 | memory | x | x | x | x | x | merged (#40) |
| 4 | quarantined-reader | x | x | x | x | x | merged (#41) |
| 5 | code-execution | x | x | x | x | x | #46 |
| F | workflows with LangChain4j, in `frameworks/` (pilot; [result](course-modules/workflows-langchain4j-readers/README.md): one more pilot with `human-in-the-loop`, the user decides) | x | x | x | x | x | #47 |
| F2 | approvals with LangChain4j, in `frameworks/` (second pilot; [result](course-modules/approvals-readers/README.md): the rule says no more framework versions, the user decides) | x | x | x | x | x | #48 |
| 6 | multi-agent-coordination | x | x | x | x | x | #49 |
| 7 | deep-research-agent (exam on the 4B, Haiku and Sonnet 5.6: on Sonnet one careful agent did better, and one prompt by a narrow lead) | x | x | x | x | x | #50 |
| 8 | invoice-processing-agent | | | | | | |
| 9 | ambient-agent | | | | | | |
| 10 | model-serving | | | | | | |
| 11 | operating-agents | | | | | | |
| 12 | learning-from-feedback | | | | | | |
| 13 | model-adaptation | | | | | | |
| 14 | agent-platform | | | | | | |

Follow-ups (from reviews; none blocks a module's guarantee):
- deep-research-agent (stated limits): pages that lie about having measured count; the two fixed searches brought 26 of 40 pages that mattered, and that cost it the eight questions that it misses on Haiku and Sonnet (not tried: more searches, worded by the model); `Percent` leaves a number open after "without".
- multi-agent-coordination: Jackson probably takes a number where text belongs (`allow-coercion-of-scalars: false` doesn't stop it); deep-research-agent's `StrictJson` does. Not checked there.
- gui-agent: the driver's test T2 wants some of 200 presses to get through on a page that changes all the time; on a slow runner none did (run 53160259374). The guarantee held.
- multi-agent-coordination (stated limits): the one reader keeps one order between parts, a second one vanishes; no field for an hour, a price of one part or a cold meal; a plan whose
  model never answers can last half an hour; finished plans stay in memory.
- workflows: on LangChain4j 1.26.0 `PromptsTest.theModelReadsOurWordsOnly` is red (an integer field is printed with `enumValues = []`). approvals is green on it. Look at it
  before the shared version in the catalog goes up.
- approvals (stated limits): a yes lost in a crash can't be given again on LangChain4j's side; `KillTest.ofTwoAppsThatClickAtOnceOneCounts` was red once under heavy load
  ("they never collided") and green in 24 more runs.
- approvals: `build-logic` isn't part of a measurement's identity, so a change of the convention plugin carries an old run on (CodeRabbit on #48, minor).
- approvals: no test notices if the five extra runs are added to the totals as well; one more line in `bothAttemptsOfAFirstRunAreInTheTotals` would (code review).
- code-execution (stated limits): H2 runs inside the app and refuses some SQL that PostgreSQL runs; Docker over TLS with certificates from a
  docker context isn't supported.
- data-analyst-agent: `V3__access_and_gate.sql` has lines of up to 144 characters, too wide to film; three hung planning calls block
  one-off questions for all regions; if Postgres dies between a click and its answer, the choice stays taken (all stated limits).
- quarantined-reader (stated limits): dates and numbers in words are read by patterns; a reader's answer whose copied sentence names no day
  passes inside the limits (H15); `OneModel.ask` and `Letter.quoted` have lines over 110 columns.
- memory (stated limits): a key for the new house, told after an announced move was forgotten, is filed at the old one; the tidy-up looks at
  the newest 40 loose sentences only; `Forgetting.PREVIEW` has a line of 113 columns.
- prompt-chaining: "Edith Varrick-Smith" counts as Edith Varrick; combining marks at a word's edge are untested.
- 15 Ollama adapters (13 patterns, memory, data-analyst-agent) keep the URL, a password in it too, in an exception's cause. Nothing
  prints it; the lines that cut it in the other 10 would make that hold by structure.
- support-agent and personal-assistant charge $0 when Claude reports an error in mid-stream; code-review-bot and
  incident-investigation-agent charge it.

---

# agentic-patterns: all 12 modules

Process, ports and size budget: `tasks/patterns/PROCESS.md`. Plans: `tasks/patterns/<slug>-plan.md`. The user delegated
plan approval to a reviewing agent and the build to agents (2026-12-20); the coordinator integrates and reports.
Columns: P plan approved, B built, R code reviewed, L live run + README, I integrated (PR).

| Wave | Module | P | B | R | L | I |
|---|---|---|---|---|---|---|
| 1 | routing | x | x | x | x | #17 |
| 1 | parallelization | x | x | x | x | #18 |
| 1 | reflection | x | x | x | x | #16 |
| 2 | planning | x | x | x | x | #19 |
| 2 | goal-monitoring | x | x | x | x | #20 |
| 2 | resource-aware-optimization | x | x | x | x | #24 |
| 3 | guardrails | x | x | x | x | #22 |
| 3 | exception-handling-recovery | x | x | x | x | #21 |
| 3 | human-in-the-loop | x | x | x | x | #26 |
| 4 | mcp | x | x | x | x | #23 |
| 4 | a2a | x | x | x | x | #25 |
| 4 | gui-agent | x | x | x | x | #27 |

All 12 merged, #15 (catalogue) and #16–#27 (modules), the last on 2026-12-23 (SAST). Catalogue entries 8–12 match what
was built. The three open items from #17 are resolved in every module: the install steps in each README, the jar-path
check in `demo.sh` (with `ps -ww`, so a long path isn't cut), and `Retry` validation in the skeleton.

Follow-ups (from reviews; none blocks a module's guarantee):
- Shared skeleton, in every pattern module:
  - `Run.snapshot()`, so that `GET /runs/{id}` reads totals and trace under one lock (CodeRabbit on #19 and #24).
  - `OllamaModel`: tool calls with `done_reason: "length"` should map to LENGTH, and negative token counts should read as
    0 (fixed in mcp; human-in-the-loop clamps the same in `Price`).
  - `ModelGateway.record()` logs `e.getMessage()`, which can carry up to 300 characters of the provider's error body:
    log only the kind and the HTTP status (security review on #23; guardrails' `QuietErrors` does this).
  - The budget cap admits on an estimate, so a run can end over by one call's estimate error: declined on every PR, and
    stated in `Run`'s Javadoc and each README.
- mcp: a review's `hold` can land between `callIfUnchanged`'s approval check and the send; put both under the lock that
  `Approvals.hold` takes (CodeRabbit round 2 on #23).
- human-in-the-loop (CodeRabbit round 2 on #26, all Minor): show the card's deadline to the second; a restart during a
  long shutdown is dropped silently; read `factory` once in `isRunning`; the live test's £64 assertion should pick an
  accepted edit, not a displayed card.
- Open items after PRs #29 and #30 (`tasks/open-items-handover.md`): closed on 2026-12-25. Done, except Sonnet 5.6 in four
  modules and a harder review benchmark, which the user dropped.
- personal-assistant: the benchmark's scripted user can't answer `ask_user`, so it can't grade Claude Haiku 5.5, which asks
  for the time, the city or a name before booking (live, 2026-12-25). It would need answers per case.
- personal-assistant: a card on the page isn't redrawn when its action is voided, because `takeMessages` appends no event
  for it: it keeps its old status until a reload or a click (which is a 409). Display only (review of #32, 2026-12-25).
- For the user to decide (outside the 12 modules): the approval endpoints of support-agent, personal-assistant and
  incident-investigation-agent have no Host check; a DNS-rebinding guard like the patterns' is a small change in each.

---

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
- [x] Simplification pass (11.1k -> 10.8k), two code reviews (8 findings, all true, all fixed), per-role context budgets

## Integration notes (collected from WP reports)

- [x] Evidence append idempotent across activity retries: `evidence.call_key` (`<author>/<call id>`, head start
      `harness/head-start/<tool>`, timeline `harness/timeline/p<n>`), unique per investigation; guard EvidenceOncePerCallTest
- [x] demo.sh pulls `eclipse-temurin:25-jdk-alpine` first (the sandbox runs with `--pull never`)
- [x] Faults are per realm: a demo start now gets a fresh live world (`live-<epoch s>`); webhook alerts land in the
      newest one (`World.currentLiveRealm`). Also fixes demo incidents overlaying each other's 2 h of backfilled
      signals and changes in one realm (and Learning's preserved window cut from a mixed realm)
- [x] (README known limit) Anthropic adapter drops thinking after a loop's first call (turns don't keep signed thinking blocks): keep or document
- [x] Size: 10.9k main lines (budget 8k): reported in the README
- [x] C12 waited ~45 s for a hung call: `agent.temporal.heartbeat-throttle` (WorkerOptions max heartbeat throttle),
      1s in TightLimitsSupport: C12 now ~11 s; heartbeat timeouts unchanged
- [x] Onset read from the alert's metric (`alert.metric` in every scenario, `alerts.metric`, default http_error_ratio):
      injection-logs had no onset at all (notifications has no error ratio); guard ScenarioOnsetTest
- [x] Demo budget knob: `POST /demo/incidents/{s}/start?budget_usd=` (loopback, at most the configured cap)
- [x] demo.sh (smoke-tested to the first alerts with all-local) and IncidentInvestigationLiveTest (not run yet)

## Verify

- [x] `./gradlew :problem-breakdowns:incident-investigation-agent:build` green (14 core, 12 hardening)
- [x] liveTest (mixed: LIKELY C-311, $0.0045), demo.sh (mixed), replay evals (3 versions x 2 splits)
- [x] code-reviewer agents (core + edges); automated security reviews; all findings assessed and fixed

## Docs

- [x] module README (reading map, guarantees, laptop vs production, measured results)
- [x] root README row, CLAUDE.md current state, memory

## Review

- Built as WP0 + two waves of three worktree agents + integration; every package ran 10-30 % over its line budget.
- Live runs changed the design twice: per-role context budgets (one 8K budget stopped the Haiku lead after 3 calls,
  then all 10 all-local replays), and the demo's hard-limit budget sized to one Haiku call.
- Reviews found real breaks (retried activities duplicating findings/proposals/evidence, a timeline check that failed
  open, a call window before the budget closed at the hard limit, unescaped model text in Slack): all fixed.
- My slip: committed 5cdd734 with a failing build (a pipe's exit code hid it); fixed in 15a4b69. Read BUILD SUCCESSFUL.
- Evals (1 trial, 5 cases per split): the verifier buys trustworthy LIKELY labels at ~2x time and cost, not more hits.
- Follow-ups (2026-12-14): tool-definition trims (460bd5d: metric enum -> per-service validation, window rule in the
  prompts, normalised levels; 5,858 -> 5,329 chars); replay evals at 3 trials (90 investigations, $0.32); CodeRabbit
  review: 15 comments, 14 fixed (eval runs and learning moved to Temporal workflows), 1 declined (V18 migration: no
  such rows can exist). Open: the cause-kind taxonomy is ambiguous for a third party's outage and a job-schedule
  change (most wrong LIKELY labels).

