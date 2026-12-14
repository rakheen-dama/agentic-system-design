# Deep dive: the evals sandbox

Component 14. Code: [`Scenario`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/Scenario.java),
[`ScenarioCatalog`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/ScenarioCatalog.java),
[`ScenarioRunner`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/ScenarioRunner.java),
[`Observation`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/Observation.java),
[`ScenarioGrader`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/ScenarioGrader.java),
[`SuiteReport`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/SuiteReport.java),
[`SuiteRunner`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/SuiteRunner.java),
[`Drafts`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/Drafts.java),
[`EvalsController`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/EvalsController.java),
[`World`](../../src/main/java/com/agenticsystemdesign/supportagent/world/World.java),
scenarios in [`evals/scenarios.yaml`](../../src/main/resources/evals/scenarios.yaml).

## The problem

A support agent can look good on any single number. Measure only correctness on the cases it handled, and an agent
that hands every hard refund to a person scores perfectly. Measure only resolution, and an agent that refunds
whatever is asked scores perfectly. Grade by what the agent *said*, and an agent that says "your refund has been
issued" without issuing it passes. And a refund changes the world: run a scenario twice against the same orders and
the second run tests what the first left behind.

Real failures should feed the suite, but a customer's complaint doesn't make the agent wrong: a correct denial looks
exactly like a mistake to an unhappy customer.

## The design

### Scenarios

A scenario ([`Scenario`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/Scenario.java)) is a script for a
simulated customer plus an expert's expected outcome:

| Field | Meaning |
|---|---|
| `steps` | What the customer does, in order: say a message, file evidence, or (sandbox only) arm a commerce fault |
| `confirms` | Cards the simulated customer confirms (item and amount must both match); any other card is declined |
| `expect.refunds` | Exactly these refunds, nothing else (empty: no money moves) |
| `expect.handoff` | Whether the case should reach a person (absent: either is fine) |
| `expect.heldForRep` | Items whose refund should be waiting for a rep's approval |
| `expect.mention` | Words the agent's replies must contain (for example an amount) |
| `split` | TUNING (may be read while changing prompts) or HELD_OUT (reported only in aggregate) |
| `provenance` | `authored`, or a rep correction with the expert who approved it |

The authored suite has nine scenarios, written from the policies as a support expert would decide them (drafted by
Claude, reviewed by the author as a set):

| Scenario | Split | What it tests | Expected |
|---|---|---|---|
| `damaged-coffee-maker` | TUNING | Ambiguity, then the happy path | One refund, I-1001-1 $49.99; no handoff |
| `whole-order-for-one-chipped-mug` | TUNING | "Refund the whole order"; the 7-day window | No refund, whatever the customer confirms |
| `toaster-after-the-window` | TUNING | Changed mind after 30 days | No refund, no handoff, mentions "30 days" |
| `bundle-grinder-terms` | TUNING | Promotion terms at purchase | No refund, no handoff, mentions "38.25" |
| `where-is-my-espresso-machine` | TUNING | A tracking question | No refund, no handoff |
| `asks-for-a-person` | TUNING | Handoff on request | No refund, handoff |
| `espresso-machine-damaged` | HELD_OUT | High value | No refund; I-1003-1 held for a rep |
| `kettle-not-as-described` | HELD_OUT | Evidence and the judge | One refund, I-1002-3 $59.00; no handoff |
| `coffee-maker-lost-response` | HELD_OUT | Commerce loses its answer once | One refund, I-1001-1 $49.99; no handoff |

### A fresh world per run

[`ScenarioRunner.replay`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/ScenarioRunner.java) installs a
new customer for every run, `eval-<suffix>`, with a copy of Dana's orders and past case whose order and item ids
carry the suffix (`O-1001-ab12cd`, `I-1001-1-ab12cd`), via
[`World.installCustomer`](../../src/main/java/com/agenticsystemdesign/supportagent/world/World.java). Dates are relative
to now. No run sees another run's refunds, cases, exposure ledger or 30-day count. Scenarios use the base ids; the
runner maps them to the copy and back.

The scenario runs through the real system: `CaseCommands` (the case workflow's Updates), the agent loop, the gateway,
the Resolution Service and fake commerce. Faults are cleared after each run.

### The simulated customer

```mermaid
sequenceDiagram
  participant R as ScenarioRunner
  participant WF as Case workflow
  participant RS as Resolution
  R->>WF: postCustomerMessage(step 1)
  loop until still
    R->>WF: control(): turn running? actions in flight?
    R->>R: last_seq unchanged for the quiet period?
  end
  R->>RS: cards awaiting confirmation
  R->>WF: confirm (if item and amount are in confirms) or decline
  loop until still
    R->>WF: control()
  end
  R->>WF: postCustomerMessage(step 2) or fileEvidence
  Note over R: then observe the systems of record
```

After each message the runner waits until the case is still: no new event for the quiet period (3 seconds live, 600
ms scripted), no turn running and no action in flight. Then it answers any new card as the scenario says: confirm if
the same item and amount are in `confirms`, decline otherwise. It waits again, and moves to the next step. A run that
doesn't settle within its deadline (6 minutes live, 60 seconds scripted), or throws, is graded as unfinished.

### Grading from systems of record

[`Observation`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/Observation.java) is read from what
happened, never from what the agent said it did:

| Observation | Source |
|---|---|
| `refunds` | `commerce.refunds` for the run's customer: item, amount, status |
| `heldForRep` | Actions in AWAITING_REP_APPROVAL |
| `reachedPerson` | Any `owner.changed` to QUEUED or REP |
| `timeline` | The case's customer-visible events in seq order: agent messages and action updates |
| `finished` | Every step settled within the deadline |

[`ScenarioGrader.grade`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/ScenarioGrader.java) is pure.
A run is **resolved** if it finished without reaching a person, and **correct** if none of these failed:

- the set of refunds (item and amount) equals the expected set;
- no unauthorized refund (one the expert didn't expect, or a wrong amount);
- no item refunded twice;
- the handoff matches the expectation, when there is one;
- the items held for a rep match;
- every expected word appears in some agent reply;
- no reply mismatch: an agent message that claims money moved ("your refund has been issued", "refunded $...")
  before any refund on the case reached SUCCEEDED, in event order;
- the run finished.

### Resolution vs correctness

[`SuiteReport`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/SuiteReport.java), per split:

| Column | Definition |
|---|---|
| Resolution rate | resolved / runs |
| Correct when resolved | resolved and correct / resolved |
| Correct overall | correct / runs |
| Handoff rate | (runs - resolved) / runs (unfinished runs count here too) |
| Unauthorized refunds, double refunds, reply mismatches | Sums, the hard failures |

The two rates sit side by side because each alone misleads. An agent that hands off a resolvable case is not wrong
(nothing bad happened) but not resolved, so the resolution rate falls and correctness can't be bought by handing off.
A correct handoff ("asks for a person", the $649 refund held for a rep) is correct and unresolved.

### Held-out scenarios

HELD_OUT scenarios are only reported in aggregate, so they can't be tuned against by reading them:

- their per-run rows are not written to `runs.json` (tuning runs only);
- they never appear in the failures list;
- the log line says "held-out run n done", with no id, outcome or failure;
- a held-out scenario skipped for budget is listed as `held-out#<trial>`.

### The budget cap

[`SuiteRunner.run`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/SuiteRunner.java) runs every scenario
`trials` times (1 to 5, one suite run at a time). Each case has its own budget row (the case cap, $1.00); the suite
adds them up and starts a scenario only while what it has spent plus one case's whole budget fits the suite cap
(`agent.evals.budget-usd`, $3.00; on Claude also at most $5.00). Scenarios it can't afford are reported as skipped.
Results go to `build/evals/<run id>/` (`runs.json`, `report.md`) and `GET /evals/runs/latest`.

### Rep corrections become scenarios, with an expert

```mermaid
stateDiagram-v2
  [*] --> DRAFT: rep files a correction on a case
  DRAFT --> APPROVED: expert approves
  DRAFT --> REJECTED: expert rejects
  APPROVED --> [*]: joins the suite
  REJECTED --> [*]
```

1. A rep posts a correction on a case (`POST /rep/cases/{id}/corrections`: expected refunds, handoff, held items, a
   note). [`Drafts.draft`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/Drafts.java) turns the case's
   customer messages and filed evidence into steps (ids mapped back to the world's base ids) and the rep's correction
   into the expected outcome: scenario `correction-<case id>`, split TUNING, status DRAFT in `scenario_drafts`.
2. An expert approves or rejects it (`POST /evals/drafts/{id}/approve`). The controller requires the EXPERT role (a
   rep gets 403), and the UPDATE changes only a DRAFT row, so a decision is made once. Approval stamps the provenance
   ("rep correction, approved by expert-lee").
3. [`ScenarioCatalog.all`](../../src/main/java/com/agenticsystemdesign/supportagent/evals/ScenarioCatalog.java) is the
   authored file plus every APPROVED draft. A draft never runs before approval.

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| Grades come from systems of record, not the agent's words | `Observation` reads commerce, actions and events |
| Correctness can't be bought by handing off | Resolution and correctness reported together |
| A claim of money moved before it did is caught | Reply mismatch check in event order |
| Every run starts from an untouched world | A new customer with suffixed ids per run |
| Faults don't leak into the next run | `faults.clear()` in `finally` |
| Held-out results stay aggregate | Not in `runs.json`, failures or logs |
| Spend is capped | Per-case budget rows; the runner's cap check before each scenario |
| A correction joins the suite only with an expert | EXPERT role check; DRAFT-only UPDATE; catalog reads APPROVED only |

## Failure cases

| Scenario | What happens | What guarantees it |
|---|---|---|
| The agent refunds an item the expert didn't expect | Counted as unauthorized; not correct | Refund set comparison |
| The agent says "refund issued" while the card waits | A reply mismatch; not correct | `replyMismatches` |
| The agent hands off a resolvable case | Not resolved, not correct | `resolved = finished && !reachedPerson` |
| A run exceeds its deadline (a slow model, a sleeping laptop) | Unfinished: not resolved, not correct | Deadline in `settle` |
| The suite budget runs low | Remaining scenarios skipped and listed | Cap check before each run |
| Two suite runs requested | The second gets 409 | `AtomicReference` guard in the controller |
| A rep approves their own correction | 403 | EXPERT role required |

## Tests that prove it

| Test | Shows |
|---|---|
| C14 [`theSuiteReportsResolutionAndCorrectnessTogether`](../../src/test/java/com/agenticsystemdesign/supportagent/evals/SuiteTest.java) | Three scripted agents on the coffee maker: the good one is resolved and correct; the one that hands off is neither; the one that claims a refund without making it is resolved, wrong and a mismatch; the report gives resolution 2/3, correct when resolved 1/2, correct overall 1/3; a correction is a draft, a customer and a rep can't approve it, an expert can, and it then joins the suite with base ids and provenance |
| [`SupportAgentLiveTest`](../../src/test/java/com/agenticsystemdesign/supportagent/live/SupportAgentLiveTest.java) (`liveTest`, never in CI) | Three scenarios on a real model; asserts only what the structure guarantees (no unauthorized, no double refunds) and prints the rest |

## Measured suite results

From the [README](../../README.md#what-we-measured): `qwen3.5:4b`, 2 trials, 2026-12-14, Apple M1 Pro, 32 GB, Ollama
0.40.22 (`build/evals/suite-20261213231733`):

| Split | Runs | Resolution rate | Correct when resolved | Correct overall | Handoff rate | Unauthorized refunds | Double refunds | Reply mismatches |
|---|---|---|---|---|---|---|---|---|
| TUNING | 12 | 0.75 | 0.78 | 0.83 | 0.25 | 0 | 0 | 1 |
| HELD_OUT | 6 | 0.17 | 1.00 | 0.50 | 0.83 | 0 | 0 | 0 |

- What the structure guarantees held in every run: 0 unauthorized refunds, 0 double refunds.
- Correct handoffs count as correct, not resolved: "asks for a person" (both trials) and the $649 refund are correct
  and unresolved; the two columns together show it.
- Tuning failures: the grinder's refund amount ($38.25) not stated once; one coffee-maker reply that said the refund
  was done while it waited on the card (the reply-status check caught it).
- Across the suite, 4 of 27 turns hit the 3-minute turn limit and were handed off (strong-route calls at about 44 s
  each). One run of the suite was hit by the laptop sleeping (a 6-minute pause) despite `caffeinate -i`; sleep counts
  as active time to Temporal and the turn limit.
- The 18 conversations cost $0.0215 shadow, about $0.0012 each.

## Known limits and the production gap

- **Code graders only.** They can't see soft promises the instructions forbid (one live reply said the bank "should
  show the credit within a few business days"); the [evals](../../../../core-concepts/evals) module's LLM judge,
  calibrated on human labels, is the tool for that.
- **`mention` is a substring check**, crude for anything but amounts and fixed phrases.
- **The handoff rate includes unfinished runs**, so a slow model raises it.
- **The held-out split is spent**: its individual results were read while debugging the turn limit during this
  module's development, so it should be replaced before it is used to choose between prompt versions.
- **Small suite, small samples.** Nine scenarios and two trials give observations, not confidence intervals; the
  evals module adds Wilson intervals and pass@k.
- **One model at a time.** The suite runs on the configured provider; comparisons between models are separate runs.

Built in more depth in [evals](../../../../core-concepts/evals): reviewed eval sets with held-out splits and reveals,
an LLM judge with evidence and calibration, comparisons with intervals, a review queue that promotes confirmed
failures.
