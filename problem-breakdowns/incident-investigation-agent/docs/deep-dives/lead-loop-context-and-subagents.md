# Deep dive: the lead loop, its context and its subagents

Components 8 (lead loop, findings, compaction) and 9 (subagents), with the gateway's window check from component 4.
The lead investigator is a hand-written tool loop: one model call per step, the reply saved before any tool runs, the
turn's reads in parallel. What it sees is assembled by code in a fixed order, so the provider can cache the front of
it. Its working memory is typed findings, not a transcript, so compaction can drop old results without losing what was
ruled out. And independent questions can go to subagents, each with its own context, under the investigation's one
budget. Code:
[`InvestigationWorkflowImpl`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationWorkflowImpl.java)
(`investigate`, `control`, `delegate`, `concludeAndVerify`),
[`AgentStep`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/AgentStep.java),
[`TurnCalls`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/TurnCalls.java),
[`ControlTools`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/ControlTools.java),
[`ContextAssembler`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/ContextAssembler.java),
[`Compactor`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Compactor.java),
[`Findings`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Findings.java),
[`Turn`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Turn.java),
[`InvestigationRecords`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationRecords.java),
[`ContextBudget`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/ContextBudget.java),
[`ModelRoutes`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/ModelRoutes.java),
[`TokenEstimator`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/TokenEstimator.java),
[`LeadWorkflowImpl`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/LeadWorkflowImpl.java),
the prompts in [`prompts/`](../../src/main/resources/prompts/) and the role budgets in
[`application.yaml`](../../src/main/resources/application.yaml). The workflow around the loop, its limits and the
budget reservation are in [intake and the durable run](intake-and-the-durable-run.md); the tools it calls in
[tools and evidence](tools-and-evidence.md); what happens after `conclude` in
[verification and the report label](verification-and-the-report-label.md).

## The problem

An investigation reads a lot: four parallel metric queries can add a few thousand tokens in one turn. A loop that keeps
appending fills a local model's window within a handful of steps, and the usual remedies each lose something:

| Remedy | What goes wrong |
|---|---|
| Truncate the oldest turns | The head start and early findings vanish; the model re-checks what it already ruled out |
| Ask the model to summarise its transcript | The summary is written by the model that may be wrong: "payments looks fine" becomes "payments ruled out", a suspicion becomes a fact, and nothing checks the rewording |
| Compact on every turn once near the limit | Every call has a new prefix, so the provider's prompt cache never hits |
| One context budget for every role | The role with the biggest fixed prefix (12 tools, a long prompt) runs out first |
| Investigate every lead in the lead's own context | Each lead's raw results crowd the lead's window; serial work is slow |
| Return subagent transcripts to the lead | The lead's window fills with someone else's work |

And the loop itself must cope with a model that writes a garbled tool call, replies in prose, or never concludes.

## The design

### The lead loop: one step activity

`investigate()` runs in workflow code, up to `max-lead-steps` (20). Each step is one activity, `InvestigationActivities.step`,
implemented by [`AgentStep.run`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/AgentStep.java);
the tools of the reply run after it returns.

```mermaid
sequenceDiagram
  participant W as Workflow (investigate)
  participant S as AgentStep (activity)
  participant DB as turns, evidence, findings
  participant G as ModelGateway
  participant T as Tool activities
  W->>S: step(lead, n, harness notes)
  S->>DB: reply saved under lead/step-n? then return it
  S->>DB: save notes as turns, then compact if over compact-at
  S->>G: render(system, turns) + tools, call (heartbeating)
  G-->>S: reply or stop (BUDGET, CONTEXT, MODEL_DOWN, MALFORMED)
  S->>DB: save the reply as turn lead/step-n
  S-->>W: StepDecision(text, calls, stop, budgetUsed)
  W->>T: read calls in parallel, each its own activity
  T->>DB: evidence saved before the result returns
  W->>W: control calls in order, ending ones last
  W->>DB: appendResults lead/step-n/results
```

**The reply is saved before any tool runs.** If the worker dies after the model answered, the retried step finds the
ASSISTANT turn with key `lead/step-<n>` and returns it without calling the model again; if it died before the save, the
retry calls the model again under the same key, and the gateway charges the lost attempt's reservation.

**Parallel calls.** [`TurnCalls.run`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/TurnCalls.java)
starts every read call of the turn as its own `runTool` activity (`Async.function`), waits for them, then runs the
author's control calls in the order asked, except that the ones that end a loop (`conclude`, `report_lead`,
`give_verdict`) go last, so they see this turn's evidence. The results come back one per call, in the order the model
asked, as providers expect. A read that fails after its retries becomes an ERROR result ("try another source or a
narrower query"), unless the scope is being cancelled, when the failure propagates.

**Control tools** ([`ControlTools`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/ControlTools.java))
are fixed per author kind and handled by the loop, never by the tool runner:

| Kind | Control tools | What each saves |
|---|---|---|
| LEAD | `record_finding`, `delegate_leads`, `conclude` | A finding; lead rows and child workflows; a proposal, then verification |
| SUBAGENT | `record_finding`, `report_lead` | A finding; the lead's result (ends the subagent) |
| VERIFIER | `run_experiment`, `give_verdict` | An experiment's evidence; a verdict (ends the verifier) |

Each saves a typed row whose citations are composite foreign keys to this investigation's evidence, once per call
(`<author>/<call id>`).

**How the loop ends**, besides a `conclude` that the verifier settles:

| The step says | The loop does |
|---|---|
| `MALFORMED` (the provider couldn't parse the tool call) or `EMPTY` | A harness note ("your last reply couldn't be used ...") and the repair count goes up |
| INVALID or REFUSED results in a turn | Each adds one to the repair count; a turn with none resets it |
| Repair count above `repair-limit` (3) | UNRESOLVED: "the lead's calls kept failing" |
| Text without a tool call | Once: the nudge ("another reply without a tool ends the investigation as unresolved"); twice: UNRESOLVED with the text |
| `BUDGET`, `CONTEXT`, `MODEL_DOWN` | A hard end: budget closed, INCOMPLETE |
| 20 steps without a conclusion | UNRESOLVED: "ran out of steps" |

UNAVAILABLE and ERROR results don't count as repairs: the model did nothing wrong.

### Context assembly: a stable prefix

[`ContextAssembler.render`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/ContextAssembler.java)
builds one call's messages from the author's saved turns, in an order that never changes:

```mermaid
flowchart TB
  A["System prompt: prompts/lead.md (fixed)"] --> B["Tool definitions: 9 read tools in ToolGate order, then 3 control tools (fixed)"]
  B --> C["Opening turn: the alert + the head start, ev-1..ev-4 (fixed once written)"]
  C --> D["Transcript: replies, tool results, harness notes (append-only)"]
  D --> E["Latest compaction marker, rendered where it was saved: the state record"]
  E --> F["Turns after it (append-only)"]
```

The first three blocks are identical on every call of an investigation: the prompt is a file, `ToolGate.READ_TOOLS` and
`ControlTools.forKind` are fixed lists, and the opening turn is saved once (`lead/opening`) and never edited. Turns are
append-only (`InvestigationRecords.appendOnce`), so between compactions the view only grows at the end. That is what a
prompt cache needs. `AnthropicModel` puts a cache breakpoint on the last system block (the tools and the system prompt)
and turns on automatic caching for the conversation so far; Ollama reuses a matching prefix by itself and reports it
as `prompt_eval_cached_count`. Both are logged as cached input tokens per call.

### Findings: the working summary and the state record

`record_finding{statement, kind, evidence_ids}` saves a row in `findings` with `kind` in a CHECK constraint: OBSERVED,
SUSPECTED or RULED_OUT. `InvestigationActivitiesImpl.recordFinding` refuses an OBSERVED finding that cites nothing, and
every citation must be this investigation's evidence. [`Findings`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Findings.java)
renders those rows (every author's, subagents included) and the leads' results:
- `summary()`: sections Observed, "Suspected (not verified)", Ruled out, then Leads with their status; with nothing
  recorded, the latest five evidence headlines. The report and responders' updates use it.
- `stateRecord()`: the same summary, the open questions (leads neither ESTABLISHED nor RULED_OUT), and how to reload a
  masked result. Compaction puts it in place of the masked turns.
- `version()`: findings plus reported leads, which the update loop compares to decide whether there is anything new.

**Why a summary can't turn a suspicion into a fact.** The kind is a column the model chose when it recorded the finding,
with its evidence. The state record is rendered from those rows by code: no model writes it, compaction doesn't call a
model, and a SUSPECTED row can only ever appear under "Suspected (not verified)". The worst a model can do is record a
wrong OBSERVED finding, and that one has to cite evidence that exists.

### Compaction: masking with hysteresis

[`Compactor.compact`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Compactor.java)
runs inside every step, before the call, with the role's `compact-at` and `compact-to`. Its token estimate is the
gateway's (`ModelGateway.estimateInput`), tool definitions included.

```mermaid
flowchart TD
  V["Render the current view, estimate tokens"] --> Q{"Above compact-at?"}
  Q -- no --> SEND["Send as is (prefix unchanged, cache hit)"]
  Q -- yes --> C["Candidates: tool results with evidence,<br/>not masked yet, oldest first"]
  C --> M["Mask through the next oldest,<br/>add the state record, estimate again"]
  M --> U{"Under compact-to,<br/>or nothing left to mask?"}
  U -- no --> M
  U -- yes --> SAVE["Save a marker turn: maskThrough + state record,<br/>trace row 'compaction' (tokens before, after)"]
  SAVE --> SEND2["Send the compacted view"]
```

**Compaction is a view, never an edit.** The marker is a turn like any other (key `<step key>/compaction`) with a
`maskThrough` seq. When rendering, the latest marker hides every tool result with evidence at or before that seq,
replacing it with `[ev-12 masked: <headline>; get_evidence("ev-12") to reload]`, and is itself rendered as the state
record where it was saved; older markers drop out of the view. The full result stays in its saved turn and in its
evidence row, and `get_evidence` returns it exactly as the model first saw it.

**Hysteresis.** Compaction starts only above `compact-at` and masks until the view is under `compact-to`. The next calls
fit without compacting again, so their prefix stays the same and stays cached. A single threshold would compact on
every call once the context hovered near it (context-engineering showed this), and every compaction moves the point
where the prompt changes. `ContextBudget` refuses a configuration without the gap: it requires
`0 < compact-to < compact-at < context-window - reply-tokens`, and `ModelRoutes` checks every profile's roles at
startup.

**What compaction can't shrink.** Only tool results are masked. The system prompt, the tool definitions, the opening
turn, the replies and the harness notes stay. If they alone are above the window, the gateway's check
(`estimatedInput + maxOutputTokens > contextWindow`) throws `ContextOverflowException`, the step returns `Stop.CONTEXT`,
and the run ends at a hard limit. That is how the live failures below happened.

### Per-role context budgets

Each role's route carries its own [`ContextBudget`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/ContextBudget.java):
`context-window` (also sent to Ollama as `num_ctx`), `compact-at`, `compact-to`, `reply-tokens`. A role entry in a
profile sets any of the four; the rest come from `agent.context`.

| Profile | Lead and verifier | Subagent, summarizer, notes |
|---|---|---|
| `mixed` | Claude Haiku 5.5: 32,768 / 20,000 / 12,000 / 2,048 | `qwen3.5:4b`: 8,192 / 5,000 / 3,000 / 1,024 (defaults) |
| `all-local` | `qwen3.5:4b`: 16,384 / 10,000 / 6,000 / 1,024 | `qwen3.5:4b`: 8,192 / 5,000 / 3,000 / 1,024 |

**The live failure that forced them.** The first build had one budget, 8,192 / 5,000 / 3,000 / 1,024, for every role,
and the first mixed liveTest failed on it. The lead's first request was ~4.3k tokens: the 12 tool definitions ~3,060
(65 %), the system prompt ~850, the alert and head start ~840. That fixed prefix was already above `compact-to`
(3,000), so no masking could get under it. After one turn with four parallel results, the next call needed ~7,879 input
tokens plus 1,024 reply tokens, more than 8,192: the window check refused it and the investigation ended at a hard limit
after 3 calls. The 8K was the Mac's memory limit for the *local* model (CLAUDE.md), not the task's; Haiku runs
remotely, so its roles got 32K.

The same flaw then showed in the first all-local replays: all 10 stopped INCOMPLETE. The 4B lead's fixed prefix (~4.7k
tokens, mostly the 12 tool definitions) plus one turn of results didn't fit 8K, even after 39 compactions. And the
8K wasn't real memory protection either: Ollama 0.40's MLX runner ignores `num_ctx`, so the number was only the
harness's bookkeeping. The all-local lead and verifier now budget 16K.

### The tool block's size

The tool definitions are the biggest part of the fixed prefix, so they were measured. Rendered as JSON (name,
description, input schema), the lead's 12 definitions were 5,858 characters, ~2,469 tokens by `TokenEstimator`. The
repeated parts: the service-id enum in six schemas (807 characters), `from_min`/`to_min` with their defaults in five
(612), and a `metric` enum of all 21 series (471). Three changes took the block to 5,329 characters, ~2,207 tokens:
- `metric` is a plain string, checked per service by `ReadTools` before any read (see
  [tools and evidence](tools-and-evidence.md));
- the window's defaults and limits are one sentence in each system prompt (lead, subagent, verifier), and each schema
  keeps `from_min` as "minutes from the alert; negative = before";
- `level` offers only the normalised levels the logs have.

The service-id enum stays: it helps the 4B pick a valid id, and the schema is the validator.
`get_service_context` and `get_dependencies` stay two tools, because the lesson teaches them as two steps.

### Delegation: subagents as child workflows

`delegate_leads{leads: [{question, service, evidence_ids}]}` is the lead's way to work independent questions in
parallel. `InvestigationWorkflowImpl.delegate`:
1. refuses (REFUSED, which counts as a repair) past the soft limit or after `max-rounds` (2) rounds
   (`InvestigationLimits.delegationRefusal`);
2. `records.assignLeads` checks 1 to `max-leads-per-round` (3) leads, each with a question and a service (any evidence ids
   must be this investigation's), numbers them on from the leads already assigned, and inserts the `leads` rows;
3. starts one [`LeadWorkflowImpl`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/LeadWorkflowImpl.java)
   child per lead (id `<inv>-r<round>-l<n>`, also the author name), all at once;
4. waits for all of them and returns one line per lead as the tool result.

```mermaid
sequenceDiagram
  participant L as Lead loop
  participant W as Investigation workflow
  participant C1 as Child inv-r1-l1
  participant C2 as Child inv-r1-l2
  participant B as budgets row
  L->>W: delegate_leads (2 leads)
  W->>W: soft limit? rounds left? assignLeads
  par in parallel
    W->>C1: run(question, service, evidence)
    C1->>B: reserve per step (role SUBAGENT)
    C1-->>W: ESTABLISHED, statement, evidence ids
  and
    W->>C2: run(...)
    C2->>B: reserve per step
    C2-->>W: RULED_OUT, statement, evidence ids
  end
  W-->>L: one line per lead: status, statement, evidence ids
```

**Each child has its own context.** `openLead` writes its opening turn: the question, the service, the alert time and
the headlines of the evidence the lead passed (`get_evidence` shows any in full). Its system prompt is
`prompts/subagent.md`, its tools the nine read tools plus `record_finding` and `report_lead`, its window the subagent
role's budget, and it has at most `max-sub-steps` (8) model calls. It ends with `report_lead{status, statement,
evidence_ids}` (ESTABLISHED, RULED_OUT, UNRESOLVED); prose without a tool call, a budget or model stop, or the step limit
ends it UNRESOLVED with what it said.

**One budget.** Every child step goes through the same `ModelGateway.call` with the same investigation id, so it
reserves on the same `budgets` row under the same conditional UPDATE: the children can't overspend in parallel, and
their calls count toward the investigation's 60.

**Results without transcripts.** The lead gets each lead's number, service, question, status, statement and evidence
ids, nothing else. The children's evidence and findings land in the investigation's shared tables, so the lead can
cite their evidence and its state record shows their findings, but their turns stay under their own author. A child
that fails is recorded UNRESOLVED ("the subagent failed") unless the scope is being cancelled; a hard limit cancels the
children with the rest of the work.

**Offered, not forced.** The lead's prompt says to hand independent questions to subagents; nothing makes it.

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| A step is answered once | Reply saved under `<author>/step-<n>` before tools run; `AgentStep` returns a saved reply |
| A turn's reads run in parallel; a conclusion sees them | `TurnCalls`: reads as activities first, ending control calls last |
| Results return in call order, one per call | `TurnCalls` fills an array by call index |
| The loop ends | 20 lead steps, 8 sub-steps; repair limit; one nudge; hard limits |
| The prefix never changes | Fixed prompt and tool order; opening turn saved once; turns append-only |
| Compaction loses nothing | Masking is a render-time view; turns and evidence rows keep the full result; `get_evidence` |
| A suspicion stays a suspicion | `findings.kind` CHECK; `Findings.stateRecord` rendered by code; OBSERVED must cite evidence |
| Compaction doesn't repeat every call | `compact-to < compact-at` (hysteresis), checked by `ContextBudget` at startup |
| Each role fits its own window | `ContextBudget` per role; the gateway's window check before reserving |
| At most 3 leads per round, 2 rounds, none past the soft limit | `assignLeads`; `delegationRefusal` |
| Subagents share one budget | Same `budgets` row, same conditional UPDATE |
| No transcript goes back to the lead | `LeadResult` is lead number, status, statement, evidence ids |

## Races and failure cases

| Scenario | What happens | Why it's safe |
|---|---|---|
| The worker dies after the reply was saved | The retry returns it; the tools run once (evidence by call key) | Turn key; `call_key` |
| The model asks for `conclude` before a read in the same turn | The read runs first; `conclude` can cite it | Ending control calls last |
| Two subagents record findings at once | Distinct seqs | Investigation row lock in `insertFinding` |
| Three subagents reserve the last dollars | Some are refused and report UNRESOLVED; the lead's next refused step is a hard end | Conditional UPDATE |
| The view stays above `compact-at` after masking everything | The window check refuses; hard end, INCOMPLETE | `ContextOverflowException` → `Stop.CONTEXT` |
| The 4B garbles a tool call | MALFORMED: a note, a repair; the 4th in a row ends the loop | `ModelException.malformedToolCall`; repair limit |
| The lead replies in prose twice | UNRESOLVED with its text | The nudge, then the end |
| A child workflow fails | That lead is UNRESOLVED; the others' results still return | `ChildWorkflowFailure` caught per lead |
| The hard limit fires during delegation | Children cancelled with the scope; no report waits on them | `work.cancel()` |

## Tests that prove it

| Test | Shows |
|---|---|
| C7 [`compactionKeepsWhatWasRuledOutAndEvidenceStaysRetrievable`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/CompactionTest.java) | Three turns of four metric results push the lead past `compact-at`; the compacted view keeps the first two messages identical, shows `[ev-N masked: ...; get_evidence("ev-N") to reload]` and "Ruled out:" with the RULED_OUT finding; a `compaction` trace row; `get_evidence` reloads the full body, also still in the saved turn |
| C8 [`independentLeadsRunInParallelUnderOneBudget`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/SubagentsTest.java) | Two subagents provably concurrent (each waits for the other); the lead gets "Lead 1 (payments", "Lead 2 (checkout-api", ESTABLISHED and evidence ids, and none of a child's opening text; every author on one budget row, counts and spend matching the rows |
| C12 [`atTheHardLimitTheInvestigationStopsAndReportsWithoutAnotherModelCall`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/HardLimitTest.java) | Steps 1 and 2 settle OK, the hung step 3 is charged FAILED, and the INCOMPLETE report carries the OBSERVED finding saved at step 2 |
| H1 [`aWorkerRestartMidInvestigationRepeatsNoFinishedStep`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/WorkerRestartTest.java) | A finished step and its tool aren't repeated; the interrupted step runs again under its key |
| [`aRetriedRecordFindingOrConcludeSavesOneRow`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/RecordedOncePerCallTest.java) | A finding and a proposal saved once per call |
| [`anObjectOrAListWhereTextBelongsIsInvalid`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/CallArgsShapeTest.java) | Control-tool arguments of the wrong shape are INVALID, a repair the model can make |

C7 runs with a roomy window and a low `compact-at` (4,500 / 3,500 in
[`TightLimitsSupport`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/TightLimitsSupport.java))
so the scripted lead compacts within a few steps.

## Measured

From the module README's [observed run notes](../../README.md#observed-run-notes) and
[models per role](../../README.md#models-per-role): 2026-12-14, Apple M1 Pro (32 GB), macOS 26.5.2, Ollama 0.40.22;
Claude Haiku 5.5 (`claude-haiku-5-5`, Anthropic API) and `qwen3.5:4b` (Ollama, thinking off).

- **Prompt caching works on the stable prefix**: in the demo's checkout step, the Haiku lead's cached input was 7,029
  of 10,165 tokens.
- **Per-role budgets fixed the liveTest**: after the change, `checkout-timeout` was REPORTED, LIKELY, CONFIG_CHANGE
  checkout-api C-311 (correct), verifier SUPPORTED; 5 model calls (lead 2, verifier 2, summarizer 1), $0.0045, ~40 s.
- **The failures before them**: one 8K budget ended the first mixed liveTest after 3 calls; all 10 first all-local replays
  ended INCOMPLETE after 39 compactions (numbers above).
- **The tool block**: 5,858 → 5,329 characters (~2,469 → ~2,207 tokens) after the trims.
- **Haiku never delegated.** It concluded within 2 to 6 lead calls in every run. Delegation is offered, not forced;
  whether it pays is a question for a version comparison, not for one demo.
- **Calls per investigation** in the 3-trial replays: 9.3 / 9.6 (`mixed+verifier`, TUNING / HELD_OUT), 5.3 / 5.6
  (`mixed`), 20.9 / 18.8 (`all-local+verifier`). The 4B lead took about twice the calls, at ~2 minutes per report
  against Haiku's 15-27 s.

## Known limits and the production gap

- **The fixed prefix isn't checked against the budget.** `ContextBudget` checks that its four numbers are ordered, not
  that the prompt, the tools and the head start fit under `compact-to`. A role whose fixed prefix is above it compacts
  without ever reaching its target (both live failures). A startup check that renders each role's prefix would catch
  it.
- **A reloaded result is never masked again.** `get_evidence` writes no evidence, so its turn carries none, and
  `ContextAssembler.masks` skips it: a large reloaded result stays in the view until the run ends.
- **A lead's service isn't checked against the catalog.** `delegate_leads` takes `service` as free text; a child with a
  wrong service learns it from its read tools' INVALID answers.
- **Thinking after a compaction (Anthropic).** Claude's signed thinking goes back with each turn while everything before
  it is unchanged ([`SignedThinking`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/SignedThinking.java)). Compaction
  masks older results, so the thinking written after them is left out from then on: Claude refuses it once its past has
  changed.
- **Delegation is unmeasured where it matters.** Haiku never used it; whether parallel leads pay for their calls is
  open.
- **Different windows for one local model.** In `all-local`, the lead's 16K and a subagent's 8K mean different
  `num_ctx` values for the same 4B, which Ollama treats as a reload; on the MLX runner, which ignores `num_ctx`, it
  doesn't matter.
- **Laptop stand-ins:** budgets sized to a laptop (8K for the local 4B, because the Mac also runs IDEs and Docker), child
  workflows in the app's JVM, and Haiku where production would put a stronger model on lead and verifier.

Built in more depth in [context-engineering](../../../../core-concepts/context-engineering/) (masking, state records and
hysteresis, provider compaction, a subagent's calls evicting the parent's cache) and
[agents-and-harnesses](../../../../core-concepts/agents-and-harnesses/) (a read-only subagent as a child workflow, an
append-only run record with a derived context view); [support-agent](../../../support-agent/docs/deep-dives/context-and-compaction.md)
(a compacted state record in a support case). Further reading: Anthropic,
[Prompt caching](https://docs.claude.com/en/docs/build-with-claude/prompt-caching); Temporal,
[Child workflows](https://docs.temporal.io/child-workflows).
