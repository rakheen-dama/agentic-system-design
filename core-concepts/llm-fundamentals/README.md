# LLM fundamentals: one refund request, component by component

A support agent answers refund questions from a store's policy. This module follows one request through every
component it needs: what goes into the context window, how the reply becomes something code can check, and
where the time and money go. Everything is runnable on a laptop against a local model.

The theme of the repo, in small: **the model is one box in a distributed system.** The boxes around it (a gateway
with retries and a budget, a context budget, a schema, a grounding check, a history manager) do most of the work
of making it dependable.

## Component map

```mermaid
flowchart LR
  C[Client / demo.http] -->|POST /refunds/ask| A[RefundAgent]
  A --> PS[PolicyStore<br/>versioned, by order date]
  A --> HM[HistoryManager<br/>window + summary + recall]
  HM --> CS[(ConversationStore)]
  A --> PA[PromptAssembler<br/>stable prefix first]
  PA --> CB[ContextBudget<br/>input + reply ≤ window]
  CB --> SC[StructuredCall<br/>schema → parse → validate → check → retry]
  SC --> G[ModelGateway]
  HM -->|summary| G
  G --> RB[RunBudget + PriceTable<br/>$ cap, step cap, before sending]
  G --> AD{adapter}
  AD --> S[scripted]
  AD --> O[Ollama /api/chat]
  AD --> AN[Anthropic SDK]
  SC --> GC[GroundingCheck<br/>cited clause + quote exist]
  GC -->|answer or ESCALATE| A
  A -->|JSON or SSE + RequestTrace| C
```

Each component exists because the model can't do its job:

| # | Component | Why it exists | Code | Demo |
|---|---|---|---|---|
| 1 | **ModelGateway** | One request/response shape for every provider; retries with backoff on 429/5xx (never on 4xx); one log line per call with tokens, cost and timings, never the prompt | [`gateway/`](src/main/java/com/agenticsystemdesign/llmfundamentals/gateway) | `POST /llm/complete` |
| 2 | **RunBudget + PriceTable** | A dollar cap and a call cap per run, checked *before* a call is sent against its worst case (full output limit) | [`budget/`](src/main/java/com/agenticsystemdesign/llmfundamentals/budget) | `X-Run-Budget-Usd`, `X-Max-Steps`, `GET /runs/{id}` |
| 3 | **Tokens + ContextBudget + KV cache** | The model's own token count; prompt plus reply room must fit the window; the memory a conversation holds on the server | [`tokens/`](src/main/java/com/agenticsystemdesign/llmfundamentals/tokens) | `POST /llm/tokens`, `GET /llm/kv-cache` |
| 4 | **Sampler + SamplingLab** | Next-token prediction made visible: the model's real top-k distribution, redrawn by a hand-written sampler at several temperatures | [`sampling/`](src/main/java/com/agenticsystemdesign/llmfundamentals/sampling) | `POST /llm/next-token`, `POST /llm/repeat` |
| 5 | **Reasoning control** | `think` on or off per call; reasoning kept apart from the answer and counted separately; `REASONING_TRUNCATED` when it eats the whole output limit | [`ModelResponse`](src/main/java/com/agenticsystemdesign/llmfundamentals/gateway/ModelResponse.java) | `POST /llm/complete`, `POST /llm/stream` |
| 6 | **StructuredCall** | Schema (constrained decoding), strict parse into a record, Bean Validation, a semantic check, and a bounded retry that shows the model its errors | [`structured/`](src/main/java/com/agenticsystemdesign/llmfundamentals/structured) | `POST /llm/extract-place` |
| 7 | **PolicyStore + PromptAssembler** | The *application* picks the policy version (by order date and category). Stable text first and per-request text last, so a provider can reuse the prefix. Field order: evidence before decision | [`policy/`](src/main/java/com/agenticsystemdesign/llmfundamentals/policy) | `GET /policies/applicable`, `POST /llm/prefix-cache` |
| 8 | **GroundingCheck** | The cited clause must exist in the version that governs the order, and the quote must be in it; otherwise escalate | [`grounding/`](src/main/java/com/agenticsystemdesign/llmfundamentals/grounding) | `POST /refunds/ask` |
| 9 | **HistoryManager + ConversationStore** | Full transcript outside the prompt; recent turns plus a summary (refreshed in batches, in chunks that fit) plus one recalled turn inside it | [`conversation/`](src/main/java/com/agenticsystemdesign/llmfundamentals/conversation) | `POST /conversations/{id}/seed`, `GET .../stats` |
| 10 | **RefundAgent + RequestTrace** | The request path in order, and where each request spent its time: lookup, history, prefill, first answer token, decode | [`agent/`](src/main/java/com/agenticsystemdesign/llmfundamentals/agent) | `POST /refunds/ask`, `/refunds/ask/stream` |
| 11 | **LanguageCheck** | The same hard cases in English and Spanish, scored per language and per rule: one accuracy number hides a language that misses one rule | [`checks/`](src/main/java/com/agenticsystemdesign/llmfundamentals/checks) | `POST /checks/language` |

Everything that *is* the lesson is hand-written: the gateway, the sampler, the context budget, the history
manager, the grounding check. The only model library is the official
[Anthropic Java SDK](https://github.com/anthropics/anthropic-sdk-java), inside its opt-in adapter; Ollama is
called with Spring's `RestClient`.

## Failure modes, and what handles each

Each one is a request in [`demo.http`](demo.http). Most were seen live with `qwen3.5:4b`; the rest are forced
with the scripted model in the smoke tests.

| Failure | How the demo makes it happen | Handled by | Seen live? |
|---|---|---|---|
| Hallucinated policy | `scope: NONE` sends no policy | GroundingCheck; the reply says nothing backs it | yes: invented "CL-001", a "standard return window" |
| Decision steering the reply | `fieldOrder: DECISION_FIRST` | PromptAssembler + schema: evidence first, decision last | yes: approved a return 72 days after delivery against a 45-day window |
| Grounded but wrong | same: a real clause and a real quote, wrong decision | evidence-first ordering; the language check measures it | yes (see results) |
| Superseded policy | `scope: ALL_VERSIONS` | PolicyStore picks the version; GroundingCheck names a superseded citation | wrong decision with both versions sent (decision first); scripted for the v1 citation |
| No policy applies | a gift-card order | RefundAgent escalates with **no model call** | yes |
| Malformed JSON | `mode: PROMPT_ONLY` | schema (constrained decoding) + strict parse + retry | yes: ```json fences around the object |
| Valid JSON, wrong meaning | "Paris, Germany"; "somewhere warm" | semantic check + retry | yes: `{Paris, Germany}` fixed on retry; `{"city":"Unknown"}` rejected |
| Reasoning eats the output limit | `think: true`, `maxOutputTokens: 400` | `REASONING_TRUNCATED`; StructuredCall retries with thinking off | yes: 400 of 400 tokens reasoning, empty answer |
| Context overflow | 200 turns, full history | ContextBudget refuses (413) | yes, and Ollama's MLX runner would **not** have stopped it |
| Summary request too large | 194 turns summarised at once | HistoryManager summarises in chunks that fit half the window | yes: one ~10K-token request against an 8K window, before the fix |
| Busted prompt cache | `cacheBuster` / `bust=true`: a timestamp at the top | PromptAssembler layout | yes |
| Runaway cost / calls | `X-Run-Budget-Usd`, `X-Max-Steps` | RunBudget refuses before sending (402 / 429) | yes |
| Rate limit, server error | scripted 429/503 | gateway backoff (≥ Retry-After), gives up after 3 attempts | scripted |

## What we measured

`qwen3.5:4b` (nvfp4, Ollama 0.40.22, MLX runner), Apple M1 Pro, 32 GB, 2026-12-12. Costs use a **shadow price**:
local tokens priced at Claude Haiku 5.5's rates ($0.10 / $0.50 per million input / output tokens, $0.01 cache
reads) so the cost lessons have numbers; running locally costs nothing.

**Tokens.** The same text costs a different number of tokens on each model. Each model's own count
(Claude's net of `count_tokens`' ~8-token request wrapper):

| text | qwen3.5:4b | Claude Haiku 5.5 |
|---|---|---|
| the handbook (4,471 characters) | 942 (4.7 chars/token) | 1,361 (3.3) |
| refund policy v2, English | 91 (4.8) | ~131 (3.4) |
| a Spanish question | 25 (3.5) | ~89 for a longer one (2.3) |
| order facts: ids, dates, amounts | 66 (2.0) | ~60 (2.2) |
| digits and dates (310 characters) | 310 (1.0: one token per digit) | |
| emoji (200 characters) | 381 (0.5) | |
| Chinese (136 characters) | 92 (1.5) | |

So the estimate used before a call (`TokenEstimator`) counts by kind of text: runs of letters at the model's
own letters-per-token ratio (4.0 for qwen3.5:4b, 2.5 for Claude), every digit and punctuation mark as a token,
and non-ASCII text by its UTF-8 bytes. On every text above it is at or over the real count, and about 1.3x over
on English prose. The first version used one ratio (3.5) for everything: it undercounted Claude by up to 60%
and digit-heavy text by 3.5x (found by running on Claude, and by CodeRabbit's review).

**Next token.** "The capital of France is" → "Paris" at 98.8%. "My favourite city to visit in Europe is" →
"Paris" 43.5%, then *pieces of words*: "Pr" 9.7%, "Vi" 8.6%, "Ven" 6.7% (Prague, Vienna, Venice). Redrawn 1,000
times by the hand-written sampler, Paris comes out 1,000 times at T=0, 729 at 0.7, 561 at 1.0 and 404 at 1.5.
Eight runs at temperature 0 gave the same text and the same log probability; at temperature 1, seven different
continuations. An early probe saw the top token's log probability differ slightly between a cold and a warm
call at temperature 0: small serving differences can move the scores.

**KV cache.** Qwen2.5-32B (64 layers, 8 KV heads × 128, bf16): 256 KiB per token, so 537 MB at 2,048 tokens and
8.6 GB at 32,768, the lesson's table. `qwen3.5:4b` is hybrid: only 8 of its 32 layers use full attention (the
rest use linear attention, whose state doesn't grow), so 32 KiB per token: 268 MB for an 8K conversation.

**Reasoning.** The same date question ("delivered 2026-11-02, today 2026-12-12, 45-day window"):

| | output tokens | reasoning | first answer token | total | cost |
|---|---|---|---|---|---|
| thinking off | 26 | 0 | 0.3 s | 1.0 s | $0.00002 |
| thinking on | 990 | 979 | 24.2 s | 24.5 s | $0.00050 |
| thinking on, again | 1,990 | 1,974 | 49.7 s | 50.2 s | $0.00100 |

How long the model thinks varies from run to run (this request leaves temperature at the model's default).
With thinking off the answer was right ("yes") and its reason was nonsense ("39 days remain since their 45-day
window expired on December 1"). That is why the agent never asks the model to do date arithmetic: `Order.facts`
states "40 days before today".

**Field order decides the decision.** The model writes left to right, and what it has written steers what comes
next. With the decision as the schema's first field, it decided before reading the facts:

| A1004: delivered 72 days ago, 45-day window | decision | thinking | first answer token | cost |
|---|---|---|---|---|
| decision first | **APPROVE** (wrong, grounded quote) | off | 1.2 s | $0.00009 |
| decision first | DENY | on (2,281 reasoning tokens) | 55.8 s | $0.00123 |
| evidence first: clause, quote, answer, decision | DENY | off | 1.1 s | $0.00009 |

The language check, three repeats of six cases (temperature 0, so repeats are close to identical: treat this as
one sample per case):

| | EN | ES | ES / past window |
|---|---|---|---|
| decision first | 9/9 | 6/9 | **0/3** |
| evidence first | 9/9 | 9/9 | 3/3 |

83% overall for decision-first hides a rule that fails every time in Spanish, which is the lesson's point about
scoring per language and per rule.

**Structured output.** Without a schema, the model wrapped its JSON in ```json fences for a French message and
for a message with no place in it; with the schema, every reply parsed. The schema can't stop
`{"city": "Paris", "country": "Germany"}` (the user said it) or `{"city": "Unknown"}` (strings are required);
the semantic check rejects both, and one retry fixed Paris.

**Latency: what you send is what you wait for.** A refund question with the whole handbook in the prompt: 1,508
input tokens, 3.1 s prefill, 6.1 s total. Only the policy that applies: 455 tokens, 1.0 s prefill, 3.5 s total.
Same decision, same clause.

**Prompt caching.** Four calls over the same ~1,230-token prefix (handbook + instructions):

| | new question | new question | new question | turn appended |
|---|---|---|---|---|
| cold prefix: cached / prefill | 0 / 2,693 ms | 0 / 2,582 ms | 1,211 / 91 ms | 1,225 / 163 ms |
| warm prefix | 1,211 / 104 ms | 1,227 / 163 ms | 1,225 / 31 ms | 1,256 / 32 ms |
| timestamp at the top | 0 / 2,595 ms | 3 / 3,193 ms | 22 / 2,561 ms | 22 / 2,594 ms |

A cached call cost about a seventh of an uncached one at the shadow price. Why the second cold question misses:
Ollama's MLX runner restores cached state from snapshots and saves a snapshot where requests branch only the
first time a request branches there
([`mlxrunner/prefix_cache.go`](https://github.com/ollama/ollama/blob/main/mlxrunner/prefix_cache.go); its log
shows `cache miss … matched=959 cached=0`). A conversation that only appends hits straight away. Anthropic caches
up to a `cache_control` breakpoint instead, so with Claude the second question would already hit.

**Long conversations.** 40 seeded turns, three questions each way:

| | input tokens per request | running total | first request | later requests |
|---|---|---|---|---|
| full history | 2,180 → 2,246 → 2,288 | 6,714 | 7.5 s | 3.0–6.6 s |
| window + summary + recall | 868 → 872 → 914 | 2,654 | 11.1 s (summarises 34 turns) | 3.0–3.8 s |

The windowed request recalled turn 6, where the exception was first mentioned. The first version refreshed the
summary on every request: fewer tokens, but a model call on the request path each time, so it was *slower* than
sending everything. Summaries are now refreshed in batches. At 200 turns, full history is refused (413) and the
windowed request summarises the backlog in three chunks (32 s once).

**Runs.** A refund decision without thinking: ~420 input and ~95 output tokens, about $0.00009 at the shadow
price, 2.5–3.5 s. A run capped at $0.0002 refused a thinking call whose worst case was $0.0021; a run capped at
one call refused the second call (a summary plus a decision) with 429. The worst case prices every input token
at the dearer of the input and cache-write prices, because a cache miss on a cached prefix is billed as a
write. A call that fails after text has streamed is charged its worst case and not retried: the provider may
have billed it, and a retry would show the client the same text twice.

## The same request on Claude Haiku 5.5

The opt-in Anthropic adapter, run once on 2026-12-12: 35 calls, **$0.0037 in total** (real prices).

- **Every decision right**, including the two qwen3.5:4b gets wrong: decision-first A1004 (DENY) and
  decision-first with both policy versions sent (APPROVE). Language check: 6/6 in both field orders. The
  field-order trap is a small-model failure, and the defensive ordering costs nothing on a bigger model.
- **No policy sent: it escalated** ("I'd like to confirm eligibility with our team") instead of inventing a rule.
  That's the behaviour the lesson asks you to test for after post-training; qwen3.5:4b invented "CL-001".
- **Prompt caching hits from the second question**, because Claude caches up to the `cache_control`
  breakpoint: 1,698 of ~1,720 tokens cached, $0.00003 per call against $0.00023 uncached. Latency barely moved
  (~0.5 s either way): at this size the saving is money. The refund prompt's own prefix (instructions + policy,
  ~730 tokens) was cached across requests too.
- **Thinking off, it backtracked in the visible answer**: "No. The 45-day window … ended on 2026-12-17… wait,
  let me recheck…". With no scratchpad, the correction happens in front of the customer. Thinking on: a clean
  "Yes." after 122 reasoning tokens, 1.4 s.
- Prompt-only JSON came back clean (no code fences); Paris/Germany behaved as with qwen (caught, fixed on retry);
  "somewhere warm" gave `{"city":"unknown"}`, rejected by the semantic check.

## Run it

```bash
brew install ollama                          # natively: Docker on macOS can't use the GPU
ollama serve &                               # or open the Ollama app
ollama pull qwen3.5:4b                       # ~4 GB; retry if the server isn't up yet
./gradlew :core-concepts:llm-fundamentals:bootRun      # http://localhost:8081, no Docker needed
```

Then step through [`demo.http`](demo.http) (IntelliJ, or VS Code's REST Client). Sections follow the request
path; each failure mode is marked `FAILURE`.

Claude instead of the local model (opt in; every run stays under `AGENT_BUDGET_USD`, $0.50 by default):

```bash
ant auth login   # or export ANTHROPIC_API_KEY in your shell (Spring Boot doesn't read .env files)
AGENT_MODEL_PROVIDER=anthropic ./gradlew :core-concepts:llm-fundamentals:bootRun
```

The Anthropic adapter uses `claude-haiku-5-5` and reports prompt-cache reads as `cachedInputTokens`. Haiku 5.5
rejects non-default sampling settings and doesn't return logprobs, so the sampling lab needs Ollama.

## Tests

| Command | What | Model |
|---|---|---|
| `./gradlew :core-concepts:llm-fundamentals:test` | 75 smoke tests: retries, budget and step caps (including limits a client can't switch off and models without a price), adapters against stub servers (Ollama NDJSON, Anthropic SSE, a stalled stream), sampler maths, context budget, schema/validation/retry, policy versions, grounding, history batching and chunking, the agent end to end over HTTP and SSE | scripted |
| `./gradlew :core-concepts:llm-fundamentals:liveTest` | 8 tests against the real model: tokens and timings, reasoning tokens, reasoning truncation, token counting, a grounded approval, evidence-first denial, Paris/Germany retry, a warm prefix served from cache | Ollama |

Live run, 2026-12-12, `qwen3.5:4b`, M1 Pro: 8/8 passed (31 s). Every request in `demo.http` was also replayed
once against the running app (44 requests, all as annotated); the language checks reproduced their numbers.

## Known limits

- The grounding check proves the evidence is real, not that the decision follows from it, and it checks only the
  citation: one answer said "delivered 2 days ago" for an order delivered 12 days before. The language check is
  where wrong-but-grounded answers show up.
- Recall is word overlap (with plurals folded). It finds "the exception you mentioned" here; recall by meaning
  is the RAG module's job.
- The conversation store keeps the customer-facing answer, not the exact JSON and order block that were sent, so
  the next request is not a byte-for-byte extension of the last and the prefix cache can miss. Store what was
  sent if prefix reuse across turns matters.
- Conversations, runs and the ledger are in memory: a restart forgets them.
- Two timeouts: `idle-timeout` (120 s) is the longest a stream may go quiet, reset by every chunk (Ollama only);
  `response-timeout` (10 min) bounds a whole call. The JDK HTTP client's own timeout is the second kind, one
  deadline for the whole response, so it can't serve as the first (`OllamaModelTest` shows both).
- `X-Run-Budget-Usd` and `X-Max-Steps` are demo knobs (`agent.demo.allow-lower-limits`): they can only lower a
  run's limits (anything but a positive number is ignored), and a run that already exists keeps its own.
- Every model the app may call needs an entry under `agent.pricing`; the app won't start without one, rather than
  run with a budget that can't trip.

## Built in more depth in

- [engineering-with-spring-boot: multi-step processes](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/multi-step-processes): retries with backoff, durable steps.
- [engineering-with-spring-boot: API design](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/core-concepts/api-design): rate limits and `Retry-After` from the server's side.
- [engineering-with-spring-boot: real-time updates](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/real-time-updates): SSE, reconnects, late subscribers.
- [engineering-with-spring-boot: scaling reads](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/scaling-reads): caching, the idea under prefix caching.
- In this repo, later: context engineering (assembly, compaction, memory), RAG (retrieving the right policy),
  evals (the language check, grown up).

## Further reading

- Hello Interview, [LLM Fundamentals](https://www.hellointerview.com/learn/agentic-system-design/core-concepts/llm-fundamentals)
  (Agentic System Design): the lesson this module is built from. Paid study material; this module is written
  in our own words.
- Ollama: [thinking](https://github.com/ollama/ollama/blob/main/docs/capabilities/thinking.mdx),
  [structured outputs](https://docs.ollama.com/capabilities/structured-outputs),
  [API types (logprobs)](https://github.com/ollama/ollama/blob/main/api/types.go),
  [MLX prefix cache](https://github.com/ollama/ollama/blob/main/mlxrunner/prefix_cache.go).
- Anthropic: [pricing](https://platform.claude.com/docs/en/about-claude/pricing),
  [prompt caching](https://platform.claude.com/docs/en/build-with-claude/prompt-caching),
  [structured outputs](https://platform.claude.com/docs/en/build-with-claude/structured-outputs),
  [token counting](https://platform.claude.com/docs/en/build-with-claude/token-counting).
- Model configs: [Qwen3.5-4B](https://huggingface.co/Qwen/Qwen3.5-4B/blob/main/config.json),
  [Qwen2.5-32B-Instruct](https://huggingface.co/Qwen/Qwen2.5-32B-Instruct/blob/main/config.json).
