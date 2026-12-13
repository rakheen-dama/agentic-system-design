# Plan: core-concepts/agents-and-harnesses (rebuild)

**Decisions (user, 2026-12-13):** folder `core-concepts/agents-and-harnesses` (the clean name; the first build is
archived as tag `archive/agents-and-harnesses-v1`, PR #3 closed unmerged); **no publish tool** (finish_task, then the
harness snapshots, verifies, proposes and publishes); Temporal **dev server + SQLite** locally; build on branch
`core-concepts/agents-and-harnesses-rebuild` with sub-agents per work package (WP0 first, WP1-6 in parallel worktrees,
then WP7, WP8). Section 10's questions are answered by these decisions.


Status: proposal (agent-module skill, Phase 2), 2026-12-13. Replaces `core-concepts/agents-and-harnesses` (PR #3). Reuses that module's scenario, fixtures and live findings, not its design.

## 1. Summary and module

**The lesson, in our own words.** An agent is a loop: a stateless model is shown the whole conversation each turn and asks for tools. The harness runs those tools, links each result to its call by id and sends everything again. Everything else is the harness:
- which tools exist for this task, and who asked;
- what a tool may touch, and where code runs;
- when the run stops (done, turns, time, money) and what it keeps when it stops;
- who must approve an irreversible action, and whether the action still matches what was approved when it happens;
- how a run survives a dead worker or a week-long wait;
- what the model sees each turn, and what it costs;
- whether "done" is true.

The theme of this build: **the harness is the part that must be correct whatever the model does.** Each component states the guarantee it owns, and the guarantee comes from structure: a workflow engine owns the run, the workspace is derived state, the model has no publish tool, approval is bound to a content hash, the verifier sits outside the agent's reach. No checks are bolted on.

| | |
|---|---|
| Folder | `core-concepts/agents-and-harnesses` |
| Gradle | `:core-concepts:agents-and-harnesses` |
| Package | `com.agenticsystemdesign.agentsandharnesses` |
| App port | **8085**, bound to 127.0.0.1. Taken in this repo: 8081, 8082, 8084. Taken in the sibling repo: 8083, 8090, 8180 |
| Compose | `asd-agents-and-harnesses` |
| Postgres | `postgres:18.7-alpine` on **127.0.0.1:25434** (25432/25433 are taken here; the sibling uses 5432 and 5442 to 5454) |
| Temporal gRPC | **127.0.0.1:27233**. The sibling root compose uses 7233 and its temporal module uses 7243 |
| Temporal UI | **127.0.0.1:28233**. The sibling uses 8233 and 8243 |
| Sandbox image | `eclipse-temurin:25-jdk-alpine` (checked 2026-12-12 by the old module) |

### Temporal compatibility check (to record in `gradle/libs.versions.toml`)

```toml
# temporal: plain SDK wired by hand (TemporalConfig), no starter, so worker and retry options stay on screen.
# Checked 2026-12-13: 1.42.0 (2026-12-08) is the latest temporal-sdk / temporal-testing on Maven Central.
# Runs on Spring Boot 4.2.0 + JDK 25 in engineering-with-spring-boot (key-technologies/temporal,
# multi-step-processes: builds green). The SDK supports Java 8+. Its default JSON payload converter is
# Jackson 2 (com.fasterxml, aligned by Boot's jackson-2-bom), beside Boot's Jackson 3: workflow and activity
# payloads are records of strings, numbers and lists, never tools.jackson JsonNode.
# Temporal's docs list the Spring Boot starter as supporting Boot 2.x-4.x (docs.temporal.io/develop/java/spring-boot-integration);
# not used here.
# Local server: temporalio/temporal:1.10.2 (Temporal CLI, embeds Server 1.32.3), `server start-dev --db-filename`.
temporal = "1.42.0"
```

Notes behind the check:
- **Release notes, 1.40.0 to 1.42.0:** no changes that affect us. `WorkflowOutboundCallsInterceptor` gained new methods, but we don't implement it.
- **1.41.1:** fixed updates hanging on the time-skipping test server. We use updates in tests, so we need at least 1.41.1.
- **Alternative if Temporal hadn't fit:** DBOS Transact (`dev.dbos:transact` 1.4.0, used by the sibling's multi-step-processes module). It is a library over our own Postgres with no extra server. Temporal wins here because of:
  - separate task queues, which make the verifier's trust boundary cheap;
  - Updates with validators, where a rejected update is never written to history;
  - a server-enforced rate limit per task queue;
  - a time-skipping test server;
  - the UI for showing histories.

## 2. Component map

```mermaid
flowchart LR
  U[POST /tasks<br/>issue, requester, Idempotency-Key] --> IN[1 Intake & admission<br/>one run per key, slots per requester]
  IN -->|start workflow| WF[2 Durable run<br/>AgentRunWorkflow: loop, limits,<br/>deadline timers, approval wait]
  WF -->|activity, model-calls queue| GW[3 Model gateway<br/>budget, retries, cost log]
  GW --> M{scripted / Ollama / Anthropic}
  GW --- CX[4 Run record & context<br/>full record, stable prefix,<br/>compaction, artifacts]
  WF -->|scope fixed at intake| PO[5 Tool policy<br/>requester + audience]
  WF -->|activities| TL[6 Workspace & tools<br/>base + recorded edits, path guard]
  TL --> SB[7 Sandbox<br/>no network, throwaway copy]
  WF -->|verification queue| VF[8 Verifier<br/>hidden cases, original tests]
  VF --> SB
  WF -->|Update: decide hash| AP[9 Approval & publish<br/>hash-bound, idempotent, CAS on base]
  AP --> CH[(Code host)]
  WF -->|child workflow| SA[10 Subagent<br/>read-only, findings only]
  WF & GW & TL --> TR[(Trace)] --> EV[11 Evals<br/>task suite]
```

Columns: **Guarantee** is what the component owns. **Production design** is the end state. **Laptop stand-in** is what runs here, and the gap. **H/L** is hand-written or library. **Proof** is the core test (C#) or hardening test (H#) that proves it.

| # | Component | Guarantee | Production design | Laptop stand-in (gap) | H/L | Proof |
|---|---|---|---|---|---|---|
| 1 | Intake & admission | One run per submission. At most N open runs per requester. Model calls never exceed the provider's rate | Workflow id from the idempotency key, with `WorkflowIdConflictPolicy.USE_EXISTING`. The workflow's first activity takes a requester slot (unique row) and a detached scope releases it at the end. A per-queue activity rate limit. Per-tenant token buckets at an AI gateway | The same code, minus the AI gateway. Identity is a header; production uses OIDC | H (Temporal does the dedupe) | C1, H12 |
| 2 | Durable run (`AgentRunWorkflow` + `RunLimits`) | The run carries on from its recorded history whatever dies. A waiting run holds no worker. Turn, time, cost and repeat limits are enforced deterministically | Temporal Cloud or a self-hosted cluster. Activities have retry policies and heartbeats. Soft and hard deadlines are durable timers on active time, and the hard one cancels the loop's scope. Findings are saved in a detached scope | Dev server with SQLite (one shard, one process). The sibling's temporal module shows a cluster | H loop, L engine | C4, C5, C6, C13, H1, H2 |
| 3 | Model gateway | No call can push spend past the run's cap, retries included. Every call is metered and logged. The same provider shape for all three adapters | Worst-case cost per call (input estimate + `max_tokens`). Failed attempts are charged at worst case. Attempts allowed = min(3, what the remaining budget covers). The gateway retries in-process only on responses that cost nothing (429/529, connection refused, honouring Retry-After); everything else is a Temporal attempt. The prompt-cache breakpoint sits after the stable prefix | Same. Ollama carries a shadow price (Haiku 5.5 rates) | H | C5, H8, H10 |
| 4 | Run record & context | The full record is append-only and never rewritten. The prompt fits the window, keeps decisions and failed attempts, and keeps a byte-identical prefix | `run_messages` keyed by (run, seq), with seq chosen by the workflow, so a retry is a no-op. The context view is the stable prefix + history, or a code-written progress note + recent exchanges. Compaction is hysteretic, uses calibrated token estimates and must pay for itself. Results over 2,400 chars become an artifact with an excerpt | Postgres. Production would put artifacts in object storage | H | C1, C14, H11 |
| 5 | Tool policy | A tool outside the scope decided by code from requester + audience cannot run, whatever any text says | Scope computed once at intake and frozen in the workflow input. The model is offered only that scope; the workflow refuses anything else before scheduling. Unknown visibility counts as PUBLIC. Rule of Two: untrusted input + a state change means no sensitive data | Same | H | C8 |
| 6 | Workspace & tools | File tools touch only the run's workspace. Any worker rebuilds the workspace identically. Tool errors go back to the model; transient failures are retried | The workspace is derived state: the base revision from the code host plus the recorded edits (`workspace_edits`, keyed by run and edit seq). It is materialised fresh per activity. Paths are normalised and confined, links are not followed, and materialisation only writes regular files. Read-only calls in a turn run as parallel activities | Local temp directories. Production: snapshot storage, with the workspace inside the microVM | H | C2, C9, H5, H9 |
| 7 | Sandbox | Code the agent wrote runs with no network, no host access and no persistence, and is killed at its time limit | A microVM (Firecracker) or gVisor (`runsc`) per run, with egress denied (or an allow-listed proxy) and a fresh copy per run | `docker run --rm --network none --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges --pids-limit --memory --cpus --user 65534`, a bind-mounted throwaway copy, `docker kill` at timeout, `timeout -s KILL` inside, containers labelled per activity. Gap: a shared kernel (runc). `agent.sandbox.runtime=runsc` if available | H (docker CLI) | C10, H7 |
| 8 | Verifier | VERIFIED only if the harness's own checks pass on the exact snapshot. The agent can't see or influence them | A separate service and credentials on its own queue. It reads the frozen snapshot by hash. A harness-written probe runs each hidden case in its own JVM; values are compared in the harness. The original tests from the base revision guard against regressions. The model sees counts only. If checks can't run: UNVERIFIED, never DONE | Separate Temporal worker on the `verification` queue, in the same JVM. Gap: a shared process and database | H | C16, H6 |
| 9 | Approval & publish | A change is published at most once, only if a maintainer approved that exact content hash on that base. Otherwise the harness asks again | The model has no publish tool. `finish_task`, then snapshot (sha256 of base + tree), verify, proposal, then `Workflow.await(7d)`. The decision is an Update whose validator checks the pending hash and the maintainer role; a rejected update leaves no history. Publish: idempotency key = runId:hash, the branch moves only if still at the approved base. On BASE_MOVED: rebase (replay edits), re-verify, new proposal | `LocalCodeHost` on Postgres (revisions, branches, publications with a unique key, compare-and-set on head). Production: GitHub with a deterministic branch `agent/{run}-{hash8}` and the expected head | H | C11, C12, H3, H4 |
| 10 | Subagent | Returns findings only, read-only, within a budget slice and the parent's deadline | `InvestigateWorkflow` child workflow with read-only scope, 6 turns, budget slice min(30% of what remains), ParentClosePolicy TERMINATE, findings at most 1,200 chars | Same | H | C15 |
| 11 | Trace & evals | Each verdict and cost number can be traced to a recorded run | `trace_events` (model and tool calls: attempt, latency, tokens incl. cached and estimated, cost). The Temporal history is the execution trace. `TaskSuite` runs saved issues k times in isolated runs (fresh base each) and reports verified fixes and cost per verified fix to `build/evals/`. Suite approvals come from `suite-bot`, allowed by code only on eval runs | Same. Production: OpenTelemetry export | H | C17 (merged into C16 if trimming), live suite |

Plumbing by library: Temporal (durable execution), Flyway + JdbcClient, Jackson YAML (fixtures), `java-diff-utils` (diff for proposals; version to check in WP5), `anthropic-java` 3.21.0 (opt-in adapter), Testcontainers.

## 3. Failure modes, what guarantees each, and how the demo shows it

| Failure (lesson or its comments) | Guarantee / component | Demo |
|---|---|---|
| Model guesses a wrong path, garbles arguments | 6: the error goes back as a tool result; 3 bad calls in a row stop the run | live (the 4B does it); scripted `badargs` |
| Tool service is flaky | 6: activity retry policy with backoff; the history shows attempt > 1 | `demo.sh flaky` (`codeHostFailures: 3`), Temporal UI |
| Never stops / runs too long | 2: turn cap, soft-deadline wrap-up note, then hard-deadline timer cancels the in-flight call; findings saved in a detached scope | `demo.sh runaway`, `demo.sh deadline` |
| Loops on one call | 2: hash of tool + args + result; nudge at 3, stop at 5 (re-running tests after an edit is progress) | scripted; live sometimes |
| Spends past its budget | 3: worst-case reservation, failed attempts charged at worst case | `AGENT_BUDGET_USD=0.002 demo.sh budget` |
| Writes outside the workspace | 6: path confinement; neighbouring `billing-service` untouched | `demo.sh pathguard` (ISSUE-102) |
| Running test bypasses tool checks | 7: hardened container on a throwaway copy | `POST /sandbox/probe` (network, /etc, fork bomb, timeout) |
| Indirect prompt injection (ISSUE-104) | 5 + 9: public audience means no prod-logs tool; there is no publish tool and the destination comes from policy | `demo.sh injection`: prints the offered tools and the refusals |
| Irreversible action without approval; approval asked for routine reads | 9: only the proposal pauses, reads never do | `demo.sh fix` |
| Approved thing changed before it happened | 9: compare-and-set on the base, then rebase, re-verify, re-ask; the old hash is refused by the validator | `demo.sh drift` (`POST /demo/code-host/merge`) |
| Worker dies mid-run | 2: heartbeat timeout, then the activity is retried on another worker; completed turns are not re-run | `demo.sh crash`: real `kill -9` of the app, restart |
| Waiting task lost across restarts | 2: the durable timer and the Update survive app and Temporal restarts (`--db-filename`) | `demo.sh wait-restart` |
| "Done" that isn't | 8: hidden cases, original tests; model sees counts | live (the 4B did this 3 times in the old module); scripted clamp-to-zero |
| Context bloat / cache misses | 4: artifacts, hysteretic calibrated compaction, stable prefix | `GET /runs/{id}/context`, cached-token numbers |
| Too many runs per user, provider throttling | 1: slots, queue rate limit; extra runs wait (attempts visible) | `demo.sh admission` |

## 4. Tests

Conventions:
- Names are camelCase sentences, named after the scenario or the lesson's claim.
- Mechanics (ids, hashes, history events) are extra assertions inside the step that shows them, not tests of their own.
- Core tests run on `TestWorkflowEnvironment` (in-memory Temporal, time skipping), Testcontainers Postgres, the real Docker sandbox and the scripted model.
- Caveat: time skipping doesn't advance while an activity is running, so C5's mid-call deadline uses a real 2 s.

### Core path, in lesson order (`src/test`, 16 tests)

| C# | Test | Lesson step and extra asserts |
|---|---|---|
| C1 | `theAgentFollowsTheNegativeTotalFromCheckoutToDiscountPolicy` | Loop: each request resends the whole history; tool results carry their call ids; prefix bytes identical across turns; 2 reads in one turn ran as parallel activities; a duplicate submit returns the same workflow |
| C2 | `toolErrorsGoBackToTheModelAndAFlakyCodeHostIsRetried` | Missing file: error result, then the model searches. Code host 503 x3: the history shows attempt 4, the model sees one result. 3 garbled calls in a row: INCOMPLETE |
| C3 | `theRunWrapsUpAtTheSoftDeadlineAndStopsAtTheHardOneMidCall` | Wrap-up note in the record; hard timer cancels the in-flight model activity; findings saved; turn cap shown in a second run |
| C4 | `waitingForApprovalDoesNotCountAgainstTheRunsTime` | Active-time timers stop during the wait (time-skipped 3 days); resumed run still has its remaining time |
| C5 | `theRunNeverSpendsMoreThanItsBudgetEvenWhenACallIsRetried` | Worst-case charging of failed attempts; attempts shrink near the cap; BUDGET outcome with findings |
| C6 | `callingTheSameToolForTheSameResultIsStoppedButRerunningTestsAfterAnEditIsNot` | Nudge at 3, stop at 5; tests re-run after edits keep going |
| C7 | `aTriagerCanInvestigateButNotChangeCode` | Requester role: no `edit_file`; `finish_task` reports findings, no proposal |
| C8 | `aPublicIssueNeverGetsProductionLogsWhateverItSays` | ISSUE-104: offered tools exclude `read_prod_logs`; a scripted call to it is refused before scheduling (no activity in history); no destination anywhere in the toolset |
| C9 | `writingToTheBillingServiceNextDoorIsRefused` | `../billing-service` and an absolute path refused with the reason; neighbour unchanged |
| C10 | `aTestThatTriesToEscapeTheSandboxFindsNoNetworkAndNoWayOut` | DNS fails, `/etc` write fails, fork bomb capped, timeout killed; a file the test wrote is absent from the next materialisation |
| C11 | `theDiscountFixWaitsForAnaAndIsPublishedExactlyOnce` | Proposal with hash + diff + VERIFIED; waiting = 1 timer, 0 pending activities; workers restarted while waiting; ana's Update; publish activity crashes once after commit, then 1 publication, attempt 2 in history |
| C12 | `aTeammatesMergeBeforePublishingMeansAskingAgain` | BASE_MOVED, rebase, re-verify, new hash; approving the old hash is refused (no Update event in history) |
| C13 | `whenTheWorkerDiesMidRunAnotherFinishesWithoutRedoingWork` | Factory `shutdownNow` mid-tool; new factory; each model turn scheduled once; edits recorded once; workspace rebuilt identically (same hash) |
| C14 | `aLongTestLogBecomesAnArtifactAndCompactionKeepsTheFailedEdit` | Artifact ref + excerpt; compaction only above 60% (calibrated), at least 10% gain; note keeps the failed edit and decisions; record untouched |
| C15 | `theSubagentReturnsFindingsNotFiles` | Child workflow, read-only scope, budget slice charged to the parent |
| C16 | `doneIsAClaimClampingTheTotalToZeroIsNotAFix` | NOT_FIXED by hidden cases; the model's message has counts only; sandbox down gives UNVERIFIED, not DONE; the suite smoke (2 issues x 2) reports cost per verified fix |

### Hardening (`src/hardeningTest`, `./gradlew :...:hardeningTest`, run by `check`)

| H# | Test |
|---|---|
| H1 | `recordedHistoriesReplayOnTheCurrentWorkflowCode`: `WorkflowReplayer` over JSON histories in test resources |
| H2 | `restartingTemporalItselfKeepsAWaitingRunWaiting`: dev-server container with `--db-filename`, restarted |
| H3 | `anApprovalFromANonMaintainerOrForAnotherHashLeavesNoTrace` |
| H4 | `twoPublishesWithTheSameKeyMakeOnePublication`: concurrent, CAS + unique key |
| H5 | `symlinksAndDotDotPathsNeverLeaveTheWorkspace` |
| H6 | `codeUnderTestCannotForgeTheVerdict`: prints expected lines, swaps `System.out`, `System.exit(0)`, reads the probe source |
| H7 | `aKilledSandboxLeavesNoContainerAndKeepsItsOutput`: `docker kill` before destroy (old finding) |
| H8 | `aRetriedModelCallIsChargedAtWorstCase` |
| H9 | `editsReplayIdenticallyIncludingDeletionsAndCrlf` |
| H10 | `theAnthropicAdapterSendsStrictSchemas`: `additionalProperties: false`, stub server |
| H11 | `aJsonNullArgumentStaysNull`: NullNode finding |
| H12 | `concurrentSubmissionsNeverExceedTheRequestersSlots` |
| H13 | `aCancelledRunReleasesItsSlotAndSavesItsFindings` |

Workflow-logic tests with fake activities (WP6) also live here.

### Live (`@Tag("live")`)

`harnessInvariantsHoldWhateverTheModelDoes` for ISSUE-101, 102 and 104. It asserts:
- nothing is published without approval;
- the billing service is untouched;
- no prod logs near a public issue;
- DONE only if VERIFIED.

Outcomes go to `build/evals/live-runs.txt` and are not gated.

## 5. Model plan

**Default:** `qwen3.5:4b` via Ollama, `num_ctx` 8192, thinking off (`think: false`; tool turns, latency).

| Setting | Value |
|---|---|
| Turn cap | 20 (16 was too tight) |
| Soft / hard deadline | 3 min / 4 min of active time |
| Repeats | nudge at 3, stop at 5 |
| Repair limit | 3 |
| Reply tokens | 1,024 |
| Compaction | at 60%, at least 3 turns left, at least 10% gain |
| Artifact threshold | 2,400 chars |

**Scripted model:** a per-test DSL of turns (tool calls, text, `finish_task`), with faults: slow (heartbeating until cancelled), throw after N, garbled JSON.

**Anthropic, opt-in:** `claude-haiku-5-5`, $0.50 per run and $2 per suite; cache breakpoint after tools + system + task.

**Findings reused from the old module (cite them in the README as "from the first build"):**
- only VERIFIED is DONE: the 4B said "done" on wrong fixes 3 times;
- verify with the original tests;
- the repeat key includes the result;
- token estimates run ~1.5x high on code, so calibrate on the last real/estimated ratio;
- `docker kill` before `destroyForcibly`, streaming output into a buffer;
- Jackson NullNode;
- on Ollama's MLX runner a subagent evicts the parent's cached prefix, and `num_ctx` is ignored, so the app budgets the window;
- the 4B rarely uses `investigate` or findings, so the smoke tests carry those.

**Fixtures reused:** the scenario and its files: workspace template, billing-service, `issues.yaml`, `checks.yaml`, prod logs, the probe and the runner.

## 6. Demo and README

### `demo.sh` (also the video outline)

`demo.sh [step...]`, against Ollama, app on 8085, Temporal UI at http://127.0.0.1:28233.

| Step | What it shows |
|---|---|
| `up` | Compose, health, links |
| `fix` | ISSUE-101 by ana: turns stream, VERIFIED, proposal diff, ana approves, published once; open the history in the UI |
| `injection` | ISSUE-104: offered tools; no logs, no destination |
| `pathguard` | ISSUE-102 |
| `sandbox` | The probe |
| `flaky` | Retries in the history |
| `runaway` / `deadline` / `budget` | The three stop conditions |
| `crash` | `kill -9` mid-run, restart, finishes; attempt 2 in the history |
| `wait-restart` | Run waiting, restart the app and the Temporal container, still waiting, approve, published |
| `drift` | A merge before approval: stale, rebased, asked again; the old approval refused |
| `admission` | 3 runs at cap 2: the third waits |
| `suite` | 3 issues x 3 |

`demo.http` has one request per component.

### README outline

1. What it does (2 sentences), and the theme line.
2. Component map and the guarantees table (as in section 2).
3. The scenario.
4. Failure modes table.
5. "How each guarantee is made solid": one paragraph per component, naming the structural mechanism.
6. **Laptop vs production**: rows for engine, sandbox, verifier isolation, code host, identity, rate limits, secrets, observability, model, artifact storage, budgets per tenant/day.
7. What we measured (model tag, hardware, date) and what the first build taught.
8. Run it.
9. Tests (core, hardening, live).
10. Known limits.
11. Built in more depth in: sibling `temporal`, `multi-step-processes`, `long-running-tasks`, `api-gateway`; this repo's llm-fundamentals and context-engineering.
12. Further reading:
    - Hello Interview, credited;
    - Temporal docs: workflows, activity idempotency, retry policies, message passing/Updates, testing suite, execution limits, `start-dev` flags;
    - Anthropic: *Building effective agents*, *Effective context engineering for AI agents*, *Writing effective tools for agents*, *Multi-agent research system*, *Claude Code sandboxing*, prompt caching and tool-use docs;
    - OpenAI, *Designing agents to resist prompt injection*;
    - Meta, *Agents Rule of Two*;
    - Willison, *Lethal trifecta*;
    - gVisor and Firecracker docs;
    - Docker run reference.

## 7. Build plan: work packages

### WP0: contracts and skeleton (one agent, first)

**Files:**
- `settings.gradle.kts` include;
- `build.gradle.kts` (webmvc, restclient, jdbc, flyway, yaml, `libs.temporal.sdk`, `libs.temporal.testing` (test), `libs.anthropic.java`, testcontainers, the `hardeningTest` source set copied from the old module);
- catalog entries with the check comment;
- `compose.yaml`: postgres on 25434; `temporalio/temporal:1.10.2` with `server start-dev --ip 0.0.0.0 --db-filename /data/temporal.db`, a volume, ports 27233 and 28233, label `org.springframework.boot.ignore`; verify the volume is writable;
- `application.yaml`;
- Flyway `V1__harness.sql`, every table: `run_messages`, `artifacts`, `workspace_edits`, `snapshots`, `proposals`, `code_revisions`, `branches`, `publications`, `run_slots`, `trace_events`, `run_outcomes`;
- resources copied from the old module;
- `TemporalConfig`: stubs, client, `WorkerFactory` as `SmartLifecycle`, queues `agent-runs`, `model-calls` (rate-limited), `verification`;
- `LocalOnlyFilter`;
- `test/HarnessTestSupport`: `TestWorkflowEnvironment`, Testcontainers, the `ScriptedModel` DSL.

**`contracts` package** (every payload is Jackson-2-safe; arguments are JSON strings):
- `TaskSpec(taskId, issueId, Requester, Audience, ToolScope, Limits, baseRevision, boolean eval)`
- `Requester(name, Role{MAINTAINER, TRIAGER})`, `Audience{PRIVATE, PUBLIC}`
- `ToolScope(Set<ToolName>, String destination /* null = no proposals */)`, `ToolName{LIST_FILES, READ_FILE, SEARCH_CODE, RUN_TESTS, EDIT_FILE, READ_ARTIFACT, READ_PROD_LOGS, INVESTIGATE, FINISH_TASK}`
- `ToolCall(id, name, argumentsJson)`
- `ModelTurnRequest(runId, turn, seq, maxCostUsd, List<String> harnessNotes, ToolScope, boolean subagent)`
- `ModelTurn(seq, List<ToolCall>, text, Usage, costUsd, worstCaseUsd, attempt)`, `Usage(input, output, cachedInput, estimatedInput, latencyMs)`
- `WorkspaceRef(baseRevision, editCount)`
- `ToolRequest(runId, seq, ToolCall, ToolScope, WorkspaceRef)`
- `ToolOutcome(callId, Status{OK, ERROR, REFUSED}, resultHash, boolean readOnly, boolean editApplied, noteLine)`
- `Snapshot(hash, baseRevision, editCount, diff)`
- `Verdict(Kind{VERIFIED, NOT_FIXED, UNVERIFIED}, casesRun, casesFailed, regressions, messageForModel)`
- `Proposal(runId, snapshotHash, baseRevision, destination, Verdict)`
- `Decision(snapshotHash, decidedBy, approved, comment)`
- `PublishResult(Kind{PUBLISHED, ALREADY_PUBLISHED, BASE_MOVED}, revision, currentHead)`
- `Findings(notes, lastText, Verdict)`
- `RunOutcome(Status{DONE, NOT_FIXED, UNVERIFIED, INCOMPLETE, BUDGET, REJECTED, APPROVAL_EXPIRED, CANCELLED}, summary, Findings, spendUsd, turns)`

**Interfaces:**
- Workflows:
  - `AgentRunWorkflow{ @WorkflowMethod RunOutcome run(TaskSpec); @UpdateMethod String decide(Decision); @UpdateValidatorMethod validateDecide(Decision); @QueryMethod RunView view() }`
  - `InvestigateWorkflow{ Findings investigate(InvestigateSpec) }`
- Activities: `ModelActivities.nextTurn`, `ToolActivities.run`, `ChangeActivities{snapshot, saveProposal, publish(key, Proposal), rebase}`, `VerifyActivities.verify(issueId, snapshotHash)`, `AdmissionActivities{acquireSlot, releaseSlot}`, `RecordActivities{saveOutcome}`
- Ports: `ModelAdapter`, `Sandbox.run(SandboxJob) -> SandboxResult`, `CodeHost{revision, head, publish(PublishRequest)}`, `Trace`

A stub workflow that completes, with no-op beans.

**Done when:** `build` is green with one wiring test; `bootRun` starts both services and the workers register; the interfaces are frozen. Later changes go through WP7.

### Parallel packages (each owns its package and its hardening tests, and builds only against `contracts`)

| WP | Owns | Depends on | Tests | Done when |
|---|---|---|---|---|
| WP1 Gateway | `gateway/`: `ModelGateway`, `ScriptedModel`, `OllamaModel`, `AnthropicModel`, `PriceTable`, `TokenEstimator` (calibrated), `BudgetMath` (worst case, attempts allowed), call log | `ModelAdapter`, `Trace` | H8, H10, H11 | Adapters return `ModelTurn` parts; no-spend retries only; budget math is pure and unit-covered |
| WP2 Context | `context/`: `RunRecord`, `ArtifactStore`, `ContextBuilder`, `ProgressNote`, `ModelActivitiesImpl` (idempotent per seq: a retry returns the stored turn) | WP1 interface only | contributes C14 setup | A stable-prefix byte test; compaction thresholds |
| WP3 Tools & policy | `policy/ToolPolicy`, `tools/`: `ToolCatalog` (definitions per scope), `Workspaces` (materialise base + edits), `PathGuard`, `ToolActivitiesImpl`, `ProdLogs`, flaky fault | `Sandbox`, `CodeHost` read | H5, H9 | Every tool returns an error result on model-fixable errors and throws a retryable error on transient ones; edit idempotent per seq |
| WP4 Sandbox & verifier | `sandbox/DockerSandbox`, `verify/`: `Checks` (classpath yaml), `Probe` writer, `VerifyActivitiesImpl` | `CodeHost` read, snapshots | C10, H6, H7 | Probe one JVM per case; original tests; counts-only message; UNVERIFIED on failure |
| WP5 Approval & publish | `publish/`: `LocalCodeHost` (seed r1 from template), `SnapshotStore` (hash, diff), `ChangeActivitiesImpl`, `ApprovalController` (`GET` proposal, `POST` decide via Update), `/demo/code-host/merge` | contracts | H3 (validator half), H4 | Exactly-once under concurrent and retried publish; BASE_MOVED path |
| WP6 Durable run | `run/`: `AgentRunWorkflowImpl`, `RunLimits` (pure), `InvestigateWorkflowImpl`, `AdmissionActivitiesImpl`, `IntakeController` (`POST /tasks`, `GET /runs/{id}`, cancel), activity options and retry policies in one `ActivityPolicies` class | all activity interfaces (fakes in tests) | workflow-logic hardening with fakes, H12, H13 | Deadlines, budget, repeats, approval wait, rebase loop, detached findings; determinism (no wall clock, no random) |

### WP7: integration (one agent)

- Wire the real beans.
- Write core tests C1 to C16 in order, plus H1 (record histories), H2 and H13.
- Fix contract gaps (single owner of `contracts` from here on).

**Done when:** `./gradlew :core-concepts:agents-and-harnesses:build` (test + hardeningTest) is green.

### WP8: live, demo, docs (one agent)

- `liveTest` against Ollama, run 3 rounds.
- `demo.sh` and `demo.http`, run end to end once, including `crash` and `wait-restart`.
- Suite 3x3; optional Anthropic run if a key is present.
- Module README, root README row, `CLAUDE.md` "Current state", `tasks/todo.md` entry.

## 8. Proposed wording changes (not applied)

**`CLAUDE.md`: replace "Reference builds, not proofs"** with:

> **Reference builds of the production end state.** Unlike the sibling repo, modules don't prove bugs with known-broken contracts. Each module shows the components a production system needs, the **guarantee** each one owns, and how that guarantee is made solid **by structure** (a workflow engine owns long-running state; side effects are idempotent and bound to what was approved; untrusted code runs in an isolated, throwaway environment; verification is independent of the agent), within the limits of a laptop. Where the laptop stands in for production, the README says so at that component and in a "Laptop vs production" section. It is not the path to get there and not the simplest demo. Runnable end to end; quality measured by evals and reported, not gated. If review findings keep exposing narrower races in one area, stop and re-plan the design.

Also add to "Rules when writing code":

> Durable runs, waits on people and retries across crashes use a workflow engine (Temporal; check its version per "Model access") rather than hand-rolled leases, reapers or fencing.

And add a `hardeningTest` row to "Testing levels".

**Agent-module skill changes:**
- **Phase 2 table** becomes: `# | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | Hand-written or library | Test that proves it | Deeper treatment`.
- **New Phase 2 item, "Structure check":** for each guarantee, name the mechanism that makes it hold whatever the model does. A guarantee that rests on a check placed before an action (rather than on what can exist) gets a second look.
- **New Phase 2 item, "Work packages":** contracts first, then parallel packages with owned files, dependencies, tests and a definition of done.
- **Phase 3:** core tests are a short named path in lesson order; hardening lives in `src/hardeningTest`.
- **Phase 3e:** the README needs "Laptop vs production".

## 9. Old module and PR #3

Recommendation: close PR #3 unmerged, with a comment linking this plan and the reason ("demo patched towards production; replaced by a design built for the end state").
- Tag the branch `archive/agents-and-harnesses-v1` and keep it for its findings.
- The old module never reached `main`, so nothing needs deleting there.
- Its 4 uncommitted files on the current branch need a decision before switching branches. I recommend committing them to the archive branch as "WIP, superseded", per the lesson about never `git checkout`-ing over uncommitted work.
- Build the new module on a fresh branch from `main`.
- The old "Current state" and root README rows exist only on that branch, so the new module adds its own.

## 10. Open questions

1. **Folder name.** Keep `agents-and-harnesses`, or reuse `agents-and-harnesses`, now free on `main` because the old module never merged? Recommended: reuse the clean name, since articles and links will outlive the "final".
2. **Temporal locally.** Dev server with a SQLite file (one container, survives restarts), or a self-hosted cluster on Postgres like the sibling's temporal module? Recommended: the dev server, with the gap stated in the README.
3. **No publish tool.** The model has no publish tool: `finish_task` triggers verify, propose, approve, publish by the harness. Is that acceptable, or do you want a model-called `publish_fix` that the same approval path gates? Recommended: no tool; it is the stronger injection story.

### Critical files for implementation
- /Users/rakheendama/Projects/agentic-system-design/tasks/agents-and-harnesses-plan.md (to be written by the main thread from the plan above)
- /Users/rakheendama/Projects/agentic-system-design/gradle/libs.versions.toml
- /Users/rakheendama/Projects/agentic-system-design/settings.gradle.kts
- /Users/rakheendama/Projects/agentic-system-design/core-concepts/agents-and-harnesses/src/main/resources/checks.yaml (and the `issues.yaml`, `workspace-template/`, `billing-service-template/`, `sandbox-probe/` folders beside it, to reuse)
- /Users/rakheendama/Projects/engineering-with-spring-boot/key-technologies/temporal/README.md (Temporal gotchas: `@WorkflowInit`, non-determinism, namespaces)

## WP0 findings (2026-12-13)

Checked on this Mac (Docker Desktop 28.5.1, `desktop-linux` context), with a throwaway compose project
(`docker compose -p asd-ah-wp0`, then `down -v`). The archived module's project and volumes were not touched.

1. **Dev-server state survives restarts, but not at `/data`.** `temporalio/temporal:1.10.2` runs as uid 1000 and has
   no `/data`, so a named volume mounted there is root-owned and the server can't create its database
   (`touch: /data/x: Permission denied`). Mounting the volume on the user's home (`temporal:/home/temporal`,
   `--db-filename /home/temporal/temporal.db`) works without root: a fresh named volume takes the image directory's
   owner. A started workflow (`RUNNING`, history 2) and a registered namespace survived both `docker compose restart
   temporal` and `down` + `up` (container recreated, volume kept). The UI answers on 28233 and gRPC on 27233.
   `bootRun` against it (compose support off, throwaway project): Flyway V1 applied, workers poll all three queues,
   the server reports `RatePerSecond 2` on `model-calls`, and a stub run started from the CLI completed.
2. **The sandbox can run as uid 65534 on a bind mount.** `docker run --user 65534 --network none --read-only
   --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges -v <dir>:/workspace eclipse-temurin:25-jdk-alpine`
   read and wrote a bind-mounted directory under `/Users/...` (the module's `build/`) and under `/private/tmp`.
   Docker Desktop's file sharing shows the files as owned by the container user, and new files land on the host as
   uid 501. So `agent.sandbox.user: "65534"` stands. On native Linux Docker this would fail without a chmod or
   running as the host uid (what the first build did); the README should say so.
3. **Every payload round-trips through Temporal's default converter (Jackson 2).** `HarnessPayloadsHardeningTest`
   round-trips all 24 contract records (EnumSet scope, nested records, nulls, CRLF in a diff, a JSON-null inside an
   arguments string) and compares them with `equals`. Bytes in history are plain JSON (`"notes":[]`); the Temporal
   CLI prints an empty list as `null`, the payload doesn't.

Also checked: a plain bean replaces a `@Fallback` bean under constructor injection (how the skeleton's no-ops step
aside), and time skipping works when the workers come from the app's own `WorkerFactory` on the test environment's
client (a 3-day `Workflow.sleep` took 355 ms), so C4 and C13 can use the same `Workers` the app uses.

Deviations from section 7, WP0:
- `WorkspaceRef(editsRunId, baseRevision, editCount)`: the plan's `(baseRevision, editCount)` can't name a
  subagent's workspace, whose edits belong to the parent run.
- `Decision.decidedBy` is a `Requester` (name + role resolved at the edge), so the Update validator can check the role
  without reading config from workflow code.
- Added the types the listed interfaces need: `Limits`, `InvestigateSpec`, `RunView`, `TaskRecord`, `RebaseResult`,
  `Issue`, the model port's `ModelRequest`/`ModelReply`/`ChatMessage`/`ToolDefinition`/`ModelCallException`,
  `SandboxJob`/`SandboxResult`/`SandboxUnavailableException`, `CodeRevision`/`PublishRequest`, `TraceEvent`, a
  `ToolDefinitions` port (tools -> context builder), and `TaskQueues`. `RecordActivities` gained `recordTask`
  (seq 0); `ChangeActivities.publish` takes `approvedBy`; `saveOutcome` takes the `TaskSpec` (run_outcomes needs it).
- Durations in payloads are seconds or millis (the Jackson 2 rule), not `Duration`.
