# Deep dive: the case as a Temporal workflow

Component 2 (case workflow), with the workflow side of 11 (confirmation), 12 (execution) and 13 (ownership).
Code: [`CaseWorkflow`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/CaseWorkflow.java),
[`CaseWorkflowImpl`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/CaseWorkflowImpl.java),
[`CaseActivities`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/CaseActivities.java),
[`CaseActivitiesImpl`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/CaseActivitiesImpl.java),
[`ActivityPolicies`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ActivityPolicies.java),
[`TemporalCaseCommands`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/TemporalCaseCommands.java),
[`Workers`](../../src/main/java/com/agenticsystemdesign/supportagent/temporal/Workers.java).

## The problem

A support case is a conversation that lives for minutes or days and takes input from several directions at once:
the customer's messages, the customer's answer to a refund card, a rep who claims the case, a rep's approval, and
commerce reporting a refund that settled. Meanwhile an AI turn may be running: a loop of model calls and tool calls
that takes tens of seconds on a laptop model.

Without one owner per case, each of these needs its own lock and its own recovery story. Two messages sent quickly
start two turns that answer each other's questions. A rep claims the case while a tool call is half done, and the
AI's refund card appears after the rep said hello. A worker dies after commerce refunded the item, and a naive retry
refunds it again. A refund waiting days to settle holds a thread, or a row lease that someone has to reap.

## The design

Every case is one Temporal workflow, id `case-<caseId>`, on task queue `support-cases`. Temporal records every step
the workflow takes (each activity call and its result, each timer, each Update) in the workflow's history; if the
worker running it dies, another worker replays the history to rebuild the workflow's state and carries on from the
next step. Workflow code must therefore be deterministic: it reads time with `Workflow.currentTimeMillis()`, does all
I/O in activities, and uses only pure classes. This is why the agent loop
([`AgentLoop`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/AgentLoop.java)) builds its JSON
with an ordered map: the same bytes on every replay.

### Writes are Updates

A Temporal *Update* is a synchronous request to a running workflow: the caller waits for the handler's result. Every
write to a case is one:

| Update | Caller | What it does |
|---|---|---|
| `postCustomerMessage` | `POST /messages` | Appends `customer.message`; queues a turn |
| `fileEvidence` | `POST /cases/{id}/evidence` | Stores evidence, appends `evidence.filed` |
| `confirmAction` | `POST .../confirm`, `.../decline` | Moves the action through the Resolution Service; queues execution or a note |
| `repClaim` | `POST /rep/cases/{id}/claim` | Owner REP; the AI stops at its next step boundary |
| `repReply` | `POST /rep/cases/{id}/messages` | Appends `rep.message` (owning rep only) |
| `repRelease` | `POST /rep/cases/{id}/release` | Owner AI (owning rep only) |
| `repDecide` | `.../approve`, `.../reject` | Approves (queues execution) or rejects a held refund |

`control` is a Query: a read-only snapshot (owner, rep, whether a turn is running, turn count, actions in flight),
used by the eval runner to tell when a case is still, and by the tests.

Two Updates have validators (`validatePostCustomerMessage`, `validateConfirmAction`). A validator runs before the
Update is accepted; when it throws, the Update is rejected and never enters the workflow's history. Refusals inside
a handler (a wrong rep, a stale hash) throw an `ApplicationFailure` of type `Refused`, which fails that Update and
leaves the workflow running; the controllers answer 409 with its message.

### Update-with-start

The first message of a case must both create the workflow and deliver the message.
[`TemporalCaseCommands.postCustomerMessage`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/TemporalCaseCommands.java)
does this in one call:

1. With no case id, `CaseStore.openOrFind(customer, client_message_id)` inserts the `cases` row, or finds the one a
   previous attempt inserted (`unique (customer_id, first_client_message_id)`).
2. `WorkflowClient.executeUpdateWithStart` sends the Update and a start request together, with
   `WorkflowIdConflictPolicy.USE_EXISTING` (a running workflow with that id receives the Update; none, and one is
   started) and `WorkflowUpdateStage.COMPLETED` (the call returns only when the handler has finished).

Every customer message takes this path, so the client never needs to know whether the workflow is running. The
handler appends the message before returning, so a 202 means the message is in the event log.

The workflow's constructor is annotated `@WorkflowInit`: it runs before any handler, including the Update that came
with the start, so handlers know the case id and customer id. Handlers that need the case's owner or limits wait for
`loaded`, which `run` sets after its `load` activity.

### Single-threaded, interleaved at blocking points

Temporal runs a workflow's code one thread at a time. The main method (`run`) and the Update handlers are separate
workflow threads, but only one executes at any moment, and control passes only where the running one blocks: an
activity call, a timer, or `Workflow.await`. So a handler never runs in the middle of a line of workflow code; it
runs while the main thread is waiting for an activity.

For the agent loop this means: Updates are applied between the steps of an AI turn, never inside one. The loop reads
`owner` before every model step and before every tool call, so a claim that lands while a step is running is seen at
the next check.

### Workflow state

| Field | Meaning |
|---|---|
| `owner`, `repId` | Who handles the case: AI, QUEUED or REP. Loaded from the `cases` row by `load`; the row is its projection |
| `limits` | `agent.case.*` as returned by `load`; in the history, so fixed for the run |
| `turnPending` | A customer message (or a note) is waiting for an AI turn |
| `turnRunning` | A turn is in progress (for `control`) |
| `turns`, `turnsThisRun` | Turn numbers keep counting across runs; `turnsThisRun` decides continue-as-new |
| `lastCustomerSeq` | Seq of the newest customer message that queued a turn |
| `stalledTurns` | Turns in a row that changed nothing on the case |
| `notesForNextTurn` | Harness notes for the next turn (a refund's result, a decline, a rejection) |
| `actionsToExecute`, `executing` | Confirmed actions waiting to be submitted; the one being submitted |
| `approvedByRep` | Actions a rep approved: they may be submitted while a rep owns the case |
| `knownStatus` | The last status the workflow acted on per action, so a repeated command does nothing |
| `toolsRunning` | Tool activities in flight; a rep claim waits for zero |
| `claiming` | A rep claim is in progress; a second claim waits for its outcome |

### The main loop

```mermaid
flowchart TD
  S(["run: load activity"]) --> W{"await: an action to submit,<br/>a turn due, or ready to continue"}
  W -->|"action queued, none executing"| X["Async.procedure execute(action)<br/>own workflow thread"]
  X --> W
  W -->|"turnPending and owner is not REP"| T["runTurn: AgentLoop"]
  T --> E["append turn.ended"]
  E --> W
  W -->|"turnsThisRun >= 40, idle"| H["await every handler finished"]
  H --> C(["continueAsNew with carried state"])
```

`run` loads the case (owner, rep, limits; it also opens the case's budget row), then waits for one of three things.
A queued action starts in its own workflow thread, so a refund that sits PENDING for minutes doesn't stop the
conversation. A due turn runs inline: the main thread is busy until it ends. While a turn runs, Update handlers still
run at its blocking points; an action confirmed during a turn is queued and submitted when the main loop next
checks, after that turn.

A turn that throws an `ActivityFailure` (an activity that exhausted its retries) is handed to a person by the
harness with outcome HARNESS_ERROR. Each turn ends with a `turn.ended` event (turn, outcome, steps, route).

### Ownership and the rep claim

```mermaid
stateDiagram-v2
  [*] --> AI
  AI --> QUEUED: handoff tool (model or harness)
  AI --> REP: repClaim
  QUEUED --> REP: repClaim
  REP --> AI: repRelease
```

| Owner | AI turns | Tools offered | Actions submitted |
|---|---|---|---|
| AI | yes | by route | yes |
| QUEUED | yes, read-only | `search_policy`, `get_order` | yes (the customer's confirmed refunds still go) |
| REP | none | none | only those the rep approved, plus one already executing |

The claim is where the races are, so its order matters:

```mermaid
sequenceDiagram
  participant R as Rep console
  participant WF as Workflow (repClaim handler)
  participant L as AgentLoop (main thread)
  participant A as Activities
  R->>WF: Update repClaim(rep-sam)
  WF->>WF: await no other claim in progress
  WF->>WF: owner = REP (before any other await)
  Note over L: a model step may be in flight
  L-->>A: agentStep saves output only if cases.owner is not REP
  WF->>WF: await toolsRunning == 0
  WF->>A: holdForRep for each queued, unsent action
  WF->>A: assignRep: ticket ASSIGNED, cases.owner = REP, owner.changed, REP_JOINED notice
  WF-->>R: CaseControl(owner REP)
  L->>L: next boundary sees REP: turn ends REP_TOOK_OVER
```

1. A claim first waits until no other claim is in progress (`claiming`), so two claims are decided one after the
   other: the second answers from the first's outcome (the same rep gets the case's state; another rep is refused).
   Then `owner = REP` is set before the handler blocks on anything else, so from that instant no new step and no new
   tool call starts (the loop checks before each), and `nextAction()` offers no unapproved action.
2. The handler waits until no tool activity is running. A tool that was already running (a `check_refund`, a
   `handoff` writing QUEUED to the projection) finishes and records its result before the rep is assigned, so
   nothing the AI started lands after the assignment.
3. A model step can't be waited for that way (it may take a minute), so its save is conditional instead:
   [`CaseEventWriter.appendUnlessRepOwns`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/CaseEventWriter.java)
   reads `cases.owner` with `select ... for update` and appends the step's output in the same transaction only if
   the owner isn't REP. `assignRep` writes the owner under the same row lock, so the step's output either committed
   before the assignment (and the loop then refuses its tool calls with "a support specialist has taken over") or
   is dropped (the step returns stop REP).
4. Confirmed actions not yet executing are moved to AWAITING_REP_APPROVAL (`holdForRep`, which releases their
   exposure reservation) and removed from the queue, before the assignment; `knownStatus` records that status so the
   rep's later approval reads as a change and is sent. An action already executing is left to finish.
5. Then the support platform assigns the rep. If a hold or the assignment fails, the claim fails whole: the owner
   goes back to what it was and the Update is refused, while anything already held stays held (money waits for a
   person, the safe side).

While a rep owns the case, customer messages are saved and set `turnPending`, but `turnDue()` is false. A rep reply
newer than the last customer message clears `turnPending`; on release, if the rep didn't answer the latest message,
the agent takes a turn. Harness handoffs are skipped while a rep owns the case (`handOffByHarness` and
`AgentLoop.handOff` both return early), and the `handoff` tool itself refuses to run on a case whose projection says
REP, so a rep's case is never put back in the queue.

### The execution thread

`execute(actionId)` submits one confirmed action and follows it to a final status:

1. `money.submit` (the Resolution Service sends the refund with the action id as its idempotency key; see
   [refund lifecycle](refund-lifecycle.md)).
2. While the status is PENDING: `Workflow.sleep` (a durable timer: the server holds it, no worker thread waits),
   starting at 2 seconds and doubling to at most 5 minutes, then `money.refresh`.
3. The final status becomes a harness note for the next turn ("Refund A-... is now SUCCEEDED: tell the customer what
   happened, using only this status"), which also queues the turn. While a rep owns the case, no note is queued:
   the rep sees the `action.updated` event.
4. If an activity fails for good (retries exhausted), the outcome is uncertain, so the action must reach REVIEW
   before anything else happens to it: `markForReview` retries the `review` activity on durable timers (1 minute,
   doubling to 5 minutes) until the write lands, with `executing` still set so no other refund of the case is sent
   meanwhile. Then the harness hands the case to a person with a summary saying to check commerce first, and the
   customer is told it is waiting for a specialist.

One action executes at a time (`executing`); turns continue beside it.

### Activity retry policies

Every activity is safe to retry (see the next section), so retries are about outages, not correctness. Three stubs
share one interface with different options ([`ActivityPolicies`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ActivityPolicies.java)):

| Stub | Used for | Start-to-close | Attempts | Backoff |
|---|---|---|---|---|
| `records` | load, append, evidence, confirm, rep decisions, hold, review, assign, release | 30 s | 5 | 1 s doubling to 20 s |
| `model` | route, compact, agentStep, runTool (check_refund may call the judge) | 10 min | 2 | 2 s doubling to 10 s |
| `money` | submit, refresh | 30 s | 6 | 1 s doubling to 30 s |

`IllegalArgumentException`, `IllegalStateException` and failures of type `Refused` are never retried: they are
answers, not outages. The model stub allows only a second attempt because the gateway already retries the provider
(3 attempts) inside one attempt; the second is for a lost worker.

### Resuming a step from its saved output

An activity retried after a worker died must not redo work that already happened. Each one finds its own earlier
result by a dedupe key in the case's event log:

| Activity | Finds its earlier result by | Returns |
|---|---|---|
| `append` | `(case_id, dedupe_key)` unique | The first event's seq |
| `agentStep` | `t<turn>/s<step>/reply`, or the step's `tool.request` events | The saved reply or calls, without calling the model ([`ModelStep`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ModelStep.java)) |
| `runTool` | `t<turn>/s<step>/call/<callId>/result` | The saved outcome ([`ToolRunner`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ToolRunner.java)) |
| `compact` | `t<turn>/compact` | The saved cut |
| `confirm`, `repDecide`, `holdForRep`, `review` | The action's status (conditional moves) | The current view; a repeat is answered, not redone |
| `submit`, `refresh` | The action's operation id, then commerce's idempotency key | The first operation |
| `assignRep`, `releaseRep` | `owner/<runId>/<activityId>` | Nothing new appended |

A step's tool requests are appended in one transaction, so a retry sees all of them or none.

### Continue-as-new

A workflow's history grows with every activity. After `continue-as-new-after` turns (40) in one run, when nothing is
executing, no turn is running, no notes are waiting and no rep approval is pending, the main loop waits for every
handler to finish and calls `Workflow.continueAsNew`: the run closes and a new run of the same workflow id starts
with a fresh history and this state:

| Carried in `Carried` | Reloaded by `load` | Required empty, so not carried |
|---|---|---|
| `turns`, `turnPending`, `actionsToExecute`, `stalledTurns`, `lastCustomerSeq`, `knownStatus` | `owner`, `repId`, `limits` (config at the new run's start) | `executing`, `notesForNextTurn`, `approvedByRep` |

Turn numbers must keep counting because they are part of every dedupe key (`t<turn>/...`); a restart at turn 1 would
make the new run's steps find the old run's saved outputs. `lastCustomerSeq` must survive so a retried post of a
message from the old run still queues nothing, and `knownStatus` so a confirmation or decline repeated across the
boundary still does nothing.

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| One workflow per case | Workflow id `case-<caseId>`; `USE_EXISTING` on Update-with-start |
| One case per first message | `unique (customer_id, first_client_message_id)` and `openOrFind` |
| A 202 means the message is saved | `WorkflowUpdateStage.COMPLETED`; the handler appends before returning |
| A retried message queues nothing | Dedupe key `msg/<client_message_id>` returns the first seq; `seq > lastCustomerSeq` gates `turnPending` |
| One turn at a time | Turns run inline on the main workflow thread |
| The workflow is the only writer | Controllers reach the case only through `CaseCommands` (Updates); the activities write |
| No AI turn while a rep owns the case | `turnDue()` requires `owner != REP` |
| No AI step output after the assignment | `appendUnlessRepOwns` under the case row lock; the loop checks `owner` per step and per call |
| No AI action submitted while a rep owns the case | `nextAction()` skips unapproved actions while REP; `confirm` with `repOwnsCase` and `holdForRep` move them to AWAITING_REP_APPROVAL |
| A repeated command does nothing | `knownStatus`: an Update whose resulting status the workflow already acted on returns early |
| A crash loses no step | Saved outputs keyed by turn and step; activities return them |
| Long waits hold no worker | Durable timers for PENDING refunds; rep waits are just state |

## Races and failure cases

| Scenario | What happens | What guarantees it |
|---|---|---|
| The client retries `POST /messages` (same client id) | Same seq back, no second turn | Dedupe key; `seq > lastCustomerSeq` |
| The first POST is retried before the case exists | The same `cases` row, the same workflow | Unique key; `USE_EXISTING` |
| Two messages arrive during one turn | Both saved; one next turn sees both | `turnPending` is a flag; the context is rebuilt from the log |
| A rep claims while a model step runs | The step's output commits before the assignment (its calls are then refused) or is dropped | Row lock in `appendUnlessRepOwns` and `assignRep`; per-call owner check |
| A rep claims while a tool runs | The claim waits; the tool's result lands first | `await toolsRunning == 0` |
| A rep claims while a confirmation is being recorded | The confirmation returns SUBMITTING; the handler sees REP and holds it for the rep | `confirmAction` checks `owner` after the activity |
| A refund is confirmed but not sent when the rep claims | AWAITING_REP_APPROVAL; exposure released | `holdForRep` in `repClaim` |
| A refund is executing when the rep claims | It finishes; the rep sees the result as an event | `executing` is excluded from the hold |
| A handoff limit is hit after a rep claimed | No ticket, no owner change: the turn ends REP_TOOK_OVER | Early returns in `AgentLoop.handOff`, `handOffByHarness`; `ToolRunner` refuses a handoff on a REP case |
| The support platform fails to assign, or a hold fails | Owner restored, Update refused (409); anything already held stays held | try/catch in `repClaim` |
| Two reps claim at once | The second waits for the first, then is refused ("already handled by") | `claiming` flag |
| A refund is confirmed during a turn, then a rep claims | The queued refund is held; the rep's approval sends it, once | `holdForRep` in `repClaim`; `knownStatus` updated with the held status |
| The customer double-clicks decline | One DECLINED, one note, one turn | `knownStatus` and the service's idempotent decline |
| The worker dies mid-activity | The activity times out and is retried on a live worker; it returns its saved result | Start-to-close timeouts; dedupe keys |
| The worker dies after commerce committed a refund | The retry resubmits with the same key and gets the first operation | Idempotency key; see [refund lifecycle](refund-lifecycle.md#a-crashed-worker) |
| An activity in a turn fails for good | Harness handoff, outcome HARNESS_ERROR | `catch (ActivityFailure)` in `runTurn` |
| Submission fails for good | REVIEW (retried on timers until recorded), harness handoff, customer told it is with a specialist | `catch` in `execute`, `markForReview` |

## Tests that prove it

| Test | Shows |
|---|---|
| C2 [`eachMessageGetsOneTurnAndTheReplyIsSavedForTheNextCall`](../../src/test/java/com/agenticsystemdesign/supportagent/conversation/CaseWorkflowTest.java) | A retried post is one event and one turn; the reply is saved and streamed; the next call is rebuilt from saved events; a saved step isn't re-asked |
| C13 [`onceARepIsAssignedTheAiNeitherRepliesNorActs`](../../src/test/java/com/agenticsystemdesign/supportagent/conversation/HandoffTest.java) | A claim between steps stops the turn (the second check never runs, no reply saved); no AI call while the rep owns it; only the owning rep replies; a confirmation waits for the rep's approval, then one refund |
| [`stateSurvivesContinueAsNew`](../../src/hardeningTest/java/com/agenticsystemdesign/supportagent/conversation/ContinueAsNewHardeningTest.java) | With `continue-as-new-after=2`: a new run, turn numbers continue, a retried pre-boundary message queues nothing |
| [`aWorkerThatDiesAfterCommerceCommittedRefundsOnceWhenANewWorkerResumes`](../../src/hardeningTest/java/com/agenticsystemdesign/supportagent/conversation/WorkerRestartHardeningTest.java) | On the dev server: the worker dies after commerce commits; a new worker resumes; one refund |
| [`aRepeatedDeclineQueuesOneTurn`](../../src/hardeningTest/java/com/agenticsystemdesign/supportagent/conversation/ConversationHardeningTest.java) | A double decline queues one turn |
| [`aRefundConfirmedDuringATurnAndHeldByAClaimIsSentOnceTheRepApproves`](../../src/hardeningTest/java/com/agenticsystemdesign/supportagent/conversation/ConversationHardeningTest.java) | A refund confirmed mid-turn, then held by a claim, waits; the rep's approval sends it once |

Core tests run on Temporal's in-memory test server
([`InMemoryTemporal`](../../src/test/java/com/agenticsystemdesign/supportagent/support/InMemoryTemporal.java)); the
restart test needs a real server, because the in-memory one never moves a dead worker's tasks
([`DevServerTemporal`](../../src/test/java/com/agenticsystemdesign/supportagent/support/DevServerTemporal.java)).

## Known limits and the production gap

- **Cases never close.** No code moves `cases.status` to RESOLVED or CLOSED, and the workflow waits indefinitely for
  the next message. Production needs an idle timeout (a timer) that closes the case and ends the workflow, with a
  new case for a later message.
- **The turn time limit is checked at step boundaries.** A single model step can run up to its activity timeout (10
  minutes) before the loop sees that 3 minutes have passed. Laptop sleep counts as active time: Temporal's timers
  and the turn limit see a "clock leap" ([measured](../../README.md#what-we-measured)).
- **A confirmation during a turn waits for the turn.** The main thread runs turns inline, so a refund confirmed while
  the agent is mid-turn is submitted after that turn ends.
- **Laptop stand-in:** the Temporal dev server (one process, SQLite) instead of a cluster. The semantics are the
  same; availability and scale are not.
- **One worker per app.** API and worker share a JVM; production separates them so a worker fleet can scale with
  turns and a deploy of the API doesn't drain workers.

Built in more depth in [agents-and-harnesses](../../../../core-concepts/agents-and-harnesses) (an agent run as a
Temporal workflow, worker restarts) and engineering-with-spring-boot's
[key-technologies/temporal](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/temporal)
and [multi-step-processes](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/multi-step-processes).
Temporal's documentation: [message passing in Java](https://docs.temporal.io/develop/java/message-passing).
