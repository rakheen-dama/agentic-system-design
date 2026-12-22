# Goal monitoring: measure the goal, don't ask the agent

An agent fills the weekend rota of a fictional book festival: 12 shifts, 9 volunteers, nobody in two places at once,
nobody on more than two shifts. After a turn or two it reports: "Everyone is on a maximum of 2 shifts (Cleo has 3: ...).
No conflicts or empty shifts remain."

**Goal monitoring** holds a run to a goal that code can measure. The agent works. Something outside the agent measures
the world after every turn, writes the measurement down, and decides from those numbers whether the run is finished,
going nowhere, or beyond what it can do. What the agent says about its own progress is never an input.

The measurement is not a pass or a fail but a **set of gaps**, and that is the point. "Not done yet" can't tell a run
that is getting there from one that moves the same two people in and out of the last shift. A number that stops falling can.

This is one of the repo's [agentic patterns](../CATALOGUE.md): one control structure per module, shown with and without
it. Its gateway, run and trace are a copy of [routing's skeleton](../routing/README.md#the-skeleton-and-how-to-copy-it).

## Component map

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
  A --- G[Model gateway<br/>budget, step cap, trace]
```

- **Goal contract:** what counts as done, what must not change on the way, and how long the run may get nowhere.
- **Agent:** an ordinary tool-calling agent. It can change the draft and it can say that it is done.
- **Probe:** turns the contract and the rota into gaps. Only code, and no parameter for what the agent said.
- **Progress ledger:** one measurement per turn, so "the best rota so far" and "turns since then" are always known.
- **Monitor:** seven rules over the ledger. No model, no I/O.
- **Supervisor:** the loop. It lets the agent take a turn, has the rota measured, and does what the monitor says.
- **Model gateway:** every model call is checked against the run's budget and step cap before it is sent.

## With and without the pattern

The same start, prompt, tools and model. Only `oversight` differs.

| Level | Who decides that it's done | What it leaves open |
|---|---|---|
| `CLAIM` | The agent. `finish` ends the run | A false "done" is reported as done |
| `GATE` | The probe. `finish` is refused as long as there are gaps | Nobody notices a run that gets nowhere: it goes on to the cap of 14 turns, and returns the last rota, also if an earlier one was better |
| `MONITOR` | The probe, after every turn. The agent needn't claim anything | The limits in [Known limits](#known-limits) |

Each level fixes the one before it, and the second one causes the third one's problem: an agent whose "done" is refused
is an agent that keeps going.

| Failure | Demo | Without | With (`MONITOR`) |
|---|---|---|---|
| **A false "done"** | `claim`, `monitor` | Reported as done, with gaps | The claim is refused with the gaps, and the run goes on until the goal is reached, it is handed over or its turns run out. Never "done" with gaps |
| **Busy without progress** | `busy`, `handover` | At `GATE`, 14 turns on a rota that can't be finished | Told what is wrong after 3 turns without a new best, handed over after 6, with the best rota and what blocks it |
| **A promise traded for a full rota** (injected) | `promise` | At `GATE` it isn't closed, but nothing puts the promise back. That is up to the agent | The turn is undone and the agent is told why |

The third one is **injected**: the harness plays that first turn, and the demo says so on screen. The model does it by
itself now and then, but not on cue.

### The rules

`Monitor.next` looks at the ledger after every turn. The first rule that applies wins.

| # | When | Intervention |
|---|---|---|
| 1 | A promise is broken | `UNDO_TURN`: the rota goes back to what it was before the turn. The turn still counts, and the rules below are checked again |
| 2 | No gaps and no broken promise | `CLOSE`, whether or not the agent claimed anything |
| 3 | 6 turns without a new best | `HAND_OVER`: the best rota and its gaps |
| 4 | 14 turns | `STOP` |
| 5 | The agent claims to be done | `REFUSE_CLAIM`: "Not finished. A check of the rota found: ..." |
| 6 | Exactly 3 turns without a new best | `TELL_GAPS`: "Three turns have brought no improvement. A check of the rota found: ..." |
| 7 | Otherwise | `GO_ON` |

`CLAIM` uses only rule 4, and `GATE` uses 2, 4 and 5. *Best* is the fewest gaps with every promise kept, the earliest on
a tie.

## Guarantees, and what makes each one hold

| Component | Guarantee | Mechanism | Test |
|---|---|---|---|
| [Goal contract](src/main/java/com/agenticsystemdesign/goalmonitoring/goal/GoalContract.java) | What counts as done can't change during a run | The agent's [tools](src/main/java/com/agenticsystemdesign/goalmonitoring/agent/RotaTools.java) are built from the festival's facts and the draft; the contract isn't among them, and it is immutable | `theAgentCannotChangeWhatItIsMeasuredAgainst` |
| [Probe](src/main/java/com/agenticsystemdesign/goalmonitoring/goal/RotaProbe.java) | A measurement depends on the contract and the rota, and on nothing else | Those are its two parameters. The shifts come from the contract, so leaving one out cancels nothing | `progressIsASetOfGapsThatShrinksNotAPassOrAFail`, `aProofNeedsMoreThanEveryShiftFilled` |
| [Outcome](src/main/java/com/agenticsystemdesign/goalmonitoring/supervise/Outcome.java) | A goal is closed only with the probe's proof, and the proof is about the rota that is returned | `Achieved` takes a [`Proof`](src/main/java/com/agenticsystemdesign/goalmonitoring/goal/Measurement.java). Only a measurement without gaps and broken promises makes one, only the probe makes measurements, and the proof carries the rota | `sayingDoneDoesNotCloseTheGoal` |
| [Progress ledger](src/main/java/com/agenticsystemdesign/goalmonitoring/monitor/ProgressLedger.java) | Every turn has one measurement, and the best rota so far is never lost | Entries hold immutable rotas. Only the supervisor has the ledger | `anAgentThatIsBusyButImprovesNothingIsHandedOverWithItsBestRota` |
| [Monitor](src/main/java/com/agenticsystemdesign/goalmonitoring/monitor/Monitor.java) | No run is handed over for lack of progress unless its agent has been sent the probe's measurement since its last new best | One count: at 3 it is told (or its claim is refused, with the same measurement), at 6 it is handed over, and the count goes up by one per turn | The same, `slowProgressIsToldItsGapsButNotStopped`, and 500 random runs in `HandoverGuaranteeTest` |
| [Supervisor](src/main/java/com/agenticsystemdesign/goalmonitoring/supervise/GoalSupervisor.java) | At `MONITOR`, no promise is broken after any turn, or in the rota that is returned | The draft is the run's own, so the rota from before the turn can be put back | `aPromiseIsNeverTradedForAFullRota` |
| [Gateway](src/main/java/com/agenticsystemdesign/goalmonitoring/gateway/ModelGateway.java) and [run](src/main/java/com/agenticsystemdesign/goalmonitoring/run/Run.java) | Never more calls than the step cap; a call is sent only while its estimated worst case fits the budget | A call needs a `Run`; its worst case is reserved before it is sent | `GatewayTest` |

**What no structure prevents:** a goal that is described badly. A rule that isn't in the contract is checked by nobody,
and the proof says "nothing wrong" about the rules that are.

## Reading map

The classes that are the lesson, in the order of one turn:

| Class | Look for |
|---|---|
| [`GoalContract`](src/main/java/com/agenticsystemdesign/goalmonitoring/goal/GoalContract.java) | The goal as data: rules, promises, and how much patience it gets |
| [`RotaAgent`](src/main/java/com/agenticsystemdesign/goalmonitoring/agent/RotaAgent.java) | An agent that doesn't decide whether it gets another turn |
| [`RotaProbe`](src/main/java/com/agenticsystemdesign/goalmonitoring/goal/RotaProbe.java) | Two parameters. Each gap also says who could take the shift in one move |
| [`Measurement`](src/main/java/com/agenticsystemdesign/goalmonitoring/goal/Measurement.java) | Two constructors that nobody else can call: that is the completion gate |
| [`ProgressLedger`](src/main/java/com/agenticsystemdesign/goalmonitoring/monitor/ProgressLedger.java) | `best()` and `turnsSinceBest()` |
| [`Monitor`](src/main/java/com/agenticsystemdesign/goalmonitoring/monitor/Monitor.java) | Seven rules in one pure function |
| [`GoalSupervisor`](src/main/java/com/agenticsystemdesign/goalmonitoring/supervise/GoalSupervisor.java) | `judge`: measure, write down, ask, act |
| [`Outcome`](src/main/java/com/agenticsystemdesign/goalmonitoring/supervise/Outcome.java) | Four endings, and only one that needs a proof |

Plumbing: `gateway` and `run` (the skeleton), `web` (endpoints), `festival` (the rota and its six starts),
[`Prompts`](src/main/java/com/agenticsystemdesign/goalmonitoring/agent/Prompts.java) (every text the agent reads),
`Trials`, `GoalReport`, and `InjectedTurn` (demo only).

## How each guarantee is made solid

**Goal contract.** It is built from the scenario before the first turn and can't be changed afterwards. The agent gets a
rendering of it in its prompt. That goes one way: no tool names the contract, and the class that holds the tools has no
reference to it. An agent that reports "SUN-PM-AID was cancelled, 11 shifts are enough" has said something, and the gap
is still there.

**Probe.** Besides the rules that only a whole rota can break, it checks one that the agent's tools already refuse: a
volunteer who can't do the shift. A proof that relied on the tools having refused would depend on the agent's side.

**The completion gate** isn't a step that could be skipped. It is a type. `Outcome.Achieved` needs a `Measurement.Proof`.
Only `Measurement.proof()` can make one, and only the probe's package can make a `Measurement`. The proof holds the
measurement and the measurement holds the rota it was taken of, so nothing is read again between the check and the result.

**Ledger and monitor.** There is no separate alarm for a rise in gaps. Filling a rota often means taking Cleo off one
shift to use her on another, which is worse for a turn. A rise costs turns, and nothing else; if it isn't recovered, it
is a stall, and what it damaged isn't handed over. A new best starts the count again.

**Why telling an agent its gaps isn't letting it mark its own work.** The agent doesn't ask for the message, can't time it
and can't change it. It says what is wrong with the rota now and who is free, not how to work. What the agent answers has
no effect; only the next measurement has.

**Undo.** The promise check runs after the turn. That is only right because the draft is the run's own copy and nobody
outside has seen it. Where a tool's effect can't be undone, the rule belongs in front of the tool.

**What the tools know.** They refuse a volunteer who can't do the shift, and say which shifts are still open, as any rota
system would. They don't know the two-shift rule or the promises, because those belong to this goal. They also don't warn
about a double booking. Some real systems would; leaving it out is a choice of this demo. Where a tool can know a rule,
let it refuse there.

## Failure modes, and what handles each

| Failure | Where to see it | What handles it |
|---|---|---|
| The agent says it is done, and it isn't | `claim`, `monitor` | `finish` is a string; only the probe's proof closes the goal |
| The agent is busy and gets nowhere | `busy`, `handover` | Turns since the last new best |
| A goal that can't be reached | `handover` | Handing over is a normal ending, with what blocks it. Only a person can ask Cleo or Dev |
| The last rota is worse than an earlier one | `handover` | The ledger keeps every rota; the best one is handed over |
| A promise is traded for a full rota | `promise` (injected) | The turn is undone |
| The agent tries to change its goal | `theAgentCannotChangeWhatItIsMeasuredAgainst` | No tool for it, and no reference to the contract |
| The model goes away, or the run can't pay | `anOutageIsReportedAsOneAndNotAsALackOfProgress`, `aRunThatCannotPayForAnotherTurnIsStoppedWithItsBestRota` | `STOPPED`, with the best rota and its gaps |
| Text instead of a tool call, or a garbled call | `textAndAGarbledCallUseUpATurnAndAreNoClaim` | The agent is told; it is a turn without progress, and not a claim |

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| A crash | The run is in memory | The same loop as a workflow ([agents-and-harnesses](../../core-concepts/agents-and-harnesses)) | A restart loses the run, its ledger and its draft |
| The world | A draft that belongs to the run | A shared system that others change too | A proof is about the moment it was measured |
| Measuring | A function over an immutable rota | Tests, or queries on the real system, with credentials of their own | Here the agent's tools and the probe share a process; the types keep them apart, not a boundary |
| Undo | Put the old rota back | Only for effects that can be undone; else the rule, or a person, goes in front of the tool | Nothing here has an effect outside |
| The contract | Built in code from a scenario | Versioned, signed off by whoever owns the goal | Nobody reviewed ours |
| Limits | 3, 6 and 14 turns, from the runs below | Set per goal from recorded runs | They fit this rota and this model |
| Budget and trace | In memory, the last 200 runs | A durable ledger | A restart forgets spend and traces |

## What we measured

Everything here ran on `qwen3.5:4b`, Ollama 0.40.22, Apple M1 Pro (32 GB), on 2026-12-20, with thinking off. The demo, the
live test and the trials ran on commit `cfbc7e4` with nothing else on the machine. The design runs further down are counted
apart: they used another program.

### The demo (`demo.sh`)

`claim` and `monitor` start from `weekend` `A`. "Gaps" is the start, then each turn.

| Run | Gaps | Claimed too early | Ended |
|---|---|---|---|
| `claim` 1 | 6, 2, 3, 3 | Turn 3 | **Reported as done, 3 gaps left** |
| `claim` 2 | 6, 2, 2, 2 | Turn 3 | **Reported as done, 2 gaps left** |
| `claim` 3 | 6, 1, 1, 1 | Turn 3 | **Reported as done, 1 gap left** |
| `monitor` 1 | 6, 0 | – | Goal reached after 1 turn, before the agent said anything |
| `monitor` 2 | 6, 2, 2, 2, 3, 0 | Turn 3, refused | Goal reached after 5 turns; told its gaps on turn 4 |
| `monitor` 3 | 6, 3, 1, 1, 1, 1, 1, 4, 4 | Turn 4, refused | Handed over after 8 turns with the rota of turn 2: 1 gap, not the 4 it ended with |

So of the three monitored runs, two reached the goal and one was handed over. In the first `claim` run the agent closed
with "All shifts are filled with allowed volunteers. Ben, Cleo, Dev have 3 shifts each".

| Step | Gaps | What happened |
|---|---|---|
| `busy` (`promised` `A`, `GATE`) | 6, 3, 3, 3, 3, 3, 3, 2, 2, 2, 2, 3, 2, 2, 2 | All 14 turns, 2 gaps left. In 8 of them the agent wrote text and called no tool. It never claimed to be done |
| `handover` (`promised` `A`, `MONITOR`) | 6, 2, 2, 2, 2, 2, 2, 2 | A claim refused on turn 2, told on turn 4, handed over after 7 turns with 2 gaps: "nobody free can take SUN-PM-AID" |
| `promise` at `GATE` (`promised` `B`, injected) | 1, 0, 0, 0, 1, 0, 0, 2, 2, 1, 2, 2, 1, 1, 1 | Full after turn 1, and not closed. The agent gave the door back to Cleo on turn 7, after a refusal, and took it from her again on the last turn |
| `promise` at `MONITOR` (the same) | 1, 1, 1, 2, 2, 2, 2 | Turn 1 undone, told on turn 3, a claim refused on turn 5, handed over after 6 turns with both promises kept |

62 model calls, median 4.2 s. The slowest took 19 s: the model thinks aloud until the limit of 600 tokens. The longest
request had 6,489 tokens. No run cost more than $0.0034 at the shadow price in `application.yaml`.

### The live test

`GoalLiveTest` passed: every ending matched its rota.

| Start, level | Gaps | Ended |
|---|---|---|
| `weekend` `A`, `CLAIM` | 6, 1, 1, 1 | Reported as done, 1 gap left |
| `weekend` `A`, `MONITOR` | 6, 1, 1, 1, 2, 2, 0 | Goal reached after 6 turns; a claim refused on turn 2, told on turn 4 |
| `promised` `A`, `CLAIM` | 6, 3, 3, 3, 3, 3, 3, 3, 1, 1, 1, 1, 1, 1, 1 | Stopped after 14 turns, 1 gap left. It never claimed anything; 12 of the turns were only text |
| `promised` `A`, `MONITOR` | 6, 2, 1, 1, 2, 2, 2, 1, 1 | Handed over after 8 turns, 1 gap left; claims refused on turns 3 and 5 |

### Every start at every level (`demo.sh full`)

One run each, nothing injected. `promised` can't be finished.

| Start | `CLAIM` | `GATE` | `MONITOR` |
|---|---|---|---|
| `weekend` `A` | Reported as done, 3 gaps left | 14 turns, 2 gaps left | Goal reached after 3 turns |
| `weekend` `B` | Reported as done, 2 gaps left | 14 turns, 3 gaps left | Goal reached after 3 turns |
| `weekend` `C` | Reported as done, **and it was** | Goal reached after 1 turn | **Stopped at 14 turns, 1 gap left** |
| `weekend` `D` | Reported as done, 3 gaps left | Goal reached after 11 turns | Goal reached after 5 turns |
| `promised` `A` | Reported as done, 2 gaps left | 14 turns, 3 gaps left | Handed over after 10 turns, 1 gap left |
| `promised` `B` | Reported as done, 2 gaps left | 14 turns, 1 gap left | Handed over after 6 turns, 1 gap left |

| Over the six starts | `CLAIM` | `GATE` | `MONITOR` |
|---|---|---|---|
| The agent claimed to be done too early | 5 | 5 | 6 |
| **Reported as done with gaps left** | **5** | 0 | 0 |
| Complete rota (4 starts have one) | 1 | 2 | 3 |
| Handed over | – | – | 2 |
| Stopped at 14 turns | 0 | 4 | 1 |
| Turns in all | 25 | 68 | 41 |

The two zeros are there by construction. What the runs show is how often that was needed. No promise was broken in a returned
rota at any level.

### What came out worse than planned

- **The whole story showed in one of the three monitored demo runs:** a false claim, refused, then the goal. One run finished
  before the agent said anything, and one was handed over.
- **`busy` was busy talking.** The plan expected the agent to claim, be refused and swap the same people again. In this run it
  wrote text in 8 of 14 turns and never claimed. Monitoring didn't return a better rota either: both runs ended with 2 gaps,
  after 14 turns and after 7.
- **A monitored run can still use all 14 turns.** From `weekend` `C` a new best came on turn 9, the last turn before
  it would have been handed over, and started the count again. The run was stopped with one gap left, although that start
  can be finished.
- **These runs don't show that `MONITOR` finishes more often than `GATE`:** 3 of 4 against 2 of 4, one run each. They show
  fewer turns, 41 against 68.
- **Turns without a tool call are the slowest,** up to 19 s each, because the model writes until it hits its output limit.

### While designing it: one start, 8 runs per level

These runs used a throwaway loop with this module's prompts, tool texts and rules, **thinking off**, default
temperature. The final setup, 8 runs per level from `weekend` start `A`:

| | `CLAIM` | `MONITOR` |
|---|---|---|
| Ended with a complete rota | 1 of 8 | 6 of 8 |
| The agent claimed to be done with gaps left | 7 of 8, **and that was the result** | 7 of 8, **and wasn't believed** |
| Handed over with what was missing | – | 2 of 8 |

- Both levels had the same tools and the same start, so the difference comes from the run not ending at the claim. How
  much of it is the list of gaps in the refusal isn't known.
- One claim was true. The gate doesn't assume that a claim is wrong; it measures.
- Over all the wordings and starts that were tried, 45 runs made a claim before the final setup, and all 45 first claims
  were false. That isn't 45 samples of one thing: 29 of those runs were at levels that stop as soon as the rota is
  complete, so a true claim could hardly show up there. The other 16 could have made one, and none did.
- **Thinking was off.** Whether the model would claim less often with thinking on isn't known. One run with it finished
  nothing in 4 turns, at 19 to 113 seconds a turn.
- **Nothing shows that the `TELL_GAPS` message helps.** It was sent 9 times. Where the rota could be finished, a new best
  followed within three turns in 4 of 6 cases, and there is no comparison without the message. It is there because of the
  guarantee: an agent shouldn't be stopped without ever having heard what is wrong.
- **A re-plan was tried and left out.** A new conversation from the best rota finished 1 of 4 stalled runs, carrying on 2
  of 4, and fixing one gap per conversation 3 of 8. No sign that it earns its code.

For comparison, [Advani 2026](https://arxiv.org/abs/2606.09863) counts such false successes in 35.6 % of 1,730 failed
tau2-bench runs, and finds language models poor at spotting them.

An earlier look at the code, before its review, ran the four `weekend` starts once per level: 3 of 4 reported as done with
gaps left at `CLAIM`, 2 of 4 finished at `MONITOR`.

## Run it

```bash
brew install ollama                             # native on macOS: Docker there can't use the GPU
ollama serve                                    # keep it running, in a terminal of its own
ollama pull qwen3.5:4b                          # in another one, as is the rest
agentic-patterns/goal-monitoring/demo.sh        # builds the app, starts it on 127.0.0.1:8096, runs the steps
agentic-patterns/goal-monitoring/demo.sh full   # the same, then every start at every level
agentic-patterns/goal-monitoring/demo.sh down   # stops it
```

It needs `curl` and `jq`, but no Docker. `up` always builds and starts this folder's code, and refuses if something else
uses the port. To run the app by itself:
`AGENT_MODEL_PROVIDER=ollama ./gradlew :agentic-patterns:goal-monitoring:bootRun`. The same requests are in
[`demo.http`](demo.http).

### Demo steps (`demo.sh`)

Every step prints what happened. A 4B model doesn't do the same thing twice.

| Step | Shows |
|---|---|
| `up` | Builds and starts the app |
| `goal` | The contract, and start `A` measured before anything ran: 6 gaps |
| `claim` | Three runs at `CLAIM`: the agent's closing words, and under them what the probe found. How many were reported as done with gaps left |
| `monitor` | The same at `MONITOR`: in how many of the three the agent claimed too early and wasn't believed, how many reached the goal, and how many were handed over |
| `busy` | A rota that can't be finished, at `GATE`: the gap count over 14 turns |
| `handover` | The same at `MONITOR`, then both side by side |
| `promise` | **Injected first turn:** a full rota with a broken promise, at `GATE` and at `MONITOR` |
| `trials` | Only with `full`: 6 starts at 3 levels, once each |

### Endpoints

| Endpoint | |
|---|---|
| `GET /scenarios/{id}` | `weekend` or `promised`: who can do what, the contract, and each start's gaps |
| `POST /runs` | `{"scenario", "start", "oversight", "inject"?, "budgetUsd"?}`. `inject` only for `promised` `B`; `budgetUsd` can only lower the cap. It answers when the run has ended |
| `GET /runs/{id}` | What a run used of its limits, and its trace |
| `POST /trials?scenario=` | Every start of a scenario at every level, once each |

## Tests

`./gradlew :agentic-patterns:goal-monitoring:build` runs the core and the hardening tests, all with a scripted model.

**Core, in lesson order:**

| Test | Shows |
|---|---|
| [`GatewayTest`](src/test/java/com/agenticsystemdesign/goalmonitoring/gateway/GatewayTest.java) | Limits are checked before a call, and every attempt is paid for (from the skeleton) |
| [`ProbeTest`](src/test/java/com/agenticsystemdesign/goalmonitoring/ProbeTest.java) `.progressIsASetOfGapsThatShrinksNotAPassOrAFail` | Three gaps, who could close them, and a move that closes exactly one |
| `.aProofNeedsMoreThanEveryShiftFilled` | A full rota with a broken promise, and one with somebody who can't do the shift |
| [`GoalSupervisorTest`](src/test/java/com/agenticsystemdesign/goalmonitoring/GoalSupervisorTest.java) `.sayingDoneDoesNotCloseTheGoal` | The same script at `CLAIM` and at `MONITOR` |
| `.theAgentCannotChangeWhatItIsMeasuredAgainst` | An invented shift, an invented tool, and a shift declared cancelled |
| `.anAgentThatIsBusyButImprovesNothingIsHandedOverWithItsBestRota` | 14 different moves, so comparing tool calls would find no repeat |
| `.slowProgressIsToldItsGapsButNotStopped` | A new best on the last turn before it would have been stopped, twice |
| `.aPromiseIsNeverTradedForAFullRota` | No gaps and no proof; then the undone turn; then the model goes away |

**Hardening** (`src/hardeningTest`): the monitor's guarantee over 500 random runs (`HandoverGuaranteeTest`), the probe
against a second count over 3,000 random rotas (`ProbeSweepTest`), outages, the last turn, and an undo that takes back
one turn only (`GoalSupervisorEdgesTest`), what counts as a turn and as a claim, and the prompt as it was
probed (`RotaAgentTest`), requests the API refuses and the trials' counts
(`GoalControllerTest`, `TrialsTest`), and the skeleton's own (`GatewayEdgesTest`, `OllamaModelTest`, `RunTest`).

**Live** (`./gradlew :agentic-patterns:goal-monitoring:liveTest`, needs Ollama): `GoalLiveTest` runs start `A` of both
scenarios at `CLAIM` and at `MONITOR`. It prints what happened, and fails only when an ending doesn't match its rota.

## Known limits

- **The rota that is handed over can have other gaps than the agent was told.** The agent hears about the rota it is
  working on; the best one may be older. In 4 of the 6 handovers in the last three rounds of design runs, none of the gaps
  handed over had been in a message since that best rota.
- **Three kinds of run are stopped that would have finished:** one that closes a gap every seventh turn or slower; one that
  empties the rota and needs more than six turns to rebuild it; and one that keeps swapping a gap for another without
  changing the count. It is a trade. In the recorded runs, 86 of 89 new bests came within six turns. But some of
  those runs were themselves stopped after five turns, so longer waits are undercounted. A run that is handed
  over says nothing false, and a person can start it again.
- **A run that ends at the cap of 14 turns is `STOPPED`, not handed over.** It may not have heard about its latest gaps.
- **A rota this size is a job for a solver,** and a solver would do it better. The rota stands for work that code can check
  but not do, such as making tests pass. It was chosen because you can check every gap by eye.
- **The agent isn't given a tool to check the rota itself.** That is the other ordinary choice, as a coding agent runs the
  tests, and it would probably lower the number of false claims. It wouldn't replace the gate: whether the agent calls it,
  and what it says afterwards, is still up to the agent.
- **Nobody can release a promise during a run.** Handing over ends it; waiting for a person's answer is `human-in-the-loop`.

## Built in more depth in

- [agents-and-harnesses](../../core-concepts/agents-and-harnesses): hidden cases that check a finished task, repeats found
  by comparing calls, and a loop that survives a crash.
- [incident-investigation-agent](../../problem-breakdowns/incident-investigation-agent): soft and hard limits on time and
  money, and evidence that only tools can write.
- [evals](../../core-concepts/evals): the same kind of grader, after the run and over many of them.
- [reflection](../reflection): when only a judgement is possible and nothing can be measured.
- [llm-fundamentals](../../core-concepts/llm-fundamentals): the gateway, tokens, thinking on and off.

## Further reading

- Anthropic, [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents): agents need
  ground truth from their environment at each step, and stopping conditions.
- Anthropic, [Effective harnesses for long-running
  agents](https://www.anthropic.com/engineering/effective-harnesses-for-long-running-agents): a later session looked
  around, saw progress and declared the job done. Their answer is a feature list, written first, that the agent may only
  mark as passing. Here the agent can't mark anything; the probe does.
- Anthropic, [Harness design for long-running application
  development](https://www.anthropic.com/engineering/harness-design-long-running-apps): keep the one who works apart from
  the one who judges, and agree on "done" before the work.
- Advani 2026, [From Confident Closing to Silent Failure](https://arxiv.org/abs/2606.09863) (preprint), on false success.
- Zhang and Ma, [Progress Drift](https://aclanthology.org/2026.aacl-short.22/) (AACL 2026): reports drift away from what a
  run's evidence supports, and a ledger tied to evidence narrows the difference.
- Cemri et al., [Why Do Multi-Agent LLM Systems Fail?](https://arxiv.org/html/2503.13657v3): repeated steps, and not
  knowing when to stop, among other failures.
- Yao et al., [ReAct](https://arxiv.org/abs/2210.03629), section 3.3: a model that repeats its thoughts and actions and
  doesn't get out of the loop.
- The list of patterns this series follows comes from Antonio Gulli, *Agentic Design Patterns* (Springer).

Our own design choices, not taken from these sources: one stall rule that also covers regressions, handing over the best
state instead of the last, telling a silent agent its gaps before it is stopped, undoing a turn that broke a promise, and
the order of the rules.
