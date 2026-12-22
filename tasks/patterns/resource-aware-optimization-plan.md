# Plan: `agentic-patterns/resource-aware-optimization`

Status: approved (2026-12-20), after edits by the reviewer. Catalogue entry 6.

## 1. Summary

Resource-aware optimization spends the least that still does the job. The simplest form, for work whose result can be
checked, is a **cascade**: answer with the cheapest tier, check the answer with code, and pay for a better tier only
when the check fails. The escalation is only as good as the check.

The module is the order desk of a fictional stationery wholesaler, **Quillfen Paper**. Twelve shops have sent purchase
orders overnight. Each order form carries two control totals, typed by the shop (units and money), and a free-text
note saying what it wants. A model turns the note into order lines. **The model never sees the totals**; code prices the
lines and compares. So code can tell that a reading is wrong without knowing the right one.

Both local tiers are `qwen3.5:4b`: with thinking off (`FAST`) and on (`THINK`). In the probe `FAST` read 26 of 43 notes right, for about 50 output tokens each. `THINK` read 17 of the 18 it was given right, for about 1,600, some 30
times the price. Where `FAST` was wrong, `THINK` mostly put it right; where `FAST` was right, `THINK` mostly gave the same answer for 30 times as much, and once
(reviewer's R-07) thought until it was cut off and returned nothing.
Sending everything to `THINK` empties the budget halfway through the queue, and orders that `FAST` reads in 1.5 s are never read at all. With the cascade, the same budget covers the whole queue.

| | |
|---|---|
| Folder, Gradle path | `agentic-patterns/resource-aware-optimization`, `:agentic-patterns:resource-aware-optimization` |
| Package | `com.agenticsystemdesign.resourceawareoptimization` |
| App | `127.0.0.1:8097` |
| Infrastructure, `compose.yaml`, TypeScript | none |
| New libraries | none new to the repo: `libs.anthropic.java` (3.21.0, already in the catalog) for the opt-in tier |
| Main Java | about 2,000 lines: skeleton 975, Claude adapter 150, module 875 |

## 2. Sources

Opened on 2026-12-20, except AutoMix and 3M's guide, which were read only as search extracts:

| Source | Used for |
|---|---|
| Anthropic, [Optimizing for cost and intelligence](https://platform.claude.com/docs/en/about-claude/models/optimizing-for-cost-and-intelligence), "Re-run failures at higher effort" and "Set budgets and output caps" | The pattern itself: when an outcome is checkable, run everything at a low setting and re-run only the failures at a higher one (on their SWE-bench Pro subset: about $0.17 a task against $0.29 for everything at `high`, at about the same pass rate). Its two conditions: "you need a failure signal", and a failure pays in latency twice. Compare cost per *completed* task. An output cap is invisible to the model: it cuts off, it doesn't economise |
| Chen, Zaharia, Zou 2023, [FrugalGPT](https://arxiv.org/abs/2305.05176) (abstract; the cascade section in the [ar5iv HTML](https://ar5iv.labs.arxiv.org/html/2305.05176)) | The LLM cascade: ask models in order, accept the first answer whose score passes a threshold. Their scorer is a trained regression model and needs labelled examples like the live traffic; ours is arithmetic. Their "prompt adaptation" means *shorter* prompts; our "fix the prompt before you buy a tier" is our own finding, not theirs |
| Ong et al. 2024, [RouteLLM](https://arxiv.org/abs/2406.18665) ([HTML](https://arxiv.org/html/2406.18665)) | The alternative: predict the better model *before* any answer, one call per query, with a cost threshold. Why we don't do it here: section 4 |
| Aggarwal et al., [AutoMix](https://arxiv.org/abs/2310.12963) (search extract) | For answers code can't check: the small model verifies itself, and a second layer corrects for the noise in that verdict. "Further reading" only |
| Stedi's X12 reference, [CTT segment](https://www.stedi.com/edi/x12/segment/CTT); 3M's [850 guide](https://multimedia.3m.com/mws/media/2427513O/edi-850-purchase-order.pdf) (search extract) | Control totals are real practice: an electronic purchase order may end with the number of lines and a "hash total", the sum of the quantities ordered |
| Anthropic, [Pricing](https://platform.claude.com/docs/en/about-claude/pricing) | Claude Haiku 5.5, prompts up to 100,000 tokens: $0.10 input, $0.50 output, $0.01 cache read, $0.125 cache write (5 min), per million tokens |
| Anthropic, [Claude Haiku 5.5](https://platform.claude.com/docs/en/models/haiku-5-5/overview), [schema rules](https://platform.claude.com/docs/en/build-with-claude/structured-outputs/schema-rules) | Adaptive thinking, on by default; omit `temperature`; `additionalProperties: false` on every object; numeric limits such as `minimum` are refused, so code checks them |
| Ollama, [thinking](https://docs.ollama.com/capabilities/thinking) | `think: true/false`; the page names no way to cap thinking tokens, only named levels for models that have them |

Our own design judgement, to be labelled so in the README: one pass per tier over the whole queue instead of finishing
each order first; keeping the totals out of the prompt; the three service levels; no difficulty estimate. "Further
reading" credits *Agentic Design Patterns* (Antonio Gulli, Springer) for the list of patterns only.

## 3. What is new here

| Module | What it does | What this module adds |
|---|---|---|
| `llm-fundamentals` | A budget per request; thinking on against off for one question | One budget shared by a **queue**: what one order spends, another can't. Thinking is bought per order, after a check |
| `incident-investigation-agent` | A model per *role*, fixed by a profile; at the limit it stops with an INCOMPLETE report | The tier is chosen per *item* at run time, from the result of the previous tier |
| `support-agent` | A model routes a turn to CHEAP or STRONG **before** any answer; unsure means STRONG | The decision comes **after** a cheap answer, and code makes it |
| `context-engineering` | Prefix caching, its price and how to keep it | Used, not taught: the fixed part of the prompt comes first |
| `routing` | Classifies by meaning; a wrong route is a guess nothing catches | No classifier. A wrong "cheap is enough" is caught, unless the check is blind to it, and that is counted |
| `evals` | Compares versions offline | The check runs in production, on every answer, without labels. Labels are used only to measure what the check misses |

Not in any of them: the same queue and budget under different tier policies, a check that steers spending, a declared
service level per answer, and cost per right order.

## 4. What the resource is, and what was dropped

**The budget is dollars, at one price list.** Dollars are the only unit that adds up across a local and a hosted tier, and the
skeleton's `Run` already enforces them. For the local tiers they are a **shadow price** (Claude Haiku 5.5's rates, the
repo's convention): nobody is billed. What the laptop really spends is GPU time, almost all of it output tokens (about 25
ms each in the probe), so on one machine the shadow price moves with time. Every report prints three things side by side:
shadow dollars, billed dollars, and model seconds. Only `HAIKU` bills. The demo works in full without a key.

**No second budget for time.** A deadline would need the same mechanism again (reserve a worst case, refuse, settle) and
no demo step would show anything new. The README says how to add one: reserve seconds as `maxOutputTokens x ms per token`.

| In the catalogue's list | Here |
|---|---|
| Price and latency table per tier | Prices are configuration (the skeleton's `Price`). Latency is **measured**: a column of the report |
| Difficulty estimate | **Dropped, on arithmetic.** Trying the cheap tier first costs `c1 + (1-p) x c2` against `c2`, so it pays whenever the share it gets right `p` is above `c1/c2`. Here that is about 1 in 31. An estimate could save at most the cheap try, and can be wrong: in the queue, Q-12 looks hard and `FAST` reads it right; Q-06 looks trivial and it doesn't. The report prints `p` and `c1/c2`, so a reader sees when it would flip. It is worth having when tiers are close in price, when the second wait hurts, or when nothing can check the answer (RouteLLM's case) |
| Tier policy | A list of tiers. Policies differ in nothing else |
| Quality check | `ControlTotals` |
| Budget ledger | The skeleton's `Run` |
| Degradation ladder | Three declared service levels (section 8). Shorter context dropped: the prompt is 250 tokens, so there is nothing to cut. Cached answer dropped: no two orders are the same |
| Report per policy | `PolicyReport` |

## 5. Component map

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

| # | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | Hand-written or library | Test | Deeper treatment |
|---|---|---|---|---|---|---|---|
| 0 | Gateways and run (skeleton) | No call is sent that could take the queue past its budget or step cap, whichever provider answers | A gateway service with a durable ledger and budgets per tenant | In memory; a restart forgets the run and its spend | Hand-written | S1, S2, C2, H1–H3 | `llm-fundamentals`, `agents-and-harnesses` |
| 1 | `QueueRunner`, `Policy` | No order is read a second time before every order has had its first reading | The same passes over a durable queue; for a live stream, set aside one cheap reading per expected order | One synchronous request per queue | Hand-written | C2, C3 | `planning` |
| 2 | `OrderReader`, `OrderPrompt` | A tier sees only the note: never the totals, never an earlier reading | The same | None | Hand-written | C5 | `context-engineering` |
| 3 | `ControlTotals` | Lines are accepted only if they add up to the form's units and money | The same, plus the trading partner's line count and a check against past orders | Two totals | Hand-written | C1, C6 | `evals` |
| 4 | `Reply` | Every order in the queue gets exactly one reply, and a reply that was cut back says so | The same, with the handover in a work queue | Returned, not queued | Hand-written | C4 | `support-agent` |
| 5 | `PolicyReport` | What the check let through is counted, not hidden | Sampled orders checked by a person | Twelve labelled orders, written by Claude | Hand-written | C6 | `evals` |

## 6. Structure check

| Guarantee | What makes it hold | What it doesn't cover |
|---|---|---|
| The queue's budget and step cap hold over all tiers | Every tier's gateway takes the same `Run`; `Run.reserve` books the worst case under its lock before a call (skeleton). `worstCase` uses the tier's own price and its own token estimate | Claude's input is estimated with a rate for its tokenizer plus the schema: an estimate that errs high, not a count |
| Nobody goes unread because an earlier order was expensive | **Loop order.** The outer loop is over tiers, the inner one over orders. While the first pass runs, there is no expensive call to compete with. Nothing is checked or set aside | A budget too small for the first pass. Then the last orders are `NOT_READ`, and say so. Within the second pass, earlier orders are served first. **The demo doesn't show this guarantee**: with the recorded calls, finishing each order first leaves nobody unread either, at any budget from $0.0027 up, because a refused `THINK` call strands enough for many `FAST` ones. It takes runaway readings and a tight budget (two runaways at $0.003: 18 % of shuffled queues). C2 shows it; the README says so |
| An accepted order adds up | `Reply.accepted` takes a `Verdict.Passed`: a final class, not a record, with a package-private constructor that only `ControlTotals` calls. A model's reply is text until then | **Errors that cancel out**, next section |
| The model can't fit its answer to the check | `OrderPrompt.request(Tier, String note)` gets a `String`. The totals aren't in scope | A shop that writes its totals in the note as well |
| No silent cut-back | The service level is computed from the attempts on record, not set by whoever made the decision; `Reply` can't be built without one | |
| The right answers can't leak into a run | `Order` has no such field; `Answers` is read by `PolicyReport` only | |

### What the check misses

| | Example in the queue | What happens | Measured as |
|---|---|---|---|
| **Blind spot:** a wrong reading that adds up | Q-02: "15 ruled and 25 plain A5 notebooks, please. Sorry, other way round!" Both cost £2.40, so 15 + 25 and 25 + 15 have the same units and money | `FAST` swaps them, the check passes, **the wrong order is accepted and never escalated** (all three `FAST` prompts in the probe did this; `THINK` read it right, for 4,591 tokens) | `wrong` in the report |
| **Blind spot:** the note is ambiguous and the reading hides it | Not in the queue. Reviewer's probe: "20 A5 notebooks and 15 gel pens, please." Ruled and plain cost the same | `FAST` picked ruled without saying so, and any choice adds up. Likelier in real life than a swap; only a tier that may answer "unclear" could help. README, as a limit | Not measured |
| **False alarm:** a right reading that doesn't | Q-10: the shop typed 75 units, its note adds up to 85 | Both tiers read it right, both "fail", thinking is paid for nothing, and a person gets it. For the order that is the right end: the form contradicts itself | `toPerson`, `ofWhichRight` |

This is the module's honest price. The demo prints Q-02 for `THINK_ALWAYS` and the cascade next to each other.

## 7. The failure, with and without the pattern

Same queue, order, prompt, check, models, budget ($0.008). Only the list of tiers differs.

| | `THINK_ALWAYS` = [THINK] | `CASCADE` = [FAST, THINK] | `FAST_ONLY` = [FAST] |
|---|---|---|---|
| What a reader sees | **6 of 12 orders read**, all 6 right; the other 6 `NOT_READ`, though `FAST` could have read 3 of them | All 12 read: **10 right**, 1 wrong and accepted (Q-02), 1 to a person (Q-10) | All 12 read: 6 right, 1 wrong and accepted, 5 to a person |
| Shadow dollars (nobody is billed) | $0.0061 spent, $0.0010 per right order | $0.0053 spent, $0.0005 per right order | $0.0005 spent, $0.0001 per right order |
| Model time | 306 s | 263 s | 21 s |

These numbers are worked out from the probe's per-call records (section "Probe") with the gateway's rule for refusing a
call; the README reports the module's own run. `FAST_ONLY` is there so that the cascade isn't compared only with the
wasteful extreme: it is the cheapest per right order by far, and leaves four more orders to people. Whether the cascade is worth its price depends on what
those four cost, which the budget doesn't show. The README says so. Reading all 12 with `THINK` would take about $0.012 and 10 minutes.

`THINK_ALWAYS` is a fair opponent: it gets the same check, and it is *better* on the one order where the check is blind.
Its budget ends with some money unspent, because a call is refused once its worst case no longer fits. Lowering the
output cap would strand less and cut off long reasoning (Q-02's right answer needed 4,591 tokens).

**How far this holds (the README must carry this table and the two points after it).** Worked out from the same recorded calls, by the reviewer.
Right / wrong / to a person / not read:

| Budget (shadow) | `THINK_ALWAYS` | `CASCADE` | [THINK, FAST]: think first, fall back to `FAST` when the money is gone (not built) |
|---|---|---|---|
| $0.0045 | 2 / 0 / 0 / 10 | 8 / 1 / 3 / 0 | 7 / 0 / 5 / 0 |
| $0.006 | 3 / 0 / 0 / 9 | 9 / 1 / 2 / 0 | 8 / 0 / 4 / 0 |
| **$0.008** | 6 / 0 / 0 / 6 | 10 / 1 / 1 / 0 | 9 / 0 / 3 / 0 |
| $0.010 | 8 / 0 / 0 / 4 | 10 / 1 / 1 / 0 | 10 / 0 / 2 / 0 |
| $0.0125 | 10 / 0 / 1 / 1 | 10 / 1 / 1 / 0 | 11 / 0 / 1 / 0 |
| $0.013 and up | **11 / 0 / 1 / 0** | 10 / 1 / 1 / 0 | 11 / 0 / 1 / 0 |

- The budget is a chosen figure: at $0.008 the expensive policy runs out halfway. The cascade wins because money is short: with enough for twelve `THINK`
  readings, `THINK_ALWAYS` is the better policy (one more right, none wrong) at 2.3 times the cost and time.
- Queue order matters little for the cascade and a lot for `THINK_ALWAYS`. Over 3,000 shuffles at $0.008 the cascade always got 10 right;
  `THINK_ALWAYS` got 3 to 8 (5.5 on average) and [THINK, FAST] 6 to 11 (8.5). The cascade was ahead of `THINK_ALWAYS` by at least 3 in 98 % of them.

Other failure modes:

| Failure | Shown by | Handled by |
|---|---|---|
| The budget can't pay for every second reading | Demo `squeeze`, C4 | 4: `CHEAP_ONLY`, handed to a person with the first reading as a draft |
| The budget can't even pay for every first reading | Demo `broke`, C4 | 4: `NOT_READ` |
| A reply is cut off, isn't JSON, or the provider fails | C5 | 2: a failed reading; the next tier is asked |
| Both tiers fail the check | Q-10 | 4: a person, with both readings. No third try, no loop |

## 8. The module's classes

Skeleton first (routing plan, section 7): copy `gateway/`, `run/`, `web/RunController`, the `agent` block and the tests.
`GatewayConfig`, `Run`, `Runs`, `Price` and `OllamaModel` stay as they are. **Differences, to be listed in the README:**

| File | Change |
|---|---|
| `ModelAdapter` | `default int estimateInput(ModelRequest request) { return TokenEstimator.estimate(request); }` |
| `ModelGateway` | one line: `adapter.estimateInput(request)` instead of `TokenEstimator.estimate(request)` |
| `AnthropicModel` (new, ~150) | From `evals`, on the same beta Messages classes, cut down: text messages only (an `IllegalArgumentException` if the request has tools or tool messages), no `cacheControl`, so no cache writes to price. Keep `closed(schema)`, `maxRetries(0)`, thinking adaptive or disabled, no temperature. Map 429, 5xx, transient error types and `AnthropicIoException` to `RETRYABLE` (or `CANCELLED` when the interrupt flag is set), other 4xx to `REJECTED`. Input tokens are the sum of uncached, cache-read and cache-write tokens. `estimateInput` is the shared estimate of the request **and of its schema's JSON**, times 1.6, plus 300: Claude's tokenizer gives about 2.5 letters per token against the estimator's 4 (measured in `llm-fundamentals`), and the schema is added to its prompt |

`AGENT_MODEL_PROVIDER` still knows `scripted` and `ollama` only, and still fails at startup for `anthropic`: Claude is a
tier here, not the provider. It is switched on by `HAIKU_TIER=true`.

`◆` carries the lesson (8 classes). `◇` pure (no Spring, no I/O).

| Package | Class | Lines | What it does |
|---|---|---|---|
| `orders` | ◇ `Product` | 40 | Enum of the ten products: sku text, name, price in pence, box size; `bySku` |
| | ◇ `Order` | 12 | Record: `id`, `shop`, `note`, `formUnits`, `formPence` |
| | ◇ `OrderLine` | 20 | Record: `product`, `quantity`, `soldAs` (`SINGLE`, `BOX`); `units()`, `pence()` (box sizes and prices are applied by code) |
| | `OrderBook` | 45 | Loads `orders/queue.json`, `orders/fresh.json`, and the answers for the report |
| `read` | ◆◇ `OrderPrompt` | 85 | The prompt, the schema (enum built from `Product`), `request(tier, note)`, and `parse(reply)` into lines or a reason |
| | ◆ `OrderReader` | 70 | `Attempt read(Run, Tier, Order)`: one gateway call, parse, check. Turns every `LimitException` and `ModelException` into an `Attempt` |
| `check` | ◆◇ `ControlTotals` | 55 | `Verdict check(Order, List<OrderLine>)` |
| | ◇ `Verdict` | 22 | Sealed: `Passed` (lines), `Failed` (lines, why) |
| `queue` | ◇ `Tier` | 25 | Record: `Id` (`FAST`, `THINK`, `HAIKU`), `gateway`, `think`, `maxOutputTokens`, `temperature`, `billed` |
| | ◆◇ `Policy` | 25 | Enum: `FAST_ONLY`, `THINK_ALWAYS`, `CASCADE`, `CASCADE_HAIKU`, each a list of tier ids |
| | `Tiers` | 70 | The bean that builds the tiers from `agent.tiers`; `of(policy)`; refuses `HAIKU` when it is off |
| | ◆ `QueueRunner` | 50 | The two loops |
| | ◆◇ `Attempt` | 35 | Record: tier, outcome (`PASSED`, `FAILED_CHECK`, `UNUSABLE`, `NOT_SENT`), verdict or reason, cost, output tokens, `modelMs` |
| | ◆◇ `Reply` | 95 | Status, service level, lines or drafts, the sentence for the shop's clerk, attempts |
| `report` | ◆◇ `PolicyReport` | 125 | The counts, per policy and per tier |
| | `Answers` | 15 | Order id to the right lines |
| `web` | `QueueController` | 72 | Endpoints |
| root | `ResourceAwareOptimizationApplication` | 14 | |
| | **Total** | **875** | |

**Module total: about 2,000 of 3,000.** Stop at 2,300 and tell the coordinator what you would cut.

### The runner, in full

```java
public QueueResult run(Run run, List<Order> orders, Policy policy) {
    List<OpenOrder> open = orders.stream().map(OpenOrder::new).toList();   // an order and its attempts so far
    for (Tier tier : tiers.of(policy)) {          // cheapest first; a whole pass before the next tier
        for (OpenOrder order : open) {
            if (!order.passed()) {
                order.add(reader.read(run, tier, order.order()));
            }
        }
    }
    return new QueueResult(policy, open.stream().map(OpenOrder::reply).toList(), run.totals());
}
```

A refused call costs nothing, so the runner doesn't stop at the first refusal: it asks the `Run` for each order and
records the answer. Calls go out one at a time: one GPU (`parallelization` shows the other way). `OpenOrder` is a small
private class in `QueueRunner`; `QueueResult` is a nested record.

### Prompt and schema (probed exactly as written)

System message, with the products in enum order, then the note as the user message. The fixed part first, so Ollama
reuses it (220 of about 250 input tokens were cached from the second call on).

```
You turn a shop's note into order lines for Quillfen Paper, a stationery wholesaler.
Products (sku: name):
- NB-A5R: A5 notebook, ruled
- NB-A5P: A5 notebook, plain
- NB-A4R: A4 notebook, ruled
- PN-GEL: gel pen
- PN-BAL: ballpoint pen
- PC-HB: HB pencil
- HL-YEL: highlighter, yellow
- SN-PAD: sticky note pad
- RB-A4: A4 ring binder
- EN-C5: C5 envelope

Rules:
- One line per product, with the final quantity the shop wants.
- "sold_as" is BOX only if the note says "box" for that product. Otherwise it is SINGLE. Don't convert between them.
- Leave out a product the shop doesn't want.
Answer with JSON only: {"lines": [{"sku": ..., "quantity": ..., "sold_as": ...}]}
```

```json
{"type":"object","properties":{"lines":{"type":"array","items":{"type":"object","properties":{
  "sku":{"type":"string","enum":["NB-A5R","NB-A5P","NB-A4R","PN-GEL","PN-BAL","PC-HB","HL-YEL","SN-PAD","RB-A4","EN-C5"]},
  "quantity":{"type":"integer"},"sold_as":{"type":"string","enum":["SINGLE","BOX"]}},
  "required":["sku","quantity","sold_as"]}}},"required":["lines"]}
```

Box sizes are **not** in the prompt: with them there and the model asked for units, `FAST` multiplied numbers that needed no
conversion and got 5 of 8 plain notes wrong. Code converts.

The `sold_as` rule is worded that way for a reason worth a paragraph in the README, **"fix the prompt before you buy a tier"**. The first version said "BOX if
the shop *counts* that product in boxes". `THINK` spent its 5,000 tokens on "12 highlighters, 100 envelopes" arguing whether 12 is a box, and returned nothing.
With the new wording the same note took 1,066 tokens, `THINK`'s total over 11 notes fell by a third, and `FAST` went from 18 to 21 right out of 33.

`parse`: not a JSON object with a `lines` array, finish reason `LENGTH`, an empty list, an unknown sku, a missing or non-integer
quantity, an unknown `sold_as`: unusable, with the reason. Constrained decoding rules most of these out on Ollama; code
checks anyway.

### The check

`ControlTotals.check`, in order: every quantity is from 1 to 10,000; no product appears twice; the units add up to the
form's units; the money adds up to the form's money, in pence. The reason names the numbers: "the lines come to 64 units,
the form says 62". The model never gets this text.

### Tiers (`application.yaml`, besides the skeleton's block)

```yaml
server: {address: 127.0.0.1, port: 8097}
agent:
  budget-usd: ${AGENT_BUDGET_USD:0.008}      # one run is one queue
  max-steps: 48                              # 12 orders x 2 tiers, with room for retries
  tiers:
    fast:  {max-output-tokens: 300}
    think: {max-output-tokens: 5000}         # thinking counts toward it
    haiku:                                   # opt in: real money, and the note leaves the laptop
      enabled: ${HAIKU_TIER:false}
      model: claude-haiku-5-5
      max-output-tokens: 5000
      # USD per million tokens, prompts up to 100,000 tokens; checked 2026-12-20 on the pricing page
      price: {input: 0.10, output: 0.50, cache-read: 0.01}
```

| Tier | Model | Thinking | Temperature | Worst case of one call | Typical (probe) |
|---|---|---|---|---|---|
| `FAST` | `qwen3.5:4b` | off | 0 | about $0.00018 | $0.00003, 1.4 s |
| `THINK` | `qwen3.5:4b` | on | 0 | about $0.0025 | $0.0011, 26 to 132 s |
| `HAIKU` | `claude-haiku-5-5` | adaptive | not sent | about $0.0026 | not measured yet |

`FAST` and `THINK` share the skeleton's one gateway. `HAIKU` gets its own, with its own price, and the same `Run`. With
`HAIKU_TIER=true` and no `ANTHROPIC_API_KEY`, the app fails at startup and says so.

**Why `CASCADE_HAIKU` is [FAST, HAIKU] and not a third step after THINK.** In this queue `THINK` solves what `FAST` can't, so a
third tier would get only Q-10, which no model can solve. The real choice is *what to buy the second reading with*: about
a minute of your own GPU, or a little real money and the note leaving the laptop. Because the shadow price copies Haiku's rates, the two are
comparable token for token. The README must not call Haiku "the expensive tier": per token it costs the same as the shadow price.

### Replies: the service levels

| `service` | When | `status` |
|---|---|---|
| `FULL` | A reading passed, or every tier of the policy was asked | `ACCEPTED`, or `TO_PERSON` with the readings as drafts |
| `CHEAP_ONLY` | At least one reading was sent, none passed, and a further tier was refused by a limit | `TO_PERSON` with the draft, if there is one |
| `NOT_READ` | No reading was sent | `TO_PERSON`, nothing read |

**What counts as sent.** A call that was sent and failed is charged its worst case by the gateway, but neither exception carries a cost. So
`OrderReader` takes an attempt's cost from `run.totals().costUsd()` before and after the call (calls are sequential). A `LimitException` after a
cost of zero is `NOT_SENT`; after a charge, a *retry* was refused, and the attempt is `UNUSABLE`. The attempts' costs add up to the run's total.
"Read" in the table above means "a call was sent": `FULL` says the limits cut nothing back, not that the reading was good. With no usable
reading there is no draft, and the text says "no usable reading" with the reason. `CANCELLED` is rethrown: nobody wants the rest.

Never `ACCEPTED` with a reading that failed the check, whatever the budget. `text` is written by code:

- "Accepted: 20 gel pens, 10 A4 notebooks (ruled). Read by FAST."
- "For a person: the lines come to 64 units, the form says 62. The second reading (THINK) was not bought: <message>",
  where `<message>` is the `LimitException`'s own: it has the numbers and covers the step cap too. For a local tier the text adds "(shadow dollars)".
- "For a person: not read. The queue's budget was used up before this order's turn."

### Endpoints

| Endpoint | Parameters | Returns |
|---|---|---|
| `GET /orders` | `set=queue\|fresh` | Id, shop, note, form totals (never the answers) |
| `POST /queue/run` | `policy`, `set` (default `queue`), `budgetUsd` (can only lower the cap) | `{runId, policy, replies, report}`. 400 for an unknown policy, a tier that is off, or a budget that isn't a finite positive number |
| `GET /runs/{id}` | | Totals and trace (skeleton) |

A thinking queue takes minutes, and the request stays open (`curl --max-time 1800`). One log line per attempt shows progress.

### The report

Per policy, over the whole queue: `right` (accepted and equal to the answer), `wrong` (accepted, not equal: **slipped past the
check**), `toPerson` (read, not accepted) with `ofWhichRight` (a draft was right), `notRead`; shadow dollars, billed
dollars, model seconds; dollars per right order. Per tier: readings sent, passed, share passed `p`, mean cost, median
`modelMs`. If the policy has two tiers: `c1/c2` next to `p`, with the sentence "trying FAST first pays while it passes
more than 1 order in N". Counts, not percentages with decimals: 12 orders don't carry more. Two readings are equal when units per product are equal, so "1 box of gel
pens" and "12 gel pens" are the same.

### Fixtures

| Product | Price | Box | | Product | Price | Box |
|---|---|---|---|---|---|---|
| NB-A5R A5 notebook, ruled | £2.40 | 10 | | PC-HB HB pencil | £0.40 | 12 |
| NB-A5P A5 notebook, plain | £2.40 | 10 | | HL-YEL highlighter, yellow | £1.10 | 4 |
| NB-A4R A4 notebook, ruled | £3.60 | 10 | | SN-PAD sticky note pad | £0.90 | 6 |
| PN-GEL gel pen | £1.20 | 12 | | RB-A4 A4 ring binder | £2.80 | 5 |
| PN-BAL ballpoint pen | £0.60 | 20 | | EN-C5 C5 envelope | £0.15 | 50 |

`queue.json`, in this order. The last two columns are the probe's result (✓ right and passes, ✗ wrong and caught).

| Id | Note | Form: units, £ | `FAST` | `THINK` (tokens) |
|---|---|---|---|---|
| Q-01 | Hi, it's Priya at Dock Street Books. Can you get us 18 gel pens and 8 sticky note pads before the weekend? Delivery to the back door as usual. | 26, 28.80 | ✓ | ✓ 1,083 |
| Q-02 | 15 ruled and 25 plain A5 notebooks, please. Sorry, other way round! | 40, 96.00 | **wrong, passes** | ✓ 4,591 |
| Q-03 | Please send 30 gel pens, 20 ballpoints and 12 highlighters. Actually, make that a third fewer gel pens, and put the difference on ballpoints instead. | 62, 55.20 | ✗ | ✓ 1,790 |
| Q-04 | We're nearly out of highlighters. 12 please, plus 100 C5 envelopes. | 112, 28.20 | ✓ | ✓ 1,066 |
| Q-05 | 3 boxes of sticky note pads, 1 box of gel pens. | 30, 30.60 | ✓ | ✓ 1,278 |
| Q-06 | The usual 10 ring binders, but no notebooks this time. | 10, 28.00 | ✗ | ✓ 2,269 |
| Q-07 | Please send 20 gel pens and 10 ruled A4 notebooks. | 30, 60.00 | ✓ | ✓ 1,341 |
| Q-08 | 90 notebooks in all: a third of them A4 ruled, the rest A5, split evenly between ruled and plain. And a gel pen for every other notebook. | 135, 306.00 | ✗ | ✓ 2,419 |
| Q-09 | 2 boxes of HB pencils and 30 plain A5 notebooks, thanks. | 54, 81.60 | ✓ | ✓ 1,483 |
| Q-10 | For the school fair: 60 HB pencils, 20 ballpoints, 5 ring binders. | **75** (should be 85), 50.00 | right, fails | right, fails 1,566 |
| Q-11 | We have 14 starters. Each gets a ruled A5 notebook, two gel pens and a highlighter. Add three spare gel pens. | 59, 86.20 | ✗ | ✓ 1,559 |
| Q-12 | Last month we had 24 ring binders and 60 ballpoints. This time a quarter less of the binders and half as many again of the ballpoints. | 108, 104.40 | ✓ | ✓ 3,483 |

Right answers, in units: Q-01 PN-GEL 18, SN-PAD 8. Q-02 NB-A5R 25, NB-A5P 15. Q-03 PN-GEL 20, PN-BAL 30, HL-YEL 12. Q-04 HL-YEL 12, EN-C5 100. Q-05
SN-PAD 18, PN-GEL 12. Q-06 RB-A4 10. Q-07 PN-GEL 20, NB-A4R 10. Q-08 NB-A4R 30, NB-A5R 30, NB-A5P 30, PN-GEL 45. Q-09 PC-HB 24, NB-A5P 30. Q-10 PC-HB 60,
PN-BAL 20, RB-A4 5. Q-11 NB-A5R 14, PN-GEL 31, HL-YEL 14. Q-12 RB-A4 18, PN-BAL 90.

Shop names are the builder's choice (fictional; the prompt doesn't include them).

`fresh.json` (live test and, in the probe, the check on our own choice of queue):

| Id | Note | Form: units, £ | Right answer, in units | `FAST` | `THINK` (tokens) |
|---|---|---|---|---|---|
| N-01 | Could you send 22 gel pens and 3 boxes of HB pencils? Thank you. | 58, 40.80 | PN-GEL 22, PC-HB 36 | ✓ | |
| N-02 | 16 plain A5 notebooks and 7 ring binders for the Harbour Road shop. | 23, 58.00 | NB-A5P 16, RB-A4 7 | ✓ | |
| N-03 | Please top us up: 4 boxes of C5 envelopes, 10 highlighters. | 210, 41.00 | EN-C5 200, HL-YEL 10 | ✓ | |
| N-04 | One box of ballpoints, please, and 5 ruled A4 notebooks. | 25, 30.00 | PN-BAL 20, NB-A4R 5 | ✗ | ✓ 1,562 |
| N-05 | Invoice to head office as always. We need 45 HB pencils and 12 sticky note pads. | 57, 28.80 | PC-HB 45, SN-PAD 12 | ✓ | |
| N-06 | We are 6 teams of 8. Every team gets one ring binder, and every person gets a gel pen and half as many sticky note pads as pens per team. | 78, 96.00 | RB-A4 6, PN-GEL 48, SN-PAD 24 | ✗ | ✓ 3,046 |
| N-07 | Start from 36 ballpoints, take off a quarter, and add the same number of HB pencils as you took off. | 36, 19.80 | PN-BAL 27, PC-HB 9 | ✓ | |
| N-08 | We sold 17 ruled and 9 plain A5 notebooks this week. Replace what we sold, and send double that again of the plain ones for the fair. | 44, 105.60 | NB-A5R 17, NB-A5P 27 | ✗ | cut off at 5,000 |
| N-09 | 70 pens, please: five gel for every two ballpoints. | 70, 72.00 | PN-GEL 50, PN-BAL 20 | ✗ | ✓ 1,445 |
| N-10 | We ordered 30 highlighters but you sent 12. Please send the rest, and 4 more than that in sticky note pads. | 40, 39.60 | HL-YEL 18, SN-PAD 22 | ✗ | ✓ 1,224 |

**Say in the README:** Claude wrote both sets. The *queue* was put together after seeing how `FAST` did on 33 notes, to show every case
once; it is a demonstration, not a measurement. The *fresh* notes were written before any of them was run, and the prompt wasn't
changed after. If the prompt is ever changed after seeing their results, say that they are no longer fresh.

## 9. Tests

Core, in lesson order, scripted model, no network. C3 goes over HTTP (`@SpringBootTest`, MockMvc); the rest are plain objects.

| # | Test | Asserts | Red when |
|---|---|---|---|
| S1, S2 | `GatewayTest` (skeleton) | Budget, steps, window; retries are paid for | |
| C1 | `ControlTotalsTest.aReadingIsAcceptedOnlyIfItAddsUpToTheFormsTotals` | Q-07's lines pass; "1 box of gel pens" counts as 12; 64 units against 62 fails with both numbers in the reason; right units with wrong money fails; a repeated product and a quantity of 0 fail even where the sums agree | either total, the repeat rule or the range goes |
| C2 | `QueueRunnerTest.everyOrderIsReadOnceBeforeAnyIsReadTwice` | Four orders, every reading wrong, every reply costing its full worst case, and a budget of two `THINK` and three `FAST` worst cases. The models received `think=false` four times, then `think=true` once; the other three second readings were refused. All four orders were read, and one `Run` paid for both tiers, which are given **separate gateways** here | the loops are swapped: two orders' second readings use up the budget and the fourth order is `NOT_READ` |
| C3 | `QueueApiTest.theBudgetThatRunsOutHalfwayOnTheExpensivePathCoversTheWholeQueueWithTheCascade` | The real queue and answers; scripted replies carry the probe's token counts. `THINK_ALWAYS`: some orders `NOT_READ`. `CASCADE`, same budget: none, every reading that failed was read again, and more orders right. `FAST`'s wrong Q-02 is accepted, and `report.wrong` is 1 | policies stop differing in tiers, or a failed check doesn't escalate |
| C4 | `ReplyTest.aCutBackAnswerSaysWhatWasCutAndNeverPassesAsAccepted` | Failed check and refused second tier: `CHEAP_ONLY`, `TO_PERSON`, the draft, a text naming the tier that wasn't bought. Nothing affordable: `NOT_READ`. Both tiers read and failed: `FULL`, both drafts | the last reading is returned as the answer when the money is gone |
| C5 | `OrderReaderTest.aTierSeesOnlyTheNoteAndAnUnusableReplyGoesToTheNextTier` | The two tiers' requests have equal messages, with no form total and no earlier reading in them. A cut-off reply, broken JSON and a provider that fails each end as `UNUSABLE` with a reason, and `THINK` is asked. A provider that fails when the budget covers one try: `UNUSABLE`, not `NOT_SENT`, and the attempts' costs equal the run's | the totals or the failure reason are put in the prompt, or an exception ends the queue |
| C6 | `PolicyReportTest.theReportCountsWhatTheCheckLetThrough` | Hand-made replies: a swap of two equal-priced products passes `ControlTotals` **and** counts as `wrong`; a right draft under a mistyped form counts under `ofWhichRight`; shadow and billed dollars are kept apart; `p` and `c1/c2` are exact | accepted is counted as right |

The builder breaks each guarantee once, sees red, and says so in the report.

Hardening (`src/hardeningTest`): H1 `OllamaModelTest`, H2 `RunTest` (skeleton). H3
`AnthropicModelTest.theRequestAndUsageMatchTheApiAndTheReservationErrsHigh`, against a JDK `HttpServer` stub: no
`temperature` and no `cache_control` in the body, thinking `adaptive` or `disabled`, `additionalProperties: false` on both objects; usage read
back; 529 is `RETRYABLE`, 400 is `REJECTED`; `estimateInput` is at least 1.6 times the shared estimate.

Live (`@Tag("live")`): `CascadeLiveTest.theCascadeReadsNotesNobodyTunedFor` runs `CASCADE` over `fresh.json` with a budget of $0.02
(`new Run`, since the app's cap is lower) and prints the report. It asserts only that the run stayed inside its limits and that every order has a
reply. About 6 minutes.

## 10. Model plan

- **Thinking sometimes doesn't stop.** At temperature 0, 3 of 22 `THINK` readings used all 5,000 tokens; R-07's had the right answer early and then
  repeated "Wait, I'll check if I need to..." to the end. The publisher's settings (Ollama's defaults: temperature 1, presence penalty 1.5) didn't help:
  R-07, N-08 and Q-02 were all cut off, so temperature 0 stays. A cut-off reading is paid for and is `UNUSABLE`. None of the queue's twelve was cut off
  in the probe, so the queue flatters `THINK` (and the cascade's second pass) a little: the README says so with these counts.
- `qwen3.5:4b`, `num_ctx` 8192; temperature 0; output caps 300 and 5,000. One model, loaded once: switching thinking on
  and off doesn't reload it.
- Response timeout: the skeleton's 3 minutes. 5,000 tokens took 125 to 135 s.
- Skeleton retries stay (3 attempts). Each attempt reserves again.
- Claude: opt in, Haiku 5.5, once per live session: one `CASCADE_HAIKU` queue under the same $0.008 cap, and at most three such runs in all ($0.024). No
  Claude call was made for this plan.

## 11. Demo (`demo.sh`, also the video's outline)

Same pattern as routing's `demo.sh`: steps as functions, named steps as arguments, app run from a copy of the jar,
`AGENT_MODEL_PROVIDER=ollama`, under `machine-lock.py live` and `caffeinate -i`. Each queue run's JSON is kept in a temporary folder, for `compare`.

| Step | Request | Shows |
|---|---|---|
| `up` | Start the app; `GET /orders` | Twelve notes with the form's two totals |
| `expensive` | `policy=THINK_ALWAYS` | Plain orders read by a minute of reasoning; then the budget is gone and the rest of the queue is `NOT_READ` |
| `cascade` | `policy=CASCADE` | First pass over all twelve in about 20 s, then second readings for the ones that don't add up. Prints both readings of Q-03 |
| `cheap` | `policy=FAST_ONLY` | The other extreme |
| `compare` | none: the three saved reports | One row per policy; `p` and `c1/c2`; Q-02 under each policy (what the check is blind to) and Q-10 (its false alarm) |
| `squeeze` | `CASCADE`, `budgetUsd=0.0045` | Every order still gets its first reading; the second readings that weren't bought say so (`CHEAP_ONLY`) |
| `broke` | `CASCADE`, `budgetUsd=0.0004` | The last orders are `NOT_READ`, declared, and no reading that failed the check was accepted |
| `haiku` | Not by default: needs a key. Restarts the app with `HAIKU_TIER=true`; `policy=CASCADE_HAIKU` | Second readings bought with billed dollars instead of GPU time |
| `down` | Not by default | Stops the app |

Every queue step prints, per order: status, service, tiers tried, cost, seconds and the text; then the report. It prints what happened, not what
should have. Expected time for `up` to `broke`: about 12 minutes of model time (306 + 263 + 21 + 123 + 10 s, from the probe).

## 12. Build order

Everything through `machine-lock.py`. Commit after each step.

| WP | Build | Done when |
|---|---|---|
| **0 Skeleton** | Copy from `routing`; `settings.gradle.kts`; the two-line change to the copy | S1, S2, H1, H2 green; the `diff` from the routing plan shows only `ModelAdapter`, `ModelGateway` (and later `AnthropicModel`) |
| **1 Reading and checking** | `orders`, `read`, `check`, `Tier`, `Tiers` (local tiers), `Attempt`, fixtures | C1, C5 |
| **2 Queue** | `QueueRunner`, `Policy`, `Reply`, `PolicyReport`, `QueueController` | C2, C3, C4, C6; then gate G1 |
| **3 Claude tier** | `AnthropicModel`, the `haiku` tier | H3; startup without a key fails with the message; startup with `HAIKU_TIER` unset creates no Anthropic client |
| **4 Demo** | `demo.sh`, `CascadeLiveTest`; live run with model tag, hardware, date; one opt-in Haiku run | Every step ran once; output kept for the README |
| **5 Docs** | `README.md` as the skill lists: guarantees, reading map (◆), what the check misses, "Laptop vs production", run notes, limits | `build` green; line count; proposed lines for the shared files in the report |

**Gate G1 (after WP 2, live).** Run `THINK_ALWAYS` and `CASCADE` on the queue once. Go on if all hold:

| Check | Needed |
|---|---|
| `THINK_ALWAYS` leaves orders unread | at least 3 of 12 |
| `CASCADE` reads all twelve; readings that failed the check get their second | 12 of 12, at most one `CHEAP_ONLY` |
| Orders right, `CASCADE` against `THINK_ALWAYS` | at least 3 more |
| `FAST` still swaps Q-02 | reported either way; if it reads it right, the README shows the blind spot from C6 and says so |
| `THINK` still reads Q-02 right (4,591 of its 5,000 tokens in the probe) | reported either way; if it is cut off, `compare` shows that, and the README doesn't claim that thinking fixes the blind spot |

If one of the first three fails, compare the request with section 8 first (messages, schema, options). Then adjust the
**budget** only (the same for both policies), and write down both values. Don't reword notes or prompt to get a result: stop and send
the coordinator the per-order table instead.

## Probe

Run by the planner on 2026-12-20: `qwen3.5:4b`, Ollama 0.40.22 (MLX runner), Apple M1 Pro, `POST /api/chat` under the lock's `live` mode, non-streaming,
temperature 0, `num_ctx` 8192. Seconds are Ollama's load + prefill + decode. Every note ran **once** per tier and prompt: a pass is one observation. No
Claude call was made.

**Final prompt and schema (section 8):**

| | `FAST`, 43 notes | `THINK`, 18 of them |
|---|---|---|
| Right | 26 | 17 |
| Wrong, caught by the check | 16 | 1 (N-08, cut off at 5,000 tokens) |
| Wrong, passed the check | **1** (Q-02) | 0 |
| Output tokens: lowest, median, highest | 26, 50, 155 | 1,066, 1,564, 5,000 |
| Seconds: median (highest) | 1.4 (4.0) | 40 (132) |
| Mean cost, shadow | $0.000035 | $0.00107 (31 times) |

**Reviewer's probe (2026-12-20, 15 calls, lock mode `probe`, same prompt and schema, notes written by the reviewer before any was run):**

| Id | Note | `FAST` | `THINK`, temperature 0 (tokens) |
|---|---|---|---|
| R-01 | Hi, 24 ruled A5 notebooks, 10 plain A5 notebooks and a box of ballpoints please. Thanks, Tom | ✓ | |
| R-02 | Can I get 40 envelopes, 2 boxes of highlighters and 6 ring binders? | ✓ | |
| R-03 | 30 plain A5 notebooks and 12 ruled ones. No wait, swap those two numbers. | ✓ | ✓ 1,006 |
| R-04 | 20 A5 notebooks and 15 gel pens, please. (Form typed for plain.) | **picks ruled, passes** | cut off at 5,000 |
| R-05 | Same as last week (10 gel pens, 10 pencils) but double the pencils and skip the pens. | ✓ | ✓ 4,389 |
| R-06 | Please send two dozen ballpoints and half a dozen sticky note pads. | ✓ | |
| R-07 | 25 ruled A5 notebooks and 25 plain, but move 10 of the ruled over to plain. | ✓ | cut off at 5,000 |
| R-08 | 12 ring binders and 8 A4 notebooks. Also 3 boxes of envelopes. | ✓ | |

`FAST` 7 of 8, its one miss passed the check; `THINK` 2 of 4, both misses cut off. With Ollama's default sampling, `THINK` on R-07, N-08 and Q-02: 0 of 3,
all cut off. With the planner's: `FAST` 33 of 51 right, 16 caught, **2 passed the check**; `THINK` 19 of 22, 3 cut off. `FAST` read both reviewer's swaps
of ruled and plain right, so Q-02 is one note it gets wrong, not a habit: don't write "`FAST` swaps corrections".

**Is thinking worth it?** It depends on the note, which is what the design needs:

| Notes | `THINK` | Bought |
|---|---|---|
| `FAST` wrong: Q-02, Q-03, Q-06, Q-08, Q-11, N-04, N-06, N-08, N-09, N-10 | 9 of 10 right | 9 right orders (one of them, Q-02, only if the check had noticed) |
| `FAST` right: Q-01, Q-04, Q-05, Q-07, Q-09, Q-10, Q-12 and "15 ring binders, 40 ballpoints and 6 sticky note pads" | 8 of 8 right | nothing, for 1,066 to 3,483 tokens each |

**Fresh notes** (written before any was run; prompt unchanged after): `FAST` 5 of 10, all 5 misses caught; `THINK` put 4 of the 5 right. Cascade: 9 right,
0 wrong, 1 to a person, $0.0065, 339 s.

**Policies over the queue**, worked out from the recorded calls with the gateway's refusal rule and token estimate (not run through the module):

| Policy, budget | Right | Wrong | To a person | Not read | Shadow cost | Model time |
|---|---|---|---|---|---|---|
| `THINK_ALWAYS`, $0.008 | 6 | 0 | 0 | 6 | $0.0061 | 306 s |
| `CASCADE`, $0.008 | 10 | 1 | 1 | 0 | $0.0053 | 263 s |
| `FAST_ONLY`, $0.008 | 6 | 1 | 5 | 0 | $0.0005 | 21 s |
| `CASCADE`, $0.0045 (`squeeze`) | 8 | 1 | 3, all `CHEAP_ONLY` | 0 | $0.0025 | 123 s |
| `CASCADE`, $0.0004 (`broke`) | 4 | 1 | 2, both `CHEAP_ONLY` | 5 | $0.0002 | 10 s |

In the cascade, the last second reading (Q-11) had about $0.0009 to spare. One more runaway reading of 5,000 tokens could leave it `CHEAP_ONLY`; gate G1 allows for that.
Replayed with runaways (5,000 tokens, unusable, $0.0025) among the six second readings: one leaves 8 or 9 right, two leave 6 to 9; nobody is unread, and the total stays under $0.008.

**Prompts tried before** (thinking off unless said):

| Version | Result |
|---|---|
| Box sizes in the prompt, the model returns units | 5 of 8 plain notes wrong (20 gel pens became 240) |
| The same with a `working` field before the lines | The same 5 plain notes wrong; 3 of 8 worked-out notes right instead of 1 |
| `sold_as`, first wording | 18 of 33 right. `THINK`: 16 of 18 right, 2 cut off at 5,000 tokens |
| The same with a `working` field | 14 of 23 against 12 of 23 without it, for 55 % more output tokens. Not used: a better `FAST`, but one more field to explain, and it still misses most worked-out notes |
| `sold_as`, final wording | The tables above. Over the 11 notes `THINK` read with both wordings: 32,633 tokens, then 22,265. Q-02 went the other way: 1,898, then 4,591 |

Other agents' calls reached Ollama during one batch with the first wording, so its wall-clock times are not used. The final-wording batches show no gap between wall and model time.

## 13. Open questions, with recommended answers

1. **Is a budget in shadow dollars honest?** Recommended: yes, if the reports never print it without saying so and always show model
   seconds and billed dollars beside it (section 4).
2. **Should the second tier be told what was wrong with the first reading?** Recommended: no. "Your lines come to 64 units, the form says 62" lets
   a model adjust a number until the sum fits, and then the check proves nothing. Feedback loops are `reflection`'s subject.
3. **First come, first served in the second pass?** Recommended: yes. Serving the most valuable order first is one sort away, and is
   `planning`'s subject. One line in the README.

## 14. Left out on purpose

- **A learned router or scorer** (RouteLLM, FrugalGPT): needs labelled traffic; section 4 has the arithmetic.
- **A deadline, shorter context, cached answers:** section 4.
- **The price of a handover.** A person's minutes cost more than any call here, so `FAST_ONLY`'s low bill isn't the whole bill. The report
  shows the count; the README says it is unpriced.
- **Batch API** (half price on Claude for work that can wait) and Claude's effort levels: one line each in "Laptop vs production".
- **Free-text orders over HTTP.** The notes are fixtures. The README says that a real note is untrusted text: here the worst it can do is produce lines
  that must still match the form's totals, since the model has no tools.
- **Boxes and loose items of one product** ("5 boxes of gel pens and 35 loose ones"): one line per product and no box sizes in the prompt, so no
  reading can express it. The check fails and a person gets the order. A limit for the README.
- **Parallel calls, durable queue, Postgres, Temporal:** one GPU, and nothing has to survive a restart.
