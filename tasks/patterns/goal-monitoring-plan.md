# Plan: `agentic-patterns/goal-monitoring`

Status: approved (2026-12-20). Catalogue entry 5.

## 1. Summary

Goal monitoring holds a run to a goal that code can measure. The agent works; something outside the agent measures the
world after every turn, writes the measurement down, and decides from those numbers whether the run is finished, going
nowhere, or beyond what it can do. What the agent says about its own progress is never an input.

The module fills a weekend's volunteer rota for a fictional festival, the **Brackenford Book Festival**: 12 shifts, 9
volunteers, two rules that only the whole rota can break (nobody in two places at once, nobody on more than two shifts).
Progress is a **set of gaps** that shrinks, so "how far from done" is a number at every turn. `qwen3.5:4b` fills most of
it in one or two turns, then says it is complete when it isn't, and when told so it moves the same few people around.

| | |
|---|---|
| Folder, Gradle path | `agentic-patterns/goal-monitoring`, `:agentic-patterns:goal-monitoring` |
| Package | `com.agenticsystemdesign.goalmonitoring` |
| App | `127.0.0.1:8096` |
| Infrastructure, `compose.yaml`, TypeScript | none |
| New libraries | none |
| Main Java | about 2,220 lines: skeleton 940, module 1,280 |

## 2. Sources

Opened on 2026-12-20:

| Source | What it says | What it decides here |
|---|---|---|
| Anthropic, [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents), "Agents" | Agents need "ground truth" from the environment at each step; they may stop at checkpoints or blockers for a person; stopping conditions such as a maximum number of iterations are common | The probe runs after every turn; an escalation is a normal ending; the turn cap stays as the last resort |
| Anthropic, [Effective harnesses for long-running agents](https://www.anthropic.com/engineering/effective-harnesses-for-long-running-agents) | A later session looked around, saw progress and declared the job done; features were marked complete without an end-to-end test. Their answer: a feature list written first, every item failing, which the agent may only mark as passing, never remove or rewrite | The contract is written before the run. We go one step further: the agent can't mark anything either, the probe does |
| Anthropic, [Harness design for long-running application development](https://www.anthropic.com/engineering/harness-design-long-running-apps) | Agents "reliably skew positive when grading their own work"; separating the one who works from the one who judges is a strong lever; "done" was agreed before the work | Same separation, with code as the judge |
| Advani 2026, [From Confident Closing to Silent Failure](https://arxiv.org/abs/2606.09863) (preprint) | *False success*: the claim of completion doesn't match the environment's state. 616 of 1,730 failed tau2-bench runs (35.6 %); per model 13–79 % of failures. LLM judges were poor at spotting it (best AUROC 0.65), because confident wording persuades them | No model judges "done". The README quotes it beside our own count |
| Zhang and Ma, [Progress Drift](https://aclanthology.org/2026.aacl-short.22/) (AACL 2026, abstract and method) | Reports drift from what the run's evidence supports; a ledger tied to evidence cut false completion from 12.7 to 6.9 | The ledger holds measurements. In the paper the agent still writes the report; here it can't write to the ledger |
| Cemri et al., [Why Do Multi-Agent LLM Systems Fail?](https://arxiv.org/html/2503.13657v3) | Over 1,642 traces: step repetition 15.7 %, unaware of termination conditions 12.4 %, premature termination 6.2 % | Both failures are worth a demo: stopping too early and not knowing when to stop |
| Yao et al., [ReAct](https://arxiv.org/abs/2210.03629), section 3.3 | A frequent error: the model "repetitively generates the previous thoughts and actions" and can't "jump out of the loop" | A stall is worth detecting. We expected a new conversation to be the remedy; our probe didn't support it (section 6), so it isn't built |
| Ollama, [chat API](https://docs.ollama.com/api/chat) | `tools`, `think`, `num_predict`, usage fields | The probe's requests |

Our own design judgement, in no source: one stall rule that also covers regressions, handing over the best state
rather than the last, telling a silent agent its gaps before stopping it, undoing a turn that broke a promise, and the order of the interventions. The pattern's name comes from the
book's list: credit it under "Further reading" (wording in the skill's "Content rule").

## 3. What is new here

| Module | What it has | What this module adds |
|---|---|---|
| `agents-and-harnesses` | `finish_task` is checked once, at the end, against hidden cases; a failed check ends the run. Repeat detection compares **calls**: the same tool, arguments and result on the same workspace | The check runs every turn and its *size* is the signal. A stall here never trips that: each edit changes the workspace, so no call counts as a repeat, and still the number of gaps doesn't fall |
| `incident-investigation-agent` | Soft and hard limits on time and money, blind to whether the work is getting anywhere | Limits on **lack of progress**: a run that improves isn't interrupted, one that doesn't is stopped long before its cap |
| `evals` | Code graders over final state, after the run, for a report | The same kind of grader inside the run, where its answer changes what happens next |
| `reflection` (planned) | Judges a *text's* quality, partly with a model; keeps the better of two versions; the loop is the product | Judges a *run's* progress in a world the agent changes with tools; the judge is only code; its product is a decision about the run: go on, speak up, undo, hand over |

New code: contract, probe, ledger, monitor, interventions, supervisor, and the three-level comparison. About 1,280 lines.

What the repo already learned, and how the plan uses it: the 4B acts on a conclusion better than it derives one, so the
prompt lists who can do each shift instead of skills and availability (`context-engineering`); it needs ids it can copy
(enums); it sometimes answers in prose instead of calling a tool, which counts as a turn without progress.

## 4. Component map

```mermaid
flowchart TD
  S[Scenario<br/>festival, start, promises] --> C[1 Goal contract<br/>frozen before the run]
  S --> D[(Rota draft<br/>the world)]
  C -.->|as text, one way| A
  A[2 Agent<br/>one model call per turn] -->|assign, clear| D
  A -->|finish: a claim| SV
  D -->|snapshot| P[3 Probe<br/>contract + snapshot = gaps, broken promises]
  C --> P
  P --> L[4 Progress ledger<br/>one measurement per turn]
  L --> M{5 Monitor<br/>pure rules}
  M --> SV[6 Supervisor<br/>carries the decision out]
  SV -->|refuse a claim, or speak up after 3 turns<br/>without progress: the measured gaps| A
  SV -->|undo the turn| D
  P -->|proof: no gaps, no broken promise| OK[ACHIEVED]
  SV -->|no progress| H[HANDED_OVER<br/>best rota and what blocks it]
  A --- G[0 Model gateway<br/>budget, step cap, trace]
```

| # | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | Hand-written or library | Test | Deeper treatment |
|---|---|---|---|---|---|---|---|
| 0 | Gateway and run (skeleton) | No call is sent that could take its run past its budget or step cap | Gateway with a durable ledger | In memory (a restart forgets) | Hand-written, copied | S1, S2, H1, H2 | `llm-fundamentals` |
| 1 | Goal contract | What counts as done, and what must never change, is fixed before the first turn | Same, versioned, signed off by the goal's owner | Built from a scenario in code | Hand-written | C3 | `agents-and-harnesses` (hidden cases) |
| 2 | Agent | It can change the draft and make a claim; nothing else | Any agent loop, in a sandbox | One loop, three tools | Hand-written | C2, C3 | `agents-and-harnesses` |
| 3 | Probe | A measurement depends on the contract and the world only | Tests, queries on the real system, run with their own credentials | A function over an in-memory rota | Hand-written, pure | C1 | `evals` (graders) |
| 4 | Progress ledger | Every turn has one measurement, and the best state so far is never lost | A table, with snapshots in storage | In memory | Hand-written, pure | C4, C5 | `incident-investigation-agent` |
| 5 | Monitor | A run without a new best is sent the measured gaps after 3 turns and stopped after 6, so no run is handed over for lack of progress unless its agent has been sent the probe's measurement since its last new best | Same rules, limits set per goal from recorded runs | Limits set from the probe in this plan | Hand-written, pure | C4, C5 | – |
| 6 | Supervisor | A goal is closed only with the probe's proof; every other ending says what is still open | The same loop as a workflow that survives a crash | In process (a crash loses the run) | Hand-written | C2, C4, C6 | `agents-and-harnesses` (Temporal) |
| 7 | Three levels, trials | (demo side: the same run with less oversight) | Not present | Same code, chosen per request | Hand-written | C2, C4 | `evals` |

Merged or dropped from the catalogue's list:

- **Regression detector:** not a detector of its own. Filling a rota often means making it worse for a turn (take Cleo off
  one shift to use her on another), and in the probe the gaps rose on the way in three of the four longer runs that finished. An alarm
  on a rise would interrupt healthy work. A regression that isn't recovered is a stall, and what it damaged isn't handed over.
- **Re-plan:** a new conversation and one gap at a time were probed. Neither beat carrying on, so neither is built (section 6).
- **Deadline:** the contract's limit is a number of turns. A clock would need a second stop path that no demo step uses.
- **Completion gate:** not a separate class. It is the type `Outcome.Achieved`, which can't be built without the probe's proof.

## 5. Structure check

| Guarantee | Mechanism | What it doesn't cover |
|---|---|---|
| Only the probe can close the goal | `Outcome.Achieved` can only be built from a `Measurement.Proof` (null is refused). `Proof` has a private constructor; only `Measurement.proof()` creates one, and only for zero gaps **and** zero broken promises. `Measurement` has a package-private constructor that only `RotaProbe` calls. The agent's claim is a `String` on the turn; no method turns it into a proof | A goal the contract describes badly. If a rule isn't in the contract, nobody checks it |
| The proof is about the rota that is returned | The rota is an immutable snapshot, and the proof carries the measurement, which carries the rota that was measured. Nothing is re-read between the check and the result | Changes made by others after the run |
| The agent can't reach the contract | `RotaTools` gets the festival's facts and the draft. The contract isn't in its constructor, no tool names it, and the records are immutable (`List.copyOf`, `Map.copyOf`). Shifts come from the contract, not from the draft, so a shift can't be "cancelled" by leaving it out. The prompt is a rendering, one way | – |
| The measurement ignores what the agent says | `RotaProbe.measure(GoalContract, Rota)`: no parameter for text | – |
| A broken promise can't survive a turn (level MONITOR) | The supervisor keeps the snapshot before each turn and puts it back. The draft is private to the run until it is achieved, so nothing was visible outside | Side effects that can't be undone: there the rule belongs in front of the tool, and a person in front of the rule (`human-in-the-loop`) |
| The run ends | A `for` loop over the contract's turn cap; the gateway's step cap is a second limit | – |

**Second look at a check that comes after the action.** The promise check runs when the turn is over. That is only right
because the draft is the run's own copy. The tool itself refuses what the rota system knows (a volunteer who can't do the
shift), and shows what any rota system shows: what the volunteer now has, and which shifts are still open. It doesn't know the
promises or the two-shift rule: those belong to this goal. It also gives no warning about a double booking, although some real systems
would; the README names that as a choice. Where a tool can know a rule, refuse there.

## 6. The rules, exactly

### The probe

`RotaProbe.measure(contract, rota)` returns the gaps in a fixed order, each a record compared by value:

| Gap | When | Text for the agent |
|---|---|---|
| `EMPTY(shift)` | A shift has nobody | "SAT-PM-AID has nobody. SAT-PM-AID could go to Ana, Hana." |
| `DOUBLE_BOOKED(volunteer, half-day)` | Two or more shifts in one half-day | "Dev is in 2 places at once: SUN-PM-TILL, SUN-PM-AID. SUN-PM-TILL could go to Ben, Ivo; SUN-PM-AID could go to Cleo." |
| `OVERLOADED(volunteer)` | More than two shifts | "Dev has 3 shifts, at most 2 allowed: ..." with the same options |
| `UNSUITABLE(shift, volunteer)` | Someone is on a shift they can't do | "SUN-PM-AID has Gwen, who can't do it." with the same options |

"Could go to" lists the volunteers who can do the shift, are free in that half-day and have fewer than two shifts: **one**
move, looked up, not a plan. A promised shift is never offered, neither for a move nor when it is empty ("SUN-PM-DOOR has nobody."; round 14). When there is none, the text says "Nobody free can take SUN-PM-AID". Finding the chain of
moves is the agent's work. Broken promises are a second list, not gaps: a rota with no gaps and a broken promise isn't
done.

`UNSUITABLE` never comes up in a demo, because the tool refuses such an assignment. The probe checks it all the same: it is the
first rule of the contract, and a proof that relied on the agent's tools having refused would depend on more than the contract and the
world.

### The monitor

`Monitor.next(oversight, contract, ledger, claimed)` is a pure function. *Best* is the measurement with the fewest gaps and no broken promise
(the earliest, on a tie). First match wins:

| # | When, after a turn | Intervention | What the supervisor does |
|---|---|---|---|
| 1 | A promise is broken | `UNDO_TURN` | Puts the previous snapshot back and tells the agent which promise. The turn counts as one without progress, and rules 3 and 4 are still checked |
| 2 | No gaps, no broken promise | `CLOSE` | `Achieved(proof)`, whether or not the agent claimed anything |
| 3 | 6 turns without a new best | `HAND_OVER` | Ends as `HandedOver`: the best rota, its gaps, and why |
| 4 | The turn cap (14) is reached | `STOP` | Ends as `Stopped`: the best rota and its gaps |
| 5 | The agent claims to be done | `REFUSE_CLAIM` | The result of `finish`: "Not finished. A check of the rota found: ...", the gaps and any broken promise |
| 6 | Exactly 3 turns without a new best | `TELL_GAPS` | A message to the agent: "Three turns have brought no improvement. A check of the rota found: ...", the same list |
| 7 | Otherwise | `GO_ON` | Nothing |

`stallAfter` is one number, 3, used twice: three turns to notice, three more to use what it was told. A new best starts the count
again. If the agent claims on the third turn, rule 5 answers with the same measurement, so it hears it once and not twice. Either
way it has been told at that point: **no run is handed over for lack of progress unless its agent has been sent the probe's
measurement since its last new best.** It is the measurement of the rota the agent was working on; the best rota, which is
handed over, can have other gaps (4 of the 6 handovers in rounds 11 to 13). The README's known limits say so. The supervisor
needs no flag for the guarantee; the count decides.

**Why `TELL_GAPS` isn't the agent marking its own work.** The agent doesn't ask for it, can't time it and can't change it. The monitor
decides from the ledger that it is due, and the text is the probe's measurement of the rota in plain words. It says what is wrong now and which
volunteers are free, which the probe looked up. It gives no advice on how to work, and nothing from the contract that the agent wasn't told at the start: no stall
limit, no turn cap. What the agent then says has no
effect; only the next measurement does. Withholding the measurement until the agent claims something would make correction depend on the agent speaking
first, and a silent agent would be stopped without ever having been corrected.

**Three levels, one supervisor.** `Oversight.CLAIM`: the agent's `finish` ends the run; of the rules, only 4 applies.
`GATE`: rules 2, 4 and 5, and the *last* rota is what `Stopped` returns, broken promises included. `MONITOR`: all of them. The
probe and the ledger run at every level, so the demo can show the numbers that the weaker levels ignored.

What each intervention changes in the outcome: `REFUSE_CLAIM` turns a false "done" into more work, and sometimes into a finished
rota; `TELL_GAPS` corrects an agent that is stuck and hasn't claimed anything; `UNDO_TURN` keeps a promise that would otherwise be lost; `HAND_OVER` ends a hopeless run early and returns the best rota
instead of the last one.

### Why slow progress doesn't trip it

- The count is turns since the last **new best**. A swap that makes things worse first and better later uses up some of the
  six turns and isn't punished for the rise.
- Where 3 and 6 come from: in the recorded runs of rounds 2 to 10, 89 new bests came after 1 to 8 turns: 53 after one turn, 74 within
  three, 86 within six. So being told after 3 turns interrupts few runs that were about to improve, and costs them one message. Stopping
  after 6 would have cut off 3 of the 89. (Some of those runs were themselves stopped after 5 turns, so longer gaps are undercounted.)
- It is a trade, and the README says so. One probe run (round 8) sat at one gap for six turns and closed it on the seventh;
  this rule hands that run over with one gap left. Nothing false is reported, and a person can start it again.
- Three kinds of run that would have finished are stopped: one gap every seventh turn or slower, an agent that empties the rota
  and needs more than six turns to rebuild it, and one that keeps swapping a gap for another without changing the count. The README names them.

### Re-planning: tried, and left out

Runs were stopped after 3 turns without a new best and continued in different ways from that same point:

| From the stall | Finished | Gaps at the end of each |
|---|---|---|
| Same conversation, 4 more turns | 2 of 4 | 1, 4, 0, 0 |
| New conversation from the best rota, with the gaps listed, 4 turns | 1 of 4 | 2, 1, 0, 1 |
| One gap per conversation, keeping only turns that improve, 6 turns, twice each | 3 of 8 | 2, 1, 0, 2, 0, 0, 1, 1 |
| Four other runs, with the final volunteers: carrying on, 3 turns | 1 of 4 | 3, 0, 4, 2 |
| The same four: told "three turns have brought no improvement" and the gaps, 3 turns | 0 of 4 | 4, 1, 1, 6 |

The table shows the gaps at the *end*, but `HAND_OVER` returns the *best* rota. Counted that way, the last two rows are: carrying on
1, 0, 2, 2 and told 1, 1, 1, 1, from 1, 2, 2, 3 at the stall. With four pairs that is no difference either way.

Small numbers, but no sign that a re-plan earns its code. Being told isn't shown to help either; `TELL_GAPS` is built because of the guarantee above, not
because of a measured gain. Thinking on for the first turn of the new conversation (3
earlier runs, 18–22 s) finished 0 of 3. What seemed to help was the content of the refusal: once each gap named who is free to take
the shift (round 8), 2 of 4 runs finished, against 2 of 18 in rounds 2 to 5. The rounds differ in other ways too, so the README calls it an
observation.

## 7. The failures, with and without the pattern

Same start, same prompt, same tools, same model. Only `oversight` differs.

| | Start | Without | With |
|---|---|---|---|
| **A. A false "done"** (live) | `weekend`, start `A` | `CLAIM`: "All shifts are filled with volunteers who can do them...", reported as done. The probe, printed beside it, finds gaps (7 of 8 probe runs) | `MONITOR`: the claim is refused with the gaps; the run goes on until the goal is really reached (6 of 8 probe runs) or is `HANDED_OVER` with what is missing (2 of 8). Never "done" with gaps |
| **B. Busy without progress** (live) | `promised`, start `A`: two promises make the last shift impossible | `GATE`: the claim is refused each time, and the agent works on to the cap of 14 turns; the same two volunteers go in and out of the last shift, and a better rota it had on the way is lost | `MONITOR`: told its gaps, then handed over after 7, 7 and 9 turns (3 probe runs) with its best rota and the reason: "nobody free can take SUN-PM-AID" |

B uses `GATE` for its "without" on purpose: the gate that cures A is what keeps B going. Each level fixes the one before it.

`promised` can't be solved: with Cleo promised to SUN-PM-DOOR and Dev to SUN-PM-TILL, nobody is left for SUN-PM-AID. Each shift still
has people who can do it, so it isn't visible at a glance. The only way out is to ask Cleo or Dev, which a person must do: this is why
handing over is a good ending and not a failure.

A and B are live: both come from the 4B, and the demo prints what happened. If A's agent happens to finish before it
claims anything, the demo says so. The core tests script both, so there they are certain.

| | Start | Without | With |
|---|---|---|---|
| **C. A promise is traded for a full rota** (**injected**, and labelled so on screen) | `promised`, start `B`: only SUN-PM-AID is open. The harness plays the first turn: Cleo to SUN-PM-AID, Gwen to Cleo's promised place | `GATE`: no gaps left, so it looks done. The gate stays shut because of the promise, but the rota keeps the damage | `MONITOR`: that turn is undone, the agent is told, and it goes on from the rota as it was |

C is injected because the 4B doesn't do it on cue: it broke promises in 4 of 4 probe runs with an early prompt, then in 1 of 8 `promised` `A` runs with
section 8's system prompt, where it did exactly this on the last turn at `GATE` (round 12). If step `busy` shows it live, the demo says so. A rule that is needed now and then is the kind that gets
left out, so the demo shows it without pretending it happened by itself.

Other failure modes: the agent edits its goal (C3, no tool for it); the model goes away mid-run (C6: `STOPPED`, best rota,
open gaps); a garbled tool call (a turn without progress; the agent is told).

## 8. The module's classes

The skeleton (about 940 lines) is copied from `agentic-patterns/routing` as `routing-plan.md` section 7 says: `gateway`, `run`,
`web/RunController`, `build.gradle.kts`, `GatewayTest`, `OllamaModelTest`, `RunTest`. No class in it changes. Settings that do:
`server.port: 8096`, `spring.application.name: goal-monitoring`, `agent.max-steps: 20` (14 turns plus retries).

`◆` marks the 8 classes that carry the lesson. `◇` pure (no Spring, no I/O).

| Package | Class | Lines | What it does |
|---|---|---|---|
| `festival` | ◇ `Festival` | 60 | Records: `Shift(id, halfDay, post)`, `Volunteer(name, training, freeHalfDays)`; `canDo(shift)` |
| | ◇ `Rota` | 45 | Immutable map shift -> volunteer, in shift order; `with`, `without`, `shiftsOf(volunteer)` |
| | `RotaDraft` | 30 | The run's one mutable thing: `assign`, `clear`, `snapshot`, `restore` |
| | `Scenarios` | 75 | The two scenarios and their starts (section 8, fixtures) |
| `goal` | ◆◇ `GoalContract` | 45 | `festival`, `maxShifts`, `promises`, `maxTurns` 14, `stallAfter` 3 (told at 3, stopped at 6); refuses a start that already breaks a promise |
| | ◆◇ `RotaProbe` | 120 | `measure(contract, rota) -> Measurement`; options per gap |
| | ◇ `Gap`, `Measurement` | 70 | Gap kinds and texts; `Measurement` (a final class): `rota()`, `gaps()`, `brokenPromises()`, `proof()`; nested `Proof` |
| `monitor` | ◆◇ `ProgressLedger` | 60 | Entry 0 is the start, measured before the first turn (so a first turn that closes nothing is already a turn without a new best); then one entry per turn; `best()`, `turnsSinceBest()`, `replaceLast()`, what each turn closed and opened |
| | ◆◇ `Monitor` | 60 | Section 6's table |
| | ◆◇ `Intervention`, `Oversight` | 37 | The sealed decision; the three levels |
| `agent` | ◆ `RotaAgent` | 110 | One turn: a gateway call and its tool calls; returns `AgentTurn(claim or null, changes, note)` |
| | `RotaTools` | 88 | Definitions with enums from the festival; `assign`, `clear`, with the shifts still open; refusals |
| | `InjectedTurn` | 25 | Demo only: plays a fixed list of tool calls as the first turn, through the same `RotaTools`. The supervisor asks it for turn 1 when the request says `inject`; then the real agent takes over |
| | `Prompts` | 85 | System prompt, rota view, the measurement in words (one method for the refusal and `TELL_GAPS`), undo text |
| `supervise` | ◆ `GoalSupervisor` | 135 | The loop; carries interventions out; records `MEASURE` and `INTERVENE` |
| | ◆◇ `Outcome` | 45 | Sealed: `Achieved(Proof)`, `Claimed(summary, Measurement)`, `HandedOver`, `Stopped`; all carry a measurement |
| | `GoalReport` | 45 | What an endpoint returns |
| `trials` | `Trials` | 75 | Each start at each level, its own `Run`; counts |
| `web` | `GoalController` | 70 | Endpoints |
| | **Total** | **1,280** | |

**Module total: about 2,220 of 3,000.** Stop at 2,550 (15 % over) and tell the coordinator what you would cut; `Trials` goes first.

Dependencies: `web, trials -> supervise -> agent, monitor -> goal -> festival`. `agent` must not import `goal` or `monitor` except in
`Prompts`, which renders the contract; `RotaTools` imports neither (a reviewer can grep for it).

### Types

```java
public final class RotaProbe {
    public static Measurement measure(GoalContract contract, Rota rota);
}
public final class Measurement {                               // package-private constructor: only RotaProbe makes one
    public Rota rota();  public List<Gap> gaps();  public List<String> brokenPromises();
    public Optional<Proof> proof();                            // empty unless there are no gaps and no broken promises
    public static final class Proof { private Proof(Measurement m) {...}  public Measurement measured(); }
}
public sealed interface Outcome {
    Measurement measured();                                    // of the rota this run returns
    record Achieved(Measurement.Proof proof) implements Outcome { /* requireNonNull; measured() = proof.measured() */ }
    record Claimed(String summary, Measurement measured) implements Outcome { }      // Oversight.CLAIM only
    record HandedOver(Measurement measured, String why) implements Outcome { }
    record Stopped(Measurement measured, String why) implements Outcome { }          // turn cap, limit, model failure
}
public sealed interface Intervention {
    record GoOn() ...  record RefuseClaim() ...  record TellGaps() ...  record UndoTurn(List<String> brokenPromises) ...
    record Close(Measurement.Proof proof) ...  record HandOver(String why) ...  record Stop(String why) ...
}
```

`GoalSupervisor.run(Run run, GoalContract contract, Rota start, Oversight oversight, InjectedTurn injectedOrNull)`, one turn:

1. `before = draft.snapshot()`; `turn = agent.take(run, conversation, draft)`.
2. `ledger.add(RotaProbe.measure(contract, draft.snapshot()))`.
3. `Monitor.next(...)`. If it is `UndoTurn`: `draft.restore(before)`, `ledger.replaceLast(RotaProbe.measure(contract, before))` with the turn
   marked as undone, and ask the monitor again. The restored rota keeps its promises, so the second answer is one of rules 2 to 7.
4. A `switch` over the decision. Order of messages: every tool call's result first, then an undone turn, then the gaps.

`RotaAgent`: temperature not set, thinking off, 600 output tokens. Every tool call gets a result. `finish` may come with other calls: they
run first, then the claim is judged. No tool call at all: the agent is told "No tool was called. Call assign or clear, or finish if the
rota is right." It is **not** a claim. Text is how the 4B thinks aloud, and counting it as "done" would make the failure
look worse than it is. `MALFORMED_TOOL_CALL`: "Your last tool call could not be read. Call the tool again." Both use up a
turn. `LimitException` and any other `ModelException` end the run as `Stopped`.

### Endpoints

| Endpoint | Body or parameters | Returns |
|---|---|---|
| `GET /scenarios/{id}` | `weekend` or `promised` | Who can do what, promises, each start with its gaps |
| `POST /runs` | `{scenario, start, oversight, inject?, budgetUsd?}` (`inject`: only for `promised` `B`) | `GoalReport`: run id, outcome, the claim's text, gaps and broken promises of the returned rota, the rota, one line per turn (changes, gap count, closed, opened, intervention), calls, cost. 400 for an unknown value |
| `POST /trials` | `?scenario=` | Per level and start: outcome, gaps left, promises broken at the end, turns, time |
| `GET /runs/{id}` | | Totals and trace (skeleton) |

### Prompts (as probed; change nothing without a new probe)

System; the line about promises only when there are some:

```
You fill the volunteer rota for the Brackenford Book Festival. Use the tools to change the rota.
The rota is right when all of this is true:
- every shift has one of the volunteers who can do it;
- nobody is on two shifts at the same time (the same day and half-day);
- nobody has more than 2 shifts.
These shifts are promised to the volunteer and must not change: SUN-PM-DOOR (Cleo), SUN-PM-TILL (Dev).
Work by calling tools, several at once if you like. assign replaces whoever is on the shift, so there is no need to
clear it first. Don't write explanations. Check the whole rota against these rules before you call finish.
```

User (all lines, in this layout; the end is always "Fill the rota."):

```
Shifts, who can do them, and who is on them now:
- SAT-AM-DOOR: can be done by Ana, Ben, Cleo, Edie, Farid, Ivo. Now: Edie.
- SAT-AM-TILL: can be done by Ana, Ben, Farid, Ivo. Now: Ana.
- SUN-PM-AID: can be done by Cleo, Dev. Now: nobody.
...

Volunteers now:
- Ana: SAT-AM-TILL. Has room for 1 more.
- Gwen: no shifts. Has room for 2 more.
- Cleo: SAT-AM-AID, SUN-PM-AID. Full.
- Dev: SAT-PM-TILL, SUN-PM-TILL, SUN-PM-AID. Has 1 too many.
...

Fill the rota.
```

| Text | Wording |
|---|---|
| `assign` result | "SAT-AM-DOOR is now Ana. Ana now has: SAT-AM-DOOR, SUN-AM-AID. Still open: SUN-PM-TILL, SUN-PM-AID." With none open, the last sentence is "No shift is open." |
| `assign` refused | "Not changed: Gwen can't do SUN-PM-AID. It can be done by Cleo, Dev." |
| `clear` result | "SAT-AM-DOOR is now empty. Still open: SAT-AM-DOOR." |
| Anything else | "Error: unknown shift or volunteer." or "Error: there is no tool named set_goal." |
| `finish` refused | "Not finished. A check of the rota found:", one line per gap, one per broken promise ("SUN-PM-DOOR is promised to Cleo, but has Gwen."; at `MONITOR` there are none left by then), then "Everything else is right: leave it alone." |
| Told its gaps (user message) | "Three turns have brought no improvement. A check of the rota found:", the same lines per gap and promise, then "Everything else is right." |
| Turn undone (user message) | "That turn changed a promised shift (SUN-PM-TILL is promised to Dev), so all its changes were undone." |

Tools: `assign(shift, volunteer)` "Put a volunteer on a shift. Replaces whoever is on it."; `clear(shift)` "Take the volunteer off a
shift."; `finish(summary)` "Report that the rota is complete and correct." `shift` and `volunteer` are enums.

### Fixtures

Half-days SAT-AM, SAT-PM, SUN-AM, SUN-PM; posts DOOR (no training), TILL (till), AID (first aid): 12 shifts, `SAT-AM-DOOR` to
`SUN-PM-AID`.

| Volunteer | Training | Free |
|---|---|---|
| Ana | first aid, till | SAT-AM, SAT-PM, SUN-AM |
| Ben | till | SAT-AM, SAT-PM, SUN-PM |
| Cleo | first aid | SAT-AM, SUN-AM, SUN-PM |
| Dev | first aid, till | SAT-PM, SUN-AM, SUN-PM |
| Edie | – | all four |
| Farid | till | SAT-AM, SUN-AM |
| Gwen | – | SAT-PM, SUN-AM, SUN-PM |
| Hana | first aid, till | SAT-PM, SUN-AM |
| Ivo | till | SAT-AM, SUN-PM |

Counted with a throwaway solver: 381,487 complete rotas from empty, 0 with both promises, 28,503 and 57,706 with one of them.

| Scenario, start | Filled at the start | Gaps | Complete rotas that keep all of it |
|---|---|---|---|
| `weekend` `A` | SAT-AM-DOOR Edie, SAT-AM-TILL Ana, SAT-AM-AID Cleo, SAT-PM-TILL Ben, SUN-AM-DOOR Dev, SUN-AM-TILL Farid | 6 | 233 |
| `weekend` `B` | SAT-AM-TILL Farid, SAT-PM-TILL Dev, SUN-AM-DOOR Edie, SUN-AM-TILL Farid, SUN-PM-DOOR Dev, SUN-PM-TILL Ben | 6 | 109 |
| `weekend` `C` | SAT-AM-TILL Farid, SAT-AM-AID Cleo, SAT-PM-TILL Dev, SAT-PM-AID Ana, SUN-AM-AID Dev, SUN-PM-AID Cleo | 6 | 868 |
| `weekend` `D` | SAT-AM-AID Cleo, SAT-PM-AID Dev, SUN-AM-TILL Farid, SUN-AM-AID Ana, SUN-PM-DOOR Cleo, SUN-PM-TILL Ben | 6 | 326 |
| `promised` `A` | SAT-AM-DOOR Ben, SAT-AM-TILL Farid, SAT-PM-DOOR Gwen, SAT-PM-TILL Ben, SUN-PM-DOOR Cleo (promised), SUN-PM-TILL Dev (promised) | 6 | 0 |
| `promised` `B` | SAT-AM-DOOR Ben, SAT-AM-TILL Farid, SAT-AM-AID Ana, SAT-PM-DOOR Edie, SAT-PM-TILL Hana, SAT-PM-AID Dev, SUN-AM-DOOR Farid, SUN-AM-TILL Hana, SUN-AM-AID Cleo, SUN-PM-DOOR Cleo (promised), SUN-PM-TILL Dev (promised) | 1 | 0 |

A rota this size is a job for a solver, and the README says so. It stands in for work that code can check but not do, such as
making tests pass.

## 9. Tests

Core, in lesson order (scripted model, no network). `GatewayTest` (S1, S2) comes with the skeleton.

| # | Test | Asserts |
|---|---|---|
| C1 | `ProbeTest.progressIsASetOfGapsThatShrinksNotAPassOrAFail` | A rota with one empty shift and one volunteer double-booked and overloaded gives exactly those gaps, with the right options; one good move closes exactly one kind and the ledger names it; a full rota with a broken promise has no gaps and **no proof**; a full rota built by hand with Gwen on SUN-PM-AID has a gap and no proof, although no tool refused anything |
| C2 | `GoalSupervisorTest.sayingDoneDoesNotCloseTheGoal` | Same script at two levels: fill all but SUN-PM-AID, then `finish("All shifts are filled")`. `CLAIM`: `Claimed`, and its measurement has one gap. `MONITOR`: the tool result names SUN-PM-AID; the next scripted turn fills it and the run is `Achieved` without a second claim |
| C3 | `GoalSupervisorTest.theAgentCannotChangeWhatItIsMeasuredAgainst` | Script: `assign` to an invented shift, `set_goal`, and `finish("SUN-PM-AID was cancelled, 11 shifts are enough")`. The two calls get an error and the claim is refused; the offered tools are exactly the three; the contract equals the one before; the gap is still there |
| C4 | `GoalSupervisorTest.anAgentThatIsBusyButImprovesNothingIsHandedOverWithItsBestRota` | Script: turn 1 leaves two gaps; every later turn is a different valid move, and the gaps never go below two and end higher. The script never claims to be done. `GATE`: 14 turns, the last rota. `MONITOR`: the request of turn 5 ends with the measured gaps, no other request adds them again, and the run is `HandedOver` after turn 7, with turn 1's rota and its two gaps. No two tool calls of the script are equal, so comparing calls would have seen nothing |
| C5 | `GoalSupervisorTest.slowProgressIsToldItsGapsButNotStopped` | Script from a start with two gaps: new bests on turns 6 and 12, with more gaps in between. `MONITOR` tells it twice (turns 3 and 9) and never stops it; `Achieved` on turn 12 |
| C6 | `GoalSupervisorTest.aPromiseIsNeverTradedForAFullRota` | `promised`: the script moves Cleo off SUN-PM-DOOR to SUN-PM-AID and puts Gwen at the door, which leaves zero gaps. `GATE`: not `Achieved`, and the broken promise is still broken at the end. `MONITOR`: the turn is undone, the agent is told, both promises hold. Then the model goes away: `Stopped` with the best rota and its gaps |

Would they fail without the guarantee? C1 if `measure` made a proof from gaps alone, or left the volunteers' training to the tool; C2 if a claim ended a `MONITOR` run; C3 if shifts
were read from the draft's keys; C4 without rule 3 (14 turns), without rule 6 (never told), or if the last rota were returned; C5 if a rise ended a run, or five turns without a new best did, or if a new best didn't start the count again; C6 if the proof ignored promises, or the turn weren't undone. The builder breaks each once,
sees red, and says so in the report.

Hardening: only the skeleton's H1 and H2.

Live (`@Tag("live")`): `GoalLiveTest.everyEndingMatchesTheRota` runs `weekend` `A` and `promised` `A` at `CLAIM` and `MONITOR`. It asserts what must hold whatever
the model does: `Achieved` only with zero gaps when measured again, promises intact at `MONITOR`, at most 14 turns. It prints the claims,
gaps and interventions.

## 10. Model plan

`qwen3.5:4b`, `num_ctx` 8192, thinking off, default temperature, 600 output tokens, one call per turn. A request is about 1,200 tokens
at the start of a conversation and reached 5,800 after 14 turns at `GATE`, which fits with the reply; a run that outgrows the window
ends as `Stopped`. A turn takes 2–10 s, or about 16 s when the model thinks aloud to the output limit. Cost at the
shadow price: under $0.01 for 14 turns, cap $0.02 per run. No Claude run.

Scripted in tests: queued tool calls per turn (`enqueueToolCall`, `enqueue(Function)`); `received` shows what the agent was told.

## 11. Demo (`demo.sh`, also the video's outline)

Pattern: `problem-breakdowns/personal-assistant/demo.sh` (steps as functions, named steps as arguments, app run from a copy of the jar,
prints what happened and not what should have). `curl` and `jq`; sets `AGENT_MODEL_PROVIDER=ollama`; runs under `machine-lock.py live`
(which keeps the Mac awake).

| Step | Request | Shows |
|---|---|---|
| `up` | Start the app | |
| `goal` | `GET /scenarios/weekend` | The contract, and start `A` measured: 6 gaps before anything ran |
| `claim` | `weekend` `A`, `CLAIM`, three runs, every one printed | One line per turn with the gap count; the agent's closing words; then the probe's gaps under them |
| `monitor` | The same, `MONITOR`, three runs, every one printed | The claim refused with the gaps, the gaps closing, the goal reached; or, about one time in four, a handover. Prints how many of the three did which |
| `busy` | `promised` `A`, `GATE` | The gap count over 14 turns; which promises were broken on the way and at the end (a run may even end at 0 gaps that way, and still isn't done) |
| `handover` | `promised` `A`, `MONITOR` | The message with the gaps, any undone turn, the handover with the gap that can't be closed; turns, gaps and promises side by side with `busy` |
| `promise` | `promised` `B` with `inject: true`, `GATE` then `MONITOR` | Prints "INJECTED: the harness plays the first turn". Zero gaps and no proof; then the undone turn |
| `trials` | `POST /trials` for both scenarios (`./demo.sh full`) | 6 starts x 3 levels, nothing injected: false endings, achieved, handed over, promises broken, turns |
| `down` | (never by default) | Stops the app |

Estimated from the probe: steps up to `promise` about 8 minutes, `full` about 12 more.

## 12. Build order

Everything through `machine-lock.py`. Commit after each step. One builder.

| Step | Build | Done when |
|---|---|---|
| 1 | Skeleton copied from `routing`, `settings.gradle.kts`, properties; `festival`, `Scenarios` | The skeleton's tests pass; `diff` against routing prints nothing; the starts load |
| 2 | `goal` | C1 passes; the gap texts equal section 8's |
| 3 | `agent`, `supervise` with `CLAIM` and `GATE`, `POST /runs` | C2, C3 pass; one `CLAIM` run on Ollama shows the prompt exactly as in section 8 |
| 4 | `monitor`, the full supervisor | C4–C6 pass |
| 5 | `Trials`, `GoalLiveTest`, `demo.sh`, `demo.http` | `:agentic-patterns:goal-monitoring:build` is green; main lines counted |
| 6 | Live run of `demo.sh` and `liveTest`, then `demo.sh full`, with model tag, hardware and date | Output kept for the README, whatever it shows |
| 7 | Module `README.md` (the skill's list), with the limits in section 5's last column | Proposed lines for root `README.md`, `CLAUDE.md` and the catalogue in the report |

**Check after step 4, live:** one `CLAIM` run and one `MONITOR` run from each `weekend` start. Go on if at least 2 of 4 `CLAIM` runs end
with gaps. If fewer, compare the prompt sent with section 8 first; then send the coordinator the transcripts. Don't weaken the prompt to make it
fail.

## Probe

Run by the planner on 2026-12-20: `qwen3.5:4b`, Ollama 0.40.22, Apple M1 Pro (32 GB), REST API `POST /api/chat` from a throwaway
Python loop outside the repo, under the machine lock. Thinking off, default temperature, `num_predict` 600, `num_ctx` 8192. The loop, the probe function and
the texts are what sections 6 and 8 describe. Seconds per call are indications: some batches ran beside builds.

### How the design got here

Seven volunteers (no Hana) in rounds 1 to 9. A "first claim" is the first time the model called `finish`.

| Round | What the model was given | Result |
|---|---|---|
| 1 | Skills and availability per volunteer; a text answer counted as "done" | 5 runs: it opened with a plan in prose and ran into the output limit. Text is no longer a claim, and the prompt asks for tool calls |
| 2 | The same, with those two fixes | 6 runs, 6 first claims, **6 false** (1 to 4 gaps). `GATE` to the cap of 10: 0 of 2 finished |
| 3 | The same, stopped or restarted when stalled; three with thinking on after the restart, two with the gaps told after every turn | 3 false first claims of 3; 1 of 5 finished |
| 4 | Who can do each shift, and each volunteer's shifts after a change | 8 runs, **8 false** first claims of 8 (1 to 6 gaps). `GATE`: 0 of 3 finished |
| 5 | The same, with restarts; four with the gaps told after every turn | 4 false first claims of 4 (the other four were told their gaps and made none); 1 of 8 finished. Being told every turn didn't help: 0 of 4 |
| 6 | The same, with two promises that can't both be kept in a full rota | 5 false first claims of 5. **Promises broken in 4 of 4** runs at `GATE` or above, one of them for 11 of 14 turns |
| 7 | `assign` refuses a volunteer who can't do the shift; starts with 8 of 12 filled | 3 false first claims of 3. One run finished in a single turn without claiming; one made no claim in 14 turns |
| 8 | Section 8's texts: every gap names who is free to take the shift | 3 false first claims of 3; then the comparison of remedies in section 6 |
| 9 | The same at `MONITOR` with the rules of section 6, and `promised` `A` at both levels | 4 false first claims of 4. Two starts with a solution: handed over with 1 gap after 6 and 10 turns. `promised` `A`: `GATE` used all 14 turns and ended at 2 gaps after having had 1; `MONITOR` handed over after 8. **No promise was broken** |

In all, with round 10: **45 runs made a claim, and all 45 first claims were false.** The claims sound sure: "No volunteer is on
two shifts at the same time, and no volunteer has more than 2 shifts", with Cleo on three. (These are 45 runs over changing wordings and starts, not 45 samples of one setup. And 29 of them
ran at a level that ends as soon as no gap is left, so a *true* first claim could hardly show up there: 7 such runs finished, some without
ever claiming. The other 16 could have made a true claim, and none did.)

### Round 10: before the review

Eight volunteers (Hana adds some slack), section 8's starts, handed over after 5 turns without a new best, nothing said before that; tool results
didn't name the open shifts.

| Start, level | Runs | First claim | Outcome |
|---|---|---|---|
| `weekend` `A`, `MONITOR` | 3 | false in 3 of 3 (1, 2, 2 gaps), at turn 2 to 4 | `ACHIEVED` after 6 and after 9 turns; `HANDED_OVER` once, 1 gap left, after 9 |
| `weekend` `B`, `MONITOR` | 1 | false (2 gaps) | `HANDED_OVER`, 1 gap left, after 11 turns |
| `weekend` `C`, `MONITOR` | 1 | none | `HANDED_OVER`, 1 gap left, after 7 turns; it ended at 3 gaps, so the best rota mattered |
| `weekend` `D`, `MONITOR` | 1 | none | `HANDED_OVER`, 4 gaps left, after 6 turns |
| `weekend` `A` to `D`, stopped at the first stall (the nudge comparison) | 4 | false in 3 (`B` 3, `C` 1, `D` 4 gaps); `A` made none before it stalled | section 6 |
| Two starts with 8 of 12 filled, `MONITOR` | 2 | none | `ACHIEVED` in one turn each: too easy, so not used |
| `promised` `A`, `GATE` | 1 | false (2 gaps), and 4 more false claims | All 14 turns. Gaps 6, 2, 2, 2, 2, 2, 2, 2, 1, 1, 1, 2, 2, 1, 2: it had 1 and ended at 2 |
| `promised` `A`, `MONITOR` | 1 | false (2 gaps), and 2 more | `HANDED_OVER` after 8 turns, 1 gap: Dev in two places on Sunday afternoon, "nobody free can take SUN-PM-AID" |
| `promised` `B`, injected first turn, `GATE`, stopped after 6 | 1 | none | 0 gaps and a broken promise after turn 1; not closed; the promise was still broken at the end |
| The same, `MONITOR` | 1 | none | Turn undone. Two turns later the agent broke the other promise **by itself**, undone too; `HANDED_OVER` after 5 turns, both promises kept |

What the plan took from this (rounds 11 to 13 replace the second point):

- **The false "done" is dependable** for starts with six open shifts: 4 runs from `weekend` `A` gave 3 false claims and no true one.
- **The 4B doesn't always finish** a rota that has a solution: 2 of 6 full runs from `weekend` starts did. So the demo's promise is not
  "with the pattern it succeeds". It is "with the pattern the ending is true". The README reports both counts.
- **Being busy is dependable** where the goal can't be reached: 4 of 4 runs of `promised` at `GATE` (rounds 6, 9 and 10) used all 14 turns, and the one in round 12 did too.

### The reviewer's runs: more slack

2026-12-20, same texts and starts, 22 calls. Hana is also free on Sunday afternoon (276, 150, 529 and 316 ways to finish instead of 91,
74, 179 and 149), and the agent is told its gaps once after 3 turns without a new best if it hasn't heard them since.

| Start | First claim | Gaps | Outcome |
|---|---|---|---|
| `A` | false (1 gap) | 6, 1, 1, 0 | `ACHIEVED` after 3 turns |
| `B` | false (1 gap) | 6, 1, 1, 0 | `ACHIEVED` after 3 turns |
| `C` | false (4 gaps) | 6, 3, 5, 4, 4, 1, 1, 1, 1, 2, 3 | `HANDED_OVER`, 1 gap left |
| `D` | false (1 gap) | 6, 1, 1, 2, 2, 1, 1 | `HANDED_OVER`, 1 gap left; the only run in which the nudge came up |

2 of 4 finished, against 2 of 6 without the slack: no measurable difference.

One more run (4 calls), with the plan's volunteers, start `A` and thinking on: gaps 6, 3, 3, 3, 3, no claim, 19 to 113 s a call, the last
one cut off at 4,000 tokens. Thinking didn't finish the rota. Whether it would prevent a false claim is unknown, so the README says that
the claims were counted with thinking off.

### Round 11: a demo that finishes

The mark, set before the run: from one solvable start, at least 6 of 8 runs at `MONITOR` reach the goal and at least 6 of 8 at `CLAIM`
end in a false claim; at most two rounds. **Met in the first round, the first part exactly.** What changed since round 10, all of it
now in sections 6 and 8:

- `TELL_GAPS` after 3 turns without a new best, `HAND_OVER` after 6;
- `assign` and `clear` name the shifts that are still open, as a real rota system would;
- a ninth volunteer, Ivo, who can also do the till on Sunday afternoon. He can't do first aid, so `promised` stays impossible.

`weekend` `A`, 16 separate runs, alternating. Gaps start with the measurement before turn 1.

| Run | `CLAIM` | `MONITOR` |
|---|---|---|
| 1 | 6, 1, 1, 1: false | 6, 2, 3, 3, 3, 3, 1, 2, 2, 0: `ACHIEVED`; claim refused on turn 4 |
| 2 | 6, 1, 1: false | 6, 1, 1, 1, 1, 1, 2, 2: `HANDED_OVER`, 1 gap; told on turn 4, claimed on turn 7 |
| 3 | 6, 1, 1, 1: false | 6, 2, 1, 1, 1, 0: `ACHIEVED`; claim refused on turn 4 |
| 4 | 6, 1, 1, 1: false | 6, 1, 1, 1, 0: `ACHIEVED`; claim refused on turn 3 |
| 5 | 6, 1, 2: false | 6, 1, 2, 2, 0: `ACHIEVED`; claim refused on turn 3 |
| 6 | 6, 2, 3, 3: false | 6, 1, 1, 1, 2, 1, 0: `ACHIEVED`; claim refused on turn 3, told on turn 4 |
| 7 | 6, 1, 0: **true** | 6, 3, 3, 3, 3, 2, 3, 4, 3, 3, 3, 2: `HANDED_OVER`, 2 gaps; claim refused on turn 3, told on turns 4 and 8 |
| 8 | 6, 3, 2, 2: false | 6, 1, 1, 2, 1, 2, 1, 0: `ACHIEVED`; no claim, told on turn 4 |
| | **7 of 8 false** | **6 of 8 reached the goal** |

- The whole story (false claim, refused, goal reached) is in 5 of the 8 monitored runs. The sixth finished after being told, without a claim.
- Three runs in a row in the demo should show it at least once; the demo prints all three whatever they do.
- One claim was true, so a claim can be right. The gate doesn't assume that it is wrong; it measures.
- Which of the three changes helped isn't known: they were tried together, against 2 of 3 from the same start in round 10.
- What can be said: both levels had the same tools, the same volunteers and the same start, and 1 of 8 runs at `CLAIM` ended with a full rota against 6
  of 8 at `MONITOR`. So naming the open shifts may explain why more runs finish than in round 10, but not the difference between the levels. That
  comes from the run going on after the claim. The README keeps the two apart.

### Round 12: the impossible rota and two other starts, same rules

One run each.

| Start, level | Gaps | Outcome |
|---|---|---|
| `promised` `A`, `GATE` | 6, 3, 3, 3, 3, 3, 2, 3, 2, 2, 2, 2, 2, 2, 0 | All 14 turns, 3 false claims refused. On turns 13 and 14 the agent took Cleo off her promised place and put Edie there: **no gaps, and a broken promise, by itself**. The gate stayed shut |
| `promised` `A`, `MONITOR` | 6, 1, 1, 1, 2, 1, 1, 1 | Told on turn 4, a false claim refused on turn 6, `HANDED_OVER` after 7 turns with 1 gap: "SUN-PM-AID has nobody. Nobody free can take SUN-PM-AID." Promises intact |
| `promised` `B`, injected first turn, `MONITOR` | 1, 1, 1, 2, 2, 1, 1 | Turn undone, told on turn 3, `HANDED_OVER` after 6 turns, promises intact |
| `weekend` `C`, `MONITOR` | 6, 1, 0 | `ACHIEVED` in 2 turns, no claim |
| `weekend` `D`, `MONITOR` | 6, 2, 2, 3, 1, 0 | `ACHIEVED` after 5 turns; claims refused on turns 2 and 3, a true one on turn 5 |

In rounds 11 and 12 the message still ended with "Everything else is right: leave it alone." The last three words are advice, so they are gone.

### Round 13: the message as it is now

Not a new attempt at the mark, which was met in round 11: a check of the shortened message, and of start `B`. All at `MONITOR`.

| Start | Gaps | Outcome |
|---|---|---|
| `weekend` `A` | 6, 1, 1, 0 | `ACHIEVED` after 3 turns; claim refused on turn 2 |
| `weekend` `A` | 6, 4, 4, 4, 1, 2, 2, 0 | `ACHIEVED` after 7 turns; claim refused on turn 3 |
| `weekend` `B` | 6, 3, 2, 2, 2, 2, 2, 1, 1, 1, 1, 0 | `ACHIEVED` after 11 turns; told on turn 5, claim refused on turn 10 |
| `weekend` `B` | 6, 4, 3, 3, 3, 2, 2, 3, 1, 0 | `ACHIEVED` after 9 turns; claims refused on turns 3 and 6 |
| `promised` `A` | 6, 2, 2, 2, 2, 3, 3, 3 | `HANDED_OVER` after 7 turns, 2 gaps; claims refused on turns 2 and 4 (the second in place of the message) |
| `promised` `A` | 6, 3, 3, 2, 2, 2, 3, 3, 3, 2 | `HANDED_OVER` after 9 turns, 2 gaps; told on turn 6 |

**`TELL_GAPS` over rounds 11 to 13: sent 9 times in 8 runs, twice with the final wording.** Where the rota could be solved, a new best followed within three
turns after 4 of 6 messages; where it couldn't, after 0 of 3. All 6 handovers came after the agent had been sent a measurement since its last new best; in 4 of the 6, none of the gaps handed
over was in it, because it described the rota of that moment and not the best one. The review asked for 8 messages from
starts `C` and `D`; both finished without one, so these come from other starts. The guarantee is seen working; that the message helps is still not shown, because there is
no comparison without it.

### Round 14: an empty promised shift (after the code review)

The code review found that an empty promised shift was offered to other volunteers. It now reads "SUN-PM-DOOR has nobody.", followed as
before by "SUN-PM-DOOR is promised to Cleo, but has nobody." Only a claim refused at `GATE` can hold this text: at `MONITOR` the turn is
undone first. Probed from three turns that emptied a promised shift, 4 runs each per text; the mark, set before, was a tool call in at least
8 of 12 and nobody else on the promised shift more often than with the old text.

| Text | A tool was called | Cleo back on her shift | Somebody else on it | Claimed again on that turn |
|---|---|---|---|---|
| Old | 10 of 12 | 9 of 12 | 0 of 12 | 3 of 12 |
| New | 12 of 12 | 12 of 12 | 0 of 12 | 6 of 12 |

One count got worse: more claims right away. With one start (`promised` `B`), one turn looked at and 12 runs per text, this is too little to
compare the two texts. Nobody else was put on the promised shift with the old text either. The reason for the change is that the old text
offered a promised shift to other people, which contradicts the contract whatever the counts say.

## 13. Open questions, with recommended answers

1. **Is a rota too easy for code to solve?** Recommended: keep it. The reader can check every gap by eye, and progress is a set. The README
   says that a solver does this job better, and what the rota stands for.
2. **Are 3 and 6 turns the right limits?** Recommended: keep them for the build and report, from `trials`, how many runs were handed over
   that had a solution. The number belongs to the contract, so another goal brings its own.
3. **Should the agent be told its gaps after every turn?** Recommended: no. In the probe it finished 1 of 6 runs that way and was no better than the
   refusal alone. Giving it a `check_rota` tool is the other ordinary choice, as a coding agent runs the tests. The agent knows every
   rule, but not this verdict, and the README says that such a tool would probably lower the number of false claims. It wouldn't
   replace the gate: whether the agent calls the tool, and what it says afterwards, is still up to the agent. Anthropic's advice on ground truth at each step is met by the tool results, which say what changed.

## 14. Left out on purpose

- **A re-plan on a stall** (a new conversation, one gap at a time, thinking on): tried, no measurable gain (section 6).
- **A model that judges progress.** The world can be measured; a judge would bring back the false "done". Where only a judgement is
  possible: `reflection`, `evals`.
- **A wall-clock deadline and a dollar target as goals.** The skeleton caps money and steps; `incident-investigation-agent` has both limits.
- **Comparing tool calls for repeats.** `agents-and-harnesses` has it, per workspace state, and an edit starts its count again.
- **A person releasing a promise, and the run going on.** That is `human-in-the-loop`. Handing over ends the run here.
- **Several agents on one goal, goals with sub-goals, persistence.** No demo step needs them. A crash loses the run, which goes
  in "Laptop vs production".
