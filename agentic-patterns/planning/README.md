# Planning: decide on the steps first, and drop them when a result doesn't fit

Brackenfield Snacks makes snack bars. A customer reacted to nuts after eating a bar from batch B-12. The quality desk
plans a recall: hold the batch, test it, find the shops, tell them, send a van. Then the lab reports that **B-12 is clean;
the bar came from B-14, in the wrong wrapper.** A desk that carries on with its plan makes three shops throw away good
bars, while the bars with nuts stay on sale in two others.

**Planning** means that the steps are written down before the first one is done. That gives code something an agent loop
doesn't have: the whole intention, as data, while it can still be refused, put in order or thrown away. The price is that
a plan is a prediction. It can be impossible from the start, and it can go stale halfway.

## Who plans here

The model does less than the word "planner" suggests, and it is worth knowing before you read on.

- **The model** works out from a request what kind of job it is, which batch it is about, and what result to expect. Three
  requests get three different plans from the same six tools (demo step `queue`). After a surprise, it plans for
  the batch that the lab names; code refuses a new plan that leaves that batch out.
- **Code** makes most of those plans complete. When this design was reviewed, with seven wordings the prompt hadn't been
  tuned on, 1 of the 7 first plans was complete at once. The other 6 were refused once (5 had forgotten to hold the batch)
  and were right at the second try, because the refusal names what is missing. The same
  went for the new plans: 1 of 7 complete at once, the other 6 at the second try. So a refusal is part of the normal path here,
  not an edge case, and the demo prints every one. The [live run](#what-we-measured) after the build showed the same picture.

**If your domain is as small and fixed as this one, write the workflow.** With six tools that declare what they need, code
could derive this plan by itself. A model that plans earns its place when requests vary and tools are many. The example is
small so that you can see each rule at work.

## Component map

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

- **Labeller:** one model call that says how urgent a job is and what is at stake.
- **Backlog:** turns labels and waiting time into an order.
- **Desk:** does one thing at a time: one round of planning, or one step.
- **Planner:** asks the model for steps, and sends the reasons back when code refuses them.
- **Plan validator:** decides whether a plan can be carried out and whether it goes to the end.
- **Job:** what was done, and what is still to come.
- **Step runner:** the part of the desk that does the next step. No model is called while steps run.
- **Model gateway:** no model call is sent unless its estimated worst case fits the job's budget and a step is left.

A step names one batch, the steps it waits for, and the outcome the rest of the plan counts on:

```json
{"id": "s2", "tool": "test_batch", "batch": "B-12", "after": ["s1"], "expect": "NUTS_FOUND"}
```

## With and without the pattern

The same plan, sent to both sides. `BlindRunner` is the usual first version of "plan, then execute": it plans once, works
down the list, whatever the steps say they wait for, and passes on what earlier steps found.

| | Blind runner | The pattern |
|---|---|---|
| **A plan that went stale** (written by the model). The test of B-12 says `NO_NUTS`, and that the bar came from B-14 | Tells three shops to throw away clean bars and sends three vans. B-14 stays on sale | The rest of the plan is gone. The model plans again, for B-14; nobody hears anything about B-12 |
| **A plan that can't work** (supplied by the demo). It uses a tool that doesn't exist, and two steps wait for each other | Holds, tests, traces, sends vans to shops that nobody told, and then finds out that there is no `publish_recall` | Both problems are named before anything is done, and the model writes a new plan |

In the second row, the vans go out because the runner doesn't look at `after`: the plan itself says that `collect_stock`
waits for `tell_shops`. A runner that honoured `after`, and still checked nothing, would hold, test and trace, then stop at
the unknown tool without sending a van. In the first row it would change nothing: those steps are in order.

The second plan is injected, and every output calls it "supplied": the model can't write an invented tool here, because
the JSON schema lists the six that exist. It does write other plans that can't work.

## Guarantees, and what makes each one hold

| # | Component | Guarantee | Mechanism | Test |
|---|---|---|---|---|
| 0 | [Gateway](src/main/java/com/agenticsystemdesign/planning/gateway/ModelGateway.java) and [run](src/main/java/com/agenticsystemdesign/planning/run/Run.java) | A model call is sent only when the job has a step left and the call's estimated worst case fits its budget. If the estimate was too low, a job can end slightly over; after that, nothing more is sent | One `Run` per job; a call's worst case is reserved before it is sent | [`GatewayTest`](src/test/java/com/agenticsystemdesign/planning/gateway/GatewayTest.java) |
| 1 | [Labeller](src/main/java/com/agenticsystemdesign/planning/desk/Labeller.java) | It can only pick one of three urgencies and three impacts; without an answer, a job gets the middle ones | Enums in the schema, and in the code that reads the answer | [`DeskOrderTest`](src/test/java/com/agenticsystemdesign/planning/DeskOrderTest.java) |
| 2 | [Backlog](src/main/java/com/agenticsystemdesign/planning/desk/Backlog.java) | Code decides the order, and every job gets its turn | Label points (0–10) plus one point per tick waited | [`BacklogTest`](src/test/java/com/agenticsystemdesign/planning/desk/BacklogTest.java) |
| 3 | [Desk](src/main/java/com/agenticsystemdesign/planning/desk/Desk.java) | One tick does one thing | `tick()` is synchronized, and does a round of planning or one step | [`DeskOrderTest`](src/test/java/com/agenticsystemdesign/planning/DeskOrderTest.java), [`DeskWiringTest`](src/hardeningTest/java/com/agenticsystemdesign/planning/DeskWiringTest.java) |
| 4 | [Planner](src/main/java/com/agenticsystemdesign/planning/planner/Planner.java) | It can only propose: at most 3 tries per round, 2 new plans per job | No tools in its request; its answer is a list of steps, which nothing can run | [`RandomPlannerTest`](src/test/java/com/agenticsystemdesign/planning/RandomPlannerTest.java) |
| 5 | [Plan validator](src/main/java/com/agenticsystemdesign/planning/plan/PlanValidator.java) | Nothing runs unless the whole plan can be carried out and acts on what it expects to find | Only the validator can make a [`ValidPlan`](src/main/java/com/agenticsystemdesign/planning/plan/ValidPlan.java), and the desk runs steps from nothing else | [`PlanValidatorTest`](src/test/java/com/agenticsystemdesign/planning/plan/PlanValidatorTest.java), [`PlanCheckTest`](src/test/java/com/agenticsystemdesign/planning/PlanCheckTest.java) |
| 6 | [Job](src/main/java/com/agenticsystemdesign/planning/desk/Job.java) | Finished steps never change; after a surprise there is no old plan left to run | A sealed state: `NeedsPlan` holds no steps. One method writes the finished list, and it appends | [`StalePlanTest`](src/test/java/com/agenticsystemdesign/planning/StalePlanTest.java) |
| 7 | Step runner, in [`Desk.work`](src/main/java/com/agenticsystemdesign/planning/desk/Desk.java) | A step runs only after the steps it waits for ended as expected | `ValidPlan.next()` skips steps that still wait; any other outcome ends the plan | [`PlanCheckTest`](src/test/java/com/agenticsystemdesign/planning/PlanCheckTest.java), [`RandomPlannerTest`](src/test/java/com/agenticsystemdesign/planning/RandomPlannerTest.java) |

What production would use for each, and where this laptop version falls short, is in [Laptop vs production](#laptop-vs-production).

## Reading map

The classes that are the lesson, in request-path order:

| Class | Look for |
|---|---|
| [`Tool`](src/main/java/com/agenticsystemdesign/planning/plan/Tool.java) | `needs` and `dueAfter`: rules as data, told to the model and enforced by code |
| [`PlanPrompt`](src/main/java/com/agenticsystemdesign/planning/planner/PlanPrompt.java) | Two questions, one for a first plan and one after a surprise |
| [`Planner`](src/main/java/com/agenticsystemdesign/planning/planner/Planner.java) | The loop: try, check, correct. A supplied plan goes the same way |
| [`PlanValidator`](src/main/java/com/agenticsystemdesign/planning/plan/PlanValidator.java) | `checkNeeds` (don't act on a guess) and `checkGoesToTheEnd` (don't stop too early) |
| [`ValidPlan`](src/main/java/com/agenticsystemdesign/planning/plan/ValidPlan.java) | Who can call the constructor |
| [`Job`](src/main/java/com/agenticsystemdesign/planning/desk/Job.java) | The three states, and `finish`: what counts as a surprise |
| [`Desk`](src/main/java/com/agenticsystemdesign/planning/desk/Desk.java) | `tick()`: a `switch` over the state of one job |
| [`Backlog`](src/main/java/com/agenticsystemdesign/planning/desk/Backlog.java) | The score, and when a wait starts again |
| [`BlindRunner`](src/main/java/com/agenticsystemdesign/planning/blind/BlindRunner.java) | How reasonable the version without the pattern looks |

Plumbing: `gateway`, `run` and `RunController` (the [skeleton](../routing/README.md#the-skeleton-and-how-to-copy-it) that
every pattern module copies), `factory` (the fake world and its six tools), `DeskController`, `DeskConfig`, and the records
that show a job (`JobView`, `Tick`, `PlanVersion`).

## How each guarantee is made solid

**Nothing runs from a plan that can't be carried out.** A refused plan is a list of problems, with no steps in it. An
accepted one is a `ValidPlan`, whose constructor only the validator's package can call. The desk takes the step it runs from
`ValidPlan.next()`, so a supplied plan gets no shortcut.

**No shop is told without a test that found nuts.** `tell_shops` needs `test_batch` = `NUTS_FOUND` and `trace_shipments` =
`SHIPPED` for the same batch. If the test is done, its real outcome decides. If not, an earlier step must be expected to
end that way. Should that step end in another way, the rest of the plan is gone. So when a step runs, its needs are facts.

**What is found out is acted on.** `collect_stock` is due once `tell_shops` ended in `TOLD`. The validator adds up what is
known and what the plan expects, and refuses a plan that leaves a due step out. A result can also call for something
itself: the lab names B-14 in words for the model, and as data (`Result.next`) for the validator. Without that, a new plan
that only releases B-12 would close the job as `DONE` with B-14 on sale.

**A stale plan isn't carried on with.** A surprise replaces `Working(plan)` with `NeedsPlan(why)`. The dropped steps survive
as text for people to read, not as anything that can run. If the model is down or never writes a usable plan, the job
closes as `NEEDS_A_PERSON`, with a report written by code. The safe ending needs no model.

**A new plan changes only what is still to come.** The planner returns new steps; `Job.adopt` sets what is still to come.
No type can say "undo s1". Undoing something is a new step, such as `release_hold`, and only if there is a tool for it.

**Every job gets its turn.** A label is worth at most 10 points and every tick of waiting adds one, so a job that has
waited more than 10 ticks is ahead of everything that arrives or is served after that. Its wait is at most 11 ticks plus
one for each other job open by then. The price: a recall gives up a tick now and then to a quiet job. Here a tick takes
seconds. Where a step takes an hour, use a smaller weight or a lane of its own for safety work.

**Switching between jobs is cheap** because a job's progress is data, not a conversation. Within one plan there is nothing
to put in order: steps run as the plan and its dependencies say.

## Failure modes, and what handles each

| Failure | Demo step | What handles it |
|---|---|---|
| The plan uses a tool that doesn't exist, or steps wait for each other | `broken` | The validator names every problem at once; nothing has been done |
| The plan forgets a step or stops too early | `plan`, `replan`, when it happens (often) | Needs and duties; the reason goes back to the model |
| A result breaks the plan | `blind`, then `replan` | The expected outcome per step; the rest is dropped |
| The new plan repeats or changes a finished step | `StalePlanTest` | Refused; the finished list only grows |
| Nobody can write a new plan | `stuck` | `NEEDS_A_PERSON`, with what was done and what was dropped |
| Everything is urgent, and the quiet job never runs | `queue` | Waiting time |
| Surprise after surprise | `PlanEdgesTest` | Two new plans, then a person |

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| Crashes | Jobs live in memory | Plan versions and finished steps as rows written with each step, or a workflow engine ([agents-and-harnesses](../../core-concepts/agents-and-harnesses)) | After a crash nobody knows how far a job got, but notices and vans have gone out |
| Repeated steps | Notices and vans are kept per batch and shop, so a repeat adds nothing | An idempotency key per step | That limits the damage of a repeat; it doesn't recover a job |
| Failing steps | Method calls in one process; no timeouts or retries | Timeouts, retries, steps that end in "unknown" | `exception-handling-recovery` is the pattern for that |
| A tool's own checks | None: the tools trust whoever calls them, which is why the blind runner can do harm | `tell_shops` checks the test result itself as well | The plan's check is the only one here |
| Workers | `POST /desk/work` does the work, under one lock | Background workers with a lease per job | A request that arrives during a round of planning waits for it |
| Approval | An accepted plan runs at once | A person approves a recall: a typed plan is easy to approve | `human-in-the-loop` is the pattern for that |
| Model | `qwen3.5:4b` | A larger model, and templates for known cases | Fewer refusals; the rules stay |
| Order of work | Labels from one 4B call, jobs in memory | Labels checked against outcomes, a database table, a lane of its own for safety | A wrong label goes unnoticed; it costs the job time |
| Tool rules | Six tools in one class | Each tool's needs and duties kept by its owner | Nobody here notices when a rule is missing |
| Budget | One `Run` per job, in memory, at a shadow price | A durable ledger, limits per tenant | A restart forgets what was spent |
| Identity | None, loopback only | Signed-in staff | Anyone on this machine can start a recall |

## What we measured

One live run of `demo.sh` and `liveTest`: commit `c92bda4`, `qwen3.5:4b` (4.3 GB) on Ollama 0.40.22, Apple M1 Pro, 32 GB,
2026-12-20. Temperature 0, thinking off. These are counts from one run, not rates.

**Plans the model wrote for a recall, by whether code accepted the first answer:**

| | First plan at once | New plan at once | Right shops told, and only those |
|---|---|---|---|
| Wordings the prompt was tuned on (`plan`, `broken`, five in `liveTest`) | 6 of 6 | 6 of 7 | 7 of 7 |
| Wordings it wasn't tuned on (`queue`, three in `liveTest`) | 1 of 4 | 0 of 4 | 4 of 4 |

`broken` starts from a supplied plan, so it counts as a new plan only; the model corrected it at the first try. Eight of the
model's plans were refused, and the next answer was accepted each time. On the wordings it wasn't tuned on, every refused
plan lacked the hold. The second row is three wordings in four jobs. All three were also among the seven that were probed before
the build; that was a separate run, its counts (1 of 7 and 1 of 7) are at the top of this page, and they aren't in this table.

**Step by step:**

- `blind`: three shops were told to throw away clean bars, three vans went out, and B-14 stayed on sale.
- `replan`: the same plan, dropped after its second step. The new plan was accepted at once; nothing was wrong at the end.
- `broken`: three vans to shops that nobody had told, against two problems named and an untouched factory.
- `queue`: "URGENT!!! ... newsletter" was labelled `THIS_WEEK`, the hazelnut `NOW`. The recall overtook both quiet jobs, which
  still got turns at ticks 25 and 27. First plans: one step, two steps, and a recall without its hold (refused).
- `stuck`: the only job of the 14 that ended with a person, as the step intends. B-12 was held and nobody was told anything.

**What came out worse than planned:**

- **The batch with nuts is tested first and held second.** In 10 of the 11 recalls, the new plan tested B-14 before it held
  it, although the lab had just named it. The rules ask for both steps, not for an order, so the plan passed. With real
  tests that take days, the warehouse would ship B-14 in the meantime.
- **Temperature 0 didn't make the model repeat itself.** "Hazelnut in a B-12 bar, says a parent" was refused in the probes
  and in `queue`, and accepted at once in `liveTest`, with the same text and settings. The accepted plan had the hold as its
  last step. So `queue` usually shows a refusal, but doesn't promise one.
- The goal is only decoration: for the first plan it read "Batch B-12 is held in the warehouse, informed of the recall, and
  collected by a van."

**Time and cost** (demo only): a planning call took 2.8 to 7.1 s (median 6.0 s of model time, 10 calls), a label about 1.5 s,
and the very first call 7.4 s because the model had to be loaded. A whole recall took 3 to 5 model calls and $0.0003 to $0.0006
at the shadow price. The machine wasn't idle (a desktop with an IDE and a browser; load average 6 to 14), and two other
programs kept it busy in the last 25 s of `liveTest`, so that test's times are left out. The clock showed no sleep.

## Run it

```bash
brew install ollama                        # native on macOS: Docker there can't use the GPU
ollama serve                               # keep it running, in a terminal of its own
ollama pull qwen3.5:4b                     # in another one, as is the rest
agentic-patterns/planning/demo.sh          # builds the app, starts it on 127.0.0.1:8095, runs every step
agentic-patterns/planning/demo.sh down     # stops it
```

It needs `curl` and `jq`, but no Docker. To run the app by itself:
`AGENT_MODEL_PROVIDER=ollama ./gradlew :agentic-patterns:planning:bootRun`, then use [`demo.http`](demo.http).

### Demo steps (`demo.sh`)

| Step | Shows |
|---|---|
| `up` | Builds and starts the app (and stops the one it started before). The factory: B-14 has the nuts, and nobody at the desk knows |
| `plan` | The labels, every plan the model wrote with what code said about it, and the accepted one. Nothing is done yet |
| `blind` | Without the pattern: that plan, carried out from top to bottom |
| `replan` | With it: hold, test, surprise, the dropped steps, the new plan. Then both factories side by side |
| `broken` | A supplied plan that can't work: the blind runner's vans, and the desk's refusal |
| `queue` | Three jobs and their scores, tick by tick; the recall is in words the prompt wasn't tuned on, chosen because it was refused in the probes. At the end, the model's first plan for each, and what code said: three requests, three plans |
| `stuck` | The surprise comes when the job can't afford another plan: a person takes over |

### Endpoints

| Endpoint | |
|---|---|
| `POST /jobs` | `{"request", "plan"?, "budgetUsd"?}`. `plan` is checked like the model's own; `budgetUsd` can only lower the cap |
| `POST /desk/work?ticks=40` | Works until no job is open, or for this many ticks (1–100) |
| `GET /jobs/{id}` | Labels, state, plans with what each dropped, finished steps, report, `runId` |
| `POST /blind` | `{"plan"}`: the side without the pattern |
| `GET /factory`, `POST /demo/reset` | The batches and what is wrong; puts the factory back (jobs stay) |
| `GET /runs/{id}` | What a job's run used of its limits, and its trace |

Settings (`desk.*` in `application.yaml`): `age-per-tick` (0 switches ageing off), `max-replans`, `plan-tries`.

## Tests

`./gradlew :agentic-patterns:planning:build` runs the core and the hardening tests, all with a scripted model.

**Core, in lesson order:**

| Test | Shows |
|---|---|
| [`GatewayTest`](src/test/java/com/agenticsystemdesign/planning/gateway/GatewayTest.java) (three tests from the skeleton) | When a model call is sent, retried and paid for |
| [`PlanCheckTest`](src/test/java/com/agenticsystemdesign/planning/PlanCheckTest.java) `.aPlanThatCannotWorkIsRefusedBeforeAnythingIsDone` | The broken plan on both sides, over HTTP |
| [`PlanValidatorTest`](src/test/java/com/agenticsystemdesign/planning/plan/PlanValidatorTest.java) `.noStepActsOnSomethingNobodyHasCheckedYet` | Needs, against expected and real outcomes |
| [`PlanValidatorTest`](src/test/java/com/agenticsystemdesign/planning/plan/PlanValidatorTest.java) `.aPlanThatStopsBeforeTheEndIsRefused` | Duties, and a result that calls for another batch |
| [`StalePlanTest`](src/test/java/com/agenticsystemdesign/planning/StalePlanTest.java) `.aSurpriseEndsThePlanEvenWhenNobodyCanWriteANewOne` | The stale plan on both sides, with the model down |
| [`StalePlanTest`](src/test/java/com/agenticsystemdesign/planning/StalePlanTest.java) `.aNewPlanChangesOnlyWhatIsStillToCome` | What the planner is told, and what it can't change |
| [`RandomPlannerTest`](src/test/java/com/agenticsystemdesign/planning/RandomPlannerTest.java) `.whateverTheModelPlansNoShopIsToldWithoutATestThatFoundNuts` | 600 jobs with random plans |
| [`DeskOrderTest`](src/test/java/com/agenticsystemdesign/planning/DeskOrderTest.java) `.theMorePressingJobOvertakesBetweenTwoSteps` | Two jobs, one desk |
| [`BacklogTest`](src/test/java/com/agenticsystemdesign/planning/desk/BacklogTest.java) `.aQuietJobStillGetsItsTurnWhenUrgentOnesKeepComing` | With ageing, and without |

**Hardening** (`src/hardeningTest`):

- [`PlanEdgesTest`](src/hardeningTest/java/com/agenticsystemdesign/planning/PlanEdgesTest.java): malformed plans, unreadable answers, an empty new plan, the third surprise, the
  shops of two batches, a batch that doesn't exist, and what the report calls "never done";
- [`DeskWiringTest`](src/hardeningTest/java/com/agenticsystemdesign/planning/DeskWiringTest.java): several callers at once, each
  job paying for its own calls, and the limits in `application.yaml` as the app uses them;
- [`DeskControllerTest`](src/hardeningTest/java/com/agenticsystemdesign/planning/DeskControllerTest.java): requests the API refuses;
- from the skeleton: `OllamaModelTest` (wire format, interrupts), `RunTest` (races on a run), `GatewayEdgesTest` (edges of
  the budget).

**Live** (`./gradlew :agentic-patterns:planning:liveTest`, needs Ollama): `PlanningLiveTest` runs eight wordings of the
recall and reports counts. The prompt was changed after five of them went wrong, so those five are reported apart from the
three it hadn't met. It only fails when a job breaks its limits or a shop is told without a test that found nuts.

## Known limits

- **A plan can pass and still be wrong.** The validator doesn't know what the request meant. A plan about the wrong batch,
  or with a needless step, is carried out. So is one that tests a batch first and holds it later, which is what the 4B usually
  writes. So is one that never tests: hold and trace alone end as `DONE`, nobody has
  looked for nuts, and B-14 stays on sale. `DONE` means that every step of the last plan ended as it expected and that
  nothing found out was left open. Checking the goal is what `goal-monitoring` is about.
- **B-12 stays on hold**, although the lab found it clean. No rule makes `release_hold` due, and the model rarely adds it.
  That costs a delivery, not a customer.
- **The new plan depends on a plainly worded result.** The lab says "B-14 is the batch to check". When the text only hinted
  at it, the 4B went back to the batch that the job names.
- **The 4B never writes the empty plan.** If the batch with nuts was never shipped, nothing is left to do after the hold and
  the trace, but the job ends with a person after three refused plans.
- **Two batches with nuts don't fit one plan**: ten steps, and eight are allowed. The job needs new plans on
  the way, and may run out of them and end with a person.
- **Step ids are s1 to s999999999.** A plan numbered at the very top leaves no room for a new plan's ids, so that job ends
  with a person.
- **A tool is used once per batch**, so an honest hold, release and second hold is refused.
- A result that is wrong but as expected (a bad lab test) goes unnoticed.
- Thinking stays off: with it on, the 4B used up 4,000 tokens on a new plan without answering.

## Built in more depth in

- [agents-and-harnesses](../../core-concepts/agents-and-harnesses): a loop that picks the next action after every result,
  and durable runs that survive a crash.
- [incident-investigation-agent](../../problem-breakdowns/incident-investigation-agent): a lead model that decides itself
  what a result means, and hands out independent leads.
- [personal-assistant](../../problem-breakdowns/personal-assistant): several durable tasks, and approvals that a change
  makes void.
- [llm-fundamentals](../../core-concepts/llm-fundamentals): structured output, and evidence before the decision.

## Further reading

- Anthropic, [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents): planning fits when
  the subtasks can't be predicted; show the planning steps, and check results against the environment.
- Wang et al. 2023, [Plan-and-Solve](https://arxiv.org/abs/2305.04091): writing the plan first reduces missing steps. It
  hardly helps with a misread goal.
- Xu et al. 2023, [ReWOO](https://arxiv.org/abs/2305.18323): plan once, call no model between steps, and save tokens. It
  names its own limit: foresight alone isn't practical where little is known about the environment.
- Kim et al. 2023, [LLMCompiler](https://arxiv.org/abs/2312.04511): steps as a graph, and planning again with the results.
- Valmeekam et al. 2023, [On the Planning Abilities of Large Language Models](https://arxiv.org/abs/2305.15771): about 12 % of
  GPT-4's plans could be carried out and were correct; feedback from a sound checker helped a lot.
- Valmeekam et al. 2023, [Can Large Language Models Really Improve by Self-critiquing Their Own
  Plans?](https://arxiv.org/abs/2310.08118): the same model as checker approved 38 of 45 wrong plans. That is why code
  checks plans here.
- Kambhampati et al. 2024, [LLMs Can't Plan, But Can Help Planning in LLM-Modulo
  Frameworks](https://arxiv.org/abs/2402.01817): a model proposes, sound checkers decide.
- The list of patterns this series follows comes from Antonio Gulli, *Agentic Design Patterns* (Springer).

Those papers measured models of the GPT-4 era on puzzles. They are the reason for the shape, not a forecast for
`qwen3.5:4b`.

Our own design choices, not taken from these sources: the expected outcome as a choice from the tool's own outcomes; needs
and duties declared per tool (preconditions come from classical planning); dropping the whole rest of a plan on a surprise;
job labels with ageing (ageing itself is an old operating-systems idea); one step as the unit the desk switches on.
