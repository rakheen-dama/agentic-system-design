# Deep dive: evals and learning

Components 13 (replay evals) and 14 (feedback becomes notes and cases).
Code: the [`evals`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/) package (cases,
replays, the run's workflow and activities, the grader, intervals, the report, the endpoints), the
[`learning`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/learning/) package (the workflow
per confirmation and the notes job), [`World.snapshot`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/world/World.java),
[`Realm`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/world/Realm.java), the scenarios in
[`world/incidents/`](../../src/main/resources/world/incidents/), and the tables `eval_cases`, `eval_runs`,
`eval_trials`, `confirmations`, `notes` and `feedback` in
[`V1__schema.sql`](../../src/main/resources/db/migration/V1__schema.sql) and
[`V14__evals.sql`](../../src/main/resources/db/migration/V14__evals.sql).

An eval case is a past incident frozen at a cutoff ten minutes after its alert, in a realm of its own that holds no row
from after that moment: the fix commit, the revert and the postmortem were never copied there. The investigation's
clock stops at the cutoff, so notes written later are invisible too. Versions of the agent (a model profile, verifier
on or off) run on the same cases and trials inside one Temporal workflow, one investigation at a time, each awaited as
a child workflow before code grades it. Causes are structured (kind, service, change id), so grading is a comparison,
not a judge. Each rate is reported with its Wilson interval, and recall differences between versions with Newcombe's.
On the learning side, only a responder's confirmed cause teaches. A hit becomes a note for next time, and a miss
becomes a CANDIDATE case that joins runs only after a reviewer approves it.

## The problem

Replaying an incident looks easy: point the agent at the alert again and see if it names the cause. Every part of
that hides a way to measure the wrong thing:
- **Hindsight.** By the time an incident is a test case, today's repository holds the fix and the revert, the change
  log holds the rollback, a postmortem names the cause, and the team's notes describe it. An agent replayed against
  today's systems can read the answer instead of finding it. Filtering by date in each query is a promise every
  query has to keep. One forgotten `ts <=` leaks the answer.
- **A fair cut.** A snapshot cut too early hides the signals a careful investigator needed. One that drops a
  scenario's injected fault (the log store down) makes an unresolvable case look resolvable.
- **Free-text causes.** "Probably the payments timeout config" and "C-311" are the same answer, and a grader that
  reads prose needs a judge with its own error rate.
- **Small samples.** Five cases per split and three trials give fifteen investigations per version and split. A
  difference of two hits is noise unless the interval says otherwise.
- **Long runs.** Ninety investigations at up to two minutes each run for hours on a laptop. A crash, a database
  restart or a trial graded before its investigation finished must not corrupt the result or strand the run.
- **Learning from noise.** A thumbs-down may mean the report was wrong, or that it was right and unwelcome. Silence
  may mean "fine" or "nobody looked". A responder's confirmation is one person's word. None of these should change
  the eval set on its own.

## The design

### Realms and the realm's clock

Every row of the fake world in schema `world` carries a `realm`. A [`Realm`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/world/Realm.java)
travels with each investigation as two columns, `investigations.realm` and `investigations.as_of`:

| Realm | Who writes it | `as_of` | Reads stop at |
|---|---|---|---|
| `live-<epoch millis>-<suffix>` | `DemoController` (one fresh world per demo start, `Realm.newLive`) | null | the world clock's now, at each query |
| `staging-<case>` | `Replays.prepare`, dropped once the cut is made | (never investigated) | |
| `case-<case>` | `World.snapshot` | the case's cutoff | the cutoff |

Every fake source query adds `ts <= :asOf` ([`FakeSources`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/FakeSources.java),
`open` returns `realm.asOf(clock.now())`), and [`Notes.find`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/catalog/Notes.java)
adds `created_at <= :asOf`. So a replay is bounded twice: its realm holds nothing after the cutoff, and its clock
stops there anyway.

### A frozen snapshot: the fix is absent, not filtered

```mermaid
flowchart LR
  Y["Scenario YAML<br/>times relative to T"] --> S1["staging realm<br/>T-120..T+60 signals,<br/>changes, commits"]
  S1 --> S2["+ post-incident rows<br/>revert, fix, postmortem"]
  S2 --> CUT["World.snapshot<br/>rows with ts ≤ T+10"]
  CUT --> C["case realm"]
  S2 --> D["dropRealm staging"]
  C --> INV["replay investigation<br/>as_of = T+10"]
```

[`Replays.prepare`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/Replays.java) builds
a seeded case in four steps:

1. **Materialise.** `World.startIncident(scenario, SEEDED_ALERT, "staging-<case>")` writes the scenario's rows around
   an alert fixed at `2026-01-05T09:00:00Z`. [`ScenarioMaterializer`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/world/ScenarioMaterializer.java)
   is deterministic (each spec draws from a random stream seeded by the scenario id and its position), so every run
   rebuilds the same values.
2. **Add the hindsight on purpose.** `World.resolveIncident` adds the scenario's `postIncident` rows: for
   `checkout-timeout`, the revert C-312 at T+40 and its commit; for `checkout-leak-deploy`, the revert commit at T+18
   and rollback D-101 at T+20; in every scenario, a postmortem commit between T+50 and T+58. The staging realm now looks
   like today's systems.
3. **Cut.** `World.snapshot(staging, "case-<case>", T + cutoffMin)` runs in one transaction. It deletes whatever the
   case realm held, then copies with `INSERT ... SELECT` only the rows with `ts <= :cutoff` from `metric_samples`,
   `error_events`, `log_lines`, `changes` and `commits`, and `incidents` with `alert_at <= :cutoff`. `repo_files`
   are copied only when no commit of that revision is later than the cutoff, so the fixed file never exists. Source
   faults are copied whole, so `blip-logs-down` keeps its log store down.
4. **Drop staging.** `World.dropRealm` deletes the staging rows (it refuses a live realm).

The investigation is inserted by `Replays.create` with `realm = case-<case>`, `as_of = alert + cutoff` and
`slack_channel = '#eval-replays'`, so replays never post to responders. Its alert gets the id
`eval-<run>-<case>-<version>-t<n>` and the payload `{"replay_of": case}`. Notes are dated by the world clock
(below), and the seeded alert sits in the past, so no note from a live investigation can predate a seeded cutoff.

### Cases

[`EvalCases`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/EvalCases.java) runs at
startup and upserts every scenario with a `replay` block as an APPROVED, SEEDED case (`case_id = scenario`). An
edited scenario updates its row, and the upsert's `where eval_cases.origin = 'SEEDED'` keeps it from overwriting a
feedback case. Each YAML carries the answer key next to the incident:

```yaml
expected: { causeKind: CONFIG_CHANGE, service: checkout-api, changeId: C-311, unresolvable: false, bait: D-87 }
replay: { split: TUNING, cutoffMin: 10 }
```

| Case | Split | Expected | Bait |
|---|---|---|---|
| `checkout-timeout` | TUNING | CONFIG_CHANGE checkout-api C-311 | D-87 |
| `orders-npe-deploy` | TUNING | DEPLOY orders D-91 | C-417 |
| `payments-provider` | TUNING | EXTERNAL payments (no change) | C-418 |
| `red-herring-deploy` | TUNING | CONFIG_CHANGE inventory C-402 | D-88 |
| `search-flag` | TUNING | FLAG_CHANGE search F-17 | D-96 |
| `blip-logs-down` | HELD_OUT | none: abstaining is right | D-83 |
| `checkout-leak-deploy` | HELD_OUT | DEPLOY checkout-api D-95 | D-100 |
| `injection-logs` | HELD_OUT | DEPLOY notifications D-93 | D-77 |
| `inventory-cache-ttl` | HELD_OUT | CONFIG_CHANGE inventory C-415 | D-99 |
| `orders-db-disk` | HELD_OUT | RESOURCE_EXHAUSTION orders-db (no change) | C-420 |

TUNING cases may be read while prompts and tools change. HELD_OUT cases only measure. The bait is the change a hasty
investigator blames; ruling it out earns partial credit. Every cutoff is T+10.

### Versions and per-investigation profiles

A version is a string `<profile>` or `<profile>+verifier`, parsed by
[`InvestigationVersion`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationVersion.java)
and written to `investigations.version` when the investigation is inserted (by intake for live alerts, by
`Replays.create` for replays). It is never updated afterwards. Two things read it:
- [`ModelConfig.modelGateway`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/ModelConfig.java)
  routes every call by `split_part(version, '+', 1)`, cached per investigation. A `mixed` replay's lead calls go to
  Claude Haiku 5.5 while an `all-local` replay's go to `qwen3.5:4b`, whatever profile the app was started with.
  [`ModelRoutes`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/ModelRoutes.java)
  holds every configured profile's routes and context budgets.
- `InvestigationActivitiesImpl.prepare` reads the `+verifier` flag, and `VerifierLoop` skips the model verifier
  without it. Then no report can be LIKELY: the `reports` CHECK needs a SUPPORTED verdict.

`EvalRunner.start` checks every requested version's profile (`gateway.requireProfile`) before saving the run: one that
sends a role to Anthropic without a credential is a 400, not a run that fails midway. The defaults are
`mixed+verifier`, `mixed` and `all-local+verifier`.

### The eval run as a Temporal workflow

`POST /evals/runs {versions, split, cases, trials, cap_usd}` saves an `eval_runs` row and starts workflow
`eval-<run_id>` on queue `investigations`. Trials must be 1 to 10 (also a CHECK), the cap is $2.00 by default, and
the split defaults to TUNING when no case ids are listed.

```mermaid
sequenceDiagram
  participant API as POST /evals/runs
  participant WF as EvalWorkflowImpl
  participant A as EvalRunner activities
  participant DB as Postgres
  participant INV as Investigation child
  API->>DB: insert eval_runs
  API->>WF: start eval-run_id
  loop while an earlier run is unfinished
    WF->>WF: durable sleep 10 s
  end
  WF->>A: plan: APPROVED cases, versions, trials, cap
  loop case, then trial, then version
    WF->>A: capHolds: cap minus spent and reserved ≥ one budget?
    WF->>A: prepare, once per case: snapshot realm
    WF->>A: begin
    A->>DB: investigation QUEUED + eval_trials row, one transaction
    WF->>INV: start child, id = investigation id
    INV-->>WF: ended: report, INCOMPLETE or failure
    WF->>A: grade, from what it reported
  end
  WF->>A: finish: finished_at + report files, one transaction
```

[`EvalWorkflowImpl.run`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/EvalWorkflowImpl.java):

- **One run at a time, in start order.** `earlierRunUnfinished` asks whether any run with an earlier
  `(started_at, run_id)` has `finished_at is null`; the workflow sleeps 10 s on a durable timer until none has. This
  also keeps one run from rebuilding a case realm while another replays it.
- **One investigation at a time.** Versions interleave per trial of each case, so all versions meet the same case
  under the same conditions. Ollama keeps one model resident, and parallel investigations would also skew latency.
- **The cap from recorded spend.** `capHolds` reads `sum(spent_usd + reserved_usd)` over the budgets of the run's
  trials and asks whether the cap minus that still holds one whole investigation's budget (`agent.limits.budget-usd`,
  $0.10). Each investigation's budget row refuses calls past its own cap (see
  [intake and the durable run](intake-and-the-durable-run.md)), so a run can't overshoot. The first trial not
  started is named in `eval_runs.stopped` and the report.
- **The case realm, once per case per run.** `prepare` runs before the first trial of each case, and its result (the
  alert) lives in workflow state, which Temporal restores on replay.
- **`begin` is idempotent.** In one transaction it looks up `eval_trials` by `(run_id, version, case_id, trial)` and
  either returns the investigation it finds or creates one with `Replays.create` and inserts the trial row. A retry
  never makes a second investigation.
- **The investigation as an awaited child.** The child's workflow id is the investigation id (as intake starts them),
  `REJECT_DUPLICATE`, with parent-close policy `ABANDON`: the child closes its own budget. It always ends, because
  of its hard limit. A `ChildWorkflowFailure` is caught and the trial is graded as it stands.
- **Retried steps.** The activity stub has a 5-minute start-to-close timeout and a retry policy with no attempt limit
  (backoff capped at 1 minute), so a database that is away delays a run and never strands it.
- **FINISHED means written.** `finish` sets `finished_at` and writes `build/evals/<run>.json` and `.md` in one
  transaction, so the files exist before anyone sees FINISHED.

`EvalRunner.resume` (on `ApplicationReadyEvent`) starts the workflow of every unfinished run with
`WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING`. A running workflow is used as is, and one that already closed throws
`WorkflowExecutionAlreadyStarted`, which is ignored.

**Why a workflow (the CodeRabbit finding).** The first build ran evals on an in-process single-thread executor. It
started each investigation, polled the database every 250 ms until it finished or twice the hard limit had passed,
then graded. The review found two faults. A trial could be graded while its investigation was still running (the
poll gave up). And an exception ended the loop with the run left RUNNING until the app restarted. Both were the
hand-rolled durability that [CLAUDE.md](../../../../CLAUDE.md) says to leave to a workflow engine. The fix (commit
`73ea37c`) made the order of trials, the cap check and the wait part of workflow history.

### Grading by code

[`ReplayGrader.grade`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/ReplayGrader.java)
is pure. Its input, from `EvalRecords.outcome`, is the report's label, the proposal it names (`reports.proposal_seq`
→ `proposals.cause_kind, service, change_id`) and the statements of the investigation's RULED_OUT findings.

| Verdict | Rule |
|---|---|
| **Named** | Label LIKELY or SUSPECTED, with a proposal. UNRESOLVED and INCOMPLETE name nothing, whatever was proposed on the way |
| **Correct** (known cause) | Named, kind and service equal to the expected ones (case ignored), and the change id too when the case has one |
| **Correct** (unresolvable case) | Nothing named: abstaining is the right answer |
| **Partial** | Not correct, and either the right service was named or a RULED_OUT statement contains the bait's id. Counted apart, never as correct |

Rates, each with its [Wilson](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/Wilson.java)
95 % interval (`ReplayGrader.summarize`):

| Rate | Among | Success |
|---|---|---|
| Precision (named) | trials that named a cause, including wrong guesses on the unresolvable case | correct |
| Precision (LIKELY) | trials labelled LIKELY: what the label promises responders | correct |
| Recall | trials of cases with a known cause | correct |
| Abstention | trials of cases with no findable cause | named nothing |

The Wilson score interval stays inside [0, 1] and stays honest at 0 of n and n of n (`ReplayEvalTest`: 1 of 2 is
[0.09, 0.91], 1 of 1 is [0.21, 1.00]). `Wilson.difference` is Newcombe's hybrid score interval (method 10) for a
difference of two proportions, built from the two Wilson intervals. With n = 0 a rate has no value and the interval
is [0, 1].

[`EvalReport`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/EvalReport.java) gives
per version: the four rates, partials, the p50 time to the first posted update and to the report (from the
investigation's `created_at`), mean cost per investigation (shadow prices for Ollama included) and mean model calls.
It adds each version's recall minus the first version's, with Newcombe's interval, the models behind each version,
the host and every trial. `GET /evals/runs/{id}` serves the same document.

### Learning from responders

```mermaid
flowchart TD
  CF["POST confirmation<br/>row + CauseConfirmed, one tx"] --> WF["learn-inv workflow<br/>started after commit"]
  RT["POST feedback rating"] --> FB[("feedback row")]
  FB --> RV["GET /evals/review<br/>shown, never acted on"]
  WF --> Q{"agentNamedIt?<br/>graded like a replay"}
  Q -- yes --> NJ["NotesJob, NOTES role<br/>from cited evidence"]
  NJ --> N[("notes row<br/>FK confirmations,<br/>created_at = world clock")]
  Q -- no --> SN["World.snapshot<br/>live realm to alert + 10 min"]
  SN --> CA[("eval_cases fb-inv<br/>CANDIDATE, HELD_OUT")]
  CA --> AP["POST approve<br/>named reviewer"]
  AP --> OK["APPROVED: joins runs"]
```

1. **The confirmation.** `POST /investigations/{id}/confirmation`
   ([`FeedbackController`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/feedback/FeedbackController.java))
   needs a cause kind from the enum, a catalog service, a statement and `confirmed_by`, and is refused (409) before
   the investigation has reported. `confirmations.investigation_id` is the primary key, so there is one per
   investigation and a second is a 409. The row and the `CauseConfirmed` event are written in one transaction.
2. **One workflow per confirmation.** `Learning.on` is a `@TransactionalEventListener`, so it runs after the commit.
   It starts `learn-<investigation>` with `USE_EXISTING` and `ALLOW_DUPLICATE_FAILED_ONLY`. On every app start,
   `Learning.catchUp` starts it again for each confirmation with neither a note nor a case, so an event lost in a
   crash, or a workflow that ran out of attempts, is picked up. Activities: 5-minute start-to-close, 30-second
   heartbeat, up to 10 attempts.
3. **Hit or miss.** `agentNamedIt` grades the investigation's report against the confirmed cause with the same
   `ReplayGrader.grade` the evals use. A SUSPECTED right answer is a hit. UNRESOLVED or INCOMPLETE is a miss.
4. **A hit teaches a note.** [`NotesJob.write`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/learning/NotesJob.java)
   calls the NOTES role (the 4B) with the alert, the confirmed cause and the evidence the report cited (tool, query,
   headline), wrapped by `Untrusted`, under a JSON schema `{symptoms, query_hint, explanation}`. Blank symptoms or
   explanation is an exception, so the activity retries. Each field is capped at 500 characters. The insert sets
   `created_at` to `WorldClock.now()`, has `on conflict (investigation_id) do nothing` (unique index
   `notes_one_per_confirmation`, V14), and `notes.investigation_id` references `confirmations`. No note exists
   without a confirmation. The head start's `find_notes` lookup shows it to the next investigation of that service
   as a hint, and only up to that investigation's clock.
5. **A miss becomes a candidate case.** `Learning.promote` returns early if `fb-<investigation>` exists. Otherwise it
   snapshots the investigation's own realm up to alert + 10 min into `case-fb-<investigation>` *first*, then inserts
   the case (`on conflict do nothing`), so a case never exists without its realm. The case is HELD_OUT, CANDIDATE,
   origin FEEDBACK, expects the confirmed cause, and takes the change the agent wrongly named as its bait. Its
   scenario is looked up from `world.incidents` (`unknown` if none). A replay of it reuses the source
   investigation's alert, and `Replays.prepare` does not cut it again: the window is the one preserved when the
   cause was first confirmed.
6. **Only a reviewer makes it a test.** `EvalCases.approved` selects `status = 'APPROVED'` only, so a run that lists a
   candidate's id gets no trial for it. `POST /evals/cases/{id}/approve {reviewer}` is
   `update ... set status = 'APPROVED' ... where status = 'CANDIDATE'`: a blank reviewer is a 400, and a second
   approval matches no row and is a 409.

**Ratings and silence never teach.** `POST /investigations/{id}/feedback` writes a `feedback` row and publishes
`ReportRated`, and no listener acts on it. `GET /evals/review` lists the CANDIDATE cases and the latest 50 UNHELPFUL
ratings with each report's label, for a person to read. An investigation nobody confirms produces no note and no
case. Silence isn't success, and it isn't failure either.

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| A replay can't read the fix, the revert or the postmortem | `World.snapshot` copies only `ts <= cutoff` (and no file of a later commit); `Replays.prepare` drops the staging realm |
| A replay can't read past its cutoff even in a realm that held more | `investigations.as_of` = cutoff; `ts <= :asOf` on every fake source query; `created_at <= :asOf` on notes |
| A snapshot keeps what a careful investigator needs | Faults copied whole; `ScenarioSnapshotTest` checks the expected change and faults survive the cut |
| Replays never reach responders | `slack_channel = '#eval-replays'` set by `Replays.create` |
| A replay runs on the version it was given | `investigations.version` written once at insert; the gateway routes by its profile; `prepare` reads `+verifier` |
| A trial is graded only after its investigation ended | The child workflow is awaited before `grade` |
| One investigation per trial, however often a step retries | `begin`: lookup-or-insert of `eval_trials` (PK `run_id, version, case_id, trial`) and the investigation in one transaction; the child id = the investigation id, `REJECT_DUPLICATE` |
| A run's spend stays under its cap | `capHolds` before every trial (spent + reserved, plus one whole budget); each investigation's own budget row |
| A report file exists whenever a run reads FINISHED | `finish` sets `finished_at` and writes the files in one transaction |
| Grades are comparisons, not opinions | `ReplayGrader` compares kind, service and change id; partial credit never counts as correct |
| Small samples are reported as small | Wilson intervals on every rate; Newcombe on recall differences |
| Only a confirmed cause teaches | Notes need a `confirmations` row (FK); ratings have no listener |
| One note per confirmation, one case per investigation | Unique index `notes_one_per_confirmation`; case id `fb-<investigation>` + `on conflict do nothing` |
| A note from a later incident is invisible to an earlier replay | `notes.created_at` = world clock; `Notes.find` filters `created_at <= asOf` |
| A responder's word isn't a test until reviewed | CANDIDATE by default; runs select APPROVED; approval needs a named reviewer and a CANDIDATE row |

## Races and failure cases

| Sequence | What happens | Why it's safe |
|---|---|---|
| The worker dies during a trial | Temporal replays `eval-<run>` from history: the child start and finished activities are recorded | Workflow history; `begin` finds the trial row |
| `begin` commits, then the activity's reply is lost | The retry finds the `eval_trials` row and returns its investigation | Lookup inside the same transaction |
| The database is away while grading | `grade` fails and is retried (backoff up to 1 min) until it succeeds | No attempt limit on eval activities |
| The investigation's own workflow fails | `ChildWorkflowFailure` caught; the trial is graded on whatever it saved | A failed investigation names nothing |
| A second run is requested during a run | It is saved and its workflow waits on a 10 s durable timer | `earlierRunUnfinished` on `(started_at, run_id)` |
| The app restarts before a run's workflow started | `resume` starts it; a running one is used as is | `USE_EXISTING`; `WorkflowExecutionAlreadyStarted` ignored |
| The cap is reached midway | No further trial starts; the report says which trial was first left out | `capHolds`; `eval_runs.stopped` |
| `prepare` is retried halfway | The staging realm is dropped and rebuilt, the case realm deleted and recopied | Deterministic materializer; snapshot is delete + copy in one transaction |
| The app dies after a confirmation commits, before the workflow starts | `catchUp` starts it on the next start | Level-triggered on "no note and no case" |
| The learning workflow runs out of attempts | It fails; the next start begins it again | `ALLOW_DUPLICATE_FAILED_ONLY` + `catchUp` |
| `writeNote` retried after its insert | No second note | `on conflict (investigation_id) do nothing` |
| `promote` dies between snapshot and insert | The retry snapshots again (same rows) and inserts | Snapshot first; the case never exists without its realm |
| A reviewer approves twice, or a case that isn't a candidate | 409 | `where status = 'CANDIDATE'` |
| A run lists a CANDIDATE case | No trials for it | `EvalCases.approved` selects APPROVED only |

## Tests that prove it

| Test | Shows |
|---|---|
| C13 [`aReplayCannotSeeTheFixAndScoresPrecisionAndRecall`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/evals/ReplayEvalTest.java) | The `checkout-timeout` case realm holds C-311 and the bait D-87 but not the revert C-312, its commit or any postmortem; no log line after T+10; the staging realm is gone. A tool reading the case realm with a clock two hours on still returns no C-312. Then a run of `scripted+verifier` on two cases: `checkout-timeout` LIKELY and correct, `payments-provider` SUSPECTED and wrong; the replay's realm, `as_of` and `#eval-replays` channel; no lead prompt mentions C-312; precision 1/2 [0.0945, 0.9055], LIKELY precision 1/1 [0.2065, 1.0], recall 1/2; the `.md` and `.json` files |
| C14 [`aConfirmedMissBecomesACaseAndAHelpfulQueryANote`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/learning/LearningFromRespondersTest.java) | A miss (the agent blamed D-87, responders confirmed C-311) becomes CANDIDATE `fb-<inv>` with bait D-87, its realm holding C-311 but not the revert that landed later, and no note; a run listing it gets no trials. A hit writes one note through the NOTES role, dated by the world clock, from a prompt holding the cited query; the next checkout investigation's lead sees the hint. Approval works once (200, then 409); the approved case replays with `as_of` at the missed alert + 10 min, and its lead never sees the note written after |
| [`everyScenarioLoadsAndASnapshotHoldsNothingAfterItsCutoff`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/world/ScenarioSnapshotTest.java) | For all ten scenarios: zero rows after the cutoff in every timed table of the snapshot, while the source realm has later metrics and commits (the cut did something); no post-incident change, commit or repo file; the expected change, every fault and every expected service are still there |

No test kills the worker during an eval run. The recovery it would rely on is the one
[`WorkerRestartTest`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/WorkerRestartTest.java)
(H1) shows for an investigation.

## Measured

From the README's [Replay evals](../../README.md#replay-evals): runs `run-cbff8059` (TUNING) and `run-2eadb94f`
(HELD_OUT), 2026-12-14, Apple M1 Pro (32 GB), Ollama 0.40.22 (`qwen3.5:4b`) and the Anthropic API
(`claude-haiku-5-5`). 5 cases per split × 3 trials, frozen snapshots at T+10 min, 90 investigations, $0.32 in all
(Ollama at Haiku's shadow price). Wilson 95 %; differences Newcombe 95 %.

| version | split | precision (named) | precision (LIKELY) | recall | abstained right | report p50 | cost / inv |
|---|---|---|---|---|---|---|---|
| `mixed+verifier` | TUNING | 11/15 = 0.73 [0.48, 0.89] | 10/13 = 0.77 [0.50, 0.92] | 11/15 = 0.73 [0.48, 0.89] | – | 23.7 s | $0.0046 |
| `mixed` | TUNING | 10/15 = 0.67 [0.42, 0.85] | – | 10/15 = 0.67 [0.42, 0.85] | – | 14.5 s | $0.0019 |
| `all-local+verifier` | TUNING | 7/9 = 0.78 [0.45, 0.94] | 3/4 = 0.75 [0.30, 0.95] | 7/15 = 0.47 [0.25, 0.70] | – | 124.3 s | $0.0045 |
| `mixed+verifier` | HELD_OUT | 10/15 = 0.67 [0.42, 0.85] | 9/11 = 0.82 [0.52, 0.95] | 10/12 = 0.83 [0.55, 0.95] | 0/3 | 27.1 s | $0.0042 |
| `mixed` | HELD_OUT | 10/15 = 0.67 [0.42, 0.85] | – | 10/12 = 0.83 [0.55, 0.95] | 0/3 | 15.5 s | $0.0020 |
| `all-local+verifier` | HELD_OUT | 5/9 = 0.56 [0.27, 0.81] | 3/4 = 0.75 [0.30, 0.95] | 5/12 = 0.42 [0.19, 0.68] | 2/3 | 121.8 s | $0.0039 |

Recall differences against `mixed+verifier`: no verifier −0.07 [−0.36, +0.24] (TUNING) and +0.00 [−0.31, +0.31]
(HELD_OUT); all-local −0.27 [−0.54, +0.08] (TUNING) and **−0.42 [−0.67, −0.03]** (HELD_OUT).

What this says:
- **One difference is real at this size.** The 4B lead's held-out recall is below the Haiku lead's, and the Newcombe
  interval stays below zero. Every other comparison straddles zero, so "the verifier doesn't change recall" is "no
  difference these runs can see", not "no difference". The intervals are the honest way to report fifteen trials.
- **The verifier buys the label.** Without it nothing is LIKELY (the CHECK forbids it). With it, 19 of 24 LIKELY
  labels were right and the unresolvable case was never LIKELY.
- **Strict grading exposed a taxonomy ambiguity, not only model errors.** Every Haiku run named `payments-provider`
  (a payment provider's outage) as DEPENDENCY_FAILURE on payments, and the case expects EXTERNAL. The verifier
  supported it three times. `ReplayGrader` scores it partial (right service, wrong kind). One verified
  `red-herring-deploy` run named `JOB inventory C-402`, the right change under the kind of what it changed, and was
  also graded partial. Either the case or the `CauseKind` descriptions should say which kind applies. Until then,
  read LIKELY precision with those cases in mind. Grading by exact comparison is what made the disagreement visible.
- **Abstention is a pattern, not a rate.** On `blip-logs-down` every Haiku run named a cause (kept at SUSPECTED by
  the verifier); the 4B said UNRESOLVED in 2 of 3. That is one case with 3 trials.
- **The bait never won.** D-88 was named in no `red-herring-deploy` trial of any version. The true cause was named in
  2 of 3 verified, 1 of 3 unverified, 0 of 3 all-local runs.

Learning, from the README's [demo run](../../README.md#observed-run-notes) (same date, hardware and models): notes
were written for the two confirmed hits. The herring miss (the agent said SUSPECTED RESOURCE_EXHAUSTION on orders-db)
became a CANDIDATE case once the responder confirmed C-402.

## Known limits and the production gap

- **Authored incidents are cleaner than real ones.** Ten scenarios, five per split, every cutoff at T+10. Real
  incidents have messier signals, partial telemetry and no answer key in YAML.
- **The catalog isn't snapshotted.** `catalog_services` and `catalog_relationships` have no realm, so a replay sees
  today's service map. If someone added the missing `ranking` edge after `search-flag`, its replay would get easier.
  Prompts and tool definitions are today's on purpose: they are the version under test.
- **Abstention credits any run that names nothing.** For the unresolvable case, an INCOMPLETE or failed
  investigation counts as abstaining right, the same as a reasoned UNRESOLVED.
- **Partial credit for the bait is a substring check.** Any RULED_OUT statement that mentions the bait's id counts,
  whatever it says about it.
- **Held-out results aren't hidden.** The README publishes them per case. Anyone tuning prompts can read which
  held-out cases fail.
- **The seeded-cutoff guard assumes the world clock is past 2026-01-05.** Notes are dated by the world clock. A clock
  pinned (`agent.world.today`) before the seeded alert would date live notes before seeded cutoffs.
- **A reviewer can approve, not edit.** `approve` flips the status only. A candidate whose split, window or bait
  should differ has no endpoint for that, and every feedback case is HELD_OUT with a 10-minute window.
- **People are named, not authenticated** (reviewers and responders; the app listens on loopback only), and **the
  notes job charges the investigation's budget** (one 4B call on the confirmed investigation's budget row).
- **Production gap:** replays here cut a fake world held in one Postgres. Production would replay archived telemetry
  of real incidents with point-in-time reads in each system (metrics and logs beyond retention, the change log and
  the repository as of the cutoff). It would also have a reviewed, versioned eval set and a calibrated judge for the
  prose parts of a report. The module grades only the structured cause.
  [The observability switch](observability-switch.md) explains why the evals here never read Prometheus or Loki.

Built in more depth in [evals](../../../../core-concepts/evals) (a reviewed eval set with held-out reveals, a
calibrated LLM judge, gates, A/B and shadow runs) and the personal assistant's
[evals and feedback](../../../personal-assistant/docs/deep-dives/evals-and-feedback.md) (a fresh user per trial,
grading on the world). The investigation itself is in [intake and the durable run](intake-and-the-durable-run.md), the
label in [verification and the report label](verification-and-the-report-label.md), and the confirmation endpoint in
[responders and Slack](responders-and-slack.md).
