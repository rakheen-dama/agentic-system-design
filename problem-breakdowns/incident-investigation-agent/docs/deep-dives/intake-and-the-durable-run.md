# Deep dive: intake and the durable run

Components 1 (intake + correlation), 3 (investigation workflow + limits) and 4 (metered gateway). An alert must open
exactly one investigation however often the monitoring system retries it, a related alert must join the open one, and
"202 Accepted" must mean the investigation is saved *and* running. Once running, the investigation must survive a dying
worker without repeating finished work, must never spend past its budget, and must always end, with a report, even
when the model hangs. Code:
[`IntakeController`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/IntakeController.java),
[`AlertSignature`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/AlertSignature.java),
[`WebhookSecret`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/WebhookSecret.java),
[`Intake`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/Intake.java),
[`AlertCorrelator`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/AlertCorrelator.java),
[`Investigations`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Investigations.java),
[`InvestigationWorkflowImpl`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationWorkflowImpl.java),
[`InvestigationLimits`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationLimits.java),
[`InvestigationActivitiesImpl`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationActivitiesImpl.java),
[`ModelGateway`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/ModelGateway.java),
[`BudgetLedger`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/BudgetLedger.java),
[`ModelException`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/ModelException.java),
[`ActivityStubs`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/temporal/ActivityStubs.java),
[`Heartbeats`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/temporal/Heartbeats.java), and
the tables in [`V1__schema.sql`](../../src/main/resources/db/migration/V1__schema.sql) (`alerts`, `investigations`,
`budgets`, `model_calls`). What the lead does inside the workflow is in
[lead loop, context and subagents](lead-loop-context-and-subagents.md); the whole system is in
[the system design](../system-design.md).

## The problem

A webhook sender retries until it sees a 2xx, so the same alert can arrive twice. A failing checkout makes payments
alert a minute later: that is one incident, not two. And once an investigation runs, the things that go wrong are the
usual ones of a long job with a paid dependency in the loop:

| What happens | Without care | What it costs |
|---|---|---|
| The sender retries an alert whose 202 it never saw | A second investigation | Double the spend, two threads in Slack telling responders different things |
| Two related alerts arrive in the same millisecond | Each sees no open investigation, both open one | The same |
| The app saves the alert, then crashes before starting the work | 202 sent, nothing runs | Responders wait for a report that never comes |
| The worker dies mid model call | The step restarts from scratch, or the run is lost | Repeated tool calls, a duplicated finding, a lost investigation |
| Three subagents reserve at once with $0.01 left | All three send | Spend past the cap |
| The provider took the request, then the reply was lost | The retry is charged $0 | The budget under-counts what was billed |
| The model hangs, or loops | The run never ends | No report, unbounded cost |

The lesson's answer is to make each of these a structural property: a primary key, a lock, a workflow engine's
history, a conditional UPDATE, a durable timer. None depends on the model behaving.

## The design

### The signed webhook

`POST /webhooks/alerts` takes the body as `byte[]` and checks `X-Alert-Signature` before anything is parsed
(`IntakeController.receive`). The signature is `sha256=<hex HMAC-SHA256 of the raw body>`;
`AlertSignature.verify` recomputes it over the exact bytes received (never a re-serialised object, which could differ
in whitespace or key order) and compares with `MessageDigest.isEqual`, a constant-time comparison, so the time taken
says nothing about how many leading bytes matched. A missing header, a wrong prefix or a mismatch is 401.

Only then is the JSON read (400 if it isn't JSON, or a field is missing), and two fields that end up in a Slack
message are checked: `service` must be a catalog id (`Catalog.allIds()`), and `source_url` a plain https URL
(`https://[^\s<>|]{1,500}`), so it can't carry Slack markup. The key is `ALERT_WEBHOOK_SECRET`, or 32 random bytes per
start when it is blank (`WebhookSecret`); the class has no getter, and its `toString` prints `****`.

### One investigation per alert, and 202 only after the start

[`Intake.receive`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/Intake.java) does two
things in order: a transaction that decides and saves, then the Temporal call. The 202 is returned only after both.

```mermaid
sequenceDiagram
  participant M as Monitoring
  participant C as IntakeController
  participant I as Intake
  participant DB as Postgres
  participant T as Temporal
  M->>C: POST /webhooks/alerts (signed)
  C->>C: HMAC over raw bytes, constant time
  C->>I: receive(alert, body)
  I->>DB: BEGIN, pg_advisory_xact_lock(hashtext('intake'))
  I->>DB: alert id seen? correlate? insert investigation + budget + alert
  I->>DB: COMMIT
  I->>T: start workflow id = inv-N (if still QUEUED)
  I->>T: or signal alertAttached (if it joined)
  I-->>C: Accepted(inv-N)
  C-->>M: 202 with investigation_id
```

Inside the transaction:
- **The alert's primary key is the dedupe.** `alerts.alert_id` is `primary key`; `investigationOf(alertId)` finds a
  retried alert's row and returns its investigation, `created: false`.
- **A new incident** gets `inv-<nextval('investigation_seq')>`, an `investigations` row (QUEUED, the realm, the
  version `profile+flags` frozen from the gateway's profile and the verifier flag) and its `budgets` row
  (`BudgetLedger.open`, `on conflict do nothing`; the cap is `agent.limits.budget-usd`, or a demo alert's own cap from
  `DemoBudgets`). The investigation and its first alert name each other, so the foreign key
  `investigations_primary_alert` is `deferrable initially deferred`: it is checked at commit.

After the commit, `stillQueued(id)` decides whether to call `Investigations.start`. The workflow id *is* the
investigation id, started with `WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING` (a running one is used as it is) and
`WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE` (a closed one is never started again; `WorkflowExecutionAlreadyStarted`
is swallowed). If the Temporal call throws, the controller answers 5xx, the sender retries, and the retry finds the
row still QUEUED and starts it again. Once the workflow's first activity (`prepare`) has run, the status is
INVESTIGATING, and a retry doesn't start anything.

Why not dedupe on the workflow id alone: the Temporal dev server keeps a closed workflow 24 h, and a cluster's
retention is configurable. The row in Postgres is the dedupe; the conflict policies only make the start safe to repeat.

### Correlation

[`AlertCorrelator.match`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/AlertCorrelator.java)
is pure. `Intake.candidates` loads every investigation whose *primary* alert fired within the correlation window
(`agent.intake.correlation-window`, 15 min) either side, and the correlator keeps those that pass all four checks:

```mermaid
flowchart TD
  A["New alert: realm, service, triggered_at"] --> R{"Same realm?"}
  R -- no --> N["Open a new investigation"]
  R -- yes --> F{"Not finished?<br/>finished_at is null"}
  F -- no --> N
  F -- yes --> W{"Primary alert within 15 min,<br/>either side?"}
  W -- no --> N
  W -- yes --> G{"Same service, or one graph edge<br/>apart, either direction?"}
  G -- no --> N
  G -- yes --> J["Join the closest in time"]
```

The neighbours are one hop of `catalog_relationships`, both ways (`catalog.dependencies` targets plus
`catalog.dependents` sources), so a payments alert joins a checkout-api investigation (checkout-api CALLS payments) and
a notifications alert doesn't. The realm check keeps a replay from absorbing a live alert, and the finished check means
a reported investigation never takes on a new question.

**The lock.** `select 1 from pg_advisory_xact_lock(hashtext('intake'))` is the first statement of the transaction.
It is one lock for all of intake, released at commit. Without it, two related alerts arriving together would each read
"no open candidate" and each open an investigation; with it, the second waits, then sees the first's committed row.
It also makes the alert-id lookup and the insert one step for a retried alert racing its own first delivery.

**A joining alert whose investigation just finished.** The match is made under the lock, but the signal is sent after
the commit, and the investigation may report in between. A signal to a closed workflow throws
`WorkflowNotFoundException`, and `Intake.reassign` handles it:

```mermaid
sequenceDiagram
  participant I as Intake
  participant DB as Postgres
  participant T as Temporal
  I->>DB: (locked) match: join inv-7, insert alert -> inv-7, commit
  I->>T: signal inv-7 alertAttached
  T--xI: WorkflowNotFoundException (inv-7 reported meanwhile)
  I->>DB: (locked again) alert still points at inv-7?
  alt yes
    I->>DB: open inv-8 in inv-7's realm, alert as its primary
    I->>DB: update alerts set investigation_id = inv-8
  else a retry already moved it
    DB-->>I: its current investigation
  end
  I->>T: start inv-8
  I-->>I: 202 with inv-8
```

The reassignment runs under the same intake lock and checks the alert still points at the finished investigation, so
a retry that already moved it gets the moved one. The new investigation is started before the 202, like any other.

### One workflow per investigation

[`InvestigationWorkflowImpl.run`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationWorkflowImpl.java)
on queue `investigations`. Its state is its Temporal history, so any worker can carry it on. The start sequence:

1. **`prepare`** (an activity): `status = 'INVESTIGATING'` where it is still QUEUED, `started_at = coalesce(...)`, and
   the limits read from `agent.limits.*` and `agent.notifications.*` into `RunLimits`. Because the result is in the
   history, a config change reaches the next investigation, never one mid-run.
2. **The hard timer**: `startedAt = Workflow.currentTimeMillis()`, then `Workflow.newTimer(hardMillis)`. It starts
   before the head start and the initial assessment, so those count against the limit too.
3. **The update loop**, `Async.procedure(this::updateLoop)`, *outside* the cancellation scope.
4. **The work**, inside `Workflow.newCancellationScope`: the `headStart` activity, then `headStarted = true`, a wait
   until the update loop has posted the initial assessment (`assessed`), then the lead loop (`investigate()`).
5. `Promise.anyOf(lead, hardTimer)`: whichever comes first ends the run.

```mermaid
flowchart TD
  P["prepare: INVESTIGATING, limits frozen"] --> H["hard timer starts"]
  H --> U["update loop (outside the scope)"]
  H --> S["cancellation scope"]
  S --> HS["headStart activity"]
  HS --> A["wait: initial assessment posted"]
  A --> L["lead loop: steps, tools, leads, verifier"]
  L --> E{"lead ended, or timer fired?"}
  E -- "hard end" --> CB["closeBudget"]
  CB --> X["cancel the scope"]
  E -- "lead concluded" --> X
  X --> W["finished = true; wait for the update loop"]
  W --> R["report (no model) -> finalReport -> finish"]
```

**The update loop beside the work.** It waits for `headStarted || finished`; if the hard limit came first, the report
is the first message. Otherwise it posts the initial assessment (built by code, no model), sets `assessed` so the lead
can start, and then every `update-interval` (30 s) asks `maybeUpdate` whether the findings grew, with a heartbeat
message after `heartbeat` (3 min) of silence. It runs outside the scope so a cancellation never interrupts a post
halfway, and `run` waits for it (`updates.get()`) after setting `finished`, so an update in flight lands before the
report, never after. Posting once is covered in [responders and Slack](responders-and-slack.md).

**A related alert** reaches the workflow as the signal `alertAttached(alertId)`, kept in a `LinkedHashSet`, so a
signal re-sent by an intake retry counts once. The query `status()` reports `1 + attached.size()` alerts.

### Soft and hard limits

[`InvestigationLimits`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationLimits.java)
holds the rules; the workflow holds the clock and the timer.

| Limit | Trigger | What happens |
|---|---|---|
| Soft | `elapsed >= soft-time` (6 min) or `budgetUsed >= soft-budget-fraction` (0.8) | Before the next step, the lead gets `SOFT_NOTE` once ("stop opening new directions and conclude"); `delegate_leads` is refused from then on (`delegationRefusal`) |
| Hard: time | The durable timer, `hard-time` (8 min) from `startedAt` | `End.hard("the time limit of ... passed")` |
| Hard: money or calls | The lead's step returns `Stop.BUDGET`: the reservation was refused (cap, `max-model-calls` 60, or CLOSED) | `End.hard("the budget refused the next model call")` |
| Hard: model | `Stop.CONTEXT` (no fit even after compaction) or `Stop.MODEL_DOWN` (the gateway gave up) | `End.hard("the model could not continue")` |
| Hard: a step | An activity of the lead's loop failed after its retries | `End.hard("a step failed for good")` |

`budgetUsed` is `(spent + reserved) / cap` from the budget row, read after every step (`AgentStep.budgetUsed`), so
the soft limit sees what subagents and the summarizer spent too.

**Close the budget first, then cancel.** On a hard end, `run` calls `records.closeBudget` (`update budgets set status
= 'CLOSED'`) *before* `work.cancel()`. The order matters: a cancelled activity learns of the cancellation only at its
next heartbeat, and a gateway still inside its retry loop would otherwise reserve and send one more call. With the row
CLOSED, any reservation after that point fails, whoever makes it. Then the cancellation reaches the lead's step, its
tool activities, its child workflows and the verifier, all of which run inside the scope.

**The INCOMPLETE report needs no model.** `records.report` builds the text from saved rows only (the proposal if any,
the reason, `Findings.summary()`), and `NotifyActivitiesImpl.saveReport` skips the summarizer when the label is
INCOMPLETE. The budget is CLOSED anyway, so a model call there would be refused. `finish` sets the final status and
`finished_at`.

A hung call is stopped by the heartbeat: [`Heartbeats.beating`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/temporal/Heartbeats.java)
beats every 5 s from a virtual thread; when a beat throws (the activity was cancelled), it interrupts the work's
thread. The gateway catches the interruption as a `RuntimeException` and settles the reservation FAILED at its worst
case, because the request may have been sent.

### The metered gateway's reservation

Every model call of every role (lead, subagents, verifier, summarizer, notes job) goes through
[`ModelGateway.call`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/ModelGateway.java),
which picks the role's route from the investigation's frozen profile, checks the window, and reserves before sending.
The worst case is `PriceTable.worstCase`: every estimated input token at the dearer of the input and cache-write rates,
plus the whole reply room at the output rate.

[`BudgetLedger.reserve`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/BudgetLedger.java)
runs two transactions. The first charges any reservation of the same `call_key` still RESERVED (an attempt whose
worker died) as ABANDONED, at its reserved amount. The second is the reservation itself:

```sql
update budgets set reserved_usd = reserved_usd + :w, model_calls = model_calls + 1
where investigation_id = :i and status = 'OPEN'
  and spent_usd + reserved_usd + :w <= cap_usd
  and model_calls < max_model_calls
```

then, in the same transaction, `insert into model_calls (...) ... returning id`. If the UPDATE matched no row,
`BudgetExceededException` says why (CLOSED, MODEL_CALLS, MONEY). The row lock taken by the UPDATE serialises
concurrent reservers: three subagents reserving at once are checked one after another against the updated sums, so
they can't all take the last cent. The model-call count lives on the same row and is counted per attempt, every role
included, so `max-model-calls` bounds every send; `check (model_calls <= max_model_calls)` backs it in the schema.

The `model_calls` row *is* the reservation. It moves once, from RESERVED, by a conditional UPDATE (`where id = :id and
outcome = 'RESERVED'`), and the same statement releases the reservation and adds the cost to `spent_usd`:

```mermaid
stateDiagram-v2
  [*] --> RESERVED: reserve (budget row OPEN, fits, count under max)
  RESERVED --> OK: reply priced and settled
  RESERVED --> FAILED: error, charged 0 or the worst case
  RESERVED --> ABANDONED: a retry of the same call_key found it
  OK --> [*]
  FAILED --> [*]
  ABANDONED --> [*]
```

What a failed call is charged depends on whether the provider may have billed it (`ModelException.maybeBilled`):

| Failure | `maybeBilled` | Charged |
|---|---|---|
| 429 or 5xx before any output (`forStatus`) | false | $0, then backoff (exponential with jitter, at least Retry-After) and a new reservation, up to `retry.max-attempts` (3) |
| Connection refused (`network`, `ConnectException` in the cause chain) | false | $0 |
| Timeout, broken or unreadable response (`network`) | true | The reservation |
| Anthropic error after the stream sent output (`possiblyBilled`) | true | The reservation, never $0; status, retryable and Retry-After kept |
| A refusal the provider billed (`billed`) | true | The reservation; not retried |
| Ollama couldn't parse the model's tool call (`malformedToolCall`) | true | The reservation; not retried; the harness tells the model |
| Cancelled or interrupted mid-call (the hard limit) | | The reservation |
| The worker died (no settle at all) | | The reservation, as ABANDONED, when the retry reserves |

`settle` leaves alone a row already ABANDONED (a retry got there first), so a late settle from a dead attempt can't
charge twice. Each settled call writes one `llm.calls` log line with role, author, model, input, cached, output and
reasoning tokens, cost and latency, never the prompt.

### Crash recovery: every write keyed by its call

Temporal replays the workflow from its history on a new worker: a finished activity's result is read from the history,
not run again. What needs care is the activity that was running when the worker died: Temporal runs it again, and it
must find its own earlier writes instead of making new ones. The `slow` stub (model steps, tools) has a 30 s heartbeat
timeout, so a dead worker's activity is retried within about 30 s rather than after its 5-minute start-to-close; it
allows 2 attempts, the `records` stub 5.

| Write | Key | Where it's enforced |
|---|---|---|
| The model's reply | Turn key `<author>/step-<n>` | `AgentStep.run` returns the saved ASSISTANT turn without calling the model |
| A model call's reservation | `call_key` = the same step key | `BudgetLedger.reserve` charges a stale RESERVED row ABANDONED before reserving again |
| Harness notes, compaction markers, tool results as turns | `<key>/notes`, `<key>/compaction`, `<author>/step-<n>/results` | `InvestigationRecords.appendOnce` (exists check in the transaction) |
| Tool evidence | `<author>/<provider call id>` | `EvidenceStore.append` under the investigation row's lock; `evidence_once_per_call` unique index (V17) |
| Head start | `harness/head-start/<tool>`; the activity returns early if the lead has turns | `InvestigationActivitiesImpl.headStart` |
| Findings, proposals | `<author>/<call id>` | `insertFinding`, `insertProposal` under the row lock; unique indexes (V18) |
| Leads | `(investigation_id, lead_no)` | `assignLead` `on conflict do nothing`; `closeLead` only from ASSIGNED |
| Status and timestamps | | `prepare` only from QUEUED; `finish` with `coalesce(finished_at, now())` |

The hardening test H1 kills the worker under a hung model call on a real Temporal dev server (the in-memory test
server never moves a dead worker's tasks):

```mermaid
sequenceDiagram
  participant W1 as Worker 1
  participant T as Temporal
  participant DB as Postgres
  participant W2 as Worker 2
  W1->>DB: step 1: reserve lead/step-1, reply saved
  W1->>DB: get_recent_changes: evidence keyed lead/call-id
  W1->>DB: step 2: reserve lead/step-2 (RESERVED)
  Note over W1: model hangs, worker killed
  T->>T: heartbeat timeout: retry step 2
  T->>W2: replay history: step 1 and the tool are done
  W2->>DB: step 2 again: no saved reply, stale RESERVED charged
  W2->>DB: reserve lead/step-2 again, reply OK
  W2->>DB: conclude, verify, report LIKELY
```

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| Only the monitoring system can open an investigation | HMAC-SHA256 over the raw bytes, `MessageDigest.isEqual`, before parsing |
| One investigation per alert id | `alerts.alert_id` primary key; lookup first, under the intake lock |
| Two related alerts can't both open one | `pg_advisory_xact_lock(hashtext('intake'))` serialises intake |
| 202 means saved and started | One transaction, then `Investigations.start` or the signal, then 202; a failure is 5xx and the retry starts it |
| A finished investigation never takes a new alert | `AlertCorrelator` drops finished candidates; `reassign` moves a late joiner to an investigation of its own |
| A workflow is never started twice for one investigation | Workflow id = investigation id, USE_EXISTING + REJECT_DUPLICATE; `stillQueued` |
| Limits don't change mid-run | `prepare`'s `RunLimits` in the workflow history |
| The run always ends | The durable hard timer from `startedAt`; `max-lead-steps`; the budget's call count |
| Nothing is sent after the hard limit | `closeBudget` before `work.cancel()`; the reservation's `status = 'OPEN'` |
| Never past the cap | Conditional UPDATE: OPEN, `spent + reserved + w <= cap`, `model_calls < max` |
| A possibly billed call is charged | FAILED at the worst case when `maybeBilled`; ABANDONED at the reservation |
| A finished step never repeats | Temporal history; every write keyed by its call |

## Races and failure cases

| Scenario | What happens | Why it's safe |
|---|---|---|
| The same alert twice, concurrently | The second waits on the lock, finds the row, gets the same id | Lock + primary key |
| Checkout and payments alerts in the same instant | The second waits, sees the first's investigation, joins it | Lock, then correlation on committed rows |
| The app dies after the commit, before the start | The sender gets no 202 and retries; the row is QUEUED, so the retry starts it | `stillQueued` + idempotent start |
| The join signal reaches a closed workflow | `reassign`: a new investigation, started before the 202 | `WorkflowNotFoundException` + the lock |
| The intake retry re-sends the join signal | Counted once | `attached` is a set |
| Hard timer fires mid model call | Budget CLOSED, then cancel; the call is interrupted at its next beat and charged FAILED | Close before cancel; `Heartbeats` |
| Hard timer fires while the gateway backs off between attempts | The next reservation finds the row CLOSED | `status = 'OPEN'` in the UPDATE |
| Three subagents reserve the last dollars together | One or two succeed, the rest get `BudgetExceededException` (a refused subagent reports UNRESOLVED; a refused lead step ends the run) | Row lock of the conditional UPDATE |
| The worker dies mid model call | Retried within the heartbeat timeout; the stale reservation charged ABANDONED; the call repeated under the same key | `call_key`; H1 |
| The worker dies after the reply was saved | The retry returns the saved reply; no second call | `AgentStep` looks up the step key first |
| The worker dies after a tool's evidence was saved | The retry returns the same evidence row | `evidence_once_per_call` |
| A reply streamed partly, then the provider errored | Charged its reservation, never $0 | `possiblyBilled` |

## Tests that prove it

| Test | Shows |
|---|---|
| C1 [`aRetriedAlertStartsOneInvestigationAndARelatedAlertJoinsIt`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/intake/AlertIntakeTest.java) | A wrong signature is 401; the same alert twice gets the same investigation; a payments alert (one edge away) joins, twice, counted once by the workflow; a notifications alert opens its own |
| C12 [`atTheHardLimitTheInvestigationStopsAndReportsWithoutAnotherModelCall`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/HardLimitTest.java) | A hung third call: INCOMPLETE within seconds of the 8 s limit; `lead/step-3 FAILED`; budget CLOSED and its count equal to the rows; no model call after; the report holds the saved OBSERVED finding; `InvestigationCloseBudget` comes before the cancel in the history, and the initial assessment before the first step |
| C8 [`independentLeadsRunInParallelUnderOneBudget`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/SubagentsTest.java) | Every author's calls on one budget row: `model_calls` count and `spent_usd` equal the rows, `reserved_usd` back to zero |
| H1 [`aWorkerRestartMidInvestigationRepeatsNoFinishedStep`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/WorkerRestartTest.java) | Worker killed under step 2 on the dev server: one row for `lead/step-1`, one evidence row by the lead, two rows for `lead/step-2` (the last OK), report LIKELY |
| [`aRetriedRecordFindingOrConcludeSavesOneRow`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/RecordedOncePerCallTest.java) | A retried `record_finding` or `conclude` answers with the first seq |
| [`aRetriedToolCallAddsNoEvidence`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/tools/EvidenceOncePerCallTest.java) | A retried tool call and a repeated head start add no evidence |

The limit tests use real short limits (hard 8 s) rather than time skipping: Temporal's test server never skips time
while an activity is in flight, so a hung call would keep a long timer from firing
([`TightLimitsSupport`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/TightLimitsSupport.java)).

## Measured

From the module README's [observed run notes](../../README.md#observed-run-notes): 2026-12-14, Apple M1 Pro (32 GB),
macOS 26.5.2, Ollama 0.40.22; `mixed` profile (Claude Haiku 5.5, `claude-haiku-5-5`, as lead and verifier;
`qwen3.5:4b`, thinking off, elsewhere).

- **checkout** (`demo.sh`): the retried alert got the same investigation and the payments alert a minute later joined
  it; the report came ~27 s after the alert (6 calls, $0.0032).
- **limit** ($0.0020 budget): one lead call ($0.0004); the next reservation ($0.0019) was refused; INCOMPLETE, budget
  CLOSED, 0 model calls after the limit. An earlier attempt at $0.003 let Haiku finish, and then the verifier's
  worst-case reservation was refused, giving SUSPECTED: the demo budget is now sized to one call.
- **The first liveTest** ended at a hard limit after 3 calls, from a context budget too small for the lead (the
  `Stop.CONTEXT` path above); see [lead loop, context and subagents](lead-loop-context-and-subagents.md).

Crash recovery has no live number: H1 is its evidence.

## Known limits and the production gap

- **One intake lock for everything.** The advisory lock is a single key, so all alerts, every realm, queue behind one
  another for the length of the intake transaction. That is fine for a laptop; a production intake would lock per
  realm or per service neighbourhood.
- **Correlation can't split, and can join late.** An alert that joined the wrong investigation stays joined. And
  `finished_at` is set by the last activity (`finish`), after the final report is posted, so an alert arriving in that
  gap joins an investigation that has already reported.
- **The hard timer counts from `startedAt`, after `prepare`,** not from the alert. Time spent QUEUED (a slow start)
  isn't counted.
- **The cap can be passed by one call.** A provider that counts more than the worst case is charged in full
  (`settle`'s comment); the next reservation then fails.
- **A dead worker's retry waits up to the heartbeat timeout.** The SDK sends heartbeats at most every 0.8 x the
  timeout unless `agent.temporal.heartbeat-throttle` is set (the tests set 1 s).
- **Laptop stand-ins:** a Temporal dev server (SQLite, one namespace, no authorization) instead of a cluster; the
  webhook key random per start unless `ALERT_WEBHOOK_SECRET` is set; budgets of $0.10 and 8 minutes, sized to a demo,
  where the lesson's investigations run to tens of dollars.

Built in more depth in [agents-and-harnesses](../../../../core-concepts/agents-and-harnesses/) (durable runs on
Temporal, metered calls reserved before sending, active-time deadlines) and
[support-agent](../../../support-agent/docs/deep-dives/case-workflow.md) (a workflow per case);
engineering-with-spring-boot's
[key-technologies/temporal](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/temporal)
and [multi-step-processes](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/multi-step-processes)
(idempotency, retries). Further reading: Temporal,
[Detecting activity failures](https://docs.temporal.io/encyclopedia/detecting-activity-failures) (heartbeats and
timeouts); PostgreSQL, [Advisory locks](https://www.postgresql.org/docs/current/explicit-locking.html#ADVISORY-LOCKS).
