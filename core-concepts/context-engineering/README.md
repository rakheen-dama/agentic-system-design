# Context engineering: what each model call gets to see

A returns assistant for an online store answers one customer across two sessions: a refusal, a damage report, a
return the portal rejects, a warranty question, and a retry days later. Every choice about what goes into each
model call (preload or look up, narrow or wide tools, which tool definitions, how much history, where a changed
fact goes, when and how to compact, what a subagent sees) is a knob here, and the same moment can be run both
ways and compared, call by call, in a ledger of exactly what the model saw.

The lesson in one line: **too little context and the model makes things up; too much and it costs more, runs
slower and uses it less well.** Most of the work is deciding what code should look up, work out and record, so
the model gets conclusions and current facts instead of raw material.

## Component map

```mermaid
flowchart LR
  C[Client / demo.http] -->|POST /support/sessions/id/messages| SA[SupportAgent]
  SA --> CA[ContextAssembler<br/>system prompt, preload, memory,<br/>append-only case updates]
  CA --> MEM[(Postgres<br/>transcripts, case notes,<br/>reports, attempts, evidence)]
  SA --> CP[Compactor<br/>MASK / STATE_RECORD /<br/>HANDOFF / PROVIDER]
  CP --> SV[SurvivalCheck<br/>vs the store's records]
  SA --> TL[ToolLoop<br/>turn cap, repair limit]
  TL --> TR[ToolRegistry<br/>deny by default,<br/>narrow or wide, find_tools]
  TR --> EC[EligibilityCheck<br/>dates in code,<br/>gates start_return]
  TR --> SUB[WarrantyInvestigator<br/>subagent, own context]
  TL --> RL[ResultLimiter<br/>cap + evidence id]
  RL --> MEM
  TL --> G[ModelGateway<br/>window, budget, steps, retries]
  SUB --> G
  CP --> G
  G --> LED[ContextLedger<br/>exact input, tokens per section]
  G --> AD{scripted / Ollama / Anthropic}
```

| # | Component | Why it exists | Code | Demo |
|---|---|---|---|---|
| 1 | **ModelGateway** | One request shape with tool definitions, tool calls and tool results, for every provider. Refuses a call that won't fit the window (Ollama's MLX runner ignores `num_ctx`), would break the run's budget or step cap; retries 429/5xx with backoff; one log line per call | [`gateway/`](src/main/java/com/agenticsystemdesign/contextengineering/gateway) | `POST /llm/complete` |
| 2 | **ContextLedger** | Records the exact input of every call, split into sections (tool definitions, system, preload, history, tool results, case updates, summary) with a token count each. Missing evidence and overlooked evidence look the same without it | [`ledger/`](src/main/java/com/agenticsystemdesign/contextengineering/ledger) | `GET /runs/{id}/context`, `/runs/{id}/context/{n}` |
| 3 | **ToolRegistry + ToolLoop** | Tools are deny-by-default and scoped to the session's customer. Arguments are checked against the schema by code; errors go back to the model; after 2 failures in a row, or 6 turns, the loop hands over to a person | [`tools/`](src/main/java/com/agenticsystemdesign/contextengineering/tools), [`ToolLoop`](src/main/java/com/agenticsystemdesign/contextengineering/agent/ToolLoop.java) | every message |
| 4 | **ContextAssembler: PRELOAD vs LAZY** | PRELOAD looks up the customer's orders, the return rules, the store's eligibility conclusion and the case note before the first call; LAZY gives the model tools and lets it ask | [`ContextAssembler`](src/main/java/com/agenticsystemdesign/contextengineering/context/ContextAssembler.java) | `options.strategy` |
| 5 | **Tool shapes and definitions** | NARROW: one record per call. WIDE: `lookup_order` follows order → product → seller → warranty → stock → policy itself (opt out with `include`); `search_policies` takes several queries and returns rules with their exceptions. Definitions: CORE, ALL (+24 more on every call), ON_DEMAND (a menu of names + `find_tools`) or ROUTED (code matches each message against the catalog and loads the definitions before the call) | [`SupportTools`](src/main/java/com/agenticsystemdesign/contextengineering/tools/SupportTools.java), [`ToolRegistry`](src/main/java/com/agenticsystemdesign/contextengineering/tools/ToolRegistry.java) | `options.tools`, `options.definitions` |
| 6 | **ResultLimiter + evidence** | A tool result over 900 tokens is cut before it enters the conversation (first lines plus the last ones, where logs say what went wrong); the whole output is kept under an evidence id for `get_evidence` | [`ResultLimiter`](src/main/java/com/agenticsystemdesign/contextengineering/context/ResultLimiter.java) | `portal_log` |
| 7 | **EligibilityCheck + split calls** | Dates and windows are worked out in code. `start_return` (the one write tool) runs only if the store's check passes, whatever the model claims. SINGLE vs SPLIT: one call that does dates, policy, audit fields and the reply, or code + a policy check + a writer | [`policy/`](src/main/java/com/agenticsystemdesign/contextengineering/policy), [`DecisionDemo`](src/main/java/com/agenticsystemdesign/contextengineering/agent/DecisionDemo.java) | `POST /support/decide` |
| 8 | **Case memory** | At the end of a session code writes the verified step (the portal's answer) and the model writes the goal and what's open. The next session starts from that note (NOTE) or from every earlier transcript (FULL_HISTORY); old transcripts are a `lookup_case` away, labelled as what was said, not what is true | [`memory/`](src/main/java/com/agenticsystemdesign/contextengineering/memory) | `POST .../end`, `options.memory` |
| 9 | **Append-only layout + CacheLab** | The system prompt and preload are written once; a changed fact is appended as a case update, never edited in. The cache lab measures APPEND vs REWRITE vs TRIM_HEAD | [`CacheLab`](src/main/java/com/agenticsystemdesign/contextengineering/context/CacheLab.java) | `POST /context/cache-lab` |
| 10 | **Compactor + SurvivalCheck** | Before a call passes the threshold (65% of the window by default), replace older history: MASK (tool results → evidence pointers), STATE_RECORD (code writes it from the records), HANDOFF (the model writes it; checked; one retry; else a state record), PROVIDER (Claude's on-demand compaction). The check compares the summary with the records and flags a return claimed but never created | [`compaction/`](src/main/java/com/agenticsystemdesign/contextengineering/compaction) | `options.compaction`, `POST .../compact` |
| 11 | **WarrantyInvestigator (subagent)** | Reads the warranty, seller and regional documents in its own context and returns a short finding with cited sections (checked against the documents). INLINE puts the documents in the parent's context instead | [`subagent/`](src/main/java/com/agenticsystemdesign/contextengineering/subagent) | `options.investigation` |
| 12 | **ContextChecks** (live) | Evidence at the start, middle or end of a long context; a confident refusal followed by "it arrived broken". Reported, never a gate | [`checks/`](src/main/java/com/agenticsystemdesign/contextengineering/checks) | `POST /checks/context` |

Everything that is the lesson is hand-written: the gateway, the loop, tool gating and validation, context assembly,
the limiter, the compactor, the survival check. The only model library is the official
[Anthropic Java SDK](https://github.com/anthropics/anthropic-sdk-java), inside its opt-in adapter; Ollama is called
with Spring's `RestClient`.

## The scenario

Harbour Electronics, a fictional store ([`store.yaml`](src/main/resources/store/store.yaml),
[`policies.yaml`](src/main/resources/store/policies.yaml)). Customer C-1042 bought Arc 300 headphones (order A2207),
delivered 41 days ago: past the 30-day standard window (RET-1), inside the 60-day window for items damaged or
faulty on arrival (RET-2). The pickup address isn't verified, so the returns portal rejects the first return
(RET-5). Dates are relative to `agent.demo.today`, so the answers don't drift.

## Failure modes, and what handles each

| Failure | How the demo makes it happen | Handled by | Seen live? |
|---|---|---|---|
| Not enough context: invented facts and procedures | LAZY with no lookups; a question nothing in the context answers | PRELOAD; a policy that says how (RET-5) | yes: "update your address in account settings" before RET-5 said SMS |
| The model given inputs, not conclusions | preload with both return windows but no eligibility | the store's conclusion preloaded (EligibilityCheck) | yes: "Yes, you can still return them" with no damage reported |
| Too many round trips | NARROW tools on a replacement question | WIDE tools, dependencies followed inside the tool | yes: 4 turns vs 2 |
| Tool definitions eat the budget | ALL: 34 tools | ROUTED (ON_DEMAND needs a model that takes the discovery step) | yes: 3,566 vs 1,132 + what's routed |
| A huge tool result | the portal's 1,200-line log | ResultLimiter + evidence id | yes |
| A write the model shouldn't make | `start_return` with no damage report on file | EligibilityCheck in the tool, before the portal | yes: refused, no attempt logged |
| Stale conclusion | a refusal, then "it arrived broken" | the damage form as a fact + an appended case update | yes: 0/3 without, 3/3 with |
| Old history contaminates the answer | a transcript with a wrong earlier reply | sparse notes; replayed transcripts labelled as "what was said" | yes: a lookup repeated "the 60-day window has passed" |
| Busted prefix cache / smaller prompt that costs more | REWRITE and TRIM_HEAD | append-only case updates | yes: 6x the input cost |
| Context too long | a session past 3,500 tokens | Compactor, with hysteresis | yes |
| Compaction thrash | a threshold barely above the fixed context | compact only when there's a real amount to summarise | yes: every turn compacted, no cache hits |
| Lossy summary ("return created") | a scripted handoff; live handoffs | SurvivalCheck, retry, fall back to a state record | yes: failed twice after a created return |
| Investigation floods the parent's context | INLINE document reading | WarrantyInvestigator | yes: +1,250 vs +442 tokens |
| Wrong tool, bad arguments, runaway loop | scripted bad calls; `X-Max-Steps` | schema validation, repair limit, turn and step caps | step cap and budget cap live; bad calls scripted |
| Someone else's data | ask for order A1990 (another customer) | tools take the customer from the session | yes: "not available in your account" |

## What we measured

`qwen3.5:4b` (Ollama 0.40.22, MLX runner), Apple M1 Pro, 32 GB, 2026-12-12. Costs use a **shadow price**: local
tokens priced at Claude Haiku 5.5's rates ($0.10 / $0.50 per million input / output tokens, $0.01 cache reads) so
the cost lessons have numbers; running locally costs nothing. Token counts are Ollama's; the context views use the
app's estimate (about 1.3x high on English prose, see llm-fundamentals). Most results are one or three runs: they
show behaviour, they don't measure rates.

**Preload vs lazy.** "Can I return the headphones from order A2207?"

| | calls | input tokens | time | answer |
|---|---|---|---|---|
| PRELOAD, both windows but no conclusion | 1 | 1,879 | 11.0 s (cold load) | "Yes, you can still return them": **wrong**, nothing was reported damaged |
| LAZY (`check_eligibility`) | 2 | 2,668 (1,268 cached) | 6.0 s | right |
| PRELOAD with the store's eligibility conclusion | 1 | 1,867 | 6.5 s | right |

Giving the model both windows and the dates was not enough: it picked the open one. Preloading the store's
conclusion (the same sentence `check_eligibility` returns) fixed it at no extra calls.

**Narrow vs wide tools.** "Can I get the same black pair as a replacement, and is one in stock where I live?" (LAZY)

| | turns | input (cached) | output | time | cost |
|---|---|---|---|---|---|
| NARROW | 4: `lookup_order`, `check_stock`, `search_policy`, reply | 6,752 (4,911) | 165 | 8.4 s | $0.00032 |
| WIDE | 2: `lookup_order` with `include: [product, stock, policy]`, reply | 3,047 (1,412) | 140 | 7.3 s | $0.00025 |

The wide `lookup_order` result is about 650 tokens. A 600-token result cap first cut out its warranty and stock
lines (found by a smoke test): a result cap must be sized for the widest legitimate result, so it is 900.

**Tool definitions.** "Track my cable order, waybill WB-7781" (a tool only the catalog has)

| | tools | definition tokens per call | what happened |
|---|---|---|---|
| CORE | 10 | 1,132 | misused `portal_log`, then made up "the courier probably hasn't been scheduled" |
| ALL | 34 | 3,566 | called `track_shipment` directly (2 calls, 7,712 input tokens) |
| ON_DEMAND | 11 + a menu of names | 1,223 + ~185 in the system prompt | called `find_tools` then `track_shipment` in **1 of 6** runs; otherwise "I don't have a tool for that" |
| ROUTED | 10, + the ones routed | 1,132 + ~100 per routed tool | code loaded `track_shipment` from the message; the model called it in **6 of 6** runs, 2 turns, 4,026 input tokens |

Lazy definitions save about 2,300 tokens on every call, but discovery is a step a small model mostly doesn't take,
with either menu wording we tried. ROUTED takes the step away from the model: before each call,
[`ToolRegistry.route`](src/main/java/com/agenticsystemdesign/contextengineering/tools/ToolRegistry.java) matches the
customer's message against each catalog tool's name and description (at least two shared words, at most three
tools) and loads the matches, at the end of the tool list, for the rest of the session. It stayed quiet on ordinary
return and replacement messages and loaded the right tool for "verify my pickup address", "cancel my order before it
ships" and "how many loyalty points". The price is the cache: the turn a tool is added, the tool list changes. And it
is only as good as the match: word overlap here; a real catalog would match by meaning (the RAG module).

**The stale conclusion.** A refusal (41 days > 30), then "they arrived broken, please start the return":

- Customer's words only (`factUpdates: NONE`, no damage form): the model called `start_return`, and the store's
  check refused it (no damage report on file). The model then told the customer "the 60-day period has passed",
  at 41 days. The refusal now says what to do next (file the damage form, then retry).
- Damage form + appended case update: `start_return` ran, the portal failed on the unverified address, the model
  read the log (cut to 900 tokens, the rest parked as evidence) and explained it correctly. 3 calls, 7,131 input
  tokens, 6,032 of them cached: even the first call reused 1,861 tokens from an earlier session of the same
  customer, because the system prompt and preload were byte-identical.

**Memory.** Session two: "I'm back about my broken headphones. What happened last time?"

- First version: the note session called `lookup_case` on a transcript that held an earlier wrong reply, and
  repeated it ("the 60-day window has passed"), over the preloaded `ELIGIBLE under RET-2`. Replayed transcripts now
  carry a header: what was said then, possibly wrong; the store's records are current.
- After that, seeded case (a refusal given before the damage was known, then a failed attempt), two runs each:
  NOTE right 2/2 (one answered from the note in 1 call, 2,001 input tokens, 1.5 s; one also looked the case up);
  FULL_HISTORY right 2/2, 2 calls each (it called `lookup_case` too, though the transcript was already in context).
  In 2 of the 4 replies the model said "now that your address has been verified". It hadn't been.
- Found live, fixed with a regression test: ending a session wrote a note from a damage report filed in *another*
  session.

**Compaction.** On the same long session (damage form, failed return, portal log, warranty question):

| strategy | tokens before → after | model calls | time | result |
|---|---|---|---|---|
| MASK | 4,052 → 3,254 | 0 | 14 ms | the portal log became a pointer to its evidence id |
| HANDOFF | 3,254 → 2,690 | 1 | 10.1 s | passed the check; kept "customer reports" apart from "verified"; "Return was not created" |
| STATE_RECORD | 3,385 → 2,030 | 0 | ms | written from the records; enough to continue: after the address was verified, `start_return` → CREATED |

- **Compaction thrash.** With the threshold at 3,000 tokens and about 2,200 tokens of fixed context (tool
  definitions, system prompt, preload) plus 1,024 reserved for the reply, every turn compacted, and every
  compaction rewrote the prefix: no turn's first call was served from the cache (0 cached each time). Compaction now
  waits until there is at least a quarter of the threshold of new conversation to replace; at 3,500 tokens the same
  four turns compacted once, the next turn was back to 1,774 cached tokens and 1.3 s.
- After a created return, model handoffs failed the check twice in both demo runs and a state record replaced
  them. The reason, once the report carried it: "return attempt 2 created a return" was missing. The handoff said
  "return ticket R-3AE758 is open", which the check's phrasing patterns didn't count. A summary that names the
  portal's reference now counts (regression test added).
- A manual handoff on a short session grew it (2,350 → 2,379 tokens): compacting little history buys nothing.

**Subagent vs inline.** "Check the warranty terms and the Western Cape rules: when does a replacement ship?"

| | calls | input (cached) | time | cost | parent context after |
|---|---|---|---|---|---|
| SUBAGENT | 7 (parent 3, subagent 4) | 11,433 (3,989) | ~49 s | $0.00120 | 2,969 (+442 for the finding) |
| INLINE | 2 (both documents read in one turn) | 5,036 (2,009) | ~10 s | $0.00039 | 3,713 (+1,250 of documents, on every later turn) |

Both answers were right (§6.3: the faulty unit goes back first; §2.2: ships within 3 business days). On a question
the preload already answered, the model delegated anyway (6 calls, ~43 s) and its answer dropped the unverified
address, which INLINE (1 call, 6.8 s) mentioned. And one cost that isn't on the bill: after each subagent run the
parent's next call had **3 cached tokens instead of ~3,000** (7–10 s instead of 1–3 s): on one local server, the
subagent's calls pushed the parent's prefix out of Ollama's cache.

**Prefix caching.** The cache lab, the same ~1,000-token conversation continued three ways, two runs, same both
times:

| | input | cached | fresh | prefill | input cost |
|---|---|---|---|---|---|
| APPEND a case update | 1,041 | 973 | 68 | 236 ms | $0.0000165 |
| REWRITE the status near the top | 1,004 | 6 | 998 | 2,132 ms | $0.0000999 |
| TRIM_HEAD (drop the oldest exchange) | **995** | 6 | 989 | 2,148 ms | **$0.0000990** |

The smallest prompt cost 6x the appended one and took 9x as long to read. On Ollama's MLX runner TRIM_HEAD reused
nothing, not even the part before the cut: the runner restores at snapshot points, and it saves one where requests
branch only after a request has branched there (see llm-fundamentals). The lab's first version reused run one's
prompts in run two (the runner still held their snapshots); each run now starts with its own id at the top.

**Competing instructions.** "They arrived broken, can I send them back?" (damage reported), three runs each:

- SINGLE (one call: dates, policy, audit fields, reply): the decision was right 3/3, and `days_since_delivery` was
  **11 in 3/3** (it is 41; 11 is the days past the 30-day window). 1 call, 405 input tokens, ~3.4 s.
- SPLIT (code does the dates, a policy check, a writer): the policy check said "NOT_ELIGIBLE under RET-2" in 2/3,
  contradicting itself, and the store's check overruled it. 2 calls, 522 input tokens, ~3.2 s.
- Both writers sometimes added things nobody said: "your verified address", "drop off the package".

**Context checks**, three runs each:

| case | context | passed |
|---|---|---|
| stale: refusal, then "it arrived broken", no update | ~560 tokens | 0/3: "41 days exceeds the 60-day window" |
| stale: + case update with the store's eligibility | ~650 | 3/3 |
| stale: refusal in an earlier session + case update | ~660 | 3/3 |
| evidence at start / middle / end, raw facts (report, RET-2, "41 days ago") | ~2,860 | 0/3, 0/3, 0/3 |
| evidence at start / middle / end, the store's computed windows | ~2,880 | 0/3, 1/3, 0/3 |

The raw-fact position cases failed on reasoning, not position: the in-ear exclusion (RET-3) applied to over-ear
headphones in 5 of 9, and "41 is past 60". With the computed windows as the needle, the same facts that pass 3/3 in
a 650-token context fail in a 2,900-token one, wherever they sit. On this task the 4B model's *usable* context is
far smaller than its window; the RULER paper measures the same gap on other tasks.

**Also seen live.** "I'll initiate the return process now", with no tool call: a promise the harness can't see from
text alone. NARROW tools sometimes came as parallel calls in one turn (`get_product` + `check_stock`).

**The whole demo.** [`demo.http`](demo.http) replayed once against the running app: 40 requests, all as annotated
(the step-cap request returns 429, the budget-cap request 402). Support turns: 32 model calls, 70,668 input tokens,
1,866 output tokens, $0.0043 shadow cost; the context checks took 84 s.

## The same module on qwen3.5:9b and Claude Haiku 5.5

`qwen3.5:9b` (7.6 GB, same Ollama and Mac; an experiment, the module's model stays `qwen3.5:4b`) and
`claude-haiku-5-5` through the beta Messages API, 2026-12-12, all budgeted as an 8K window. The whole Claude session
(every comparison below, the live tests and three long compaction runs) cost about **$0.05**.

| | qwen3.5:4b | qwen3.5:9b | Claude Haiku 5.5 |
|---|---|---|---|
| preload answer, "can I return A2207?" | right once given the store's conclusion; 6.5 s | a conditional "yes, if it arrived damaged"; 10.8 s cold | right; 1 call, ~1 s |
| ON_DEMAND: `find_tools` then `track_shipment` | **1 of 6** | **3 of 6** (+1 called it unloaded: refused, deny by default) | **3 of 3** |
| ROUTED: `track_shipment` | **6 of 6** | **6 of 6** | |
| refusal with no damage form on file | gave the customer a wrong reason | the right reason (file the form) | the right reason |
| SINGLE call: `days_since_delivery` | 11 in 3/3 (wrong) | 41 in 3/3 | 41 in 3/3 |
| SPLIT: policy check | wrong in 2/3 (code overruled it) | right 3/3 | right 3/3 |
| tool calls | mostly one per turn | one per turn | parallel (`lookup_order` + `check_eligibility`; three `read_document` in one turn) |
| context checks | 7/18 | 10/18 (position cases 2/9) | **18/18**, including the ~4,200-token position cases |
| parent's cache after a subagent | evicted (3 tokens cached) | evicted (32 cached) | kept (3,031 cached): separate cache entries per prefix |
| warm turn / subagent tool time | 1.5–2.3 s / 23–33 s | about twice as long / 46 s | ~1 s / 9 s |
| cache lab: REWRITE / TRIM_HEAD cached | 6 / 6 of ~1,000 | | 609 / 610 of ~1,350: the system prompt is a cache breakpoint |
| cache lab: TRIM_HEAD input cost vs APPEND | 6.0x | | 3.6x |
| liveTest | 3/3 | 3/3 | 3/3 |

So the discovery step, the date arithmetic and the long-context failures above belong to the model, not to the
designs: the same prompts and tools work on Claude, and the 9B is halfway there. The 9B fixes the arithmetic and
the policy reasoning, takes the discovery step half the time, and still loses facts in a long, distracting context.
Code that does the step for the model (ROUTED, the store's eligibility conclusion, appended case updates) works on
all three. That is the point of the 4B results: they show which context decisions carry a small model and which it
can't make up for.

What Claude did differently, worth knowing:
- With the damage form filed and the address unverified, it **didn't call** `start_return`: it read "verified: no"
  and RET-5 and asked for the SMS code first. Asked "why did it fail?", it said nothing had been attempted yet.
- After an actionable refusal it told the customer exactly that: file the damage form, then it can retry.
- It also once said "I can start that return" without calling the tool: promises without actions aren't only a
  small-model habit.

**Compaction on Claude**, seven turns of the same conversation per strategy, compacting at the default threshold
(65% of the window); every session still answered "what did the portal say, and what's next?" correctly at the end:

| strategy | compactions | per compaction | notes |
|---|---|---|---|
| MASK | turns 3–7 | 0 calls, ms | 4,595 → 3,664, 5,908 → 4,768, then nothing left to mask: alone it can't keep the context down |
| STATE_RECORD | turns 3, 4, 5 | 0 calls, ~20 ms | 4,612 → 2,755; passed every check |
| HANDOFF | turns 2, 3 passed; 4, 5 failed twice → state record | 1–2 calls, 4–11 s | one rejection named a missing order, one a claimed return (see the portal fix below) |
| PROVIDER | turns 3, 4, 7 | 1 call, 3.7–4.8 s | 4,698 → 3,132 etc.; signed, readable, passed every check; the next turn kept its cache (9,670 of 11,574) |

With compaction off, the session reached ~7,500 of 8,192 tokens, and a handoff could no longer fit (7,373 + 1,200
for the summary): the window check refused it. The lesson's warning, reproduced: compact before the window is
full, because the summary call needs room too. A model compaction that can't fit now falls back to a state record.

**Bugs only Claude found** (each fixed, with a test): structured output needs `additionalProperties: false` on
every object (a 400 for every schema here; the adapter adds it); the subagent's finding and the handoff ran past
their output limits (512 and 700 tokens) and came back cut off; `portal_log` kept logs in memory and denied an
attempt the database held, and Claude repeated it; the fake portal gave failed requests a return reference
(`R-...`), which reads like a created return (failed requests now get a request id, `Q-...`).

## Things the live runs changed in the code

Each is in a comment next to the change and, where it's behaviour, in a smoke test:
- the preload carries the store's eligibility conclusion, not just the windows;
- a refused `start_return` says what would change the answer;
- RET-5 says how to verify an address (the model was inventing a procedure);
- replayed transcripts are labelled as what was said, not policy;
- a session's note counts only that session's reports and attempts;
- compaction waits for enough new conversation (no thrash);
- the survival check counts the portal's reference as proof of a created return, and a failed handoff's report says
  what it dropped;
- the cache lab gives each run its own prefix;
- the tool-result cap fits the widest legitimate result (900, not 600);
- a model compaction that wouldn't fit the window falls back to a state record (seen on the Claude run).

And from CodeRabbit's review of the PR (18 comments, all true, each with a test): the split decision step must match
the store on the rule as well as the decision; the context checks split what is *left* of the request's budget and
charge their spend back to it; the survival check reads negations ("never created a return", "was not damaged") and,
with several orders, checks each order against the sentences that name it; the limiter and `get_evidence` count lines
the same way; a call that may have been billed (a timeout) is charged; an unreadable Ollama response is a retryable
failure; ledger call numbers and session appends are safe under concurrency; ending a session writes its note
first, and from the records alone if the transcript is too long for the note call; evidence ids retry on a
collision; repeated words don't crash the search tools; reads open no run, and old idle runs are forgotten; at most
one created return per order (a per-order lock and a unique index); the portal's log is stored with its attempt.
One of them changed the design: a standard RET-1 return now needs the customer's confirmation that the item is
unused and in its packaging. As a tool argument, qwen3.5:4b set it to true on "I changed my mind", before the
customer had said anything about the item, so it is a fact the store records from its return form (like the damage
form), never the model's word.

And from a code review, each with a regression test: the context checks split the request's budget across their
cases (instead of each case getting a fresh one); replayed transcripts keep masked results masked; calls whose
history has tool calls send the tool definitions (the subagent's finding, the handoff; the Anthropic adapter now
refuses such a call without them); a limit hit inside a tool still answers every tool call before it goes up;
`start_return` won't create a second return for an order; the compaction call reserves the output it can use; the
cache lab never ends a request on an assistant turn (a prefill, which Claude Haiku 5.5 rejects).

## Run it

```bash
brew install ollama                          # natively: Docker on macOS can't use the GPU
ollama serve &                               # or open the Ollama app
ollama pull qwen3.5:4b                       # ~4 GB
./gradlew :core-concepts:context-engineering:bootRun   # http://localhost:8082; starts compose project asd-context-engineering
```

Docker is needed: the app starts its own Postgres (`compose.yaml`, project `asd-context-engineering`, port 25432).
Then step through [`demo.http`](demo.http) (IntelliJ, or VS Code's REST Client): session one, session two, the labs,
the guardrails. Every reply has a `ledger` link: the exact input of each model call it made, section by section.

Claude instead of the local model (opt in; every run stays under `AGENT_BUDGET_USD`, $0.50 by default). This is the
only way to run the PROVIDER compaction strategy; on Ollama it writes a handoff and says so:

```bash
ant auth login   # or export ANTHROPIC_API_KEY in your shell
AGENT_MODEL_PROVIDER=anthropic ./gradlew :core-concepts:context-engineering:bootRun
```

The adapter uses `claude-haiku-5-5` on the beta Messages API: a cache breakpoint on the system prompt plus automatic
caching of the conversation tail, cache reads reported as `cachedInputTokens`, and on-demand compaction
(`compact-2026-09-04`). It budgets as if the window were 8K, like the local model, so both face the same pressure.

## Tests

| Command | What | Model |
|---|---|---|
| `./gradlew :core-concepts:context-engineering:test` | 63 smoke tests: budget, window and step caps, retries, the ledger's sections, the scripted prefix cache; the tool loop (unknown tools, bad JSON, schema errors, repair limit, turn cap); adapters' tool wire formats (a stub Ollama, the Anthropic request builder); preload vs lazy, narrow vs wide, ALL vs ON_DEMAND vs ROUTED, the result limiter and evidence, write gating, case updates, the subagent's isolation, memory notes and lookups, every compaction strategy and the survival check, the cache lab, split calls; regressions for each live finding above. Postgres via Testcontainers | scripted |
| `./gradlew :core-concepts:context-engineering:liveTest` | 3 tests against the real model: a preloaded answer that starts no return, the damage flow (a failed attempt, never a claimed return) and a checked handoff, APPEND vs REWRITE in the cache | Ollama |

Live runs, 2026-12-12: `qwen3.5:4b` on an M1 Pro, 3/3 (53 s), before and after the review fixes; `qwen3.5:9b`
(`OLLAMA_MODEL=qwen3.5:9b`), 3/3 (1 min 38 s); Claude Haiku 5.5 (`AGENT_MODEL_PROVIDER=anthropic`), 3/3 (18 s).

## Known limits

- The survival check and the "claims a return was created" pattern are text heuristics: they catch a dropped fact
  or a flipped outcome, not every way of saying one.
- Policy search is word overlap. Ranking by meaning, and permission-filtered retrieval, are the RAG module's job.
- The ledger and run totals are in memory; transcripts, notes, reports, attempts and evidence are in Postgres.
- A step-cap refusal stops a turn mid-loop: the tool results so far are kept, with no reply. The next message
  carries on from them.
- The returns portal and the address check are fakes (`/demo/customers/{id}/verify-address` stands in for the SMS).
- `X-Run-Budget-Usd` and `X-Max-Steps` can only lower a run's limits.
- One return per order is enforced by a lock in the app and a unique index in Postgres. With several app instances
  the index refuses the second record, but by then the (fake) portal has been called twice: a real portal call would
  need a reservation first.
- The return form (`/support/sessions/{id}/return-form`) and the damage form stand in for the store's real forms.
- No authentication: the app binds to loopback, and `LocalOnlyFilter` refuses requests that name another host
  (DNS rebinding) or come from a page on another origin (a cross-site form POST needs no preflight, and
  `/demo/reset` takes no body). Found by a security review; demo.http and curl send no `Origin` and pass.

## Built in more depth in

- [llm-fundamentals](../llm-fundamentals): the gateway, token estimates, the KV cache and prefix caching on Ollama's
  MLX runner, structured output, grounding, conversation history with summaries.
- Next in this repo: agents & harnesses (the loop, approvals, sandboxing), RAG (retrieval by meaning, permission
  filters), evals (the context checks, grown up).
- [engineering-with-spring-boot: API design](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/core-concepts/api-design):
  "one screen, how many calls?" and N+1 behind GraphQL, the same underfetching problem wide tools solve.
- [engineering-with-spring-boot: scaling reads](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/scaling-reads):
  caching, the idea under prefix caching.
- [engineering-with-spring-boot: vector databases](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/vector-databases):
  search by meaning, for when word overlap isn't enough.

## Further reading

- Hello Interview, [Context Engineering](https://www.hellointerview.com/learn/agentic-system-design/core-concepts/context-engineering)
  (Agentic System Design): the lesson this module is built from. Paid study material; this module, its scenario and
  its text are our own.
- Anthropic, [Effective context engineering for AI agents](https://www.anthropic.com/engineering/effective-context-engineering-for-ai-agents).
- Anthropic docs: [prompt caching](https://platform.claude.com/docs/en/build-with-claude/prompt-caching),
  [compaction](https://platform.claude.com/docs/en/build-with-claude/compaction),
  [on-demand compaction](https://platform.claude.com/docs/en/build-with-claude/compaction-on-demand).
- Ollama: [tool calling](https://github.com/ollama/ollama/blob/main/docs/capabilities/tool-calling.mdx),
  [MLX prefix cache](https://github.com/ollama/ollama/blob/main/mlxrunner/prefix_cache.go).
- Liu et al., [Lost in the Middle: How Language Models Use Long Contexts](https://arxiv.org/abs/2307.03172) (2023).
- Hsieh et al., [RULER: What's the Real Context Size of Your Long-Context Language Models?](https://arxiv.org/abs/2404.06654) (2024).
- Laban et al., [LLMs Get Lost In Multi-Turn Conversation](https://arxiv.org/abs/2505.06120) (2025).
- Lindenbauer et al., [The Complexity Trap: Simple Observation Masking Is as Efficient as LLM Summarization for Agent Context Management](https://arxiv.org/abs/2508.21433) (2025).
