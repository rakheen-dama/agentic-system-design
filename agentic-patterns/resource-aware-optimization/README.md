# Resource-aware optimization

Spend the least that still does the job. When code can check a result, the simplest form is a **cascade**: answer with
the cheapest tier, check the answer, and pay for a better tier only when the check fails.

The module is the order desk of Quillfen Paper, a fictional stationery wholesaler. Twelve shops have sent orders
overnight. Each order form has a free-text note and two totals that the shop typed: units and money. A model turns the
note into order lines. **The model never sees the totals.** Code prices the lines and compares, so it can tell that a
reading is wrong without knowing the right one.

Both local tiers are the same model, `qwen3.5:4b`: `FAST` with thinking off, `THINK` with thinking on. A `THINK` reading
costs 19 to 31 times as much as a `FAST` one (probe and live runs) and is right more often. The whole queue shares one budget.

> **Dollars here are shadow dollars unless they say "billed".** The local model is free. It is priced at Claude Haiku
> 5.5's rates, so that a budget means something. What the laptop really spends is GPU time, and every report prints
> shadow dollars, billed dollars and model seconds side by side.

## The same budget, spent three ways

| Policy | Tiers | What happens with $0.008 (shadow) for twelve orders |
|---|---|---|
| `THINK_ALWAYS` | THINK | The good tier reads every order until the budget can't pay for another. The rest is never read, easy orders included |
| `CASCADE` | FAST, then THINK | FAST reads all twelve; THINK reads only those that don't add up |
| `FAST_ONLY` | FAST | Everything is read once; whatever doesn't add up goes to a person |

| Replayed from recorded calls, $0.008 | `THINK_ALWAYS` | `CASCADE` | `FAST_ONLY` |
|---|---|---|---|
| Right | 6 | **10** | 6 |
| Wrong, and accepted | 0 | 1 | 1 |
| To a person | 0 | 1 | 5 |
| Not read | **6** | 0 | 0 |
| Shadow dollars | $0.0061 | $0.0053 | $0.0005 |
| Shadow dollars per right order | $0.0010 | $0.0005 | $0.0001 |
| Model time | 306 s | 263 s | 21 s |

These are the recorded calls of the module's probe (each note once per tier; `qwen3.5:4b`, Ollama 0.40.22, Apple M1 Pro,
2026-12-20), put through the gateway's rules. [`QueueApiTest`](src/test/java/com/agenticsystemdesign/resourceawareoptimization/web/QueueApiTest.java)
replays the same calls. The module's own live run is under [Observed runs](#observed-runs).

`FAST_ONLY` is in the table so that the cascade isn't compared only with the wasteful extreme. It is by far the cheapest
per right order, and it leaves four more orders to people. Whether the cascade is worth its price depends on what those
four cost, which no budget here shows.

### Where this stops holding

The budget is a chosen figure: at $0.008 the expensive policy runs out halfway. The cascade wins because money is
short. Right / wrong / to a person / not read, from the same recorded calls:

| Budget (shadow) | `THINK_ALWAYS` | `CASCADE` | Think first, `FAST` when the money is gone (not built) |
|---|---|---|---|
| $0.0045 | 2 / 0 / 0 / 10 | 8 / 1 / 3 / 0 | 7 / 0 / 5 / 0 |
| $0.006 | 3 / 0 / 0 / 9 | 9 / 1 / 2 / 0 | 8 / 0 / 4 / 0 |
| **$0.008** | 6 / 0 / 0 / 6 | 10 / 1 / 1 / 0 | 9 / 0 / 3 / 0 |
| $0.010 | 8 / 0 / 0 / 4 | 10 / 1 / 1 / 0 | 10 / 0 / 2 / 0 |
| $0.0125 | 10 / 0 / 1 / 1 | 10 / 1 / 1 / 0 | 11 / 0 / 1 / 0 |
| $0.013 and up | **11 / 0 / 1 / 0** | 10 / 1 / 1 / 0 | 11 / 0 / 1 / 0 |

- **The cascade gets more orders right than `THINK_ALWAYS` from $0.0045 (the lowest budget compared) to about $0.012.**
  From **$0.013**, enough for `THINK` to read every order, thinking on everything is the better policy: one more right
  and none wrong, for 2.3 times the cost and the time.
- **The cascade's stronger rival is thinking first, not `THINK_ALWAYS`.** [THINK, FAST] thinks until the money is gone and
  then falls back to `FAST`. At $0.008 it gets one order fewer right than the cascade, and none wrong. From $0.010, in
  this queue's order, it is at least as good on both counts. Over 3,000 shuffles of the queue, it averages 9.3 right at
  $0.010 against the cascade's 10.0, and at $0.013 it is never worse. Runaway readings take that lead away: at $0.013,
  two of them among the twelve bring it from 10.6 right to 9.0, and the cascade from 10.0 to 9.3. The cascade costs less at
  every budget in the table: it spends on thinking only where the check asks for it.
- **The queue's order matters little to the cascade and a lot to the others.** Over 3,000 shuffles at $0.008, the cascade
  always got 10 right, `THINK_ALWAYS` 3 to 8 (5.5 on average) and [THINK, FAST] 6 to 11 (8.5). The cascade was ahead of
  `THINK_ALWAYS` by at least 3 orders in 98 % of them.
- **What a `THINK` reading costs depends on what the model read before it.** From a freshly loaded model, the same
  queue in the same order gives the same token counts again, call for call. The same note in another position does not:
  Q-03 took 5,000 tokens (cut off) as `THINK_ALWAYS`'s third call, and 1,669 to 1,731 elsewhere. So the order of the queue
  decides how far `THINK_ALWAYS` gets: 1, 9 and 7 right in the three orders the module ran (see
  [Observed runs](#observed-runs)). The 3,000 shuffles above treat each call's length as fixed, whatever came before it,
  which these runs contradict: their range of 3 to 8 right holds neither the 1 nor the 9. The cascade got 10 right in all
  three. `FAST` made the same mistakes in every run.
- **The queue is a demonstration, not a measurement.** Claude wrote the notes, and put this queue together after seeing
  how `FAST` did on 33 of them, to show every case once. None of its twelve notes made `THINK` run into its output limit in
  the probe, although 3 of all 22 `THINK` readings there did. So the recorded calls flatter `THINK`, and the cascade's
  second pass, a little.

## Components

```mermaid
flowchart TD
  Q[(Order queue<br/>note + the form's two totals)] --> R[1 QueueRunner<br/>one pass per tier,<br/>over every order still open]
  P[Policy<br/>a list of tiers] --> R
  R -->|the note only| OR[2 OrderReader<br/>same prompt for every tier]
  OR --> T{Tier}
  T --> F[FAST<br/>qwen3.5:4b, thinking off]
  T --> TH[THINK<br/>qwen3.5:4b, thinking on]
  T -.->|opt in| H[HAIKU<br/>Claude Haiku 5.5]
  F & TH --> G1[Model gateway<br/>shadow price]
  H -.-> G2[Model gateway<br/>real price]
  G1 & G2 --> RUN[(Run<br/>one budget and step cap<br/>for the whole queue)]
  OR -->|order lines| CT[3 ControlTotals<br/>code prices the lines]
  Q -->|the form's totals| CT
  CT -->|adds up| REP[4 Reply<br/>lines + service level]
  CT -->|does not add up| R
  RUN -->|refused: can't afford it| REP
  REP --> PR[5 PolicyReport<br/>right, wrong, handed over, unread;<br/>cost and seconds]
  A[(Right answers<br/>read by the report only)] --> PR
```

| # | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | Test |
|---|---|---|---|---|---|
| 0 | Gateways and run (the skeleton shared with the other patterns) | A call is sent only while its estimated worst case fits what is left of the queue's budget, and never past the step cap, whichever provider answers | A gateway service with a durable ledger and budgets per tenant | In memory; a restart forgets the run and its spend | `GatewayTest`, `QueueRunnerTest` |
| 1 | [`QueueRunner`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/queue/QueueRunner.java), [`Policy`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/queue/Policy.java) | No order is read a second time before every order has had its first reading | The same passes over a durable queue; for a live stream, set aside one cheap reading per expected order | One synchronous request per queue | `QueueRunnerTest`, `QueueApiTest` |
| 2 | [`OrderReader`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/read/OrderReader.java), [`OrderPrompt`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/read/OrderPrompt.java) | A tier sees only the note: never the totals, never an earlier reading | The same | None | `OrderReaderTest` |
| 3 | [`ControlTotals`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/check/ControlTotals.java) | Lines are accepted only if they add up to the form's units and money | The same, plus the trading partner's line count and a check against past orders | Two totals | `ControlTotalsTest` |
| 4 | [`Reply`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/queue/Reply.java) | Every order gets exactly one reply, and a reply that was cut back says so | The same, with the handover in a work queue | Returned, not queued | `ReplyTest` |
| 5 | [`PolicyReport`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/report/PolicyReport.java) | What the check let through is counted, not hidden | Sampled orders checked by a person | Twelve labelled orders | `PolicyReportTest` |

## Reading map

The lesson, in the order a request takes. None of these classes does I/O; the two marked * carry a Spring annotation.

| Class | What to look for |
|---|---|
| [`Policy`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/queue/Policy.java) | A policy is a list of tiers, and nothing else |
| [`QueueRunner`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/queue/QueueRunner.java)* | Two loops, tiers outside and orders inside. The order of the loops is the guarantee |
| [`OrderPrompt`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/read/OrderPrompt.java) | `request(tier, note)` gets a `String`: the totals aren't in scope |
| [`OrderReader`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/read/OrderReader.java)* | Every way a reading can fail becomes an `Attempt` with a price |
| [`ControlTotals`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/check/ControlTotals.java), [`Verdict`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/check/Verdict.java) | The check that steers the spending. Only it can make a `Verdict.Passed` |
| [`Attempt`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/read/Attempt.java) | The outcome follows from the verdict |
| [`Reply`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/queue/Reply.java) | Status, service level and text all follow from the attempts |
| [`PolicyReport`](src/main/java/com/agenticsystemdesign/resourceawareoptimization/report/PolicyReport.java) | `wrong`, `ofWhichRight`, and whether trying the cheap tier first pays |

Plumbing: `gateway` and `run` (the shared skeleton), `orders` (products, forms, fixtures), `TierConfig` and `Tiers`
(settings to tiers), `web` (endpoints), `Answers`.

**The skeleton** is a copy of [`routing`](../routing)'s `gateway` and `run` packages and its `RunController`. The
differences: `AnthropicModel` is new; `ModelAdapter` has two default methods, `estimateInput` (the estimator unless an
adapter knows better) and `dollars` ("shadow" unless somebody sends a bill); `ModelGateway` calls both; `RunController`
says whose dollars the totals are; and `AgentProperties`' Javadoc names `TierConfig` as a second reader.

## How each guarantee is made solid

- **The budget holds over all tiers.** Every tier's gateway takes the same `Run`. `Run.reserve` books a call's worst
  case under a lock before it is sent, at the tier's own price and with its own token estimate. The input is an
  estimate that errs high, not a count (Claude's tokenizer is denser, and the schema is added to its prompt, so its
  estimate is higher). If one came out too low, the call would be charged in full and nothing more would be admitted: the
  queue could end over its budget by that difference, once.
- **Nobody goes unread because an earlier order was expensive.** The outer loop is over tiers. While the first pass runs,
  there is no expensive call to compete with, so nothing needs to be checked or set aside. *The demo doesn't show this*:
  with the recorded calls, finishing each order first leaves nobody unread either, because a refused `THINK` call leaves
  enough money for many `FAST` ones. It takes runaway readings and a tight budget (two runaways at $0.003: 18 % of
  shuffled queues). `QueueRunnerTest` shows it. If the budget can't pay for the first pass, the last orders are
  `NOT_READ` and say so. Within the second pass, earlier orders are served first.
- **An accepted order adds up.** A reply is accepted only with a `Verdict.Passed`, a class whose constructor only
  the `check` package can call. A model's reply is text until then.
- **The model can't fit its answer to the check.** It isn't told the totals, and the second tier isn't told what was
  wrong with the first reading. "Your lines come to 64 units, the form says 62" would let a model adjust a number until
  the sum fits, and then the check proves nothing. (A shop that writes its totals into the note gives them away itself.)
- **No silent cut-back.** `Reply` computes the service level from the attempts on record. Nobody sets it.
- **The right answers can't leak into a run.** `Order` has no field for them. They are in a file of their own, read
  after the run.

### Service levels

| `service` | When | `status` |
|---|---|---|
| `FULL` | A reading passed, or every tier of the policy was asked | `ACCEPTED`, or `TO_PERSON` with the readings as drafts |
| `CHEAP_ONLY` | At least one reading, none passed, and a further tier was refused by a limit | `TO_PERSON` with the draft, if there is one |
| `NOT_READ` | No reading was sent | `TO_PERSON` |

`FULL` says that the limits cut nothing back, not that the reading was good. A reading that failed the check is never
accepted, whatever the budget.

## What the check misses

The escalation is only as good as the check.

| | Example | What happens | Counted as |
|---|---|---|---|
| **Blind spot:** a wrong reading that adds up | Q-02: "15 ruled and 25 plain A5 notebooks, please. Sorry, other way round!" Both cost £2.40 | In the probe `FAST` got the two the wrong way round, the sums agreed, and the wrong order was accepted. No tier was asked again | `wrong` |
| **Blind spot:** an ambiguous note | "20 A5 notebooks and 15 gel pens, please." Ruled or plain? | In the probe `FAST` picked ruled without saying so, and any choice adds up. Likelier in real life than a swap. Only a tier that may answer "unclear" could help | Not in the queue, not measured |
| **False alarm:** a right reading that doesn't add up | Q-10: the note comes to 85 units, the shop typed 75 | Both tiers read it right, thinking is paid for nothing, and a person gets it. For the order that is the right end: the form contradicts itself | `toPerson`, `ofWhichRight` |

`FAST` read two other swaps of ruled and plain right, so Q-02 is one note it gets wrong, not a habit. And thinking is no
sure cure: `THINK` read Q-02 right in the probe and was cut off on it every time it came second in the queue.

## Two decisions worth a look

**Fix the prompt before you buy a tier.** The prompt's rule for boxes first said "BOX if the shop *counts* that product in
boxes". On "12 highlighters, 100 envelopes", `THINK` spent its 5,000 tokens arguing whether 12 is a box, and returned
nothing. With "only if the note says 'box' for that product", the same note took 1,066 tokens, `THINK`'s total over 11
notes fell by a third, and `FAST` went from 18 to 21 right out of 33. Not every note gained: Q-02 went from 1,898 tokens
to 4,591. And box sizes aren't in the prompt at all: with them there, `FAST` multiplied numbers that needed no
conversion, so code converts.

**No difficulty estimate.** Trying the cheap tier first costs `c1 + (1 - p) x c2` an order, against `c2`. So it pays as long
as the share it gets through, `p`, is above `c1 / c2`, here 1 order in 31 (probe) or in 18 to 23 (the module's four live cascades). A model that predicts which orders are
hard could save at most the cheap try, and it can be wrong. It is worth having when the tiers' prices are close, when
waiting twice hurts, or when nothing can check the answer ([RouteLLM](https://arxiv.org/abs/2406.18665)'s case). The report
prints `p` and `c1 / c2`, so you can see when it would flip.

## Failure modes

| Failure | Shown by | Handled by |
|---|---|---|
| The expensive path empties the budget halfway | `expensive` against `cascade` | The cascade |
| The budget can't pay for every second reading | `squeeze` | `CHEAP_ONLY`: handed to a person with the first reading as a draft |
| It can't even pay for every first reading | `broke` | `NOT_READ`, said out loud |
| A reply is cut off or isn't JSON, or the provider fails | `OrderReaderTest` | A failed reading, paid for; the next tier is asked |
| Every tier fails the check | Q-10 | A person gets all readings. No third try, no loop |

## Run it

```bash
brew install ollama        # once
ollama serve               # in a terminal of its own; leave it running
```

```bash
ollama pull qwen3.5:4b     # once, 3-4 GB
```

```bash
agentic-patterns/resource-aware-optimization/demo.sh                 # every step, about 12 minutes
agentic-patterns/resource-aware-optimization/demo.sh up cascade      # or name the steps
agentic-patterns/resource-aware-optimization/demo.sh down            # stops the app
```

| Step | Shows |
|---|---|
| `up` | Twelve notes with the form's two totals |
| `expensive` | `THINK_ALWAYS`: plain orders read by a minute of reasoning, then the budget is gone |
| `cascade` | The first pass over all twelve, then second readings for the ones that don't add up |
| `cheap` | `FAST_ONLY`, the other extreme |
| `compare` | One row per policy, `p` and `c1 / c2`, and what each policy made of Q-02 and Q-10 |
| `squeeze` | The cascade with $0.0045: second readings that weren't bought say so |
| `broke` | The cascade with $0.0004: the last orders are `NOT_READ` |
| `haiku` | Opt in, real money: see below |

Or start it with `AGENT_MODEL_PROVIDER=ollama ./gradlew :agentic-patterns:resource-aware-optimization:bootRun` and use
[`demo.http`](demo.http). The app listens on `127.0.0.1:8097` and needs no containers.

| Endpoint | Parameters |
|---|---|
| `GET /orders` | `set=queue` or `fresh` |
| `POST /queue/run` | A JSON body: `policy`; `set`; `budgetUsd`, which can only lower the configured cap. JSON only, and only for the Host `127.0.0.1:8097` or `localhost:8097` (403 otherwise), so that no page in your browser can start a run: it would spend the budget, and real money with the Claude tier |
| `GET /runs/{id}` | The run's totals and its trace. `dollars` says whose they are: each model call is "shadow" or "billed" (so is each `llm.calls` log line), and with Claude the totals add both |

### The second readings from Claude (opt in)

`HAIKU_TIER=true` and an `ANTHROPIC_API_KEY` switch on the policy `CASCADE_HAIKU`: `FAST` first, then Claude Haiku 5.5. It is
not a third step after `THINK`, because here `THINK` can read what `FAST` can't. The question is *what to buy the second
reading with*: about a minute of your own GPU, or a little real money, and the note leaves the laptop. Claude is not
"the expensive tier": the shadow price copies its rates, so token for token the two cost the same. The same $0.008 cap
holds. Without a key the app doesn't start and says so; without `HAIKU_TIER=true` no Claude client exists.

## Observed runs

Live, on commit `8f1ddfb`, 2026-12-20: `qwen3.5:4b` (thinking off for `FAST`, on for `THINK`), Ollama 0.40.22 (MLX
runner), Apple M1 Pro, $0.008 shadow per queue, the machine to itself. Each run started from a freshly loaded model. No
Claude call was made: the `haiku` step is opt-in and wasn't run. Right / wrong / to a person / not read:

| Order of the queue | `THINK_ALWAYS` | Shadow $, model time | Readings cut off | `CASCADE` | Shadow $, model time |
|---|---|---|---|---|---|
| As listed (Q-01 to Q-12), first run | 1 / 0 / 2 / 9 | $0.0057, 305 s | 2 of 3 | 10 / 1 / 1 / 0 | $0.0042, 214 s |
| As listed, again | 1 / 0 / 2 / 9 | $0.0056, 294 s | 2 of 3 | not repeated | |
| Seed 1: Q-08 Q-12 Q-01 Q-09 Q-06 Q-07 Q-04 Q-11 Q-05 Q-02 Q-10 Q-03 | 9 / 0 / 0 / 3 | $0.0058, 293 s | 0 of 9 | 10 / 1 / 1 / 0 | $0.0047, 271 s |
| Seed 2: Q-10 Q-12 Q-04 Q-05 Q-08 Q-07 Q-09 Q-03 Q-06 Q-11 Q-02 Q-01 | 7 / 0 / 1 / 4 | $0.0059, 310 s | 0 of 8 | 10 / 1 / 1 / 0 | $0.0051, 254 s |

The orders are Python's `random.Random(seed).shuffle` over the ids, fixed before the first run. The recorded calls
predicted `THINK_ALWAYS` 6, 6 and 5 right for these three orders, and the cascade 10 each time.

- **Same order, same tokens.** The repeat in the listed order gave the same output tokens for Q-02 and Q-03 (both cut off at
  5,000 again). Only Q-01 differed, 1,209 tokens instead of 1,268: that time its whole prompt was in Ollama's prefix cache
  (263 cached input tokens, against 0), as in the seed 1 run, which gave 1,209 too. The cascade's five `THINK` readings came to
  1,669, 1,323, 1,562, 1,412 and 1,428 tokens in both of its runs in the listed order (the gate run and the demo).
- **Other order, other lengths.** Q-08 took 1,522 to 2,224 tokens in five runs, Q-10 1,412 to 1,886. The cut-off readings
  were Q-02 and Q-03 in the second and third call of `THINK_ALWAYS` in the listed order; in the seeded orders they came
  late or not at all, and no reading ran into the limit (0 of 27 `THINK` readings there; 6 of 22 in the listed order).
- **What came out worse than planned:** `THINK_ALWAYS` in the listed order, 1 right where the recorded calls gave 6, and
  the runaway readings: 6 of 49 live `THINK` readings were cut off, where the probe had 3 of 22. Ollama answered every call;
  no retry was needed.
- **The rest of the demo, listed order:** `FAST_ONLY` 6 / 1 / 5 / 0 for $0.0004 and 22 s. `squeeze` ($0.0045) 9 / 1 / 2 / 0,
  the two second readings it couldn't buy marked `CHEAP_ONLY`. `broke` ($0.0004) 4 / 1 / 3 / 4: four orders `NOT_READ`,
  three `CHEAP_ONLY`, none accepted without passing the check. In every run the cascade accepted Q-02 read the wrong way
  round, and sent Q-10 (mistyped form, read right) to a person.

Three orders are three observations, not a distribution: they show that the order matters, not how often each result
comes up.

`liveTest` (`CascadeLiveTest`, `CASCADE` over the ten fresh notes, $0.02 shadow, same commit and machine, 2026-12-21):
passed, 389 s. 8 right, 0 wrong, 2 to a person, none unread; $0.0077 shadow, 387 s of model time. `FAST` passed 5 of 10;
`THINK` read 3 of the other 5 right, and was cut off at 5,000 tokens on N-06 and N-08 (the probe had read N-06 right in
3,046 tokens, and cut off on N-08 as well).

## Tests

Core (`./gradlew :agentic-patterns:resource-aware-optimization:test`), in lesson order, scripted model:

1. `ControlTotalsTest.aReadingIsAcceptedOnlyIfItAddsUpToTheFormsTotals`
2. `QueueRunnerTest.everyOrderIsReadOnceBeforeAnyIsReadTwice`
3. `OrderReaderTest.aTierSeesOnlyTheNoteAndAnUnusableReplyGoesToTheNextTier`, and
   `aReadingThatWasSentIsPaidForEvenWhenNothingCameBack`
4. `QueueApiTest.theBudgetThatRunsOutHalfwayOnTheExpensivePathCoversTheWholeQueueWithTheCascade`
5. `ReplyTest.aCutBackAnswerSaysWhatWasCutAndNeverPassesAsAccepted`
6. `PolicyReportTest.theReportCountsWhatTheCheckLetThrough`

`GatewayTest` comes with the skeleton. Hardening (`hardeningTest`): the wire formats of Ollama and Claude, races on the
run, the prompt word for word as it was probed, replies that break the schema, bad requests, and startup without a key.

No test reaches Claude from a shell that is set up for it: `build.gradle.kts` takes the tier's switch and the key out of
every test's environment, under the names above and under Spring's own (`AGENT_TIERS_HAIKU_...`).

Live (`liveTest`, against Ollama): `CascadeLiveTest` runs the cascade over ten *fresh* notes. They were written before
any of them was run, and the prompt wasn't changed afterwards.

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| Budget | One run in memory | A durable ledger, per tenant and per day | A restart forgets what was spent |
| Queue | A list in one HTTP request | A durable queue with workers | A crash loses the replies that were already paid for |
| Live stream | Not handled | Set aside one cheap reading for every order still expected | "One pass per tier" needs the whole queue up front |
| The check | Units and money | Also the partner's line count, and the shop's past orders | Swaps at one price and ambiguous notes get through |
| Measuring the check | Labelled fixtures | People read a sample of accepted orders | Without labels, `wrong` is invisible |
| Handover | Returned in the response, counted but unpriced | A work queue | A person's minutes cost more than any call here, so `FAST_ONLY`'s low bill isn't the whole bill |
| Time | Measured, not limited | A second budget: reserve `maxOutputTokens x ms per token` as you reserve dollars | A thinking queue takes minutes |
| Cost levers not used | None | Anthropic's Batch API for work that can wait; Claude's effort levels as further tiers | Both lower the price of a second reading |

## Known limits

- **Thinking sometimes doesn't stop.** At temperature 0, 3 of 22 `THINK` readings in the probe and 6 of 49 in the module's
  live runs used all 5,000 tokens. One
  of them had the right answer early and then kept repeating itself. Ollama's default sampling didn't help (0 of 3). A
  cut-off reading is paid for and can't be used. Ollama's documentation names no cap on thinking tokens alone.
- Boxes and loose items of one product ("5 boxes of gel pens and 35 loose ones") can't be expressed: there is one line per
  product. The check fails, and a person gets the order.
- `THINK_ALWAYS` ends with money unspent, because a call is refused once its worst case no longer fits. A lower output
  limit would strand less and cut off long readings: Q-02's right answer took 4,591 tokens.
- A note is untrusted text. The worst it can do here is produce order lines that must still match the form's totals,
  because the model has no tools.
- First come, first served in the second pass. Serving the most valuable order first is one sort away.
- Calls go out one at a time: there is one GPU. See `parallelization` in the [catalogue](../CATALOGUE.md).
- The time of a call that failed isn't in the model seconds; its dollars are in the cost.
- In an outage, only the totals are capped. Every failed try is charged its worst case, so with Ollama down the cascade
  spent $0.0065 of its $0.008 (shadow) on twelve orders and read none.

## Built in more depth in

- [`llm-fundamentals`](../../core-concepts/llm-fundamentals): tokens, prices, thinking on against off, a budget per request
- [`context-engineering`](../../core-concepts/context-engineering): prefix caching, its price and how to keep it
- [`evals`](../../core-concepts/evals): labels, graders, and comparing versions offline
- [`support-agent`](../../problem-breakdowns/support-agent): a router that picks a cheap or a strong route *before* any answer
- [`incident-investigation-agent`](../../problem-breakdowns/incident-investigation-agent): a model per role, and what happens at a hard limit

## Further reading

- Anthropic, [Optimizing for cost and intelligence](https://platform.claude.com/docs/en/about-claude/models/optimizing-for-cost-and-intelligence):
  re-run only the failures at a higher setting, when there is a failure signal; compare the cost per *completed* task
- Chen, Zaharia, Zou, [FrugalGPT](https://arxiv.org/abs/2305.05176): the LLM cascade, with a trained scorer where this
  module has arithmetic
- Ong et al., [RouteLLM](https://arxiv.org/abs/2406.18665): predict the better model before any answer
- Aggarwal et al., [AutoMix](https://arxiv.org/abs/2310.12963): for answers that code can't check
- Stedi, [X12 CTT segment](https://www.stedi.com/edi/x12/segment/CTT): control totals on electronic purchase orders
- Ollama, [Thinking](https://docs.ollama.com/capabilities/thinking)

The sources describe the cascade. One pass per tier over the whole queue, keeping the totals out of the prompt, the three
service levels and leaving out a difficulty estimate are this module's own design. The list of patterns this repo
follows comes from *Agentic Design Patterns* by Antonio Gulli (Springer).
