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
