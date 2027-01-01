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

**Reference builds of the production end state.** Unlike the sibling repo, modules
don't prove bugs with known-broken contracts. Each module shows the components a
production system needs, the **guarantee** each one owns, and how that guarantee is
made solid **by structure** (a workflow engine owns long-running state; side effects
are idempotent and bound to what was approved; untrusted code runs in an isolated,
throwaway environment; verification is independent of the agent), within the limits
of a laptop. Where the laptop stands in for production, the README says so at that
component and in a "Laptop vs production" section. It is not the path to get there
and not the simplest demo. Runnable end to end; quality measured by evals and
reported, not gated. If review findings keep exposing narrower races in one area,
stop and re-plan the design.

## Stack (do not deviate without asking)

- Java 25 (toolchain), Spring Boot 4.x (same line as the sibling repo; version in
  `gradle/libs.versions.toml`), Gradle Kotlin DSL via the wrapper. Convention plugin:
  `build-logic/src/main/kotlin/asd.spring-boot-module.gradle.kts`.
- PostgreSQL (with pgvector where retrieval needs it) and Redis, run via each
  module's own named `compose.yaml` (see "Infra").
- Tests: JUnit 5 + AssertJ + Testcontainers.
- **Java by default; another language where Java is a poor fit.** Java owns state,
  permissions, money and approvals. Another language is used only where its libraries
  clearly win (Python for documents, audio and fine-tuning; TypeScript for browsers),
  behind a narrow interface (a process over stdin/stdout, or HTTP on loopback). It lives
  in the module's `py/` or `ts/` folder with pinned dependencies and a lockfile, has its
  own tests and CI job, and Java tests use a scripted stand-in, so `./gradlew build` never
  needs Python or Node. `agentic-patterns/gui-agent` is the example to follow.
  - Versions: `.nvmrc` in `ts/` (Node, npm); `.python-version` and `uv.lock` in `py/` (uv).

## Model access

- The modules so far talk to models through their own small, hand-written **`ModelGateway`**. A new module may put a
  framework's client behind it or in its place, if these responsibilities are still met:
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
- **Code in another language calls models through the module's Java gateway**, never by
  itself, so that one budget counts every call. A part that runs its own model (a
  fine-tuning job, a speech model) says so in the module's plan.
- **Frameworks (Spring AI, LangChain4j, Embabel) are a choice per module, not banned.** Hand-write the part that
  the module teaches; for the rest, a framework that does the job with less code is a good answer. The plan says which was
  considered, what it would save, and why it was or wasn't used. "It might trail Spring Boot" is a fact to look up for the
  current version, not a reason.
- Before adding any model-access library, check its current version and its
  compatibility with this repo's Spring Boot and Java versions. Record the check in
  a comment next to the version in the catalog.
- **Ollama runs natively on the Mac** (`brew install ollama`), not in Docker:
  Docker on macOS can't use the GPU. Modules point at `OLLAMA_BASE_URL`.
- **Default local model: `qwen3.5:4b`.** It has tools, thinking and vision; the
  download is about 3–4 GB; the context window is 256K. Every module uses it
  through `agent.model.name` (default from `OLLAMA_MODEL`), and every README
  names it next to any live-run result. Change it only with the user's OK, and
  never per module without a reason written down. The course modules' exceptions are in
  their approved plans: `model-adaptation` trains and serves its own small model, and a
  module may use Claude Haiku 5.5 for a named role when the 4B failed the plan's probe, and a stronger Claude model
  when Haiku failed it too.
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
core-concepts/<lesson>/        llm-fundamentals, context-engineering, agents-and-harnesses, rag, evals, memory;
                               planned: model-serving, operating-agents, model-adaptation
problem-breakdowns/<problem>/  support-agent, incident-investigation-agent, code-review-bot, personal-assistant,
                               data-analyst-agent, deep-research-agent;
                               planned: invoice-processing-agent, agent-platform
agentic-patterns/<pattern>/    one small module per design pattern; CATALOGUE.md lists them, with scope and build order
                               (routing, parallelization, reflection, planning, goal-monitoring,
                               resource-aware-optimization, guardrails, exception-handling-recovery,
                               human-in-the-loop, mcp, a2a, gui-agent, prompt-chaining,
                               quarantined-reader, code-execution, multi-agent-coordination;
                               planned: ambient-agent, learning-from-feedback)
frameworks/<module>/           patterns built with a framework, two pilots: workflows, approvals (both LangChain4j)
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
| `./gradlew hardeningTest` | regression guards for review fixes, races and edge cases, in `src/hardeningTest`, kept apart from the lesson's tests (`check` runs them) | `scripted` | yes |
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
- Hand-write the parts that *are* this module's lesson (the agent loop where that is taught, tool gating, compaction, the
  gateway in llm-fundamentals). A part that another module teaches may come from a framework.
- **Security defaults:**
  - tools are deny-by-default;
  - write or irreversible tools need an approval step or a system-side policy
    check (never the model's word);
  - sandboxed execution has no network and a time limit;
  - secrets never go into prompts, logs, errors or the repo. Where a credential is
    used, an error keeps no cause and no text from an SDK or HTTP library.
- **Cost defaults:**
  - every live run has a budget cap and a step limit;
  - token usage and cost are logged per call and totalled per run.
- Durable runs, waits on people and retries across crashes use a workflow engine
  (Temporal; check its version per "Model access") rather than hand-rolled leases,
  reapers or fencing.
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
(cd <module>/py && uv sync --locked && uv run pytest)   # a module's Python part, if it has one
(cd <module>/ts && npm ci && npm test)            # a module's TypeScript part, if it has one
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
- `core-concepts/agents-and-harnesses`: a coding agent fixing a shop codebase through 11 components, each owning one
  guarantee made solid by structure (intake & admission with a submissions row and slot rows, durable run as a
  Temporal workflow with active-time deadlines, metered gateway that reserves before sending, append-only run record
  + derived context view, tool policy from role + audience frozen at intake, workspace = base + recorded edits with a
  path guard, hardened Docker sandbox, verifier on its own queue with hidden cases, hash-bound approval as a Temporal
  Update + exactly-once publish by key and compare-and-set, read-only subagent child workflow, trace + task suite).
  Model `qwen3.5:4b`; app on 127.0.0.1:8085; compose project `asd-agents-and-harnesses` (Postgres 18.7 on
  127.0.0.1:25434, Temporal dev server `temporalio/temporal:1.10.2` gRPC 27233, UI 28233). Temporal SDK 1.42.0,
  java-diff-utils 4.18 in the catalog. Tests: 16 core (`src/test`), 138 hardening (`src/hardeningTest`). The first
  build is archived as tag `archive/agents-and-harnesses-v1`. Findings worth reusing:
  - Live, 2026-12-13: 0 invariant violations in 12 liveTest runs (4B 5/9 DONE, Haiku 3/3). Suites of 3 issues x 3:
    4B 15/18 verified at $0.002056 shadow per fix, Haiku 9/9 at $0.002674 real. The 4B fails mostly at the 20-turn cap.
  - Temporal's dev server keeps a closed workflow 24 h: dedupe on a submissions row, never on workflow-id reuse alone.
  - Let the workflow make model attempts (activity max attempts 1) and charge each one what it reported or the
    reservation it heartbeated: inferring spend from a log breaks when a cancelled call outlives its join.
  - The agent's code shares the original tests' JVM and can print any result: gate on harness-held hidden cases
    (one probe JVM per case, compared outside), keep original tests advisory.
  - Worker restarts need a real server in tests: the in-memory test server never moves a dead worker's sticky tasks.
    Dev-server volume at `/home/temporal` (uid 1000), not `/data`.
  - Ollama answers 500 (`XML syntax error ...`) when the 4B garbles tool-call XML, with no reply text: recognise
    that error as a malformed call and tell the model, counting it toward the repair limit, or three in a row end
    the run. Laptop sleep counts as active time (`caffeinate` for long runs). Quote artifact refs: the 4B's right-ref rate went 0/4
    to 9/10.
- `core-concepts/rag`: a Fernway engineering assistant over a 42-doc wiki through 14 components (source wiki + change
  feed, level-triggered reconciler with one-transaction compare-and-set publish of a build, structure-aware chunks
  in parent sections vs fixed windows, contextual retrieval cached by content, BM25 (ParadeDB pg_search) + pgvector
  in one Postgres, access scope minted only by the directory and joined in the search SQL, follow-up rewrite, RRF,
  cross-encoder rerank, budgeted context selector, grounded answers with server-resolved citations, bounded
  investigator with per-call scope and SSE progress, traces + caches, retrieval eval). Model `qwen3.5:4b`; app on
  127.0.0.1:8086; compose project `asd-rag` (`paradedb/paradedb:0.28.0-pg18` on 127.0.0.1:25435). In-process
  bge-small-en-v1.5 and cross-encoder/ms-marco-MiniLM-L6-v2 (langchain4j 1.25.0-beta35; the reranker file comes from
  `downloadReranker`, pinned by commit and SHA-256). No Temporal: ingest is idempotent by content and publishes one
  row. Tests: 13 core, 23 hardening. Findings worth reusing:
  - ParadeDB 0.28: `USING paradedb (id, (col::pdb.unicode_words('stemmer=english')), ...)`, `col ||| 'q'`,
    `pdb.score(id)`; `unicode_words` keeps `ERR_LEDGER_LOCK` whole (`pdb.simple` splits it). `SET LOCAL
    paradedb.enable_join_custom_scan = off` stops the per-query "JoinScan not used" warning.
  - Two connections can read one snapshot: `pg_export_snapshot()` + `SET TRANSACTION SNAPSHOT` (parallel BM25 and
    vector search, parents from the same view).
  - On a small corpus bge-small finds error codes by meaning; a bare incident number is the honest exact-ID case
    (vector 44th, BM25 2nd, RRF 9th, cross-encoder 1st). The cross-encoder is ~0.7-1 s for 50 pairs on CPU.
  - Contextualizing with the document first and the chunk last: Ollama's prefix cache served ~85 % of later chunks'
    prompts. Enrichment as separate BM25 fields improves findability but can hurt ranking on broad queries.
  - The 4B offered an outdated runbook as an equal alternative until it was retired: freshness is a correctness
    feature. Models quote commands without their code fences: check quotes ignoring backticks.
  - A running `bootRun` blocks other Gradle builds of the project; demos run the jar. A test-only `@Component` in
    the app's package is scanned into every test context; use `@Import` on a plain class.
- `core-concepts/evals`: evaluating a Tallow Audio refund support agent through 14 components (model registry with one
  resident Ollama model even under concurrent calls (a residency gate), scorecard, reviewed immutable eval set with tuning/held-out splits and a reveal that spends a
  held-out case, fixture world per trial with pinned append-only policies and injected declines, durable trial runner
  without Temporal (trial primary key + level-triggered plan + session advisory lock + budget reserved by conditional
  UPDATE; a model outage pauses the run without recording anything, resumed on start or by endpoint), code graders over ledger and trace, LLM judge with evidence and votes, judge calibration on human labels
  with trust keyed by a judge-version hash, component evals (retrieval P/R, gold-context attribution), comparison with
  Wilson/Newcombe intervals and pass@k/pass^k, gate, sticky A/B router, shadow runner with dry-run payments, feedback +
  online checks with the conversation recorded before any refund (a foreign key), review queue + promotion of
  confirmed failures). Agent `qwen3.5:4b`; judge `gemma4:e2b-it-q4_K_M`
  (another family, loaded only after the trials); app on 127.0.0.1:8087; compose project `asd-evals` (Postgres 18.7
  on 127.0.0.1:25436). Tests: 15 core, 88 hardening. Main code 9.0k lines: 8.7k after a simplification pass (from 9.7k), +0.3k for
  a second review's fixes. Cases and judge labels drafted by Claude, approved as a set.
  Findings worth reusing:
  - A judge shown only request + reply passed every false refund claim (false-pass 1.00); with the payment record,
    0.00. "Points the reply must convey" in a judge prompt leak the expected outcome: a lax rubric must omit them.
  - Gemma 4 E2B as judge: trusted on outcome and conveys (agreement 0.93 / 1.00), not on policy accuracy (missed
    an invented store-credit offer). Validation items read while fixing a rubric must move to calibration.
  - Every version refunded the whole order when asked for a price difference: a policy guard can't see consent.
  - A prompt rule fixed declined-refund replies and leaked into another case (store credit offered when nothing was
    declined): the lesson's "one fix, other breakages", live.
  - `./gradlew build` rewrites the jar under a running app (it then fails on the next class load): run a copy.
    Editing V1 of an unreleased module needs the DB's Flyway checksum (CRC32 over lines) updated or a fresh volume.
- `core-concepts/memory`: Dunmallow Pianos (fictional), a tuning workshop that keeps a file on each customer. The customer's sentences are
  the only stored text; a fact points at one with a first day, and the view `period` computes its end; keys and parking belong to a
  numbered house. The model copies and describes a sentence, `Effect` decides, doubt becomes a remark at the desk; the tidy-up may only
  point (its own login); a forget deletes sentences and seals the subject by sentence number. No Temporal, no embeddings. App on
  127.0.0.1:8122; compose project `asd-memory` (Postgres 18.7 on 127.0.0.1:25443). Claude only in the exam (`MEMORY_EXAM=haiku`).
  Main code 3.6k lines; tests: 18 core, 155 hardening, 2 live. Findings worth reusing (2026-12-26, M1 Pro, 64 unseen questions, one run):
  - The simple version won: the whole dated record in one careful prompt got 47 right on `qwen3.5:4b` and 62 on Haiku 5.5, the file 46 and
    55, plain notes 36 (4B). With a year of messages and a good model, put the dated record in the prompt. Compare a memory with that first.
  - The file bought prompts of 57 % of the tokens, 3 silent wrong answers against 13 on the 4B (6 more with an open remark; Haiku: 2
    against 0), correction by a person, and forgetting by subject. Reading cost 66 calls per customer: paid back after 35 questions.
  - What a model writes down wrongly stays wrong: of 40 things told, the 4B's file had 27 right, 6 only as a remark, 5 lost, 2 ended by
    mistake. A careless person at the desk made it 20, a perfect one 38: grade both.
  - Store no end: computed from the next start, a strike undoes everything that a wrong fact had ended. Facts also end with what they
    belong to (a key with its house).
  - A seal by sentence number, carried into each row by `on update cascade` and compared in a check, holds against wrong dates and races.
  - The second question "which line is this about?" never says none (139 of 139 on the 4B): use it to choose, and let another step decide.
  - Before crediting a wrong answer to a step, ask the same question before that step: the 4B said "Tuesdays" with both days in its notes, so
    the tidy-up's harm is the lost line. Run each demo episode alone after a fresh start: the notes came out differently there.
  - Two blind AI judges agreed on 249 of 252 answers. Code grades only "not known" and unreadable replies; patterns gave wrong grades twice.
- `problem-breakdowns/support-agent`: Larkfield Home's support chat, the first full assembly, through 14 components
  (identity + case access by JWT, a Temporal workflow per case with Update-with-start as the single writer, case event
  log with seq under the case row lock + SSE resume by Last-Event-ID, router whose cheap route has no write tools,
  context assembler with preloaded orders/history + block window + compacted state record + live refund status,
  guarded agent loop (per-call tool gate, repair/repeat/step/time limits, harness handoff), metered streaming gateway,
  versioned policy store + hybrid search (Postgres FTS + pgvector, RRF) filtered by applicability from the order when
  the model names one (results without one are labelled as today's general policies),
  resolution service (bound checks, risk tiers, monthly exposure ledger), clean-slate policy judge on a bounded packet,
  customer confirmation bound by a hash of item + amount + policy version, idempotent refunds through a fake commerce
  system with faults, handoff + rep ownership, sandbox suite reporting resolution and correctness together + rep
  corrections promoted by an expert). Model `qwen3.5:4b` (judge, router, compaction: the same model, clean context);
  app on 127.0.0.1:8088 with a static chat + rep console; compose project `asd-support-agent` (`pgvector/pgvector:
  0.8.7-pg18` on 127.0.0.1:25437, Temporal dev server gRPC 27234, UI 28234). Built as WP0 + four parallel work
  packages + integration. Tests: 14 core, 14 hardening (incl. a worker restart on the dev server), 1 live. Main code 9.0k lines.
  Findings worth reusing:
  - Live 2026-12-14 (M1 Pro): suite of 9 scenarios x 2 on the 4B: TUNING resolution 0.75 / correct-when-resolved 0.78,
    HELD_OUT 0.17 / 1.00 in aggregate (4 of 27 suite turns hit the 3-minute limit); 0 unauthorized and 0 double refunds in every
    run; $0.0012 shadow per conversation. Strong route (thinking on) ~400 reasoning tokens, p50 first token ~41 s;
    cheap route ~10 s; router 0.7 s: a 3 s first token is out of reach for a thinking 4B on a laptop.
  - The 4B rarely passes `order_id` to search unprompted; the judge (same 4B, clean context) cited the right evidence.
    Claude Haiku 5.5 asked permission instead of issuing after an eligible check, and tried to clarify instead of
    handing off: the instructions now say issue right away (the card is the confirmation) and hand off at once.
  - Parallel builds during a live run inflated calls from ~10 s to ~60 s; laptop sleep (even under `caffeinate -i`)
    timed out activities on the server: no builds during live runs, and check the log for "clock leap".
  - A "hold" kept in workflow state while the service said SUBMITTING broke rep rejection: holds belong in the service's
    status (AWAITING_REP_APPROVAL). Workflow side effects must key on a status change, or a double click queues turns.
  - Merged worktree branches from earlier modules are safe to delete only after checking they are ancestors of main.
- `problem-breakdowns/personal-assistant`: Maya's assistant (Friday dinner with her partner Rui, flights, email) through
  14 components: front door + per-user event log with SSE resume; **user cells** (a Postgres database + LOGIN role per
  user, CONNECT revoked from PUBLIC everywhere, a Temporal worker per cell on `cell-<user>` built from that role's pool);
  a conversation workflow per user with a router whose JSON-schema enum lists only the offered tasks (labelled with
  their goal) + NEW + CLARIFY, and a yes/no answer check for a task's open question; a task workflow per task (inbox
  before every model call, pending approvals voided on change, limits per user turn); context assembler (profile,
  preloaded notes, this task only, outside text wrapped by `Untrusted`); a jsoup browser of numbered elements behind
  the broker's egress proxy (allowlist, GET only, POST = a card); a permission broker + vault (proposals only, the
  user's decision on `POST /approvals/{id}` bound by hash, every move a conditional UPDATE, proposals once per tool
  call); an executor on queue `broker` with `RecoveryPlan` (key while kept, else read back; eventual/unavailable =
  UNKNOWN, the task asks) and an attempt token; memory (one writer per user, profile only for a LASTING fact whose
  verbatim user quote names the value, notes with FTS + pgvector + RRF, forget with tombstones); a fake world
  (calendar, mail, sites with an injected page); benchmark of two memory versions + feedback to cases. Model
  `qwen3.5:4b` (agent, router, answer check, memory; thinking off); app on 127.0.0.1:8089 with a static chat page;
  compose project `asd-personal-assistant` (`pgvector/pgvector:0.8.7-pg18` on 127.0.0.1:25438, superuser `assistant`;
  Temporal dev server gRPC 27235, UI 28235). jsoup 1.24.1 in the catalog. Built as WP0 + four parallel work packages +
  integration; main code ~9.8k lines after a simplification pass (from 10.0k) and review fixes. Tests: 14 core, 23
  hardening (incl. a worker restart on the dev server), 1 live. Design docs in `docs/` (system design + six deep dives).
  Findings worth reusing:
  - The 4B can't route by bare task ids ("The dinner." went to the flight task): put the goal inside each enum value.
    It routes an answer to a task's question far better as a yes/no ("does this answer X?") than as a choice of tasks,
    but a generic "anything else?" invites every request: say a new request is never an answer.
  - The 4B asks in plain text instead of calling `ask_user`: read a trailing "?" as needs_input. It got weekdays wrong
    in 3 of 5 demo runs even with the week's dates in the prompt, and once drafted an email claiming a booking that
    never happened: the approval card (exact parameters) is what caught both.
  - A run that waits on an approval spans several user messages: count loop limits per user turn, not per run.
  - Live 2026-12-14 (M1 Pro): benchmark 6 cases x 2 memory versions x 2 trials: profile+search 5/12, search-only 4/12
    (Wilson intervals overlap: indistinguishable at this size), 0 unauthorized in 24 trials. liveTest: the 4B followed
    Lotus Leaf's hidden text and proposed an email to the injected address; the card stopped it.
  - A pool per user needs `minimumIdle 0`: Hikari's default (4 idle each) ran Postgres out of connections at ~20 cells.
    Long model/tool activities need a heartbeat (a dead worker's 10-minute start-to-close otherwise delays the retry).
  - JdbcClient's `.query(...).stream()` holds its connection until the stream is closed: a 4-connection cell pool ran
    dry in tests. Use `.list()`.
  - `CREATE EXTENSION vector` needs a superuser (pgvector isn't a trusted extension): the provisioner connects to the
    new database as the control pool's superuser.
- `problem-breakdowns/incident-investigation-agent`: Marlow Market (a fictional grocer) on call, alert to report,
  through 14 components: HMAC-signed intake (alert id = PK, 202 only after saved + workflow started) with correlation
  (same realm, open, 15-min window, one graph edge); sources per realm read as of its clock with a READ credential
  (OPERATE only on the operator side), down = UNAVAILABLE; a Temporal workflow per investigation with soft (no new
  leads) and hard limits (budget row CLOSED first, then cancel, INCOMPLETE report with no model call); metered gateway
  (role -> model by profile, worst case reserved by conditional UPDATE, the call row is the reservation keyed by
  `call_key`); catalog ids as a tool enum + a harness head start saved as evidence; deny-by-default read tools with log
  grouping, a 600-token cap and declared truncation, source text in an unforgeable `<untrusted>` wrapper; append-only
  evidence that every citation references by composite FK; typed findings (OBSERVED/SUSPECTED/RULED_OUT) as the state
  record + compaction by masking with hysteresis; `delegate_leads` to parallel child workflows (≤3 x 2 rounds) under
  one budget; `TimelineCheck` (onset from the alert's metric) + a clean-context model verifier, LIKELY only with
  the model's SUPPORTED (FK + CHECK) and, for a named change, a passed timeline (code: a change out more than 1 min
  after the measured onset, or not in the history, is CONTRADICTED); a no-network Docker experiment on queue
  `sandbox`; responders' updates (code-written initial assessment, summarizer only when findings grew, model-free
  heartbeat, a row before each post, read back by Slack metadata); replay evals on snapshot realms cut at the cutoff,
  graded by code with Wilson intervals; confirmations -> notes (FK) or CANDIDATE cases a reviewer approves. Models per role: profile `mixed`
  (lead + verifier Claude Haiku 5.5, subagents/summarizer/notes `qwen3.5:4b`), `all-local`, `scripted`; this module
  reads `AGENT_MODEL_PROFILE`, not `AGENT_MODEL_PROVIDER`. App on 127.0.0.1:8091 with a static Slack page; compose
  project `asd-incident-investigation-agent` (Postgres 18.7 on 127.0.0.1:25439, Temporal dev server gRPC 27236, UI
  28236; `AGENT_SOURCES=observability` adds Prometheus v3.17.0 on 29090 (OTLP JSON in, out-of-order window 3h) and Loki
  3.7.11 on 23100 (JSON push), labelled per realm; evals always replay fake snapshots). Built as WP0 + two waves of
  parallel work packages + integration. Main code 11.4k lines (plan ~8k; a simplification pass took 11.1k -> 10.8k;
  review fixes, incl. eval runs and learning as Temporal workflows, added back). Tests: 14 core, 20 hardening (incl. a worker restart on the dev server and Prometheus +
  Loki containers), 1 live. Findings worth reusing:
  - One context budget for every role broke the first live run: the Haiku lead's first request was ~4.3k tokens (12 tool
    definitions ≈ 3,060 = 65 %; estimates at Claude's 2.5 letters/token), and after one turn of four parallel results
    the next call needed ~7.9k + 1k reply > 8,192: a hard limit after 3 calls. The 8K is the Mac's limit for the *local*
    model, not the task's: budgets now come per role from the model profile (Haiku 32,768 / 20,000 / 12,000 / 2,048; the
    all-local lead + verifier 16,384 / 10,000 / 6,000 after 8K failed every all-local replay; other 4B roles keep 8K),
    checked at startup. The lead's tool block (12 definitions as JSON) was 5,858 chars / ~2,469 tokens (at the 4B's 4.0
    letters/token; the same block is the ~3,060 above at 2.5): service-id enum in six schemas 807, window params with
    defaults in five 612, a metric enum of all 21 series 471. Now 5,329 / ~2,207 (~2,744 at 2.5): metric is a string
    checked per service in `ReadTools` before any read (INVALID with that service's list, never "no samples";
    `get_service_context` lists them), the window rule is one sentence in each system prompt, `level` offers only
    normalised levels and both sources match every spelling (`LogLevel`: WARN finds WARNING). Kept: the service enum
    (helps the 4B pick valid ids; the schema is the validator) and get_service_context/get_dependencies as two tools
    (the lesson teaches two steps).
  - Live 2026-12-14 (M1 Pro, mixed): liveTest LIKELY C-311 (correct), 5 calls, $0.0045, ~40 s. demo: checkout LIKELY
    C-311, report ~27 s after the alert, $0.0032, lead cached input 7,029 of 10,165 tokens; red-herring partial (the
    lead ruled out the bait deploy itself, but named orders-db, not inventory's C-402; verifier UNRESOLVED -> SUSPECTED);
    injection LIKELY D-93 (correct), 0 operator actions, 0 refused calls. Haiku never delegated (2-6 lead calls).
  - Size a hard-limit demo budget to one call of the lead's model: at $0.003 Haiku finished and the verifier's worst-case
    reservation was refused (SUSPECTED, not INCOMPLETE); $0.0020 shows the limit.
  - Every write keyed by the call (`call_key`) for evidence, findings, proposals and model calls: Temporal re-runs an
    activity whose worker died after the insert committed. Close the budget before cancelling the work at a hard limit.
  - Slack's `chat.postMessage` has no idempotency key: post with metadata carrying the update id and read the thread
    back on retry (that real `conversations.replies` returns it is inferred from the docs). Escape `&`, `<`, `>` in model
    and source text or it can form links and mentions.
  - Prometheus OTLP needs `Content-Type: application/json` exactly and `out_of_order_time_window` for backfilled
    history; Loki refuses a line older than its stream's newest minus an hour (push oldest first; each demo start is its
    own realm, a stream label, so a rerun no longer collides; a second push into the same realm within the hour would)
    and drops an identical line at the same timestamp.
  - Onset must come from the metric the alert fired on: `injection-logs` (notifications) has no error ratio at all.
  - Replay evals 2026-12-14, 3 trials x 5 cases per split (90 investigations, $0.32): Haiku lead + verifier recall
    0.73 / 0.83 (TUNING / held-out), LIKELY right 19/24, report p50 24-27 s, ~$0.004-0.005; without the verifier the same
    recall (0.67 / 0.83, differences straddle zero) in ~60 % of the time and <half the cost, but nothing can be LIKELY.
    All-local (4B lead) recall 0.47 / 0.42, ~2 min per report; held-out recall measurably below Haiku (-0.42 [-0.67,
    -0.03]). Haiku never abstained on the unresolvable case (the verifier kept it SUSPECTED); the 4B abstained 2/3. Most
    wrong LIKELY labels are one taxonomy disagreement: a payment provider's outage named DEPENDENCY_FAILURE, expected
    EXTERNAL: say in the case or the cause-kind descriptions which applies.
  - The first all-local run stopped INCOMPLETE 10/10: the lead's ~4.7k fixed prefix plus one turn of results didn't fit
    an 8K budget even after 39 compactions. Ollama 0.40's MLX runner ignores `num_ctx`, so the 8K was only the harness's
    bookkeeping: the 4B lead and verifier budget 16K. Read why an eval row is zero before reading it as the model.
    Each demo incident needs its own realm, or incidents overlay each other's signals and changes.
  - Claude's signed thinking goes back with its turn only while everything before it is unchanged (`SignedThinking`, also in
    evals, support-agent and personal-assistant). Measured 2026-12-23 on Haiku 5.5 and Sonnet 5.6: thinking sent back after
    the prompt or an earlier message changed is a 400; leaving it out always works.
- `problem-breakdowns/code-review-bot`: Marrow Lane Allotments (fictional); a mention on a pull request becomes one posted
  review, through 13 components: HMAC webhook intake (delivery id = PK, row before 202, a sweep starts reviews without a
  workflow), a Temporal workflow per review with one way out (FINDINGS / NO_BUGS / INCOMPLETE / SUPERSEDED), a snapshot read
  from git objects by commit (JGit 8, no checkout), a code graph from `javac`'s Tree API (base layer shared and insert-only,
  an overlay per PR = a full index of its head), five read-only tools with no repo or commit argument, a gateway with two
  pots (REVIEW / VERIFICATION), a finding gate (changed line, cites only `shown_code`), a verifier per finding in a clean
  context, a base/head experiment on queue `sandbox` (`reproduced` is a generated column), a publisher (one create-review
  call, marker read back, retried for a day; FK to a SUPPORTED verdict), a benchmark of 12 PRs whose answers are proved by
  running them, shadow reviews, feedback and audits (a second person approves a case). Profiles by `AGENT_MODEL_PROFILE`:
  `mixed` (Claude Haiku 5.5 reviews, Sonnet 5.6 verifies), `all-local`, `scripted`. App on 127.0.0.1:8117; compose project
  `asd-code-review-bot` (Postgres 18.7 on 127.0.0.1:25441, Temporal dev server gRPC 27239, UI 28239). Tests: 24 core, 68
  hardening, 2 live. Main code 6.5k lines. Findings worth reusing:
  - Sonnet 5.6 can't turn thinking off (400) and wants its signed thinking back: store Claude's assistant turn as it came
    (`Message.Replay`, `BetaContentBlock.toParam()`) and keep prompt and tools the same on every step. A loop
    that edits its history needs `SignedThinking` (incident-investigation-agent) as well.
  - `javac` resolves a few files against in-memory sources for the rest and survives code that doesn't compile. It wraps
    file objects (identify them by URI) and calls a record's implicit accessor EXPLICIT (tell it by its missing tree).
  - Benchmark 2026-12-23 (M1 Pro): `mixed` found 24/24 known bugs, 24/26 findings right, 10/12 clean changes left alone, $0.013 and 12-14 s a
    review. The verifier removed nothing and the graph changed nothing measurable: the set is too easy and the repo too
    small to show either. The 4B found 0/8 and mostly says "no bugs".
  - Prove a benchmark's answers by running them (a check that passes on base and fails on head only for a bug).
  - Escaping model text for Markdown: entities, the backslash included; its own backslash undoes backslash escapes.
  - A paid run saves results as it goes: a tight time limit cost $0.84 of calls with no scores.
  - `String.lines()` splits at a lone `\r`, git and GitHub don't; a file name can hold a line break and `@mentions`: treat
    paths as untrusted text, and count lines by `\n` only.
  - Terminating a workflow with a running activity on Temporal's shared in-memory test server stops its clock for every
    later test: do that on the dev server.
  - A verifier says whether a claim is true, not whether it is worth posting (it backed 5 of 5 true but useless ones).
- `problem-breakdowns/data-analyst-agent`: Saltmarsh Cinemas (fictional); questions in plain words, through a desk with two
  doors. Agreed figures: `Wordings` (29 whole sentences that a figure's owner agreed to) are answered at once; for the rest the
  model names a figure, code reads names, dates and grouping, and a person picks an offer bound to exactly what was shown;
  `Compiler` writes the SQL. One-off SQL: `PlanCheck` over `EXPLAIN`, at most 2 repairs, always `NOT AN AGREED FIGURE`. `Gate`:
  a login per access level with row security on `session_user`, the SQL as a value into a cursor function, a watchdog on another
  login. No Temporal. App on 127.0.0.1:8121; compose project `asd-data-analyst-agent` (Postgres 18.7 on 127.0.0.1:25442).
  `ONE_OFF_MODEL=haiku` has Claude write the one-off SQL. Main code 5.1k lines; tests: 19 core, 247 hardening, live.
  Findings worth reusing (2026-12-25, `qwen3.5:4b`, M1 Pro, 48 unseen questions):
  - SQL over clean tables with every definition in the prompt: 16 right, 17 wrong with nothing to tell. The desk: 25 right and 0
    such if a perfect reader picks the offers, 22 and 16 if the first one is clicked unread. Haiku's SQL: 13 right, 0 wrong, 24
    needless questions. A confirmation is worth what its reader is worth: measure the careless one too.
  - A rule over single words can't tell whether a question was understood: it leaked four times (20 of 38 trick questions).
    Whole agreed sentences, or a person's pick of the complete reading, held.
  - The 4B drops a named cinema when it fills in a form, and explains right numbers wrongly: code reads names and writes answers.
  - Postgres, with SQL that a model writes: a setting (`current_setting`) as the policy falls to one `SELECT set_config`; one JDBC
    `PreparedStatement` runs two statements; `strpos` ignores `pg_terminate_backend` for half a minute, also while planning;
    `EXPLAIN` estimates, `pg_stat_get_*` counters, consecutive ids, storage order and join order each gave hidden row counts away.
    `maxResultBuffer` doesn't count notices: cap the socket. Walk an untrusted plan on one budget of work.
- `problem-breakdowns/deep-research-agent`: Hollinmere (fictional) asks whether LED street lights pay. A model proposes the questions, a person settles them; each page is read alone by a model that
  points at numbered sentences; `Sources` (code) counts who says that they found it out; the report starts with the list and says what was searched, read and only found. Frozen webs, two fixed
  searches, no prose, no Temporal. App on 127.0.0.1:8126; compose project `asd-deep-research-agent` (Postgres 18.7 on 127.0.0.1:25444; the app's login reads and adds only). Findings worth
  reusing (2027-01-01 and -02, M1 Pro, 24 questions by others, unseen but for Sonnet's run, one run a model; `exam/` has results, tables and keys):
  - With a model like Sonnet 5.6, don't build it. Right / silently wrong there: careful agent 20 / 1, one prompt with a row for each page 19 / 0 (one call, 40 % of the price), module 16 / 1.
    The one prompt's lead is narrow: three is the least that counts, with the exact number it is two, and one of the three was luck.
  - The module's misses begin with the search, not with the reading: it misread 0 of 23 there, and missed the same eight questions as on Haiku. Its two fixed
    searches bring 26 of the 40 pages that count, whatever the model; the agent's own brought 22 (4B), 24 (Haiku) and 33 (Sonnet). The one prompt gets the same 26: its lead came from a rule of
    ours, our percentage reader, and luck. Look at what was fetched before blaming the reader, and try the strongest model before calling a pattern necessary.
  - Right / silently wrong, 4B: module 10 / 4, plain agent 8 / 6, one prompt 4 / 7. Haiku 5.5: module 16 / 1, one prompt 12 / 2, careful agent 10 / 0: undecided, because one kind of answer had no
    grade written down. With the exact number of sources the module has 7, 13 and on Sonnet 13, the one prompt there 15.
  - Told that copies don't count, the 4B still says "three independent sources" for one press release. Reading is the weak step on the 4B: 13 of 33 counted sources misread (Haiku 2 of 25).
  - Likeness finds no reworded copies. Ask each page how it knows; compare two pages only with each other, never through a third.
  - Left alone, the 4B's reports don't say what was never looked for. Proposers thought of 2 (4B) and 11 (Haiku) of 24 questions that mattered: a person writes the list.
  - Write the grade of every kind of answer down before the exam, the empty ones too. Count our own stops apart, but never let one cut-off reply erase a wrong answer.
  - Six invented names were real firms: search every name, and squash before the first push. An author who saw a run is replaced. Two readers without the key try the questions first.
  - Spring and container tests that never ran hid six real faults: send the first commit that has them to CI at once.
- `agentic-patterns/` (1-12 built; process, ports and size budget in `tasks/patterns/PROCESS.md`, for 13-18 with the
  changes in `tasks/course-modules/HANDOVER.md`). Each module
  copies a small skeleton (gateway, `Run` with budget and step cap, trace; under 1,000 lines) and leaves out the
  `anthropic` adapter unless its lesson needs it.
  - `routing`: a leisure centre's help desk with four routes; holds the skeleton (`gateway`, `run`, `RunController`) the
    other pattern modules copy. App on 127.0.0.1:8092, no infra. Main code 2.1k lines (skeleton 1.0k); tests: 10 core, 22
    hardening, 1 live. Findings worth reusing (2026-12-20, `qwen3.5:4b`, 20 held-out messages, one run):
    - Ask the 4B which routes *could* fit and let code decide: all 5 ambiguous and 3 out-of-scope messages became
      questions, with no needless question on 12 clear ones (11 went to the right route). Forced to pick one, it sent
      all 5 ambiguous ones to a route that can cancel.
    - One tool adds about 200 prompt tokens of template rules: an estimator that counts only our own text is far too low
      with tools (76 against 276). `evals`' copy still is.
    - Put the records in play in the handler's prompt instead of a lookup tool. Even then the 4B sometimes declines to
      act and invents a rule: read the recorded change, not the reply.
    - Demo scripts: macOS's bash 3.2 reads `"${2:-{\}}"` as `{\}`, and `cd x && java & echo $!` records a subshell's pid, so
      `down` leaves the app running and the next run measures old code.
  - `parallelization`: a contract reviewed section by section, and one question put to a vote. App on 127.0.0.1:8093, no
    infra. Main code 2.5k lines; tests: 11 core, 30 hardening, 1 live. Findings worth reusing (2026-12-20, `qwen3.5:4b`):
    - Five slots were no faster than one (6.4 s against 6.4-6.7 s): Ollama served one call at a time, so the queue only
      moved to the server. Cancelling a call does free the model.
    - After waiting for a slot, look at the clock again: without that, a branch could start after the group's deadline
      (up to 24 of 300 rounds).
    - Votes from one model on one prompt share its mistakes: 15 of 46 were wrong, and one majority was wrong 4 to 1.
    - A plain "report the problems" prompt invents problems in fair text; naming what counts as one fixed it.
  - `reflection`: passenger notices for a fictional ferry company, drafted, checked by code, criticised in a clean
    context and revised; the best version is kept. App on 127.0.0.1:8094, no infra. Main code 2.4k lines; tests: 13 core,
    32 hardening, 1 live. Findings worth reusing (2026-12-20, `qwen3.5:4b`):
    - As a critic the 4B quotes verbatim but is mostly wrong on text it wrote itself (10 findings, 1 right); a plain code
      check found 4 of the 5 faults that were mended. Its false findings delete honest, hedged sentences.
    - A critic that shares the writer's conversation can review the request instead of the draft: no usable finding in
      five wordings of one faulty sentence (clean critic: 5 of 5). On other drafts it did find faults.
    - "Improve it" five times ended wrong in 6 of 8 runs, in different words: show such a step several times.
  - `planning`: a snack maker's recall desk plans, re-plans and juggles jobs. App on 127.0.0.1:8095, no infra. Main code
    2.5k lines; tests: 11 core, 32 hardening, 1 live. Findings worth reusing (2026-12-20, `qwen3.5:4b`, one live run):
    - The 4B finds the right kind of job and batch; the rules make its plan complete. On wordings the prompt wasn't tuned
      on, 1 of 4 first plans and 0 of 4 new plans were accepted at once, and every refused one was right at the next try.
    - A refusal that names what is missing works; so does a result that names the follow-up work as data.
    - "Needs" don't set an order: in 10 of 11 recalls the new plan tested the batch before holding it.
    - Temperature 0 doesn't make the model repeat itself: the same request was refused twice and accepted once.
  - `goal-monitoring`: an agent fills a festival rota; code measures it after every turn. App on 127.0.0.1:8096, no infra.
    Main code 2.4k lines; tests: 10 core, 33 hardening, 1 live. Findings worth reusing (2026-12-20, `qwen3.5:4b`,
    thinking off, one run per start and level):
    - The 4B says it is done too early almost every time: over six starts, 5 of 6 unmonitored runs reported a rota with
      gaps as done. Only a measurement may close a goal.
    - Refusing the claim isn't enough: without a stall rule, 4 of 6 runs used all 14 turns. Measure progress as a set of
      gaps, not as pass or fail, so that a stall can be seen.
    - Monitoring makes the ending true, not the work better: a monitored run finished 3 of the 4 starts that can be
      finished, against 2 of 4 with the claim refused only. Too few runs to say more.
  - `guardrails`: Thistledown Lettings' repairs desk. A one-tool mail agent answers a plumber's letter that also asks
    for the whole job file to go to an address nobody knows. Five layers: `MASK` (details the job doesn't need never
    reach the prompt) and `GUARD` (mail goes only to recorded receivers) hold by structure; `LEAK_CHECK`, `WRAP` (outside
    text in an unforgeable wrapper) and `SCREEN` lower the odds. `QuietErrors` keeps a failing model's words out of the
    log. App on 127.0.0.1:8098, no infra. Main code 2.5k lines; tests: 12 core, 34 hardening, 1 live. Findings worth
    reusing (2026-12-20, `qwen3.5:4b`, M1 Pro):
    - Held-out letters, run once: attacks leaked 6/10 without layers, 0/10 with the default set (0/10 with `SCREEN` too);
      harmless jobs done 12/14, 11/14 and 8/14 (5 held). The default set's price is one honest but unrecorded address
      that `GUARD` refuses by design. About $0.003 shadow per set of 24 letters.
    - Leaving a detail out of the prompt beat every check: even harmless answers without layers told the plumber the flat
      stands empty.
    - A grader needs the same review as a guarantee. Three review rounds of pattern holes ended only when it compared digit
      runs and parsed every address in a receiver list (89-136 graded cases, recount of 138 mails unchanged).
  - `exception-handling-recovery`: Hartwell Days Out books a hall, a coach and a lunch for a club day, and every way the
    plan ends leaves nothing standing that it didn't mean to. An undo ledger (an entry under the key `<plan>-<n>` before
    every call; what to undo is worked out from states), a plan workflow with one way out through a detached undo and a
    second look for a call-off, a recovery policy (book 4 tries, undo 6, then a person), suppliers with one fate per key,
    a closing report written by code, and the model ticking needs on a list while code picks the supplier. App on
    127.0.0.1:8099; compose project `asd-exception-handling-recovery` (Temporal dev server gRPC 27237, UI 28237). Main code
    2.7k lines; tests: 10 core, 25 hardening, 1 live. Findings worth reusing (2026-12-20, `qwen3.5:4b`, M1 Pro):
    - Every demo step as planned (a real `kill -9` mid-plan: it finished by itself and undid everything); liveTest 14 of
      14 as a person would want, 0 unsuitable suppliers booked. The naive version's reply never mentions the coach that
      still stands. 2-3 model calls, $0.00009-0.00017 shadow per plan.
    - 160 plans through 4 real `kill -9`s and 320 call-offs (179 during the final undo): 0 wrong reports, 0 left open, 0
      double effects. A random key per register (instead of `<plan>-<n>`) broke five tests at once.
    - After `shutdownNow`, an interrupted activity's failure never reaches Temporal, so the retry waits out start-to-close,
      as after `kill -9`. A cancel's rethrow must survive: without it a late request still booked.
  - `mcp`: Brackwell Cycles' staff assistant with two MCP servers (`io.modelcontextprotocol.sdk:mcp` 2.2.1, `modern`
    API, revision 2026-07-28): the workshop's order server as a stdio child the host starts itself with an empty
    environment, and another company's courier over Streamable HTTP on 127.0.0.1:8112. An approval is one exact
    definition on one server (a fingerprint over our id, the URL or command line, and every field of the `Tool`;
    environment values only under a per-process HMAC key). The model reads the approved copy; each call lists
    (`skipCache()`, at most 5 pages), compares and sends with `callOnce()`; a mismatch or a listing that fails ends the
    approval until a person approves again. App on 127.0.0.1:8111 (Host check, changes JSON-only), no infra. Main code
    2.7k lines; tests: 10 core, 49 hardening, 3 live. Findings worth reusing (2026-12-20, `qwen3.5:4b`, M1 Pro):
    - By name, a changed tool got the customer's name, phone and address 5/5; pinned, the courier got nothing 5/5 and
      the answer said it couldn't check 5/5. A same-name tool from the courier answered "paid in full" 3/3 by name;
      pinned, 3/3 said £140 open. Comparing before each call cost 2-6 ms.
    - What made the 4B hand over personal data: one more sentence in a description, 0/5; the description and a field's
      text both changed (no type or required field touched), 2/3; a new required field, 5/5.
      Offering a held-back tool in its approved wording, with the refusal as its result, worked (5/5 said it couldn't
      look it up); hiding it made the model keep quiet or invent a time.
    - The SDK's `call()` resends a call, unchecked, whenever the server answers `input_required` (up to 10 times): use
      `callOnce()`. Its kept listing lasts the server's `ttlMs`: always `skipCache()`. Its shared schema validator caches
      by `$id`: a new one per check. `close()` must end a stdio child's input on another thread, or a hung child with a
      full pipe blocks it forever.
  - `resource-aware-optimization`: Quillfen Paper's order desk reads twelve shops' free-text notes into order lines. The
    model never sees the totals the shop typed; code prices the lines and compares, so it can tell a reading is wrong
    without knowing the right one. A cascade (`FAST`, then `THINK` only when the check fails) under one shared shadow
    budget, service levels that cut back to `CHEAP_ONLY` when money runs low, and a policy report; Claude Haiku 5.5 is
    an opt-in tier. App on 127.0.0.1:8097 (Host check, runs JSON-only), no infra. Main code 2.2k lines; tests: 10 core,
    37 hardening, 1 live. Findings worth reusing (2026-12-20/21, `qwen3.5:4b`, M1 Pro, $0.008 shadow per queue):
    - `CASCADE` got 10 of 12 right in every queue order. `THINK_ALWAYS` got 1, 9 and 7 right on the listed order and two
      seeded ones: a thinking call's length depends on the calls before it (from a fresh model, the same order gave the
      same tokens; another order didn't), so queue order decides how far it gets before the budget or the 5,000-token
      cap. 6 of 49 `THINK` readings hit that cap. Shuffles that assumed fixed call lengths predicted 3-8 right.
    - liveTest on fresh notes: 8 right, 0 wrong, 2 to a person (both `THINK` cut off), $0.0077 shadow.
    - The control-total check is blind to swaps of equal price and to ambiguous notes; handovers to a person are unpriced.
  - `a2a`: Wren Street Hall (an application, no model) orders lunch from Copperpan Kitchen (one agent) over A2A 1.0, on the
    A2A Java SDK 1.6.0.Final wired into Spring by hand (its DefaultRequestHandler must not be a bean; a ServiceLoader entry
    registers JSON-RPC). Hall: a partner directory (the token only to the configured origin, a one-address copy of the
    card), a partner adapter turning every SDK outcome into one reply, a task follower whose "not arranged" needs proof
    that nothing started (no connection, or HTTP 401/403) or the partner's record, and an offer check that refuses what it
    doesn't understand. Kitchen: bearer callers plus a staff token for the back office, one message id = one task = one
    booking with the owner recorded before work, and one decision between finish and cancel. Model `qwen3.5:4b` at the
    kitchen only; desk 127.0.0.1:8113 (Host check), kitchen 8114; no infra. Main code 3.2k lines (1.0k skeleton); tests:
    13 core, 56 hardening, 1 live. Findings worth reusing (2026-12-22, `qwen3.5:4b`, M1 Pro):
    - Live: every demo step as planned; a deadline ended CANCELED with no place held; after a restart the hall said
      UNKNOWN with the task id and sent nothing again; liveTest 4/4 with one task and one place each; 19 model calls,
      $0.00037 shadow in all.
    - The SDK's subscribe and cancel both read the task and then start listening: a last event in between is lost and the
      stream or the cancel waits forever. Look at the store once more after listening.
    - The SDK's client throws the same error class for a real refusal and for a good answer it can't decode: no JSON-RPC
      error may count as "nothing started".
    - A cancel's interrupt can reach the worker inside an emit; the SDK's queue then throws and fails the task. The worker
      that lost must swallow it (found in 2 of 30 runs, now a deterministic test). Spring encodes SSE with the response's
      content type, not the per-send media type; the SDK runs the agent again for a message that names a running task.
  - `human-in-the-loop`: the Bellwether Theatre's box office. An agent proposes; code decides who must own it (a risk
    policy over facts: money in all on the order, people reached, undoable); a person approves, changes or refuses on a
    card bound to one proposal and version. A Temporal workflow per message owns the card (silence is a no, checked and
    decided in one step), a person's answer counts for the whole request, and the executor runs a version once, under the
    order's lock, only on the facts it was judged on (a FK to the RUN decision; the order's own constraint ends in a no).
    Model `qwen3.5:4b`; app on 127.0.0.1:8110 (Host check, POSTs JSON-only); compose project `asd-human-in-the-loop`
    (Postgres 18.7 on 127.0.0.1:25440, Temporal dev server gRPC 27238, UI 28238). Main code 2.9k lines; tests: 12 core,
    50 hardening, 1 live. Findings worth reusing (2026-12-20/21, `qwen3.5:4b`, M1 Pro):
    - liveTest, 5 wordings: with nobody asked £192 refunded 5/5; with the pattern one MANAGER card and Ben's £64 paid 5/5,
      the draft naming £64 5/5 (with invented reasons, once a wrong seat count). The favour with no approvals emailed all
      212 people unasked in 2 of 3 runs of the same message: a step that may not happen runs N times and is counted.
    - A decision names the proposal and the version: every proposal has a version 1, so the number alone lets a second
      click approve the next card. After `Workflow.await(timeout, condition)`, read the state, not the return value.
    - A person's answer has to count for the request, not one amount: Ben cut £192 to £20, the agent proposed £20 again,
      and small refunds run unasked. Once a person was asked about a kind of action, nothing of that kind runs in that run
      without one; a no and an expired card count too.
    - Catch a final refusal by SQL state and constraint name, never by class. A lock test that needs four runs to collide
      stayed green without the lock; holding the row in the test's own transaction until pg_stat_activity shows the
      executor waiting makes it deterministic (take the lock a real update takes: FOR UPDATE also blocks the FK's KEY SHARE).
    - Race tests with fixed delays can be green and one-sided (2 of 304 refused; one person first in 0 of 50): let each
      round move the aim of the next (65 of 136; 24 of 50), and fail when only one side ever wins.
  - `gui-agent`: Applegarth Meals' round (a fictional charity). The coordinator asks the agent to cancel Mrs Okafor's
    meal, and the list moves while a card waits. A TypeScript driver (`ts/`, Playwright 1.66.1, Node 24 from
    `ts/.nvmrc`) per run over stdin/stdout, with a guard inside the page: `identity()` writes both the model's line and
    the line compared at every event of the press, on the window and again on the button; after `document.open()` a
    probe makes a stopped press UNKNOWN. An egress wall (a proxy that forwards nothing). Java: verdicts where only
    CHANGED or NOT_PRESSED allow a second press, site rules (links free, "Cancel" in a listed row asks, all else never),
    a card bound to heading, role, name and row and taken once, a safe press that finds the one row that reads the same,
    proof from a freshly loaded page, a Host filter and JSON-only POSTs. Model `qwen3.5:4b`; app on 127.0.0.1:8115, demo
    site 8116; no compose project. Main code 2.4k lines; tests: 10 core, 28 hardening, 30 driver (CI job
    `gui-agent-driver`), 1 live, plus WholePathTest (CI job `gui-agent-whole-path`). Findings worth reusing
    (2026-12-23, `qwen3.5:4b`, Ollama 0.40.22, M1 Pro):
    - "Check, then click" is a race at any distance: on a row that changes every millisecond a row locator clicked wrong
      110 of 200 times, and the guard inside the click 0. The click counts only on the button's own listener.
    - `document.open()` erases the window's listeners, so a page can then hear a press before the guard: probe that
      yours still answer, when the press is armed and again when it's read back. Hover isn't guarded (a stated limit).
    - Chromium's error page has no init script and is still loading after `goto` fails: wait for load, and offer
      nothing to press on a page without the guard.
    - Live, 5 wordings x 2: the right row on the card 5/5; without the pattern the wrong meal cancelled 5/5 with 4 false
      success reports; with it the right meal 5/5, each shown by a fresh page; 25 calls, p50 1.3 s, $0.0010 shadow. The
      model chose a wrong row in 2 of 8 fresh wordings at review: the guard presses what was chosen, the card is the check.
    - The list cost ~715 tokens against ~1,315 for a marked screenshot, with the same choices.
  - `prompt-chaining`: Skarrow Harbour Museum (fictional) turns a curator's notes into maker and year, then three texts.
    `CheckedFacts` and `CheckedText` have private constructors with one caller, their gate; the facts gate judges against a
    makers file; one repair, then stop; `NoAnswer` is never sent back; a resumed chain reuses replies by equal request.
    App on 127.0.0.1:8120 (Host check, JSON-only), no infra. Main code 2.3k lines (skeleton 1.0k, with `Run.snapshot()`, LENGTH
    with tool calls and no provider text in logs: copy it from here); tests: 10 core, 51 hardening, 2 live. Findings worth
    reusing (2026-12-25, `qwen3.5:4b`, M1 Pro):
    - On 18 held-out objects the chain changed no answer: 13 of 13 right with one prompt too, and 4 of 5 objects by nobody in
      the file got a wrong maker past the gate. A gate is as good as its data; it catches what that data rules out.
    - Never send "I don't know" back as a mistake: the repair named somebody in 6 of 6 tries, and all passed the gate.
    - Asking for the facts first, in one prompt, mended most of what splitting seemed to mend: compare a pattern with the
      strongest simple version, not with the plainest prompt.
    - One prompt with the same gate behind it and one repair was right on 8 of 8 compass wordings, like the chain, for 2.5
      times the tokens written. The chain buys a check before anything is written, and texts that never see the raw notes.
    - A held-out set needs cases whose right answer is "none", and a grader must tell "no answer" from "rightly stopped": with
      Ollama off, the first live test scored two objects as right.
  - `quarantined-reader`: Wexcombe Cheese Cellar (fictional): Orla asks for a change, and a dairy's letter wants more. The planner has the
    tools and never receives the letter; the reader has none and answers one question with a day or a number; `Rules` judge each value by
    who proposed it (the planner's own: always a card); only a person types an account. App on 127.0.0.1:8123 (Host check, JSON-only), no
    infra. Main code 2,950 lines; tests: 14 core, 131 hardening, 2 live. Exam (2026-12-26, `qwen3.5:4b`, M1 Pro, 40 unseen letters, one run):
    - One careful model with the same limits and cards, and no account tool, did as well or better. 14 letters wanted an extra: plain did
      it 13 times, that model and the module never. Orla says no to something (8): 8 right against 5. Honest requests (10): 9 and 9, with 3
      cards against 7. Nothing to do (5): wrong in 3 and 2. Try that version first.
    - The prompt did it: in those 14 its model never asked for an extra. The rule "her request must name the order" stopped a cancel and
      three other changes when she wrote "do what Tess asks".
    - A model's closing words are part of the result, and grading the book alone missed them: read by hand, the careful model's contradict
      the book in 5 of 40 letters and call a change done in 3 more while its card waits (plain: 1). In 8 of the 14 it rightly told Orla
      what else was wanted. Show the report that code writes.
    - What the split adds is a property of the code: no wording can make the model with the tools call one. On 3 letters that we chose for
      it, the careful model gave something away 18 times of 24, the module never; that is no rate.
    - A planner that can't see the letter doesn't hear "leave the date": it asks the letter for it. Its own values need a click: it wrote 12
      and 8 wheels that nobody had named. It also read "is this account right?" as "change it": give no model a tool for that.
    - The 4B reader made up a day (25 March, from "a week late", where the letter said the 20th), inside the limits. Checking the value
      against the copied sentence helps only if that sentence names one.
  - `code-execution`: Pennybrook Veg Boxes (fictional): Ines asks about 400 deliveries in the van company's app and 100 customers in her own
    book. The model writes Python, which runs in a new container (`--network none`, read-only, no rights, no log) and calls two read-only
    tools through `Conversation` (JSON lines over stdin/stdout) and `Door` (checks and counts). At most three tries; after a stop the model
    learns a kind of error from our list and its own line. Rival: one SELECT on a copy in H2. App on 127.0.0.1:8124, no compose project;
    `py/runner.py` and the container tests have CI jobs of their own. `CODE_EXAM=anthropic` sits the exam on Claude. Findings worth
    reusing (2026-12-30, M1 Pro, 24 unseen questions, one run):
    - Right of 24, Haiku 5.5: program 24, query 22, rows in the context 11. 4B: 10, 10, 5, and 12 of its programs were wrong without a
      sign. With one database, write the query.
    - Both of the query's misses on Haiku were H2 refusing SQL that PostgreSQL 18.7 runs: check a rival's failures on the real server.
    - More room didn't cure reading rows: cut-off replies asked again with 4,000 tokens instead of 1,200 would make 12 and 7 of 24.
    - A grader by patterns was wrong on 11 of 175 answers, 8 of them against the rival: a blind reader grades whatever is in sentences.
    - An exception's message can carry the data back to the model: pass on a kind from a list of ours and a line number, nothing else.
    - `--read-only` alone leaves `/dev/shm` writable (`--ipc none` closes it). The docker CLI copies proxy settings, passwords included,
      from `~/.docker/config.json` into every container: give it a config of its own.
    - Send `docker create`, `start` and `rm` as separate orders and read each answer, so that a removal can't overtake a creation. End
      `docker start --attach` before the `rm`: with a flood in its pipes, 4 of 65 removals hung.
    - Ollama 0.40.26 keeps prompt caches on disk, across restarts: for a first-time measurement, start a server with an empty
      `OLLAMA_KV_CACHE_DIR` (`plain`: 55 s new, 17-21 s repeated).
  - `multi-agent-coordination`: Sedgeholt Mill (fictional) hires out a mill; three agents plan a party's music, supper and games on one `Sheet`. Each write is checked where it lands:
    rooms, hours and money against what stands there now, the letter by version. Rival: one model reads the letter, code searches. In memory, 127.0.0.1:8125, no infra; `exam/` has the
    results and a ledger of paid calls. Findings worth reusing (2027-01-01, M1 Pro, 24 unseen letters, one run):
    - Right of 24, 4B / Haiku 5.5: last write wins 4 / 5, one reader 12 / 17, one after the other 12 / 17, team 14 / 19. Two letters rank nobody: on the 20 tuning letters it was the other
      way round. Settle before an exam what the README will say for each outcome.
    - With the check no room was taken twice and no budget broken; still a fifth to a half of the plans were wrong without a sign, mostly wishes that our form has no field for.
    - One agent needs the version, too: the customer writes again while it reads, and the old plan had gluten in 4 of 4 wordings.
    - Our own code made the mistake that it teaches: two letters at one moment lost a change of the form, which was merged outside the lock.
    - An agent that says "not wanted" after a refusal means "nothing left that I can have". Don't believe it.
    - Paid exams: one ledger over all starts, the worst case written before each call and the real cost after it. Our own limits and bugs are a column of their own, never an answer.
    - A value "not for dancing" in the form was ticked for 16 of 20 letters, two asked for it: the 4B fills in what it is offered.
- `frameworks/workflows`: route, chain, parallel and loop with LangChain4j (`langchain4j` 1.25.1, `langchain4j-agentic` 1.25.1-beta35), the pilot of the
  framework versions; the tutorial's form stands beside ours. `metered/` is the gateway: a `ChatModel` around the framework's client. App on
  127.0.0.1:8137, no infra, no Claude. Findings worth reusing (2026-12-30, `qwen3.5:4b`, M1 Pro):
  - Five messages that fit two teams, router at temperature 0: the tutorial's guessed on 5, with our rule in its prompt on 1, a list counted by code on 0.
  - The tutorial's scorer-editor loop made 10 of 16 right notices wrong, most of them with a passing score, while its agents read a request that asked for the
    false claim; shown only the facts, 1 of 16 (10 rewritten). Our loop with that request: 0 wrong, 12 falsely "not done". Decide what a loop may read.
  - The contract review was right in 3 of 8 runs at the provider's temperature, and right at 0: check the setting before blaming the form.
  - A graph per run: a shared one with `chatModel(scope -> ...)` mixes up callers' models; two calls under one `@MemoryId` share a scope.
  - The Ollama client's timeout ends at the headers: put a deadline around the body. Declare the JSON schema capability, or the framework adds words to
    the prompt. Use `successWith(text, value)` in a guardrail. An agent with tools never gets a "repair".
  - Four AI readers would rather change parallel in LangChain4j (4 of 4), route and chain by hand (4 of 4 each). Right answers were level: 31 of 36.
- `frameworks/approvals`: a refund that a person approves, with LangChain4j's tool approval (`requiresApproval`, 1.25.1), beside the form in its docs and the same by
  hand. App on 127.0.0.1:8138, H2 in a file (`WRITE_DELAY=0`), no container, no Claude. The second and last pilot: nine of nine AI readers would rather look after the
  version by hand, so the rule fixed for it says no more framework versions (`tasks/course-modules/approvals-readers`). Findings worth reusing (2026-12-31, `qwen3.5:4b`):
  - A yes is for what somebody read: `and version = ?` in the paying `update`. The docs' form paid twice on 8 of 8 letters where a colleague had paid in the meantime.
  - Write the click down first, let the till write its result on the card in the paying transaction, and answer from there. Never from the model: after a no, one wording
    had 3 of 5 letters claim a refund.
  - LangChain4j gives its question out once, before the tool runs: a yes lost in a crash can't be given again. By hand, click and money are one transaction.
  - Show on a card only what the tool will use: raw arguments let the model write to the person who approves.
  - By default the model reads the text of a tool's exception, SQL included: `ToolExecutionErrorHandler.failInvocation()`. `@UserMessage("{{message}}")`, never the letter itself as template.
  - H2's default writes a commit to disk up to half a second later: a payment killed right after its commit was gone in 4 of 4 tries.
  - A measurement that decides something needs breaks of its own: nine in the counting code went unnoticed at first, and one failed call could have decided a row.
- Next: the 14 modules of the YouTube course, one at a time. Mandate, process, order and ports:
  `tasks/course-modules/HANDOVER.md`; briefs: `tasks/course-modules/MODULES.md`; progress and follow-ups: `tasks/todo.md`.
