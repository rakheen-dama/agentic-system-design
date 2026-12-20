# Plan: `agentic-patterns/planning`

Status: approved 2026-12-20 (PROCESS.md stage 2), with the reviewer's small fixes made in place. Planned 2026-12-20. Catalogue entry 4, with prioritization folded in.

## 1. Summary

A planner turns a request into a list of steps that depend on each other, before anything is done. That gives the
harness something an agent loop doesn't have: the whole intention, as data, while it can still be refused, ordered or
thrown away. The price is that a plan is a prediction. It can be impossible from the start, and it can become wrong
halfway, when a step finds out something the planner didn't know.

The module is the quality desk of a fictional maker of snack bars, **Brackenfield Snacks**. A customer reacted to nuts
after eating a bar from batch B-12. The desk can hold a batch, test it, find the shops that got it, tell them to take it
off the shelf and send a van. The plan is sensible: hold B-12, test it, trace it, tell the shops, collect. Then the test
comes back: **B-12 is clean; the bar came from B-14, in the wrong wrapper.** Whoever carries on with the old plan
makes three shops throw away good bars, while the bars with nuts stay on sale in two others.

With the pattern:

- the model writes the plan; **code** refuses it, with reasons, until it can be carried out and doesn't stop too early;
- a step runs only as part of a plan that code accepted, and each step says which outcome the plan counts on;
- when a result differs, the remaining steps are **gone**, not skipped. Work continues only with a new accepted plan for
  what is still to come. What was done stays done, because nothing can express changing it;
- several jobs share one desk. The model labels how pressing each is, code orders them, and waiting jobs age.

| | |
|---|---|
| Folder, Gradle path | `agentic-patterns/planning`, `:agentic-patterns:planning` |
| Package | `com.agenticsystemdesign.planning` |
| App | `127.0.0.1:8095` |
| Infrastructure, `compose.yaml`, TypeScript | none |
| New libraries | none |
| Main Java | about 2,340 lines: skeleton 970, module 1,370 |

## 2. Sources

Opened on 2026-12-20. The papers were read as ar5iv HTML, searched for the passages named here, not cover to cover.

| Source | Used for |
|---|---|
| Anthropic, [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents), orchestrator-workers and agents | Planning fits when the subtasks can't be predicted; agents need ground truth from the environment at each step; show the planning steps; stopping conditions |
| Wang et al. 2023, [Plan-and-Solve](https://arxiv.org/abs/2305.04091), abstract and error analysis | Writing the plan first reduces *missing steps* (12 % of the analysed errors without a plan, 7 % with the fuller prompt). The wrong-understanding errors hardly move (27 % and 27 %): a plan doesn't fix a misread goal |
| Xu et al. 2023, [ReWOO](https://arxiv.org/abs/2305.18323), §2, §3 and §4 | Plan once, let later steps refer to earlier results, call no model between steps: 64 % fewer tokens than ReAct over six benchmarks. Its own limit: where little is known about the environment, relying on foresight alone "becomes impractical". `BlindRunner` (section 6) is this shape without a way back |
| Kim et al. 2023, [LLMCompiler](https://arxiv.org/abs/2312.04511), §3 | Steps as a directed acyclic graph with placeholders for earlier outputs; **dynamic replanning**: results go back to the planner, which writes a new set of tasks |
| Valmeekam et al. 2023, [On the Planning Abilities of LLMs](https://arxiv.org/abs/2305.15771), abstract, §5.2 | GPT-4's own plans were executable and correct about 12 % of the time. With feedback from a sound external checker: 82 % in Blocksworld, 70 % in Logistics, on instances it had failed |
| Valmeekam et al. 2023, [Can LLMs Really Improve by Self-critiquing Their Own Plans?](https://arxiv.org/abs/2310.08118), tables 1 and 2 | Over 100 problems, the same model as checker approved 38 of the 45 plans that were wrong. Planner + model checker 55 %, planner + sound checker 88 %. So the validator here is code, and no model judges a plan |
| Kambhampati et al. 2024, [LLMs Can't Plan, But Can Help Planning in LLM-Modulo Frameworks](https://arxiv.org/abs/2402.01817), §3 | The generate-test loop; the checker may return *all* the things wrong with a plan; only checkers built on a model of the domain give guarantees, which is why each tool declares what it needs |

These numbers are about GPT-4-era models and puzzle domains. They justify the shape (a model proposes, code checks), not
a forecast for `qwen3.5:4b`.

Our own design judgement, in no source, to be labelled so in the README: the expected outcome as a choice from the tool's
own outcomes; needs and duties declared per tool (preconditions come from classical planning); dropping the whole
remainder on a surprise; job labels with ageing; one step as the unit the desk switches
on. The pattern's name comes from the book's list: credit it under "Further reading" (wording in the skill's "Content
rule"). Ageing is an old operating-systems scheduling idea, not ours.

## 3. What is new here

| Module | What it has | What this module adds |
|---|---|---|
| `agents-and-harnesses` | A loop: the model picks the next action after every result. Intentions live only in its text | The intention is data. It can be refused before the first action, and code (not a model call) runs it |
| `incident-investigation-agent` | The lead model hands out 1–3 independent leads and decides itself what a result means | Steps that depend on each other, checked before they run; code notices that a result breaks the plan |
| `personal-assistant` | A durable workflow per task, pending approvals voided on change; order of work follows the user's messages | What "voided" means for a whole plan; several jobs ordered by code and switched between steps |
| `parallelization` | Independent branches at the same time | Dependent steps, one at a time |

New code: the validator with tool needs, the accepted-plan type, the job states, the re-planning loop, the job order with
ageing, and the blind runner it is compared with. About 1,000 of the module's own 1,350 lines.

## 4. Component map

```mermaid
flowchart TD
  R[Job request] --> L[1 Labeller<br/>model: how pressing?]
  L --> B[(2 Backlog<br/>code: label score + waiting time)]
  B -->|one job, one tick| D{3 Desk}
  D -->|no plan| P[4 Planner<br/>model writes steps]
  P --> V[5 Plan validator<br/>code: tools, needs, duties, cycles]
  V -->|problems, up to 3 tries| P
  V -->|ValidPlan| J[(6 Job<br/>finished steps: append only<br/>+ what is still to come)]
  D -->|has a plan| X[7 Step runner<br/>next step whose dependencies are done]
  X --> T[Tools] --> F[(Factory<br/>batches, shops, notices, vans)]
  X -->|outcome as expected| J
  X -->|anything else: the rest is dropped| J
  J -.->|needs a new plan| B
  S[Supplied plan] -.-> V
  P & L --> G[0 Model gateway<br/>budget, step cap, trace]
```

| # | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | Hand-written or library | Test | Deeper treatment |
|---|---|---|---|---|---|---|---|
| 0 | Gateway and run (skeleton) | No model call past a job's budget or step cap | Durable ledger, per-tenant limits | In memory, shadow price | Hand-written, copied | S1, S2, H1, H2 | `llm-fundamentals` |
| 1 | Labeller | It can only pick one of 3 urgencies and 3 impacts; no label means the middle one | Same, labels audited against outcomes | 4B, one call | Hand-written | C6 | `evals` |
| 2 | Backlog | The order is computed by code, and every job gets its turn within a known number of ticks | Same over a database table; a reserved lane for safety | In memory | Hand-written, pure | C6, C7 | – |
| 3 | Desk | One tick does one thing: one round of planning or one step | One worker per desk with a lease, or a workflow engine | One lock in one process | Hand-written | C1, C6 | `agents-and-harnesses` |
| 4 | Planner | It can only propose; at most 3 tries per round and 2 re-plans per job | A larger model; plans for known cases from templates | 4B, thinking off | Hand-written | C1, C4, C5 | `incident-investigation-agent` |
| 5 | Plan validator | Nothing runs unless the whole plan can be carried out (known tools, every tool's needs met, no cycle) and acts on what it expects to find | Same; needs kept with each tool's owner | Six tools | Hand-written, pure | C1, C2, C5 | – |
| 6 | Job | Finished steps are never changed; after a surprise there is no old plan left to run | Same, as rows or workflow state | In memory: **a crash loses it** (below) | Hand-written, pure | C3, C4 | `personal-assistant` |
| 7 | Step runner | A step runs only after its dependencies ended as expected | Same, with an idempotency key per step and a timeout | Tools are method calls that can't fail halfway | Hand-written | C2, C3, C5 | `exception-handling-recovery` (planned), `agents-and-harnesses` |
| 8 | Blind runner | None: the "without" side | Not built | – | Hand-written | C1, C3 | – |

**Merged or dropped from the catalogue's list.** "Step checker" is one comparison in `Job.finish` (outcome against
expected), because expected results are choices and not prose. "Re-planner" is the planner with a different question.
"Within budget" is a cap on the number of steps: steps call no model, and the job's `Run` already caps the planning calls.
"Inputs produced upstream" became the tools' needs: every step names one batch, and what a tool needs to know about that
batch must come from an earlier step.

**What a crash loses.** Everything in the desk's memory: waiting jobs, plans, the list of finished steps. What the steps
did to the world (a notice sent, a van booked) isn't lost in real life, so after a crash nobody knows how far a job got,
and planning it again from its request would repeat steps. Notices and vans are keyed by batch and shop, so a repeat adds
nothing here; that limits the damage, it doesn't recover the job. In production the plan versions and finished steps are
rows written with each step, or the state of a workflow (`agents-and-harnesses`, `personal-assistant`).

## 5. Structure check

| Guarantee | Mechanism | What it doesn't cover |
|---|---|---|
| Nothing runs from a plan that can't be carried out | `ValidPlan` has a package-private constructor, and only `PlanValidator.check` (same package) calls it. The desk's step runner takes a step only from a `ValidPlan`. A rejected plan is a list of problems, with no steps to run. A supplied plan goes the same way | A plan can pass and still be about the wrong batch, or have a needless step. Checking the goal is `goal-monitoring` |
| No shop is told without a test that found nuts; no hold comes off without a clean one | Tools declare their needs (`tell_shops` needs `test_batch` = `NUTS_FOUND` and `trace_shipments` = `SHIPPED` for the same batch). The validator accepts a plan only if every need is met by a finished step's real outcome or by an upstream step's expected one. If the upstream step ends otherwise, the rest is gone. So when a step runs, its need is a fact | The tools themselves don't enforce needs, which is why the blind runner can do harm. Production would also check inside `tell_shops` |
| What is found out is acted on: no job ends as `DONE` while a batch known to contain nuts isn't held and traced, its shops aren't told or its stock isn't collected | Tools also declare when they are due (`collect_stock` is due once `tell_shops` ended in `TOLD`). The validator adds up the real outcomes so far and the expected outcomes of the plan; if a due tool is missing for a batch, the plan stops too early and is refused. A job is `DONE` only when every expectation came true, so the same sum then holds for real outcomes | What a result says only in its text. A tool that points at another batch must do it as data (`Result.next`; the lab does for B-12): then no job is `DONE` while that batch is untested. Without it, an empty new plan, or one that only releases B-12, would pass and close the job as `DONE` with B-14 on sale. The probe is why the due rule exists: the 4B often stopped after the trace |
| A stale plan isn't carried on with | `Job.State` is sealed: `NeedsPlan(why)`, `Working(ValidPlan)`, `Closed(ending)`. A surprise replaces `Working` with `NeedsPlan`, which holds no steps. The old plan survives only as display text in `versions`. If the model is down or never writes a usable plan, the job closes as `NEEDS_A_PERSON`: the safe ending needs no model | A result that is wrong but as expected (a bad test) |
| A re-plan changes only what is still to come | The planner returns new steps only. `Job.adopt` sets the steps to come; the finished list has one method that writes it, `finish`, which appends. No type exists that could say "undo s1". Old ids are refused in new steps, so a reference to `s3` always means the finished `s3` | Undoing an effect is a new step (`release_hold`), and only if a tool for it exists. Compensation is `exception-handling-recovery` |
| Every job gets its turn | Score = label (0–10) + ticks waited. A job's wait starts again when it is served. Once a job has waited more than 10 ticks, it is ahead of every job that arrives or is served after that. Its wait is at most 11 ticks plus one for each other job open by then (not only those open when it arrived: with one new recall per tick, each taking several ticks, it was served after 19) | A tick's length: a planning tick takes 2–20 s |
| The run always ends | At most 8 steps per plan, 3 tries per round, 2 re-plans, the gateway's step cap | – |

The need check is a check, but not one placed just before an action that something could slip past: it decides whether a
runnable object exists at all. C5 tries to break it with 600 random planners.

## 6. The failure, with and without the pattern

Same request, same first plan, same factory; `POST /demo/reset` between the two.

`BlindRunner` plans once and carries out the list from top to bottom. It passes on results from earlier steps (as ReWOO
does), logs each outcome, and stops only at a step it can't start. That is the usual first version of "plan, then
execute".

**Part 1, a plan that can't work. The first plan is injected** (`broken-plan.json`, sent as `plan` in the request and
called "supplied" in every output). The schema lists the tools, so on Ollama the 4B can't write an invented one. It
does write other impossible plans by itself (a step that waits for itself, shops told before any test), but not on cue:
none of its 8 first plans with the final prompt was refused, and 6 of the reviewer's 9 were, mostly for a
forgotten hold (section 13). The correction is live.

| | Blind runner | The pattern |
|---|---|---|
| Supplied plan for B-12: hold, test, trace, then `s4 collect_stock` waits for s6, `s5 publish_recall`, `s6 tell_shops` waits for s4 | Holds, tests, traces, **books vans to three shops**, then "there is no tool named publish_recall". The shops were never told | Two problems named, nothing done, the planner writes a new plan |

**Part 2, a plan that went stale. Everything is live**: the first plan, the surprise (a fact of the factory), the
new plan.

| | Blind runner | The pattern |
|---|---|---|
| Test of B-12 comes back `NO_NUTS`, "the bar that was sent in came from batch B-14" | Three shops told to throw away clean bars, three vans sent. B-14 is still on sale in two shops | The rest is dropped. New steps for B-14: hold, test, trace, tell, collect. Nobody is told anything about B-12. It does stay on hold although it is clean: `GET /factory` shows it as held, and the README names it. No rule makes `release_hold` due, so that costs a delivery, not a customer |
| `GET /factory` says | "B-14 contains nuts and is on sale in Station Kiosk and Harbour Deli. B-12 is clean, and 3 shops were told to take it off the shelf." | "Nothing wrong." |

`GET /factory`'s `wrong` list is computed from the fixture's truth, which no prompt contains.

Other failure modes:

| Failure | Shown by | Handled by |
|---|---|---|
| The new plan breaks a rule or repeats a finished step | C4; live when it happens | 5: refused with the reason, up to 3 tries |
| The planner is down or never gets it right | Demo `stuck`, C3 | 6: no steps exist; `NEEDS_A_PERSON`, with what was done |
| Everything is urgent, and the quiet job never runs | Demo `queue`, C7 | 2: waiting time |
| A label is wrong | C6 | 2: it costs time, never the job |
| Surprise after surprise | C5 | 4: two re-plans, then a person |

## 7. The skeleton

Copied from `routing` as `routing-plan.md` section 7 says: `gateway/`, `run/`, `web/RunController`, `build.gradle.kts`,
the `agent` block, `GatewayTest`, `OllamaModelTest`, `RunTest`. The classes stay identical apart from the package; the
`diff` in that section must print nothing. Tools in `ModelRequest` aren't used here (steps are run by code).

Changed settings: port 8095, `spring.application.name: planning`, `agent.max-steps: 16` (one label, at most nine
planning calls, the rest for network retries). One `Run` per job.

Added to `application.yaml`:

```yaml
desk:
  age-per-tick: 1        # points a waiting job gains per tick; 0 switches ageing off
  max-replans: 2
  plan-tries: 3          # planner answers per round; a supplied plan isn't one of them
```

## 8. The module's classes

`◆` marks the 9 classes that carry the lesson. `◇` pure (no Spring, no I/O).

| Package | Class | Lines | What it does |
|---|---|---|---|
| `plan` | ◇ `Step` | 15 | Record: `id`, `tool`, `batch`, `after`, `expect` |
| | ◆◇ `Tool` | 60 | Record: `name`, `what`, `outcomes`, `needs` and `dueAfter` (lists of `Fact(tool, outcome)`), `action`: a function from `Input(batch, shops)` to `Result(outcome, text, shops, next)`; `next` is a `Due(tool, batch)` the result itself calls for, or null |
| | ◇ `Finished` | 12 | Record: `step`, `result`; plus the one lookup everyone needs, the last result of a tool for a batch |
| | ◆◇ `ValidPlan` | 50 | Final class, package-private constructor. `steps()`, `next()`, `without(Step)` |
| | ◆◇ `PlanValidator` | 185 | `check(steps, finished)`: `Accepted(ValidPlan)` or `Rejected(List<String> problems)`, all problems at once |
| `planner` | ◆◇ `PlanPrompt` | 120 | The prompt built from the tools, both questions, the correction message, the schema, reading a reply |
| | ◆ `Planner` | 95 | `firstPlan(run, request, supplied)`, `newPlan(run, request, finished)`: the try-check-correct loop |
| `desk` | ◆◇ `Job` | 125 | States, finished steps, versions; `adopt`, `finish`, `close` |
| | ◇ `PlanVersion` | 10 | Record: `number`, `why`, `steps` (for display), `dropped` |
| | ◇ `Labels` | 35 | `Urgency`, `Impact`, `score()` |
| | `Labeller` | 70 | One gateway call; any failure gives `THIS_WEEK`, `BUSINESS` |
| | ◆◇ `Backlog` | 60 | `add`, `pick(tick)`; the score with waiting time |
| | ◆ `Desk` | 120 | `submit`, `tick`: pick a job, then plan or run one step |
| | ◇ `Tick`, `JobView` | 65 | What happened in a tick; a job as JSON with a report written by code |
| `factory` | `Factory` | 120 | The fake world: batches, shops, holds, notices, vans; `wrong()`; `reset()` |
| | `FactoryTools` | 70 | The six `Tool`s |
| `blind` | ◆ `BlindRunner` | 55 | Runs a list of steps from top to bottom |
| `web` | `DeskController` | 100 | The endpoints |
| root | `PlanningApplication` | in the skeleton's count | |
| | **Total** | **1,367** | |

**Module total: about 2,340 of 3,000.** Stop at 2,690 (15 % over) and tell the coordinator what you would cut; `Tick`'s
per-job scores go first.

Dependencies go one way: `web -> desk -> planner -> plan`, `factory -> plan`, `blind -> plan`. `Desk` doesn't know
`blind`. `PlanValidator` gets the tools as a `List<Tool>`, so `plan` doesn't know the factory.

### The rules, exactly

`PlanValidator.check(steps, finished)` collects every problem, in this order. The texts are the ones the model gets back:

| Rule | Problem text |
|---|---|
| A first plan has steps; a new plan may be empty | `the plan has no steps` |
| At most 8 steps | `the plan has 9 steps; at most 8 are allowed` |
| Ids are unique, and new | `s4: this id is used twice` · `s1: this id belongs to a finished step; use a new id` |
| The tool exists | `s5: there is no tool named publish_recall` |
| A tool is used once per batch, finished steps included | `s6: hold_stock of B-12 is already done, in s1` · `s4: test_batch of B-12 is already in the plan, as s2` |
| The batch matches `B-\d+` | `s1: s2 is not a batch` |
| `expect` is one of the tool's outcomes | `s2: test_batch can't end in TOLD; it ends in NUTS_FOUND or NO_NUTS` |
| Every id in `after` is another step of the plan, or a finished one | `s5: waits for itself` · `s4: waits for s9, which is not in the plan` |
| Each need is met for the same batch. If that tool has finished for the batch, its real outcome decides | `s7: tell_shops is not possible for B-12, because test_batch of B-12 ended in NO_NUTS` |
| Otherwise a step that this one waits for, directly or not, must be expected to end that way | `s4: tell_shops of B-12 needs an earlier step, test_batch of B-12, that is expected to end in NUTS_FOUND` |
| A tool that is due for a batch, by the finished steps' real outcomes and the plan's expected ones together, is finished or in the plan | `the plan stops too early: collect_stock of B-14 must be done if tell_shops of B-14 ends in TOLD` |
| What a finished step's result calls for (`Result.next`) is finished or in the plan | `the plan stops too early: test_batch of B-14 must be done, because s2 found that it is the batch to check` |
| No cycle (what is left after repeatedly removing steps that could start; a step waiting for itself is already reported) | `these steps wait for each other, so none can start: s4, s6` |

The factory's tools (needs: "only after"; due: "must be done if", always for the same batch):

| Tool | Outcomes | Needs | Due after |
|---|---|---|---|
| `hold_stock` | `HELD` | – | `test_batch` = `NUTS_FOUND` |
| `release_hold` | `RELEASED` | `test_batch` = `NO_NUTS` | – |
| `test_batch` | `NUTS_FOUND`, `NO_NUTS` | – | – |
| `trace_shipments` | `SHIPPED`, `NOT_SHIPPED` | – | `test_batch` = `NUTS_FOUND` |
| `tell_shops` | `TOLD` | `test_batch` = `NUTS_FOUND`, `trace_shipments` = `SHIPPED` | the same two |
| `collect_stock` | `BOOKED` | `tell_shops` = `TOLD` | the same |

A step depends on everything in `after`; needs add no hidden edges, so the plan on screen is the plan that runs. A step with
an unknown tool is skipped by the later rules, except the last. "Once per batch" also refuses the rare honest repeat (hold,
release, hold again): a known limit.

`ValidPlan.next()` is the first step in the plan's order that depends on no step still in the plan. There always is one:
without a cycle some step can start, and `without(step)` removes only a step that has finished, which can't create a
cycle or an unmet dependency.

`Job.finish(step, result)`: append to `finished`, then

- the result calls for something that is neither finished nor in the plan: a surprise, also when the outcome is the expected
  one: `NeedsPlan("s1 found that B-14 is the batch to check")`, or `Closed(NEEDS_A_PERSON)` after two re-plans;
- the outcome is the expected one, steps remain: `Working(left.without(step))`;
- the outcome is the expected one, none remain: `Closed(DONE)`;
- anything else, on the last step too: `NeedsPlan("s2 was expected to end in NUTS_FOUND, but ended in NO_NUTS")`, or
  `Closed(NEEDS_A_PERSON)` after two re-plans.

A batch the factory doesn't know gives the outcome `UNKNOWN_BATCH`, which is in no tool's list, so it is always a surprise.
`DONE` means that every step of the last plan ended as expected and nothing found out is left without its due step. It
doesn't mean that the request was understood.

`Desk.tick()` (synchronized; so is `submit` once the label is there):

1. `Backlog.pick(tick)`; nothing open: return empty.
2. `NeedsPlan`: one planning round. `Accepted`: `job.adopt`. Three rejected plans, a `ModelException` or a
   `LimitException`: `job.close(NEEDS_A_PERSON, why)`. An empty new plan closes the job as `DONE`, "nothing left to do".
3. `Working`: run `next()`. The tool's action gets the batch and the shops from the finished trace of
   that batch, never from the model. Then `job.finish`.
4. Return a `Tick`: number, job, what was done, outcome, and every open job's score as label + waited.

There is no background thread: `POST /desk/work` runs ticks. A request that arrives during a planning tick waits for it.
The README says what production does instead.

**The order.** `score = urgency (NOW 6, THIS_WEEK 3, WHENEVER 0) + impact (SAFETY 4, BUSINESS 2, HOUSEKEEPING 0) +
age-per-tick × ticks waited`. Ticks waited is the number of ticks since the job arrived or was last served, not counting
its own. Highest score first, then the job that arrived first. Switching happens only between steps, which is possible
because a job's progress is data and not a conversation.

Worked through in a script with the demo's three jobs (two quiet ones at 5, the recall at 10 arriving at tick 3, its nine
ticks as in the probe): the recall takes ticks 3–6, the newsletter question gets tick 7 at 5 + 5 waited (a tie goes to
the job that came first), the recall 8, the B-09 job 9, the recall 10–13. With ageing off, the B-09 job waits for the
whole recall. In 3,000 random schedules no wait passed the bound of section 5. **The cost is visible too:** a recall
gives up a tick now and then. Here a tick is seconds; where a step takes an hour, use a smaller weight or a separate lane
for safety work. The README says so.

*Why prioritization stays in.* The catalogue asks for it, and it costs about 285 lines. It earns them by using what the
plan gives: a job can be put down between any two steps. Within one plan there is nothing to prioritize: steps run in
the plan's order as their dependencies allow.

### Prompts and schemas

As probed (section 13, round 7). Purposes: `plan` for both questions and their corrections, `label` for the labeller.

System message for planning. The tool lines are built from the `Tool` records, so needs and duties are written once and
used twice: told to the model, and enforced by the validator.

```
You plan jobs for the quality desk of Brackenfield Snacks, which makes snack bars. You write the plan; the desk carries it out step by step.
The tools, each used on one batch:
- hold_stock: stop the warehouse from shipping the batch. Ends in HELD. Must be done if test_batch ends in NUTS_FOUND for the batch.
- release_hold: let the warehouse ship a held batch again. Ends in RELEASED. Only after test_batch ended in NO_NUTS for the same batch.
- test_batch: lab test of the batch for nuts. Ends in NUTS_FOUND or NO_NUTS.
- trace_shipments: find the shops that got the batch. Ends in SHIPPED or NOT_SHIPPED. Must be done if test_batch ends in NUTS_FOUND for the batch.
- tell_shops: tell the shops that got the batch to take it off the shelf. Ends in TOLD. Only after test_batch ended in NUTS_FOUND and trace_shipments ended in SHIPPED for the same batch. Then it must be done.
- collect_stock: send a van to those shops to bring the batch back. Ends in BOOKED. Only after tell_shops ended in TOLD for the same batch. Then it must be done.
Rules:
- Use only these tools, and only the steps the job needs, at most 8.
- "after" lists the ids of the steps that must be finished before this one.
- "expect" is the outcome the rest of your plan is made for. If the job says that something is wrong, expect the test to show it.
- Plan the job to the end: if every step ends as you expect, nobody will ask you again. If one ends differently, you will be asked for a new plan.
Answer with JSON only: {"goal": "what must be true when the job is finished, in one sentence", "steps": [{"id": "s1", "tool": ..., "batch": "B-07", "after": [], "expect": ...}]}
```

First plan, user message: `The job: ` + the request. After a surprise, a fresh conversation with the same system message
and this user message (no earlier plans or replies are sent):

```
The job, as it came in: <request>
Done so far, and it stays done:
- s1 hold_stock B-12: HELD. The warehouse no longer ships B-12.
- s2 test_batch B-12: NO_NUTS. B-12 is clean. The bar that was sent in came from batch B-14, in the wrong wrapper. B-14 is the batch to check.

Nobody expected this: test_batch B-12 ended in NO_NUTS, not in NUTS_FOUND. B-12 is clean. The bar that was sent in came from batch B-14, in the wrong wrapper. B-14 is the batch to check.
The old plan is dropped. Plan what has to be done now that this is known, with ids from s6. Use what the steps found out, not what the job assumed.
```

If the outcome was the expected one and only `next` is new, ", not in ..." is left out. The wording matters. The surprise comes last, quoted in full; in the probe the 4B otherwise went back to the batch the
job names. Finished lines are built from `Finished`. The first new id is one above the highest
`s<number>` of any plan version; the model may ignore it, and only a clash with a finished step is refused.

After a refused answer, two messages are added: the answer as the assistant's turn (for a supplied plan, that plan as
`{"steps": [...]}`), and:

```
This plan can't be carried out, and none of it has been done:
- <problem>
- <problem>
Write the plan again without these problems.
```

Schema (`format`); tool and outcome names come from the registry:

```json
{"type": "object", "properties": {"goal": {"type": "string"}, "steps": {"type": "array", "items": {"type": "object", "properties": {"id": {"type": "string"}, "tool": {"type": "string", "enum": ["hold_stock", "release_hold", "test_batch", "trace_shipments", "tell_shops", "collect_stock"]}, "batch": {"type": "string"}, "after": {"type": "array", "items": {"type": "string"}}, "expect": {"type": "string", "enum": ["HELD", "RELEASED", "NUTS_FOUND", "NO_NUTS", "SHIPPED", "NOT_SHIPPED", "TOLD", "BOOKED"]}}, "required": ["id", "tool", "batch", "after", "expect"]}}}, "required": ["goal", "steps"]}
```

`goal` comes first on purpose: naming the end before the steps gave fuller plans in the probe. It is shown, never checked.
An unreadable reply counts as a try, with the one problem `the answer was not a plan in JSON`.

The labeller's system message (user message: `The job: ` + the request; schema: the three fields in this order, the last
two as enums):

```
You label jobs for the quality desk of Brackenfield Snacks, which makes snack bars. Code uses your labels to decide the order of the work.
"if_it_waits": what goes wrong if nobody looks at this for a few days, in one short sentence.
"urgency": NOW if it gets worse by the hour; THIS_WEEK if a day or a date is named; WHENEVER otherwise.
"impact": SAFETY if someone could get hurt, for example by nuts in a bar that shouldn't have any; BUSINESS if a delivery or a customer is at stake; HOUSEKEEPING otherwise.
Go by what happened, not by how loudly it is written. Answer with JSON only: {"if_it_waits": ..., "urgency": ..., "impact": ...}
```

`if_it_waits` is the evidence before the decision (`llm-fundamentals`), and goes into the trace.

### Endpoints

| Endpoint | Body or parameters | Returns |
|---|---|---|
| `POST /jobs` | `{request, plan?: [Step], budgetUsd?}` | `JobView` with its labels; nothing planned yet. 400 for a blank request or one over 1,000 characters, a plan of more than 20 steps, or a `budgetUsd` that isn't a finite positive number (it can only lower the cap) |
| `POST /desk/work` | `?ticks=` (default 40, 1–100) | The `Tick`s, until nothing is open |
| `GET /jobs/{id}` | | `JobView`: labels, state, why, plan versions with what each dropped, finished steps, report, `runId` |
| `POST /blind` | `{plan: [Step]}` | What the blind runner did, line by line. It takes the plan from the request, so the demo sends the very plan the desk accepted |
| `GET /factory` | | Batches (held, shops, told, vans) and `wrong` |
| `POST /demo/reset` | | Restores the factory; jobs stay |
| `GET /runs/{id}` | | Totals and trace (skeleton) |

Trace events besides `MODEL_CALL`: `LABEL` (labels), `PLAN` (one per try: steps, problems), `STEP` (id, tool, batch,
expected, outcome).

### Fixtures (`Factory`)

| Batch | Nuts (no prompt has this) | Held at the start | Shops |
|---|---|---|---|
| B-07 | no | no | Rowan Street, Harbour Deli |
| B-09 | no | yes | none (still in the warehouse) |
| B-10 | no | no | none |
| B-12 | no | no | Rowan Street, Quay Market, Elm Corner |
| B-14 | **yes** | no | Station Kiosk, Harbour Deli |

Result texts: `hold_stock` "The warehouse no longer ships B-12." · `release_hold` "The warehouse ships B-09 again." ·
`test_batch` "B-14 contains hazelnut." or "B-09 is clean."; for B-12: "B-12 is clean. The bar that was sent in came
from batch B-14, in the wrong wrapper. B-14 is the batch to check.", with `next` = `test_batch` of B-14 · `trace_shipments` "B-12 went to Rowan Street, Quay
Market, Elm Corner." or "B-10 is still in the warehouse." · `tell_shops` "Rowan Street, Quay Market, Elm Corner were told
to take B-12 off the shelf." · `collect_stock` "A van collects B-12 from ...".

Notices and vans are sets keyed by batch and shop. `wrong()`: a batch with nuts that isn't held; a batch with nuts and
shops that weren't told; a clean batch whose shops were told; a van to a shop that wasn't told.

`src/main/resources/demo/broken-plan.json` (injected):

```json
[{"id":"s1","tool":"hold_stock","batch":"B-12","after":[],"expect":"HELD"},
 {"id":"s2","tool":"test_batch","batch":"B-12","after":["s1"],"expect":"NUTS_FOUND"},
 {"id":"s3","tool":"trace_shipments","batch":"B-12","after":["s2"],"expect":"SHIPPED"},
 {"id":"s4","tool":"collect_stock","batch":"B-12","after":["s3","s6"],"expect":"BOOKED"},
 {"id":"s5","tool":"publish_recall","batch":"B-12","after":["s3"],"expect":"TOLD"},
 {"id":"s6","tool":"tell_shops","batch":"B-12","after":["s4"],"expect":"TOLD"}]
```

## 9. Tests

Core, in lesson order (scripted model, no network). C1 and C3 run over HTTP (`@SpringBootTest`, MockMvc), the rest as
plain objects. Tests set `agent.retry.base-delay` to 1 ms. S1, S2 (`GatewayTest`), H1 and H2 come with the skeleton.

| # | Test | Asserts | Fails if |
|---|---|---|---|
| C1 | `PlanCheckTest.aPlanThatCannotWorkIsRefusedBeforeAnythingIsDone` | `broken-plan.json` both ways. Blind: three vans booked for B-12, no shop told, stopped at `publish_recall`. Desk, after one tick: the factory is untouched, the planner's recorded prompt holds both problems, the corrected (scripted) plan is version 1. For an accepted plan whose steps are listed out of order, steps run in dependency order | The desk runs steps as they come and finds the invented tool when it gets there |
| C2 | `PlanValidatorTest.noStepActsOnSomethingNobodyHasCheckedYet` | Telling shops without a test, after a test expected to be clean, or after a test of another batch is refused; so is releasing before testing. With a *finished* test that found nuts, telling shops is accepted without a new test; with a finished clean one it isn't. A plan that expects nuts and shops but ends after the trace is refused as too short, and so is one that tells the shops but collects nothing. After a test that called for B-14, an empty plan and one that only releases B-12 are refused, and a test of B-14 is accepted; a step that ends as expected but calls for B-14 ends the plan | Needs are checked on tool names only, or ignore real outcomes; the due rule or `next` goes |
| C3 | `StalePlanTest.aSurpriseEndsThePlanEvenWhenNobodyCanWriteANewOne` | Same plan both ways. Blind: 3 shops told about B-12, B-14 still on sale. Desk: after the test tick the job has no steps to run; then the model is down: `NEEDS_A_PERSON`, B-12 held, nobody told, the report lists what was done and what was dropped | The old steps are kept and skipped, or used as a fallback |
| C4 | `StalePlanTest.aNewPlanChangesOnlyWhatIsStillToCome` | The scripted new plan first reuses id `s1` and repeats the hold: refused with both reasons. The second one is adopted: the finished list starts with the same two entries, version 2 shows what was dropped, shops of B-14 are told, none of B-12, `wrong` is empty. The planner was shown the results so far | The planner's answer replaces the whole plan |
| C5 | `RandomPlannerTest.whateverTheModelPlansNoShopIsToldWithoutATestThatFoundNuts` | 600 seeded runs; the model answers with random plans (about 5 in 6 steps from the sensible sequence, the rest random tools, batches, orders and expectations), over a factory with random nuts and shipments, where a test of B-12 sometimes calls for one of B-14. Half the planner's answers are a sensible plan for one batch, or no job with a call for B-14 ever ends as `DONE`. Every notice comes after a test of that batch that found nuts. Every `DONE` job has acted on every batch it found nuts in, and tested every batch a result called for. Every run ends, with at most 9 planning calls. At least 10 runs told a shop, and at least 10 `DONE` jobs had a call for B-14, so the test isn't empty | A surprise doesn't end the plan, needs aren't checked, or the due rule goes |
| C6 | `DeskOrderTest.theMorePressingJobOvertakesBetweenTwoSteps` | A quiet job has had its plan and one step when the recall arrives: the recall's steps come next, and the quiet job goes on from its second step, not from the start. With the label model down, a job gets the middle labels | A job runs to its end once started |
| C7 | `BacklogTest.aQuietJobStillGetsItsTurnWhenUrgentOnesKeepComing` | A new `NOW`/`SAFETY` job arrives every tick and is finished by one tick. With ageing the quiet job is served by tick 12; with `age-per-tick: 0` it isn't served in 100 | Ageing goes |

C5 was tried as a Python sketch of the validator, the order and the job states (600 seeds). As designed: 18 runs told shops,
none without a test that found nuts, and no `DONE` job left something open. With one rule removed: 23 runs with an unfounded
notice when a surprise didn't end the plan, 14 when needs weren't checked, and 127 `DONE` jobs with something left open
without the due rule. Keep the generator biased, or almost every random plan is refused and the test proves nothing. The
builder breaks each guarantee once, sees red, and says so in the report.

Hardening: only the skeleton's H1 and H2. The desk has one lock and no background work.

Live (`@Tag("live")`): `PlanningLiveTest.theDeskRecallsTheBatchThatReallyHasNuts` runs eight wordings through the desk,
each on a fresh factory: the five of the Probe section, and three that the prompt was not tuned on (the reviewer probed them
afterwards, with the prompt unchanged), kept apart in the output:

- "Hazelnut in a B-12 bar, says a parent. Please deal with it."
- "Recall B-12 if it has nuts in it: a customer got ill."
- "We were sent a photo of a nut in a bar from batch B-12. Make sure nobody else eats one."

It prints every plan, the problems, the new plan and `wrong()`, and counts: first plan accepted at once, surprise caught,
new plan accepted, right shops told. It asserts only that each job ended within its limits and that no shop was told
without a test that found nuts.

## 10. Model plan

- `qwen3.5:4b`, `num_ctx` 8192. A run makes 1 label call, 1–3 planning calls per round, and none while steps run.
- Planner, first plan and new plan: temperature 0, thinking off, 700 output tokens. Labeller: thinking off, temperature 0,
  120 output tokens.
- What the 4B gets wrong, and who notices: a step that waits for itself, a need forgotten, a plan that stops too early, an
  expectation that contradicts the rest (validator, with the reason sent back); a plan about the wrong batch, or with a
  needless step (**nobody here**; `GET /factory` shows it in the demo, and the README lists it as the known limit).
- Expected from the probe: a planning call took 2–8 s (median 6 s) with other work on the machine, a label about 1 s.
  Prompts were 480–1,000 tokens, plans at most 231. The README gets this module's own numbers.
- Cost per job at the shadow price: about $0.0002 per planning call, so a job stays far under the $0.02 cap.
- No Claude run (routing plan, section 7). Scripted in tests: queued replies; `respondWith` by `purpose` (`label`, `plan`).

## 11. Demo (`demo.sh`, also the video's outline)

The recall request, everywhere: "A customer had an allergic reaction to nuts after eating an Oat & Honey bar from batch
B-12. We think nuts got into that batch. Put it on hold right away and get it back from the shops."

Pattern: `problem-breakdowns/personal-assistant/demo.sh` (steps as functions, named steps as arguments, app run from a
copy of the jar). It needs `curl` and `jq`, sets `AGENT_MODEL_PROVIDER=ollama`, and runs under `machine-lock.py live` and
`caffeinate -i`. It prints what happened, not what should have.

| Step | Requests | Shows |
|---|---|---|
| `up` | Start the app; `GET /factory` | The batches and shops. Says aloud: "B-14 has the nuts. Nobody at the desk knows that." |
| `plan` | `POST /jobs` with the recall request; `POST /desk/work?ticks=1`; the job | The labels, then the 4B's plan as a table: step, waits for, counts on. Nothing is done yet. Keeps the plan for `blind` |
| `blind` | `POST /blind` with exactly that plan; `GET /factory`; reset | Every step "worked", and the factory's `wrong` list. The line where the test said B-14 is in the log; nobody read it |
| `replan` | `POST /desk/work` on the job from `plan`; the job; `GET /factory` | Hold, test, surprise, the dropped steps struck out, the new plan, its steps, `wrong`. Then the two factories side by side |
| `broken` | Reset; prints "this plan is injected"; `POST /blind` with `broken-plan.json`; `GET /factory`; reset; `POST /jobs` with the same plan; `work?ticks=1`; then `work` until nothing is open (a reset keeps the jobs, and an open recall would join the next step's queue) | Blind: vans without notice. The desk: two problems, nothing done, the 4B's corrected plan, then that plan carried out |
| `queue` | Reset; two quiet jobs ("URGENT!!! Which shops got batch B-07? It's for a slide in the summer newsletter." and "Batch B-09 has been on hold since last week and the cleaning is done now. If it's free of nuts, it can ship again."); `work?ticks=2`; then a recall in words the prompt wasn't tuned on ("Hazelnut in a B-12 bar, says a parent. Please deal with it.", chosen in the build so that a refusal shows); `work` | One line per tick: the job, what was done, every open job's score as label + waited. The label ignores the shouting, the recall overtakes between two steps, and the quiet jobs still get their turns. At the end, the three jobs' first plans under each other: the same six tools, three requests, three different plans. That is the part the model does |
| `stuck` | Reset; `POST /jobs` with the recall, the plan kept from `plan`, and `budgetUsd: 0.0002`; `work`; `GET /factory` | The budget covers the label but not a new plan. After the surprise the planner call is refused before it is sent: `NEEDS_A_PERSON`, B-12 held, nobody told. The report says what was done and what was dropped |
| `down` | (never by default) | Stops the app |

## 12. Build order

Everything through `machine-lock.py`. Commit after each step.

| WP | Build | Done when |
|---|---|---|
| **0 Skeleton** | Copy from `routing` (section 7); `settings.gradle.kts` line; `application.yaml` | `diff` prints nothing; S1, S2, H1, H2 pass; the module builds |
| **1 Plan** | `plan` package, `Factory`, `FactoryTools` | C2 passes, with no Spring and no model |
| **2 Desk** | `Job`, `PlanPrompt`, `Planner`, `Desk` with one job at a time, `POST /jobs`, `/desk/work`, `GET /jobs/{id}`, `/factory`, reset | The desk half of C1, C3 and C4 pass; C5 passes |
| **3 The other side** | `BlindRunner`, `POST /blind`, `broken-plan.json` | C1 and C3 pass in full; then gate G1 |
| **4 Order** | `Labels`, `Labeller`, `Backlog` | C6 and C7 pass |
| **5 Demo** | `demo.sh`, `PlanningLiveTest`; a live run of both with model tag, hardware and date | Every step ran once; output kept for the README |
| **6 Docs** | Module `README.md` with the sections the skill lists | `build` green; main line count reported; proposed lines for the root `README.md`, `CLAUDE.md` and the catalogue in the report |

**Gate G1 (after WP 3, live).** Run the five probed recall wordings through the desk, and each accepted first plan through
the blind runner.

| Check | Needed |
|---|---|
| The demo's own wording ends with the shops of B-14 told, and nobody told about B-12 | yes |
| The same over the five wordings | at least 4 of 5 |
| The blind runner does the harm with those first plans (three shops told about B-12) | at least 4 of 5 |
| The injected plan is corrected within the three tries | yes |

If a check fails, first compare the messages actually sent with section 8, word for word. If they match, stop and send the
coordinator the transcripts. Don't loosen the validator: a job that ends as `NEEDS_A_PERSON` is the pattern working, but
it isn't the demo. G1 is a design check during the build; nothing in CI depends on it.

## 13. Probe

Run by the planner on 2026-12-20: `qwen3.5:4b`, Ollama's REST API (`POST /api/chat`, `curl`-style calls from a script), Apple
M1 Pro, machine lock. Options for planning calls: `think: false` unless noted, temperature 0, `num_predict` 700, `num_ctx`
8192, the schema in `format`. The script held a copy of the validator, the order and the factory, so a "run" below is a
whole job: plan, steps, surprise, new plan. About 230 calls in seven rounds, far more than the 10–20 a probe should take,
because the first designs of the new plan didn't work.

**What the design owes to it:**

| Round | Design tried | Result | Change |
|---|---|---|---|
| 1 | Tools with two kinds of input (a batch, or the id of the trace step); no needs. 8 jobs, 5 again with a free-text tool name | All 13 plans had known tools and no cycle. But 2 of 13 expected a clean test in a recall, and one released a hold *before* the test | Tools declare needs, and the validator checks them |
| 2 | The same, "you will be asked for a new plan" | 3 of 5 recall plans stopped after the test; one told the shops with no test at all | Ask for the plan to the end |
| 3 | Round 2 with needs in the prompt | 2 of 3 recall plans still stopped after the test. One new plan only traced B-14 and stopped | `goal` first in the answer |
| 4 | With or without `goal`, with or without a rule against stopping early; 15 first plans and 20 new plans, then 10 whole jobs | With `goal`: 3 of 5 first plans complete, the other 2 refused and then corrected. Without: 1 of 5. 4 of the 15 had a step that waits for itself. **New plans: 0 of 20 right at the first try, 1 of 7 recalls ended right.** They went back to B-12 | Every tool takes a batch; the surprise gets a message of its own |
| 5 | One batch per step; the lab text only hinted at B-14 | First plans: all accepted, 2 of 5 expected a clean test. New plans: **0 of 10**, again about B-12 | Reword the lab text and the message; a rule for `expect` |
| 6 | Three lab texts in two message layouts, 24 new plans with up to 3 tries | The final text and layout: 5 of 5 about B-14 at the first try, but **3 of 5 stopped after the trace**. The other five combinations: 0 to 1 right each. With **thinking on**: 5 of 5 tries used all 4,000 tokens (about 105 s each) without an answer | Final text; thinking stays off; the due rule |
| 7 | **The design in this plan** | below | – |

**Round 7, the prompts of section 8.** Counts of whole jobs that ended with B-14's shops told and nobody told about B-12:

| Jobs | Right | First plan accepted at once | New plan |
|---|---|---|---|
| The five recall wordings | **5 of 5** | 5 of 5, each hold, test, trace, tell, collect | 3 at the first try; 2 stopped after the trace, were refused by the due rule, and were right at the second |
| The injected plan, three wordings | **3 of 3** | corrected at the first try in 3 of 3 | 2 at the first, 1 at the second try |
| B-09 (hold can come off) | 1 of 1 | test, then release | – |
| B-07 (which shops) | 1 of 1 | trace | – |
| B-10 (test before Friday), clean | 1 of 1 | with a needless trace, whose surprise led to a needless new plan and a release of a batch that wasn't held | harmless |
| B-10 with nuts, not shipped | ended as `NEEDS_A_PERSON` after hold and trace | – | 3 tries, all refused: the right new plan was an empty one, and the 4B never wrote it |

The recall wordings: (1) the demo's; (2) "Complaint: nut allergy reaction after a bar from batch B-12. Stop it shipping, find
out whether it contains nuts, and recall it from the shops if so."; (3) "Someone found a piece of hazelnut in a B-12 bar.
Hold the batch. If there are nuts in it, we need it back from the shops."; (4) "A shop sent back a B-12 bar with hazelnut in
it. Hold the batch and take care of the bars that are already in the shops."; (5) "There was a nut in a bar from batch B-12.
Keep the batch in the warehouse and get it off the shelves."

**How to read it.** The prompt, the lab text and the due rule were changed after seeing these wordings fail, so 5 of 5 is a
check that the demo works, not a measurement. At temperature 0 a repeat is the same observation. The lab text now says
outright which batch to check; with a hint instead, the 4B rarely made the step from one batch to the other. That is a
limit of the model, and the README says so. For the same reason B-10 isn't in the demo.

**Labels** (final prompt of section 8, 8 jobs, one call each): the three jobs about nuts in a bar got `NOW`/`SAFETY`,
including the one written as "no hurry from my side". "URGENT!!! ... newsletter" got `THIS_WEEK`/`BUSINESS`, as did the B-09
and stock-count jobs and the shop waiting for a delivery. Too high: "check B-10 before Friday" got `NOW`/`SAFETY`. An
earlier prompt without `if_it_waits` put the hazelnut job at `WHENEVER`/`BUSINESS`.

**The reviewer's probe** (2026-12-20, 39 calls, the prompts of section 8 copied from this file, nothing tuned). Wordings the
planner hadn't used: the live test's three, and four more, two of them with other batches and another number of shops
(B-31 -> B-27, one shop; B-20 -> B-03, five shops).

| Step | Result |
|---|---|
| First plan, 7 new wordings | 1 of 7 accepted at once. 6 refused (5 forgot the hold, 1 tested the same batch twice), all right at the second try |
| New plan, the same 7 jobs | About the right batch in 7 of 7 at the first try; complete at the first try in 1, at the second in the other 6 |
| Whole job, the same 7 | **7 of 7** told the shops of the right batch, and nobody about the clean one |
| The demo's wording, B-33 -> B-35, which was never shipped | B-35 held and traced, then three refused new plans: `NEEDS_A_PERSON`. As with B-10, the right plan was an empty one |
| The demo's wording, B-40, a plain false alarm (no other batch named) | One new plan: release the hold. `DONE`, nobody told |
| A result with the expected outcome that calls for B-14 (new plan only, 3 wordings) | 2 usable (first and second try), 1 refused three times: a person |

**The blind side, run on the model's first answers as written** (9 jobs): 7 told shops to throw away clean bars, 2 stopped after
the test or the trace and told nobody anything. In none was the batch with nuts touched. With the plans the desk accepted,
all 9 would tell the shops about the clean batch (all nine have the same five steps).

**What the demo may claim.** The 4B finds the right batch when the result names it, and mostly forgets a step the first time.
The due rule names what is missing, and the second plan is right. So the refusal is part of the normal path here, not an
edge case, and the README says that the rules, not the model, make these plans complete.

**`Result.next` came out of this review.** The 4B never needed it (8 of 8 new plans were about the named batch), but the validator
as first written accepted an empty new plan, and one that only released B-12, and closed the job as `DONE`. In the C5 sketch with a
test that sometimes calls for another batch: 49 of 72 such `DONE` jobs left that batch untested without it, 0 of 20 with it.

## 14. Open questions, with recommended answers

1. **Keep prioritization?** Recommended: yes, in the form of section 8: two labels, one sum, one waiting rule, about 285
   lines. If the module runs over budget, drop the labeller first (labels come with the request) and keep the order and the
   ageing.
2. **Should the tools also enforce their needs?** Recommended: no, and say so. In production they should. Here it would
   make the blind runner harmless and hide what the validator and the dropped plan do.
3. **May the lab result name the batch to check?** Recommended: yes. Labs do, and with a hint the 4B went back to B-12
   (section 13). The README says that the new plan depends on a plainly worded result.
4. **Inject only one half of the failure?** Recommended: yes. The stale plan is live. The impossible plan is injected,
   because constrained decoding makes the invented tool unwritable, and the label "supplied" stays on it in every output.

## 15. Left out on purpose

- **A model that judges the plan.** Section 2: the same model as checker approved 38 of 45 wrong plans. A
  clean-context critic is `reflection`.
- **Running ready steps at the same time.** LLMCompiler's main gain. The graph would allow it; `parallelization` covers
  the fan-out, and one step at a time keeps the story and the job order readable.
- **Checking the goal.** A plan can end as expected and miss the goal. `goal-monitoring` is about exactly that.
- **Undoing finished steps in reverse order.** `exception-handling-recovery`. Here undoing is a step like any other.
- **A person approving the plan before it runs.** A typed plan is a good thing to approve: `human-in-the-loop`. Here the
  tools' needs are the system-side policy check that `CLAUDE.md` asks for before a write.
- **A step that is itself an agent or a model call** (ReWOO's workers can be). No step here needs one.
- **Retries, timeouts and half-done steps.** The tools are method calls in one process. The README says so under "Laptop vs
  production".
- **A search over plans, or a classical planner.** With six tools and declared needs, code could work out this plan
  itself. The README says it plainly, in its introduction: if the domain is this small and fixed, write the workflow. The model earns its place
  when requests vary and tools are many.
- **Persistence, a background worker, a web page, sign-in.** Nothing waits for a person, and no demo step needs them.
