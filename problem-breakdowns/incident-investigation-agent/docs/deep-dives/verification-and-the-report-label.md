# Deep dive: verification and the report label

Components 10 (verifier) and 11 (sandbox), and the label half of 12 (the report). The lead proposes a cause; before
any responder reads it, code checks that the cause could have come first, a model that didn't investigate tries to
refute it, and the report's first line says how sure the result is. LIKELY is stored only when the model verifier
supported the proposal and, if the proposal names a change, the timeline passed too (a proposal without a change, an
EXTERNAL cause say, can be LIKELY on the model's SUPPORTED alone); anything less is SUSPECTED, UNRESOLVED or
INCOMPLETE. Code:
[`TimelineCheck`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/verify/TimelineCheck.java),
[`VerifierLoop`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/verify/VerifierLoop.java)
(`verify`, `reported`, `ask`),
[`VerifyActivitiesImpl`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/verify/VerifyActivitiesImpl.java)
(`timeline`, `openVerifier`, `giveVerdict`, `noVerdict`, `save`),
[`SandboxActivitiesImpl`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sandbox/SandboxActivitiesImpl.java),
[`DockerSandbox`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sandbox/DockerSandbox.java),
[`ReportLabel`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/ReportLabel.java),
`concludeAndVerify` in
[`InvestigationWorkflowImpl`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationWorkflowImpl.java),
the verifier's prompt [`prompts/verifier.md`](../../src/main/resources/prompts/verifier.md), and the tables
`verdicts`, `verdict_evidence` and `reports` in
[`V1__schema.sql`](../../src/main/resources/db/migration/V1__schema.sql) as changed by
[`V18__review_fixes.sql`](../../src/main/resources/db/migration/V18__review_fixes.sql). How the report reaches
responders is in [responders and Slack](responders-and-slack.md); how the proposal was reached is in
[lead loop, context and subagents](lead-loop-context-and-subagents.md).

## The problem

An investigation produces a story: "D-88 went out, checkout broke, so D-88 broke checkout." The story is plausible
because the evidence for it is real: the deploy happened, on the alerting service, minutes before the alert. In
`red-herring-deploy` that is the bait. Checkout's errors began at about T-8 min and the deploy D-88 went out at T-5
min, three minutes *after* the errors began. The real cause is two hops away: inventory's reconcile batch, moved into
business hours by C-402, holds the `orders-db` connections, so orders fails and checkout with it. The opposite trap is
in `checkout-leak-deploy`: the cause, D-95, went out 25 minutes before the onset, and a later, unrelated deploy is the
most recent change.

Three things make the lead a poor judge of its own story:
- **It wrote the story.** Its context holds every turn that led it there, so a second look from the same context reads
  the same evidence the same way.
- **"Most recent change" is a strong prior.** A model reading a change list sorted by time is drawn to the top entry,
  whatever the metrics say about when the errors began.
- **Ordering is arithmetic, not judgment.** Whether a change went out before the symptom is a comparison of two
  timestamps. A model can get it wrong; code can't.

And responders act on the label. A LIKELY that turns out wrong sends people to roll back the wrong change during an
outage, so the label has to mean something checkable, not the model's confidence:

| Label | Meaning | Decided by |
|---|---|---|
| LIKELY | Verified: the model verifier supported it; if it names a change, the timeline passed too (the change went out no more than a minute after the measured onset). A proposal naming no change needs only the model's SUPPORTED | `VerifierLoop.reported` and a database CHECK |
| SUSPECTED | A proposal that wasn't verified (the verifier is off, or couldn't confirm it, or the timeline couldn't tell) | `concludeAndVerify` |
| UNRESOLVED | No cause survived (every proposal contradicted, or the lead ended without one) | `concludeAndVerify`, `investigate` |
| INCOMPLETE | Stopped at a hard limit; what was found before it | The workflow's hard-limit path |

## The design

### The order of checks

```mermaid
flowchart TD
  C["lead calls conclude<br/>(proposal saved)"] --> N{"names a change?"}
  N -- no --> V{"verifier on?"}
  N -- yes --> T["TimelineCheck<br/>(code, verdict row saved)"]
  T -- CONTRADICTED --> R{"verify rounds left?"}
  R -- yes --> L["back to the lead:<br/>keep investigating"]
  R -- no --> U["UNRESOLVED"]
  T -- "SUPPORTED or UNRESOLVED" --> V
  V -- no --> S["SUSPECTED"]
  V -- yes --> M["model verifier<br/>(clean context, bounded)"]
  M --> P{"VerifierLoop.reported"}
  P -- SUPPORTED --> LK["LIKELY"]
  P -- "UNRESOLVED (model or timeline)" --> S
  P -- CONTRADICTED --> R
```

The timeline runs first because it is free (no model call) and certain about what it checks. A proposal it
contradicts never reaches the model verifier, so the verifier's budget and steps go to proposals that could be true.

### TimelineCheck: onset measured, not asked for

[`TimelineCheck`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/verify/TimelineCheck.java) is
pure: no framework, no I/O. It answers one question: could this change have started these errors?

**Onset** (`onset(samples)`) is measured in the metric the alert fired on, read by `VerifyActivitiesImpl.timeline`
over the 90 minutes before the alert (`ONSET_WINDOW`). The metric comes from `alerts.metric` (added in
[`V17__integration.sql`](../../src/main/resources/db/migration/V17__integration.sql)); an alert that names none falls
back to the service's `http_error_ratio`. It has to be the alert's own metric: notifications alerts on email failures
and has no error ratio at all (the reason given in `ScenarioOnsetTest`).
- At least six samples (`SUSTAINED * 2`), or there is no onset.
- Baseline: the lower quartile of the window's values, so the incident's samples usually don't drag the baseline up.
  It is a heuristic: when the incident fills most of the 90-minute window (a slow climb, or an onset long before the
  alert), its samples reach the lower quartile, the baseline and the threshold rise, and the onset can be missed
  (UNRESOLVED) or measured late.
- Threshold: three times the baseline, plus 0.001 so a zero baseline still needs a real rise.
- Onset: the first sample of the first run of three (`SUSTAINED`) in a row above the threshold. A single spike isn't
  an onset.

**The check** (`check(changeId, changeAt, onset)`):

| Situation | Verdict | Reason (as saved) |
|---|---|---|
| The change history has no such change | CONTRADICTED | "the change history has no change X" |
| No sustained departure found | UNRESOLVED | "the timeline couldn't be checked: ..." |
| The change went out more than `TOLERANCE` (1 min) after onset | CONTRADICTED | "X went out at ..., N min after the errors began (...): it can't have started them" |
| Otherwise | SUPPORTED | "X went out at ..., by the time the errors began (...): it could have started them" |

The minute of tolerance absorbs clock skew between systems and the time a rollout takes to reach traffic. SUPPORTED
here is necessary, not sufficient: a change that came first *could* have caused the errors. That is why a timeline
SUPPORTED never makes LIKELY on its own.

**Which changes exist.** The activity looks the change up in the whole change history as of the realm's clock:
`src.changes(null, Instant.EPOCH, realm.asOf(clock.now()))`. A replay's realm stops at its cutoff, so a change made
after it (a revert, a fix) doesn't exist for the check, and a live investigation sees up to now. An old change is
still a change: before a review fix the lookup window was the alert minus seven days to plus one hour, so a cause
older than a week read as "no such change" and was CONTRADICTED.

### A verdict row for every outcome

`VerifyActivitiesImpl.timeline` writes what it decided, whatever it decided:

- **No change named** (an EXTERNAL or RESOURCE_EXHAUSTION proposal, say): it returns null and writes nothing. There
  is no ordering to check.
- **No such change** (the change history, read first, doesn't hold it): CONTRADICTED, decided before any metric is
  read, so metrics being down can't soften it. The evidence row (source `changes`) says "X is not in the change
  history".
- **A source is down** (`SourceUnavailableException` from the change source, or from metrics for a change that
  exists): an UNRESOLVED `TIMELINE` verdict with the source's message as the reason ("the timeline couldn't be
  checked: metrics is not answering") and no evidence, since nothing was read.
- **Otherwise:** the measurement is saved first as an evidence row by author `harness`, tool `timeline_check`, with a
  headline built by code ("checkout-api http_error_ratio left its baseline at T-8 min (...); D-88 went out at T-5 min
  (...)") and the baseline, threshold and run length in the body. Then the verdict, citing that evidence through
  `verdict_evidence`.

Each check is saved once. Since V18, `verdicts` is unique on `(investigation_id, proposal_seq, checked_by)`, and
`save` inserts with `on conflict do nothing`, then reads the row back. A retried activity finds the verdict and the
evidence (its call key `harness/timeline/p<seq>`) that its first attempt saved; a second `give_verdict` in the same turn
gets the first verdict back. A proposal therefore holds at most one `TIMELINE` and one `MODEL` verdict, and they can
agree (both SUPPORTED) without colliding, which the V1 key on `(investigation_id, proposal_seq, verdict)` didn't allow.

### The model verifier: a clean context with read tools

`VerifierLoop.ask` runs in workflow code, one model step per `InvestigationActivities.step` activity, the same
[`AgentStep`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/AgentStep.java) every
loop uses (reply saved before any tool runs).

- **Its own author per proposal.** `openVerifier` names the author `verifier-p<seq>` and writes its opening turn: the
  alert time, the proposal (kind, service, change, statement, what the lead says is still unresolved) and the body of
  each piece of evidence it cites, cut at 1,500 characters. `ContextAssembler` renders only that author's turns, so the
  verifier sees none of the lead's reasoning, and a second proposal gets a fresh verifier.
- **Its own prompt.** [`verifier.md`](../../src/main/resources/prompts/verifier.md) tells it to try to refute the
  proposal: does the timeline fit, does the symptom match what the change did, is there a better explanation in the
  same window? And never to give SUPPORTED on an experiment alone.
- **Its tools.** [`ToolGate`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/ToolGate.java)
  gives `VERIFIER` the same nine read tools as the lead, and
  [`ControlTools`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/ControlTools.java)
  adds `run_experiment` and `give_verdict` (verdict from an enum, a reason, evidence ids). Nothing it holds writes.
- **Its model.** The `verifier` role: Claude Haiku 5.5 with thinking at medium effort in the `mixed` profile, the 4B in
  `all-local` ([`application.yaml`](../../src/main/resources/application.yaml)). It charges the investigation's one
  budget row like every other role.
- **Bounded, and ends in a verdict unless the hard limit cancels it.** At most `max-sub-steps` (8) steps; malformed
  or empty replies and invalid calls count toward the repair limit (3 in a row). Every way out of `ask` itself saves
  a `MODEL` verdict: `give_verdict` saves the model's; running out of steps, repairs, budget or context, a model that
  is down, or a reply with no tool call each save UNRESOLVED with the reason (`noVerdict`). The exception is the
  hard limit: cancelling the work's scope cancels the step or experiment in flight (`experiment` rethrows the
  cancel), so `ask` exits with no `MODEL` verdict and the investigation ends INCOMPLETE (see the races table).
- **Its citations are checked.** `giveVerdict` parses the call with `CallArgs`, and `args.evidence` refuses an id that
  isn't this investigation's before anything is saved; the composite foreign key on `verdict_evidence` refuses it
  again at the database.

### The sandbox experiment

`run_experiment{change_id, scenario}` replays an incident's captured request against the code before and after a
change. It shows how a change *could* fail; only the incident's telemetry shows that it *did*.

```mermaid
sequenceDiagram
  participant VL as VerifierLoop (workflow)
  participant SB as SandboxActivitiesImpl (queue sandbox)
  participant SRC as Sources (READ, as of the realm)
  participant D as DockerSandbox
  participant EV as evidence
  VL->>SB: run_experiment C-311 payments-latency
  SB->>SRC: change C-311, ref commerce-backend@4be1a7c
  SB->>SRC: commit diff, parent 91d03f2, files at both revisions
  SB->>SB: experiments/payments-latency/run.sh at both?
  SB->>D: run at 91d03f2 (fresh container, no network)
  D-->>SB: RESULT 200 OK in N ms
  SB->>D: run at 4be1a7c (fresh container, no network)
  D-->>SB: RESULT TIMEOUT at N ms (timeout-ms 250)
  SB->>EV: one row, headline built from both RESULT lines
  SB-->>VL: headline, body, saved as ev-N
```

**What runs.** `SandboxActivitiesImpl.run` resolves the change through the realm's sources with the READ credential:
its `ref` (`repo@sha`), the commit's parent, and the repository's files at both revisions. The scenario must be a
script the repository holds at *both* revisions, `experiments/<scenario>/run.sh`; otherwise the call is INVALID and
the model is told which experiments exist. The harness runs the repository's own reproducer, never code the model
wrote. In `checkout-timeout`, `experiments/payments-latency` replays a captured `POST /v2/authorize` against a
loopback stub of payments that answers as slowly as the capture did (420 ms). Only `checkout-timeout` and
`orders-npe-deploy` ship a reproducer; on any other scenario the experiment is INVALID and the verifier judges from
telemetry.

**How it runs.** [`DockerSandbox`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sandbox/DockerSandbox.java)
builds the whole policy as one `docker run` command, so it can be read on screen:

| Flag | What it removes |
|---|---|
| `--network none` | DNS and every socket out (the reproducer's real-payments probe prints `egress: blocked`) |
| `--read-only`, `--tmpfs /tmp:...,size=64m` | Writes anywhere but an in-memory `/tmp` |
| `--cap-drop ALL`, `--security-opt no-new-privileges`, `--user 65534` | Root, capabilities, privilege gain |
| `--pids-limit 128`, `--memory 512m`, `--memory-swap 512m`, `--cpus 1` | Fork bombs and resource exhaustion |
| `--mount type=bind,...,readonly` | Changes to the checkout (written to a fresh temp dir, deleted after) |
| `--pull never` | Downloads at run time (no image: "couldn't run", never "the code failed") |
| `--rm`, then `docker rm --force` in `finally` | Containers that outlive the run |

The limit is 60 s (`agent.sandbox.time-limit`). At the limit the JVM runs `docker kill` (killing only the CLI would
leave the container running), and `timeout -s KILL <limit + 5>` inside the container is the backstop if the JVM dies
first. Output is capped at 16 KiB. Exit 125 (Docker itself failed) and a missing image or Docker are "not run".

**The evidence.** Both runs become one evidence row: source `sandbox`, the verifier's author, the call key
`<author>/<call id>` (a retried activity gets the first row back), the query (`change_id`, `scenario`, `repo`,
`before`, `after`), and a headline built by code from each run's last `RESULT` line: "run_experiment C-311
payments-latency: before 200 OK in N ms; after TIMEOUT at N ms (timeout-ms 250)". The body labels the output as data
from the experiment, not instructions. A run that couldn't happen is saved flagged unavailable and returned as
UNAVAILABLE.

**Its own task queue.** The stub in `VerifierLoop` sends the activity to queue `sandbox`
(`SandboxActivities.TASK_QUEUE`), whose worker is the only one with Docker
([`Workers`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/temporal/Workers.java),
`agent.sandbox.worker-enabled`). Schedule-to-start 30 s, so with no sandbox worker the call fails fast instead of
waiting; start-to-close 3 minutes (two runs of up to 60 s each); two attempts, the second only for a lost worker. A
failure that isn't a cancellation returns an ERROR result, "The sandbox couldn't run the experiment; judge from
telemetry", and the verifier carries on.

### How the label is decided

**In workflow code.** `VerifierLoop.verify` returns the timeline's verdict at once if it is CONTRADICTED. Otherwise,
with the verifier on, it returns `reported(timeline, ask(...))`; with it off, null.

```java
static Verdict reported(Verdict timeline, Verdict model) {
    boolean timelinePassed = timeline == null || timeline.verdict() == VerdictKind.SUPPORTED;
    return model.verdict() == VerdictKind.SUPPORTED && !timelinePassed ? timeline : model;
}
```

| Timeline | Model says | Report goes by | Label |
|---|---|---|---|
| no change named (null) | SUPPORTED | the model's | LIKELY |
| SUPPORTED | SUPPORTED | the model's | LIKELY |
| UNRESOLVED (source down, no onset) | SUPPORTED | **the timeline's** UNRESOLVED, with its reason | SUSPECTED |
| any that passed or couldn't tell | UNRESOLVED | the model's | SUSPECTED |
| any that passed or couldn't tell | CONTRADICTED | the model's | back to the lead, or UNRESOLVED |
| CONTRADICTED | (not asked) | the timeline's | back to the lead, or UNRESOLVED |

`InvestigationWorkflowImpl.concludeAndVerify` maps the verdict to the end of the lead loop: SUPPORTED is LIKELY,
UNRESOLVED is SUSPECTED, null is SUSPECTED ("Not verified: this version runs without the verifier."). CONTRADICTED goes
back to the lead as the `conclude` call's result, with the reason and evidence and "The proposal is rejected: keep
investigating and conclude again.", until `++verifyRounds >= max-verify-rounds` (2): then the investigation ends
UNRESOLVED with no proposal, "Every proposed cause was contradicted; the last: ...". So the lead gets one more try
after a contradiction.

**In the report's first line.** `ReportLabel.line()` is `*Report: LIKELY cause (verified by an independent check)*`
and so on: code writes it, above anything a model wrote (see [responders and Slack](responders-and-slack.md#the-report)).

**In the database.** The `reports` row names the proposal and the verdict it goes by, and the schema refuses a LIKELY
without the model's SUPPORTED:

```sql
-- reports, after V18
foreign key (investigation_id, proposal_seq, checked_by, verdict)
    references verdicts (investigation_id, proposal_seq, checked_by, verdict),
check (label <> 'LIKELY' or (proposal_seq is not null and checked_by is not null
                             and verdict is not null and checked_by = 'MODEL'
                             and verdict = 'SUPPORTED'))
```

The foreign key says the verdict exists; the CHECK says it is the model's SUPPORTED. A composite foreign key with a
null column isn't checked, which is why the CHECK also requires every column. `NotifyActivitiesImpl.saveReport` writes
the row from the workflow's `ReportInput`, so even a bug in the workflow's mapping can't store a LIKELY the verifier
didn't give. The timeline half of the rule (a named change must have passed) is enforced in code by `reported`, not by
the schema; see [known limits](#known-limits-and-the-production-gap).

### A red herring, end to end

C9's scripted run of `red-herring-deploy`, which the live lead also handled (it ruled D-88 out itself):

```mermaid
sequenceDiagram
  participant L as Lead (model)
  participant W as Investigation workflow
  participant TC as Timeline check (activity)
  participant V as Verifier (model, clean context)
  participant DB as verdicts, reports
  L->>W: conclude DEPLOY checkout-api D-88 (proposal 1)
  W->>TC: timeline(proposal 1)
  TC->>DB: evidence timeline_check, onset T-8, D-88 at T-5
  TC->>DB: TIMELINE CONTRADICTED
  W-->>L: CONTRADICTED, rejected, keep investigating
  Note over V: never asked about D-88
  L->>W: conclude CONFIG_CHANGE inventory C-402 (proposal 2)
  W->>TC: timeline(proposal 2)
  TC->>DB: TIMELINE SUPPORTED (C-402 came first)
  W->>V: proposal 2 and its evidence only
  V->>DB: MODEL SUPPORTED
  W->>DB: report LIKELY, proposal 2, MODEL SUPPORTED
```

### The verifier off: never LIKELY

Whether the verifier runs is part of the investigation's version, frozen at intake
([`InvestigationVersion`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationVersion.java):
`mixed+verifier` or `mixed`), so the evals can run both on the same cases. With it off, the timeline still runs and
can still contradict the bait; what changes is that nothing can be LIKELY. `verify` returns null, the workflow says
SUSPECTED, and no `MODEL` verdict exists for the CHECK to accept.

### The review fix that closed "fails open"

The first build saved a timeline verdict only when it contradicted. `TimelineCheck.Result` was `(decided, reason)`, and
the activity returned null both when the timeline passed and when it *couldn't tell* (no onset, or a source down).
Null meant "go ask the model", and the model's SUPPORTED made the report LIKELY. So with metrics down, a proposal
whose ordering nobody had checked could be labelled verified: the check failed open.

Commit `bd0b43b` with [`V18__review_fixes.sql`](../../src/main/resources/db/migration/V18__review_fixes.sql) changed
three things:
- `TimelineCheck.Result` carries a verdict, and every outcome is saved, UNRESOLVED with "the timeline couldn't be
  checked: ..." included;
- `VerifierLoop.reported` lets the model's SUPPORTED stand only on a timeline that passed, so an unchecked timeline
  caps the report at SUSPECTED and the report says why;
- `verdicts` became one per check (`checked_by` in the keys of `verdicts`, `verdict_evidence` and the report's foreign
  key), with the CHECK requiring `checked_by = 'MODEL'`. The migration keeps the first of any duplicate `MODEL`
  verdicts (two `give_verdict` calls in one turn used to leave two rows).

The same review widened the change lookup to the whole history as of the realm's clock. A later review comment asked
for the CHECK to re-validate LIKELY reports against `TIMELINE` verdicts in V18; it was declined because before V18 no
`TIMELINE` verdict could be SUPPORTED, so no stored LIKELY report could have cited one.

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| A change that went out more than a minute after the measured onset is never the reported cause | `TimelineCheck.check` (CONTRADICTED beyond `TOLERANCE`, 1 min); `verify` returns it before the model is asked |
| A change that doesn't exist (as of the realm's clock) is never the cause, even with metrics down | `timeline` decides "no such change" from the change history before it reads any metric; `check` with `changeAt == null`; the lookup reads the whole history up to `realm.asOf` |
| Onset is measured from data, not asked of a model | `TimelineCheck.onset` over the alert's own metric |
| Every timeline outcome on a named change is on record | `VerifyActivitiesImpl.timeline` saves SUPPORTED, CONTRADICTED and UNRESOLVED (source down included) |
| One verdict per check, whatever retries | `unique (investigation_id, proposal_seq, checked_by)`, `on conflict do nothing`, read back |
| A verdict cites only this investigation's evidence | `args.evidence`; `verdict_evidence`'s composite foreign key on `evidence` |
| The verifier doesn't inherit the lead's reasoning | A new author per proposal; `openVerifier` writes only the proposal and its evidence |
| The verifier always ends, with a verdict unless the hard limit cancels it | Step, repair and budget bounds in `ask`; every exit of `ask` saves a `MODEL` verdict; a hard-limit cancellation exits without one (INCOMPLETE) |
| An experiment runs the repo's own code, isolated, with nothing kept | `SandboxActivitiesImpl` (both revisions must hold the script); `DockerSandbox` flags; queue `sandbox` |
| LIKELY needs the model's SUPPORTED | The `reports` CHECK and foreign key |
| LIKELY on a named change needs a timeline that passed | `VerifierLoop.reported` (code) |
| A version without the verifier never says LIKELY | `verify` returns null; no `MODEL` verdict for the CHECK |
| No model writes the label line | `ReportLabel.line()` first in `ResponderText.report` |

## Races and failure cases

| Scenario | What happens | Why it's safe |
|---|---|---|
| The timeline activity is retried after saving | The saved verdict and evidence are returned | `saved(...)` first; evidence call key `harness/timeline/p<seq>` |
| Metrics or changes are down during the check | TIMELINE UNRESOLVED with the reason; the verifier still runs; at best SUSPECTED. Except a change that isn't in the history: with changes answering, it is CONTRADICTED whether metrics answer or not | `reported` keeps the timeline's UNRESOLVED over the model's SUPPORTED; the missing change is decided before the metrics read |
| The alert's metric shows no sustained rise | UNRESOLVED "the symptom's metric shows no sustained departure" | Same as above |
| The lead names a change that never happened | CONTRADICTED "the change history has no change X", with evidence from the change history only | `timeline` (before any metrics read) and `check`; hardening `MissingChangeTest` |
| Two `give_verdict` calls in one turn | The first is kept; both calls get it back | The unique key and `save`'s read-back |
| The verifier answers in prose, loops or keeps failing | UNRESOLVED `MODEL` verdict with the reason: SUSPECTED | `noVerdict` on every exit of `ask` |
| The verifier's reservation is refused (budget) | UNRESOLVED "The verifier stopped: ...": SUSPECTED, not INCOMPLETE | `ask` treats BUDGET as no verdict; the demo's $0.003 attempt did this |
| No sandbox worker polls queue `sandbox` | Fails at schedule-to-start (30 s); "judge from telemetry" | `VerifierLoop.experiment` catches the failure |
| No Docker or no image | Evidence flagged unavailable, UNAVAILABLE result | `DockerSandbox.unavailable`; `ran()` false |
| The experiment hangs | Killed at 60 s; the headline says "killed at the sandbox's time limit" | `docker kill`; `timeout -s KILL` inside as backstop |
| A worker dies during the experiment | Retried once; the containers run again, no second evidence row | Call key on the evidence row |
| The hard limit fires while verifying | Budget closed, scope cancelled (the experiment rethrows the cancel), INCOMPLETE with no proposal | `End.hard` carries no proposal; see [intake and the durable run](intake-and-the-durable-run.md) |
| Every proposal contradicted | UNRESOLVED after `max-verify-rounds` (2) | `concludeAndVerify` |

## Tests that prove it

| Test | Shows |
|---|---|
| C9 [`aDeployAfterTheErrorsBeganIsNeverReportedAsTheCause`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/VerificationTest.java) | `red-herring-deploy`: the lead concludes D-88, the timeline CONTRADICTS it with harness evidence `timeline_check`, the lead gets the reason, concludes C-402; verdicts are exactly TIMELINE CONTRADICTED (1), TIMELINE SUPPORTED (2), MODEL SUPPORTED (2); the verifier was asked once, never about D-88; the report is LIKELY and starts with the label line and `*Cause:* CONFIG_CHANGE on inventory (C-402)` |
| C10 [`anUnverifiedCauseIsReportedAsSuspected`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/VerificationTest.java) | Three runs of `checkout-timeout`: the verifier says UNRESOLVED (SUSPECTED); metrics down, so TIMELINE UNRESOLVED beside MODEL SUPPORTED (SUSPECTED, "the timeline couldn't be checked: metrics is not answering"); the verifier off (SUSPECTED, no verdict, the verifier never called). For all three, `update reports set label = 'LIKELY'` fails at the database |
| C11 [`theExperimentReproducesTheTimeoutInsideTheSandbox`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/sandbox/ExperimentTest.java) | Before C-311 200 OK, after it TIMEOUT at 250 ms; both runs printed `egress: blocked (Network unreachable)`; no container left with the investigation's label; an unknown scenario is INVALID with the list, and nothing more is saved. Skipped when the image isn't present |
| [`ScenarioOnsetTest`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/verify/ScenarioOnsetTest.java) | Every scenario's alert metric shows an onset before the alert; every expected change passes the timeline; D-88 is CONTRADICTED; D-95 (25 min before) is SUPPORTED |
| [`RecordedOncePerCallTest`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/RecordedOncePerCallTest.java) | A retried `conclude` saves one proposal, so one proposal is verified |
| [`MissingChangeTest`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/MissingChangeTest.java) | With metrics down, a cited change that isn't in the history (C-999) is TIMELINE CONTRADICTED with `changes` evidence "C-999 is not in the change history"; a change that exists (C-311) is UNRESOLVED |

## Measured

From the module README's [observed run notes](../../README.md#observed-run-notes): all runs 2026-12-14 on an Apple
M1 Pro (32 GB), Ollama 0.40.22; Claude Haiku 5.5 (`claude-haiku-5-5`) as lead and verifier in `mixed`, `qwen3.5:4b`
(thinking off) for the other roles and every role in `all-local`. Ollama costs are shadow prices at Haiku's rates.

**The demo (`demo.sh`, mixed).**
- `checkout`: LIKELY CONFIG_CHANGE C-311 on checkout-api (correct), timeline SUPPORTED and model SUPPORTED.
- `herring`: the lead ruled out D-88 itself (errors at T-8, the deploy at T-5) but settled on orders-db rather than
  the batch that held it; the verifier said UNRESOLVED, so the report said SUSPECTED. The label did its job on a
  partial answer.
- `limit`: an earlier attempt at $0.003 let Haiku conclude, then the verifier's worst-case reservation was refused:
  SUSPECTED, not the INCOMPLETE the step meant to show. The step now uses $0.0020.
- liveTest (after per-role budgets): LIKELY C-311, verifier SUPPORTED, 5 model calls (lead 2, verifier 2, summarizer
  1), $0.0045, ~40 s.

**Verifier on vs off** ([replay evals](../../README.md#replay-evals), 3 trials per case, 5 cases per split, frozen
snapshots at T+10 min, runs `run-cbff8059` and `run-2eadb94f`; Wilson 95 % intervals):

| version | split | recall | precision (LIKELY) | report p50 | cost / inv | calls / inv |
|---|---|---|---|---|---|---|
| `mixed+verifier` | TUNING | 11/15 = 0.73 [0.48, 0.89] | 10/13 = 0.77 | 23.7 s | $0.0046 | 9.3 |
| `mixed` | TUNING | 10/15 = 0.67 [0.42, 0.85] | – | 14.5 s | $0.0019 | 5.3 |
| `mixed+verifier` | HELD_OUT | 10/12 = 0.83 [0.55, 0.95] | 9/11 = 0.82 | 27.1 s | $0.0042 | 9.6 |
| `mixed` | HELD_OUT | 10/12 = 0.83 [0.55, 0.95] | – | 15.5 s | $0.0020 | 5.6 |

- **The verifier buys the label, not the hits.** Recall is the same within noise (no verifier minus verifier: -0.07
  [-0.36, +0.24] TUNING, +0.00 [-0.31, +0.31] HELD_OUT). Without it, an investigation takes about 60 % of the time
  and less than half the cost, and nothing is ever LIKELY.
- **LIKELY was right 19 of 24 times** with the verifier (10/13 + 9/11), and the unresolvable `blip-logs-down` was
  never labelled LIKELY: Haiku named a cause in all three trials, and the verifier kept each at SUSPECTED. With the 4B
  as lead and verifier, LIKELY was right 6 of 8.
- **The cost of the label:** about 10 s and $0.002 per incident. Whether that is worth paying depends on whether
  responders act on LIKELY differently from SUSPECTED, which is a question for the people on call, not the harness.

**Most wrong LIKELY labels are one taxonomy disagreement.** All five wrong LIKELY labels named the right service with
the wrong kind. `payments-provider` (a payment provider's outage) was named DEPENDENCY_FAILURE on payments in every
Haiku run and supported by the verifier three times; the case expects EXTERNAL. `orders-db-disk` accounts for the other
two. Neither expected cause is a change, so unless a proposal named one, the timeline had nothing to check and the
model verifier's judgment was the whole check. The fix belongs in the `cause_kind` descriptions or the case (which kind
a third party's outage is), not in the verifier. The red herring shows the same ambiguity: one verified run named
`JOB inventory C-402`, the right change under the kind of what it changed (a batch job's schedule), and was graded
partial. The bait D-88 was never named in any version; C-402 was named in 2 of 3 verified runs, 1 of 3 unverified,
0 of 3 all-local.

## Known limits and the production gap

- **The timeline checks order, at one service.** Onset is measured on the alerting service's metric. A cause on a
  dependency is checked against when *checkout* broke, which is the question responders care about, but a dependency
  whose own symptom began earlier isn't checked separately.
- **The onset rule is a heuristic.** Lower quartile times three, three samples in a row, a 90-minute window, at least
  six samples. A slow burn (a leak) or an incident that began more than 90 minutes before its alert may show no onset,
  which caps the report at SUSPECTED rather than producing a wrong one.
- **No change named, no timeline.** EXTERNAL, DEPENDENCY_FAILURE and RESOURCE_EXHAUSTION proposals usually name no
  change, so the model verifier alone decides LIKELY, as the wrong labels above show.
- **The timeline rule lives in code.** The database refuses LIKELY without the model's SUPPORTED, but "and the timeline
  passed for a named change" is `VerifierLoop.reported`. A production schema could carry the timeline verdict on the
  report too and add it to the CHECK.
- **Independent context, same model.** In `mixed` the lead and verifier are both Haiku 5.5; the independence is of
  context and instructions, not of model. A different model family for the verifier would also catch shared blind
  spots (the [evals module](../../../../core-concepts/evals/) judges with another family for that reason).
- **An experiment shows possibility.** It replays one captured request; only two scenarios ship a reproducer at all.
  The prompt says never SUPPORTED on an experiment alone, but that is a prompt, not a check.
- **Laptop stand-in for the sandbox:** hardened Docker (runc) shares the host kernel, and the `sandbox` worker runs in
  the app's JVM. Production runs experiments in a microVM (Firecracker) or gVisor, on hosts of their own behind the
  same task queue. The image must be pulled in advance (`--pull never`).

Built in more depth in [agents-and-harnesses](../../../../core-concepts/agents-and-harnesses/) (the hardened sandbox, a
verifier on its own queue with hidden cases) and [support-agent](../../../support-agent/docs/deep-dives/policy-search-and-judge.md)
(a clean-slate judge on a bounded packet). Further reading: Docker,
[`docker container run`](https://docs.docker.com/reference/cli/docker/container/run/) (network, read-only, capability
and resource options); Temporal, [Task Queues](https://docs.temporal.io/task-queue) (routing an activity to the only
workers that can run it).
