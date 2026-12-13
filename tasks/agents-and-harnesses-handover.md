# Handover: agents-and-harnesses rebuild (2026-12-13)

> **Status (end of 2026-12-13): all work packages done.** WP0-WP8, the review-fix pass (D1-D6, B1-B7, see
> `tasks/agents-and-harnesses-review.md`), the live re-run (`tasks/agents-and-harnesses-results.md`), the garbled-call
> repair and the docs (module README with a reading map, root README row, CLAUDE.md current state and section 8
> wording) are on branch `core-concepts/agents-and-harnesses-rebuild`, pushed as **PR #4** (CI build green).
> Build: 16 core tests, 130 hardening (1 skipped). Next: assess CodeRabbit/security comments on PR #4 for truth,
> then merge when the user asks. The agent-module skill edit lives in the git-ignored `.claude/` (local only).

Read this, then `tasks/agents-and-harnesses-plan.md` (the agreed plan, with the user's decisions at the top),
`CLAUDE.md` and `tasks/lessons.md` (the last four lessons came out of this work).

## Where things are

- **Branch:** `core-concepts/agents-and-harnesses-rebuild`, from `main`. Commit `f010658` holds the lessons and
  the plan.
- **The first build:** a demo patched towards production, judged unusable by the user. It is archived on tag
  `archive/agents-and-harnesses-v1`. PR #3 was closed unmerged; its old Docker volume and container are deleted.
  Reuse its fixtures and findings (README, live runs), never its design. Read it with
  `git show archive/agents-and-harnesses-v1:<path>`.
- **WP0 (contracts + skeleton): done**, commit `af0791c`. The build is green: 1 wiring test, 25 hardening tests.
  `bootRun` was checked against a real dev server. The "WP0 findings" section of the plan records:
  - Temporal's dev-server volume goes at `/home/temporal`; `/data` is root-owned and unwritable for uid 1000.
  - A sandbox running as uid 65534 can write bind mounts on Docker Desktop.
  - All 24 contract records survive Temporal's Jackson 2 payload converter.
  - Small contract additions: `WorkspaceRef.editsRunId`, `Decision.decidedBy` is a `Requester`, `publish(key,
    Proposal, approvedBy)`, `recordTask` at seq 0.

### What WP1-WP6 agents must be told (from WP0's report)
- Every skeleton bean is a `@Fallback`. A plain `@Component` implementing the same port, activity interface or
  `WorkflowRegistrar` replaces it. WP6 must provide a `WorkflowRegistrar`; WP7 deletes `skeleton/`.
- `ScriptedModel` (src/test) is the `@Primary` test model; don't build a second DSL. It covers `calls`, `says`,
  `finishes`, `garbled`, `fails`, `slowUntilCancelled` and `failAfter`. Tool-call ids are `call_<turn>_<n>`.
- WP2: the model activity must heartbeat and interrupt the adapter call on cancellation (the slow fault only stops
  when interrupted). Seq numbering: with harness notes, the notes are recorded at `seq` and the reply at `seq + 1`.
- Activity types carry name prefixes (`ToolRun`, `ModelNextTurn`, and so on). Tool arguments:
  `finish_task {"summary"}`, `investigate {"question"}`.
- WP3 and WP4 may read `tools/ProdLogs.java` and `sandbox/TestRunner.java` from the archive tag for reference.
- `Workers.kill()` and `start()` simulate a crash in tests, and time skipping works (a 3-day timer took 355 ms).

## Next steps

1. ~~Review WP0~~ (done: contracts frozen at `af0791c`; change them only in WP7).
2. **(WP7a done 2026-12-13; see the status block at the end of this item.)** Before dispatch, seams between packages were frozen with `@Fallback` beans
   (commits `4aac73e`, `a5e62f9`): `gateway/ModelGateway` (+ `BUDGET_EXHAUSTED` failure type),
   `context/ToolResults`, `tools/WorkspaceTrees` (+ `EditConflictException`), `policy/ToolPolicy` (+ pure
   `forSubagent`), `publish/SnapshotHash`, `web/Identity` (`X-User`). Known duplication for WP7 to unify: WP1 and
   WP2 each have a token estimator. Open for WP7: how the workflow knows the suite bot's name (WP6 reports).
   Security review items for WP7: `SnapshotStore.freeze` must refuse a tree with any path failing
   `PathGuard.isPlainPath` (WP3 `da17fca`: an ASCII allow-list, since newlines, bidi overrides and zero-width
   characters in a path can forge or disguise the diff a maintainer approves). `X-User` identity is the agreed laptop stand-in (loopback + LocalOnlyFilter); the README's
   "Laptop vs production" identity row must say any local process can claim a name.
   WP5 (`55da301`) open questions: no REJECTED/decided_by write after a rejection; missing snapshot must be
   non-retryable; suite-bot can't approve over HTTP; proposal GET and merge endpoint have no identity check;
   NUL in file content can't go into jsonb; LocalCodeHost seed must be what WorkspaceTrees reads.
   WP3 (`f9c9b6f`) for WP7: add `agent.faults.code-host-failures: 0` to application.yaml; cap retries when the
   sandbox is down and end the run; tool activities need a heartbeat timeout (~10 s, run_tests heartbeats 1/s);
   C2 arms the fault with `CodeHostFaults.failNext(n)` (counts WP5's tree() reads too); **a call the workflow
   refuses itself still needs a recorded tool result** (providers require one per call id) — no activity does
   that yet; path escapes are REFUSED (not ERROR); `edit_file` has an `action` arg. WP3 `9680a0e`: raw paths must be
   printable ASCII before normalising; WP7: an unknown tool's name is still echoed raw into its error and noteLine
   (pass it through `shown(...)`).
   WP1 (`23c1909`) for WP7: `Usage` lacks cacheWriteTokens, so uncached input is charged at max(input, cache-write)
   (Ollama shadow cost ~25% high on input) — consider adding it; an attempt with no logged end is charged all its
   remaining tries; subagent calls must use the child's runId; `TokenEstimator` isn't a bean (unify with WP2's);
   Ollama calls run on a platform thread (interrupt only works there); Anthropic adapter stub-tested only.
   WP4 (`fd3c64a`) for WP7: verify sends no heartbeat; worst case (4 + checks) x sandbox timeout (~7 min) sets its
   start-to-close timeout; sandbox labels must be unique per activity (`workflowId:activityId`; same label = old
   container removed); stand-in classes give NOT_FIXED; regressions counted against the base's own results; the
   original tests catch mistakes, only hidden checks resist cheating; **laptop gap: no disk quota on the bind
   mount** (consider a size-capped tmpfs copy); C16 can reuse `TemplateCodeHost` from VerifierHardeningTest.
   WP6 (`678231a`) for WP7: settings not in TaskSpec come from a local activity at run start (suggest moving
   maxParallelTools, approval timeout, suite-bot name into the spec); subagent slice charged up front (Findings has
   no spend); InvestigateSpec lacks repeat/repair limits; hard deadline also covers verify and rebase, publish is
   detached; run id `run-<requester>-<key>` (keys without `-`); refused/failed calls and investigate findings reach
   the model only as harness notes (no tool-result message: one owner must fix this, see WP2/WP3 notes).
   **Security review: every read endpoint (`GET /runs/{id}`, `/runs/{id}/proposal`, `/runs/{id}/context`) needs
   X-User and allows only the run's requester or a maintainer**, as cancel already does.
   WP2 (`de47d99`) for WP7: the fold is recomputed per call, never stored; `ContextBuilder` gives an unanswered
   call a "No result" stand-in (so a workflow-refused call is not orphaned, but its reason only reaches the model
   via a harness note — decide if that's enough); `ModelTurnRequest` lacks maxTurns/replyTokens (read from config;
   carrying `Limits` would be cleaner); `nextTurn` needs a heartbeat timeout (~10 s); WP1's Trace must record
   MODEL_CALL at the reply seq with real inputTokens (recovered turns report worstCase = cost); WP3 must hash the
   text `ToolResults.record` returns; reconcile the read_artifact argument name with WP2's excerpt text.
   **Run WP1-WP6 in parallel**, one sub-agent each, each in its own git worktree (Agent tool,
   `isolation: "worktree"`) branched from the WP0 commit, so half-built packages can't break each other's
   builds. Brief each agent with:
   - its row of plan section 7;
   - the contracts it builds against;
   - "own only your package; build and test green; commit; report in 30 lines or fewer".

   Then merge the worktree branches (the packages own disjoint files).
   **WP7a (integration) done, 2026-12-13** (commits `ebe1023`, `08295f1`, `d8f9a77` and the review fixes after
   them). Item 2's list:
   - [x] A tool result for every call: `HarnessResult` in `ModelTurnRequest.toolResults` (refused, failed for good,
     `investigate` findings), recorded by the model activity before notes and reply; seqs defined once, in
     `ModelTurnRequest`'s javadoc. A refused call still schedules nothing.
   - [x] Settings travel with the run: `Limits` gained `maxParallelTools`, `approvalTimeoutSeconds`,
     `Limits.Subagent`; `TaskSpec.suiteBot`; `ModelTurnRequest.limits` (turn cap, reply size). `RunSettings` and its
     local activity are gone; `ModelActivitiesImpl` reads no `AgentProperties`.
   - [x] Subagent: `InvestigateSpec.limits` (repeat, repair, reply); `Findings.spentUsd`; the parent charges actual
     spend, the whole slice only if the child never came back. Subagent ids are `<run>~investigate-<n>` (`RunIds`).
   - [x] `Usage.cacheWriteTokens` (Anthropic fills it, Ollama reports none); `PriceTable` charges each kind exactly.
   - [x] One token estimator bean (`gateway/TokenEstimator`); the fold uses its raw count and a per-run ratio from
     the trace (deterministic across workers). `TokenEstimate` deleted.
   - [x] Sandbox disk cap: job folder mounted read-only at /job, run on a copy in a tmpfs of `agent.sandbox.disk`
     (64m). The verifier now compiles in each job (nothing passes between containers). C10 shows "fill the disk"
     blocked and the host folder untouched; `DockerSandboxHardeningTest` has the precise case.
   - [x] Package rule fails closed (coordinator's security item): class list + count line; >500 classes, a missing
     or wrong count refuses; >200 sources is NOT_FIXED. Hardening case added.
   - [x] Rejected decision recorded: `ChangeActivities.recordDecision` (APPROVED/REJECTED, decided_by, comment).
   - [x] `SnapshotStore` refuses non-plain paths; unknown tool names go through `PathGuard.shown`; edit_file
     refuses NUL.
   - [x] `web/RunAccess`: X-User required, requester or maintainer, for `GET /runs/{id}`, `/proposal`, `/context`
     and cancel. Subagent ids map to the parent; `GET`/cancel on a subagent id is 404.
   - [x] Activity options: `temporal/Heartbeat` (model, tool, verify; 10 s heartbeat timeouts; waits up to 10 s for
     interrupted work to end); verify start-to-close 15 min from its worst case, checked at startup; change
     activities don't retry harness bugs. Sandbox down: verify answers UNVERIFIED at once; run_tests is retried
     5 times (~15 s), then an ERROR result (the model can still read and edit; the verifier says UNVERIFIED anyway;
     repair limit and turn cap bound it). Labels: `tool-<run>-<seq>`, `<workflow>:<activity>` for verify.
   - [x] `application.yaml`: `agent.faults.code-host-failures: 0`, `agent.sandbox.disk: 64m`.
   - [x] Skeleton and `SkeletonWiringTest` deleted; `bootRun` starts (checked against compose); provider `scripted`
     in the app fails fast with a clear message.
   - Not done (open): the suite bot can't approve over HTTP (`Identity` doesn't know it: WP8's suite must call
     the Update directly or `Identity` must resolve it); `/demo/code-host/merge` has no identity check (demo
     endpoint); an `edit_file` whose activity recorded the edit and then failed for good leaves the workspace ref
     one behind, so the next edit hits a HarnessBug (rare; needs a design answer); call ids in notes are not passed
     through `shown` (they come from the provider or the gateway).
   - Core tests now: C1 (`AgentLoopTest`), C10 (`SandboxTest`), C11 (`ApprovalAndPublishTest`). 3 core, 101
     hardening.

   **User decisions (2026-12-13, after WP7a):** (1) C11's restart step, C13 and H2 run against the dev server in a
   Testcontainer (`temporalio/temporal:1.10.2`); C4 stays on the in-memory server. (2) Lost edit: an `edit_file`
   activity that fails for good ends the run INCOMPLETE with its findings (no reconcile). (3) The suite bot
   approves in code only (TaskSuite sends the Update via WorkflowClient); `Identity` never resolves it.

   **For WP7b:** C2-C9, C12-C16, H1, H2 (H12 and H13 already exist in `AdmissionHardeningTest`). Test
   support: `support/Specs` (limits and specs), `HarnessTestSupport.http()/history()/events()/result()`,
   `PublishCrash` (arm a crash after a publish commits). **Worker restarts need a real server:** the in-memory test
   server never moves a dead worker's sticky tasks (no schedule-to-start fallback; `ShutdownWorker` is a no-op;
   `ResetStickyTaskQueue` is unimplemented in temporal-test-server 1.42.0), so a query or Update after
   `Workers.kill()` + `start()` hangs. C11's "workers restarted while waiting" and C13 must run against the dev
   server (a Testcontainers `temporalio/temporal:1.10.2 start-dev`, as H2 needs anyway; time skipping is then
   unavailable, so C4 stays on the test server).

   **WP7 done (2026-12-13, `6ba0ec1`).** WP7b-1 (dev-server support `support/TemporalDevServer`,
   `HarnessTestBase`, C2-C8, C11 restart step, C13, H2, `EDIT_LOST` rule) and WP7b-2 (C9, C12, C14-C16, H1,
   `suite/TaskSuite` with in-code suite-bot approval, Proposals supersede APPROVED on BASE_MOVED) merged; build green:
   16 core tests, 105 hardening (1 skipped: the history recorder, `RECORD_HISTORIES=true`). Dev-server tests add
   ~85 s. Left for WP8: suite budget cap (`suite-budget-usd` unused), a suite endpoint/CLI, runs sequential (C16
   ~72 s); C14's calibration assert is weak (ScriptedModel counts chars/4); `/demo/code-host/merge` has no identity
   check (demo endpoint); call ids in notes not passed through `shown`. Re-record H1 if workflow code changes.

   **WP8a done (2026-12-13).** Suite cap (`agent.evals.budget-usd`, Claude caps via `runBudgetUsd()`/
   `suiteBudgetUsd()`), `POST /suite` (maintainers), `GET /runs/{id}/trace` and `/record`, `LiveHarnessTest`,
   `demo.sh` (owns the app jar and compose; ran end to end on qwen3.5:4b) and `demo.http`, artifact refs quoted in
   excerpts. Build green: 16 core, 107 hardening. Every measured number, demo-step result and open issue is in
   `tasks/agents-and-harnesses-results.md`: **WP8b writes the README and docs from it.** The shell here exports
   `AGENT_MODEL_PROVIDER=anthropic`: set `ollama` explicitly for local runs. The demo database volume is kept
   (`docker compose -p asd-agents-and-harnesses down` without `-v`).

   **WP8c done (2026-12-13).** The live side re-run on the review-fixed code: demo.sh end to end, liveTest (3 rounds
   Ollama, 1 Claude), suites (2 x Ollama, 1 x Claude + one rerun after the laptop slept). 0 invariant violations.
   One fix: trace costs kept to 12 places (micro-dollar rounding made metered spend drift from reserved). The results
   file was rewritten with the new numbers (WP8a's kept at the end): **WP8b writes the README from it.** V1 edited
   in place again: `down -v` before the next run.

3. **WP4 (sandbox & verifier) must also do this**, from a security review of the archived build: javac doesn't
   tie a file's folder to its package, so a file under `src/shop` can declare `package harness;` and put a
   stand-in class beside the probe, or obscure `java.lang.System` and `shop.Checkout`.
   - Compile the agent's sources on their own, into their own output directory.
   - Refuse the check if any source declares a package other than `shop`, or if any type is named `java`,
     `shop` or the probe's package name.
   - Compile the probe separately, against only that output, with fully qualified names and no imports.
   - Hardening test: a stand-in class declared that way comes out NOT_FIXED.
4. **WP7 (integration + core tests C1-C16), then WP8** (liveTest against Ollama, demo.sh including crash and
   wait-restart, suite, README with "Laptop vs production", root README row, CLAUDE.md "Current state").
5. **Section 8 of the plan** (CLAUDE.md and skill wording) is a *proposal*: show it to the user, never apply it
   without their OK.
6. **Push and open a PR only when the user asks.** Assess every CodeRabbit and security-review comment for truth.
   Fix what serves the guarantees; document the rest as limits. Stop and re-plan if review keeps finding narrower
   races in one area.

## What the user wants (from this session)

- **The production end state of the harness**, made solid by structure, within laptop limits. Not a demo, and not
  the path to get there. "The harness must be correct whatever the model does."
- **Few core tests** that walk the reader through the lesson in order, named after the scenario or the lesson's
  claim, camelCase like the other modules. Mechanics are extra asserts. Hardening tests stay separate
  (`src/hardeningTest`) and are kept only when needed.
- **Check in before big design changes.** Present a plan or options with a recommendation and wait. Keep
  messages concise.
- **Sub-agents do the building**; the main session coordinates and reviews, to save its context.
