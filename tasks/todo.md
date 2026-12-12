# core-concepts/agents-and-harnesses (rebuild)

Plan: `tasks/agents-and-harnesses-plan.md` (agreed 2026-12-13; section 7 lists the work packages, "WP0 findings"
records what WP0 checked). Branch `core-concepts/agents-and-harnesses-rebuild`. App port 8085; compose
`asd-agents-and-harnesses` (Postgres 127.0.0.1:25434, Temporal dev server gRPC 27233, UI 28233).

- [x] WP0 contracts and skeleton: build, compose, Flyway V1, fixtures, `contracts`, TemporalConfig + Workers, stub
      workflow, test support (HarnessTestSupport, ScriptedModel); risks checked
- [ ] WP1 gateway (`gateway/`)
- [ ] WP2 context (`context/`)
- [ ] WP3 tools and policy (`policy/`, `tools/`)
- [ ] WP4 sandbox and verifier (`sandbox/`, `verify/`)
- [ ] WP5 approval and publish (`publish/`)
- [ ] WP6 durable run (`run/`)
- [ ] WP7 integration: real beans, core tests C1-C16, H1, H2, H13; delete `skeleton/`
- [ ] WP8 live runs, demo.sh / demo.http, README, root README row, CLAUDE.md "Current state"

# core-concepts/context-engineering

Plan agreed 2026-12-12 (agent-module skill, Phase 2). Decisions: Postgres for memory (compose `asd-context-engineering`,
127.0.0.1:25432); provider compaction as a 4th Compactor strategy (Claude on-demand compaction, beta
`compact-2026-09-04`, checked: anthropic-java 3.21.0 has `BetaCompactionConfig`, Haiku 5.5 is supported);
ContextChecks kept small (~6 live cases). App port 8082.

## Build

- [x] Skeleton: settings include, build.gradle.kts, application.yaml, compose.yaml, Flyway V1, Testcontainers config
- [x] 1 ModelGateway with tools: Message/ToolCall/ToolDefinition, scripted + ollama + anthropic (beta API, compaction), budget
- [x] 2 ContextLedger: exact input per call, tokens per section, rendered view
- [x] 3 ToolRegistry + ToolSchemaValidator + ToolLoop (deny-by-default, repair limit, step cap)
- [x] 4 ContextAssembler PRELOAD vs LAZY (store fixtures, preload computed in code)
- [x] 5 Tool shapes NARROW vs WIDE, dependency following, ToolCatalog + find_tools (ALL vs ON_DEMAND)
- [x] 6 ResultLimiter + EvidenceStore (+ get_evidence)
- [x] 7 EligibilityCheck (gates start_return) + SINGLE vs SPLIT calls
- [x] 8 CaseMemory: case note (code + model fields), archive lookup, NOTE vs FULL_HISTORY
- [x] 9 PromptLayout (append-only facts updates) + CacheLab (APPEND / REWRITE / TRIM_HEAD)
- [x] 10 Compactor (MASK / STATE_RECORD / HANDOFF / PROVIDER) + SurvivalCheck
- [x] 11 WarrantyInvestigator subagent (INLINE vs SUBAGENT)
- [x] 12 ContextChecks (evidence position, stale conclusion), live only
- [x] End to end: demo.http, run against Ollama, record numbers
- [x] Opt-in Anthropic run (claude-haiku-5-5, ~$0.05): every comparison, liveTest 3/3, compaction incl. PROVIDER

## Verify

- [x] `./gradlew build` green (scripted only)
- [x] liveTest against qwen3.5:4b, pass/fail per test
- [x] bootRun + full demo once; compose project `asd-context-engineering` started
- [x] code review pass: 6 findings + 1 minor, all true and fixed with regression tests (44 smoke tests); liveTest 3/3 again

## Docs

- [x] Module README, root README row, CLAUDE.md "Current state"

## Review (2026-12-12)

Built as planned: 12 components, 40 smoke tests (scripted, Testcontainers Postgres), 3 live tests (3/3 on
qwen3.5:4b), full demo.http replayed once (40 requests). Live runs drove nine code changes, each commented and,
where behaviour, regression-tested (README "Things the live runs changed in the code"): preload the store's
conclusion; actionable write refusals; RET-5 procedure; transcripts labelled as what was said; note scoped to its
own session (bug); compaction hysteresis (thrash); survival check counts the portal reference (false negative) and
reports a rejected handoff's reasons; cache lab per-run prefix; result cap sized for the wide lookup.
Code review (feature-dev:code-reviewer): checks' sub-runs escaped the budget; transcripts ignored masks; tool
history sent without tool definitions (Anthropic 400); handler exceptions left tool calls unanswered; start_return
not idempotent; compaction reservation < its max_tokens; cache lab ended on an assistant turn (prefill). All fixed.
Claude run (after the PR opened): five more fixes, all tested (schema additionalProperties, output limits for the
finding and the handoff, portal_log vs records, portal references only for created returns), plus compaction
falling back to a state record when the summary call can't fit. Security review: LocalOnlyFilter (Origin + Host).
Deviation from the plan: none in scope. Follow-up (user asked): ROUTED tool definitions (code loads catalog definitions matching the customer's message;
ToolRegistry.route, smoke test) - 6/6 on qwen3.5:4b and 9b vs ON_DEMAND 1/6 and 3/6. qwen3.5:9b tried as an
experiment (pricing entry added; default stays 4b): 10/18 checks, right arithmetic, ~2x slower, liveTest 3/3.
CodeRabbit review (18 inline comments on c02ab44): all true, all fixed with tests (63 smoke tests). The RET-1
confirmation started as a tool argument; the 4B set it itself on "I changed my mind", so it became a recorded
return-form fact. V2 migration: unique index on created attempts, portal log column. liveTest 3/3 on the 4B.

---

# core-concepts/llm-fundamentals

Plan agreed 2026-12-12 (agent-module skill, Phase 2). Decisions: shadow-price local tokens as Claude Haiku 5.5,
build the opt-in Anthropic adapter, keep the conversation window and the language check in scope.

## Build

- [x] Skeleton: settings include, build.gradle.kts, application.yaml, catalog entry (anthropic-java, checked)
- [x] 1 ModelGateway: request/response records, scripted + ollama adapters, retries, timeouts, call log
- [x] 2 CostMeter + RunBudget: price table (shadow price), per-run ledger, budget cap, step cap
- [x] 3 Tokens + ContextBudget + KV-cache estimate (architecture profiles: qwen3.5:4b, qwen2.5-32b)
- [x] 4 Sampling lab: next-token distribution (logprobs), hand-written sampler, repeat runs
- [x] 5 Reasoning control: think on/off, reasoning kept apart, reasoning tokens, REASONING_TRUNCATED
- [x] 6 StructuredOutput: schema → format, record + Bean Validation + semantic check, bounded retry
- [x] 7 PolicyStore + PromptAssembler + prefix-cache demo
- [x] 8 GroundingCheck (cite or escalate)
- [x] 9 ConversationStore + window + summary + recall
- [x] 10 RefundAgent + RequestTrace + SSE
- [x] Anthropic adapter (opt-in, $0.50 cap, claude-haiku-5-5)
- [x] 11 Language check (EN/ES × rule)
- [x] End to end: demo.http, run against Ollama, record numbers

## Verify

- [x] `./gradlew build` green (scripted only)
- [x] `./gradlew :core-concepts:llm-fundamentals:liveTest` against qwen3.5:4b, pass/fail per test
- [x] bootRun + full demo once (44 requests replayed from demo.http)
- [x] code review pass (8 findings: 6 fixed, #7 partly true and fixed, #8 disproved by a test)

## Docs

- [x] Module README (map, components, failure modes, run it, observed numbers, deeper links, further reading)
- [x] Root README row, CLAUDE.md "Current state"

## Findings from probing Ollama 0.40.22 / qwen3.5:4b (MLX runner), 2026-12-12

- Logprobs work (also per streamed chunk). Two temperature-0 runs: same token, slightly different logprob.
- Repeated prefix: prompt_eval_count unchanged, prefill time 2.5 s → 65 ms (first call includes warm-up).
- `think:true` + `num_predict` 400 + JSON schema: all 400 tokens went to thinking, content empty.
- `num_predict: 0` on /api/generate does NOT mean "no output" here: it generated 1009 tokens. Count with 1.
- The MLX runner ignores `num_ctx`: a 2032-token prompt with num_ctx 512 was processed whole, not truncated.
  The app-side ContextBudget is the only guard.
- Stream chunks ≠ tokens (51 thinking chunks, eval_count 60); logprob entries list every token.
- /api/show gives only block_count/embedding for this model; architecture comes from the HF config.json:
  8 of 32 layers full attention, 4 KV heads, head_dim 256 → 32 KiB KV per token (bf16).

## Review (2026-12-12)

Built as planned, plus three changes found by running it live (all smoke-tested, all in the README):
- **Field order knob** (`fieldOrder`): the decision-first schema made qwen3.5:4b approve a return 72 days after
  delivery (45-day window) with a real quote. Evidence-first fixed it with thinking off. Language check:
  decision-first EN 9/9, ES 6/9 (ES past-window 0/3); evidence-first 18/18.
- **Summary refresh in batches and in chunks**: refreshing every request made the windowed history slower than
  full history; one 194-turn summary request was ~10K tokens against an 8K window.
- **Recall folds plurals**: "items" didn't match "item", so the wrong turn was recalled.
- Ollama's `prompt_eval_cached_count` is read into `cachedInputTokens`; the prefix-cache demo shows the MLX
  runner's snapshot behaviour (first branch misses, later ones hit, appends hit).

Lessons for next modules: probe the provider before planning a failure mode (num_ctx truncation didn't exist
here); run every demo step live before writing the README.
