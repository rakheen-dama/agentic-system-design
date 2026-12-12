# CLAUDE.md

Guidance for Claude (and any other contributor) working in this repository.

## What this repo is

**Agentic System Design** builds the components of LLM-powered agents, one lesson
at a time, in Java and Spring Boot, so a backend engineer can see what each piece
does, how it's built and how the pieces fit together. Each module backs a blog post
and a video.

It's the sibling of
[engineering-with-spring-boot](https://github.com/rakheen-dama/engineering-with-spring-boot)
and shares its conventions. The theme that connects them: **agents are distributed
systems with a model in the loop.** Link to the sibling repo's modules wherever an
agent component is really one of its lessons: durable execution, idempotency,
caching, vector search, real-time streaming, rate limits.

**Reference builds, not proofs.** Unlike the sibling repo, modules don't prove bugs
with known-broken contract tests. Each one shows **which components a working
system needs, how each is built, and how they connect**, runnable end to end, with
smoke tests. Quality is measured by the evals module and reported, not gated.

## Stack (do not deviate without asking)

- Java 25 (toolchain), Spring Boot 4.x (same line as the sibling repo; version in
  `gradle/libs.versions.toml`), Gradle Kotlin DSL via the wrapper. Convention plugin:
  `build-logic/src/main/kotlin/asd.spring-boot-module.gradle.kts`.
- PostgreSQL (with pgvector where retrieval needs it) and Redis, run via each
  module's own named `compose.yaml` (see "Infra").
- Tests: JUnit 5 + AssertJ + Testcontainers.
- **TypeScript only for utilities, and only when it clearly beats Java for the job**
  (e.g. Playwright browser automation, an MCP inspector, a small demo web UI).
  It lives in the module's `ts/` folder with its own `package.json`, runs with Node
  (version in `.nvmrc`), and is never needed for `./gradlew build`.

## Model access

- Each module talks to models through its own small **`ModelGateway`** interface.
  The gateway *is* part of the lesson (tokens, cost, retries, budgets), so it's
  hand-written. Its responsibilities:
  - one request/response shape: messages, tool definitions and tool calls, plus
    usage (input, output and cached tokens);
  - timeouts and retries with backoff on rate limits and server errors;
  - **cost accounting and a hard budget cap per run** (`AGENT_BUDGET_USD`);
  - logging of every call: model, tokens, cost, latency.
- **Adapters, chosen by `agent.model.provider`:**
  - `scripted`: returns predetermined responses and tool calls. Used by every
    smoke test, so `test` and CI never call a model.
  - `ollama`: a local model over Ollama's REST API (Spring `RestClient`). This is
    the default for demos.
  - `anthropic`: Claude through the official Java SDK (`com.anthropic:anthropic-java`).
    Opt in only, and always under the budget cap.
- **Don't build on frameworks tied to a Spring Boot line** (Spring AI, Embabel)
  for model access. Agent frameworks often trail the current Boot version, and this
  repo upgrades Boot with Dependabot. LangChain4j is acceptable for pieces whose
  abstraction isn't the lesson (e.g. an embedding model in a RAG ingest step), after
  checking compatibility.
- Before adding any model-access library, check its current version and its
  compatibility with this repo's Spring Boot and Java versions. Record the check in
  a comment next to the version in the catalog.
- **Ollama runs natively on the Mac** (`brew install ollama`), not in Docker:
  Docker on macOS can't use the GPU. Modules point at `OLLAMA_BASE_URL`.
- **Default local model: `qwen3.5:4b`.** It has tools, thinking and vision; the
  download is about 3–4 GB; the context window is 256K. Every module uses it
  through `agent.model.name` (default from `OLLAMA_MODEL`), and every README
  names it next to any live-run result. Change it only with the user's OK, and
  never per module without a reason written down.
  - **Memory:** the Mac also runs IDEs, Docker/OrbStack and other apps, so
    request a modest context (`num_ctx` 8192 unless a module needs more and says
    why). Never load a second model at the same time.
  - **Thinking:** the model can emit reasoning before its answer. The gateway
    decides per call whether thinking is on (Ollama's `think` option), counts
    reasoning tokens separately, and keeps reasoning out of what's shown to
    end users. llm-fundamentals is the place to show it on vs off (latency, tokens).
  - **A 4B model is small on purpose.** It will sometimes pick the wrong tool or
    produce malformed arguments. The harness must handle that (validate the
    arguments, return the error to the model, retry up to a limit), and demos
    may show it happening.

## Repository layout

```
core-concepts/<lesson>/        llm-fundamentals, context-engineering, agents-and-harnesses, rag, evals
problem-breakdowns/<problem>/  support-agent, incident-investigation-agent, code-review-bot, personal-assistant
articles/<area>/<module>/      blog series per module (git-ignored drafts; voice in articles/STYLE.md)
build-logic/                   Gradle convention plugin
```

Java base package: `com.agenticsystemdesign.<module without hyphens>`.

**Every module stands alone** (see `tasks/lessons.md`). A module builds the
components its lesson needs, sized to that lesson. It may rebuild a small version
of something an earlier module built in depth, and it links to that module for
the deeper treatment. No Gradle dependencies between modules.

## The shape of every module

1. **Component map**: a Mermaid diagram of the components and the request path,
   with one line per component on why it exists.
2. **Components, built in request-path order**, each with a small demo (endpoint,
   CLI command or `.http` request) and a smoke test against the scripted model.
3. **End-to-end wiring**: one scripted demo (`demo.http` or `demo.sh`) that runs the
   whole flow against Ollama.
4. **Failure modes the lesson calls out** (runaway loops, unsafe tool calls, lost
   context, permission leaks), each shown in the demo with the component that
   handles it. Show them, don't prove them statistically.
5. **README**: the architecture write-up (diagram, components, how to run, what each
   demo shows, "built in more depth in", further reading). It feeds the article skill.

## Testing levels

| Level | Runs | Model | In CI |
|---|---|---|---|
| `./gradlew test` | smoke tests: wiring, loop stops, tool gating, state survives restart | `scripted` | yes |
| `./gradlew liveTest` | `@Tag("live")` tests against a real model | `ollama` (or opt-in `anthropic`) | **never** |
| evals (from the evals module on) | an eval set against a real model, results to `build/evals/` and the README | `ollama` / opt-in `anthropic` | never |

Live results are reported (pass rates over repeated runs, with the model tag, the
hardware and the date), never used as pass/fail gates.

## Infra

- Each module that needs infrastructure has its **own named `compose.yaml`**
  (`name: asd-<module>`), and `application.yaml` sets
  `spring.docker.compose.file: compose.yaml`.
- **Host ports must clash with nothing here *or* in engineering-with-spring-boot**,
  since both may run at once. Default: prefix the standard port with 2 (Postgres
  25432, Redis 26379) and check every `compose.yaml` in both repos before choosing.
- Testcontainers use the same image tags as the module's `compose.yaml`.

## Rules when writing code here

- Keep each component small and readable. It will be shown on screen.
- Hand-write the parts that *are* the lesson: the agent loop, tool gating, context
  assembly, compaction, the gateway. Never hide them inside a framework.
- **Security defaults:**
  - tools are deny-by-default;
  - write or irreversible tools need an approval step or a system-side policy
    check (never the model's word);
  - sandboxed execution has no network and a time limit;
  - secrets never go into prompts, logs or the repo.
- **Cost defaults:**
  - every live run has a budget cap and a step limit;
  - token usage and cost are logged per call and totalled per run.
- `tasks/lessons.md` applies here: it holds lessons learned in the sibling repo.

## Rules when writing content

- Write in our own words. Paid course material (e.g. Hello Interview) is study
  material: don't copy or closely paraphrase its text or diagrams. Credit and link it.
- Cite primary sources (provider docs, papers, engineering blogs) for technical claims.
- Numbers (tokens, cost, latency, pass rates) come from runs in this repo, with the
  model tag, the provider, the hardware and the date noted.

## Commands

```bash
./gradlew build                                   # compile + smoke tests (scripted model)
./gradlew :core-concepts:<lesson>:bootRun         # run a module (starts its compose.yaml)
./gradlew :core-concepts:<lesson>:liveTest        # tests against a real model (Ollama)
ollama serve & ollama pull <model-tag>            # local model, native on macOS
```

## Current state

- Build logic, conventions, skills (`agent-module`, `module-article`).
- `core-concepts/llm-fundamentals`: a refund agent through 11 components (gateway with
  scripted/ollama/anthropic adapters, run budget, tokens & KV cache, sampler, reasoning,
  structured output, policy versions, grounding, history, trace, language check).
  Model `qwen3.5:4b`; no infra (no compose project), app on port 8081.
  `anthropic-java` 3.21.0 in the catalog. Findings worth reusing:
  - Ollama 0.40's MLX runner ignores `num_ctx` (no truncation: the app must budget),
    `num_predict: 0` means unlimited, and `prompt_eval_cached_count` reports prefix-cache reuse.
  - Schema field order matters: evidence before decision fixed wrong decisions at no cost.
- `core-concepts/context-engineering`: a returns assistant across two sessions through 12 components (gateway with
  tool calling + window/budget/step guards, context ledger, deny-by-default tool loop, preload vs lazy, narrow vs
  wide tools, ALL vs ON_DEMAND definitions, result limiter + evidence, eligibility-gated write tool, case-note
  memory, append-only case updates + cache lab, compactor MASK/STATE_RECORD/HANDOFF/PROVIDER + survival check,
  warranty subagent, live context checks). Model `qwen3.5:4b`; app on port 8082; compose project
  `asd-context-engineering` (Postgres 18.7 on 127.0.0.1:25432, Flyway). Provider compaction uses Claude's
  on-demand compaction (beta `compact-2026-09-04`, anthropic-java 3.21.0). Findings worth reusing:
  - Preload the store's *conclusion* (eligibility), not just its inputs (dates/windows): the 4B picked the open window.
  - On Ollama's MLX runner, a subagent's calls evict the parent's cached prefix (parent re-prefills, ~7-10 s).
  - Compaction needs hysteresis: a threshold near the fixed context makes every turn compact and kills the cache.
  - qwen3.5:4b rarely takes the find_tools discovery step (1 of 6); usable context is far below the window
    (facts used 3/3 at ~650 tokens failed at ~2,900 with distractors). Claude Haiku 5.5 on the same setup: 3/3
    discovery, 18/18 context checks, ~$0.05 for the whole run. qwen3.5:9b (experiment, not the default): 3/6
    discovery, 10/18 checks, right date arithmetic, ~2x slower. ROUTED (code loads tool definitions from the
    customer's message) made the 4B and the 9B call the catalog tool 6/6.
  - Claude structured output needs `additionalProperties: false` on every object; the adapter adds it.
- `core-concepts/agents-and-harnesses`: a coding agent fixing bugs in a tiny Java "shop" workspace through 14 components
  (gateway with a trace-backed budget, task store + fenced run log, workers with leases/heartbeat/reaper, agent loop,
  tool scope by requester + audience, tool executor with retries + parallel reads + artifacts, path guard incl.
  symlinks, Docker sandbox via the CLI, run limits incl. a repeat detector keyed on name+args+result, verifier on the
  original tests, approval gate with fingerprints + allow-list, calibrated compaction, subagent, trace + task suite).
  Model `qwen3.5:4b`; app on port 8084; compose project `asd-agents-and-harnesses` (Postgres 18.7 on
  127.0.0.1:25433, Flyway); sandbox image `eclipse-temurin:25-jdk-alpine`. Findings worth reusing:
  - qwen3.5:4b verified 7/9 suite runs; the misses were the 20-turn cap (16 was too tight). It said "done" on wrong
    fixes 3 times: verify independently, and only VERIFIED is DONE.
  - The token estimate runs ~1.5x high on code; calibrate threshold decisions on the last real/estimated ratio, or
    compaction fires early and (on Ollama) zeroes the prefix cache each time.
  - Repeat detection must include the result: re-running tests after an edit is progress.
  - Verify with the original tests: the agent can edit its workspace's tests.
  - Jackson reads a stored JSON null into a JsonNode field as NullNode: normalise in the record's constructor.
  - A killed docker client's stdout is closed by `destroyForcibly`: stream output into a buffer and `docker kill` first.
- Next: rag, evals, then `problem-breakdowns/support-agent` as the first full assembly.
