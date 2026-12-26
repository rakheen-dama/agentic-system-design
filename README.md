# Agentic System Design

How LLM-powered agents are actually built: the components, how each one works, and
how they fit together. In **Java 25 and Spring Boot 4**, for backend engineers.

The idea running through every module: **an agent is a distributed system with a
model in the loop.** Bounded loops, tool permissions, context budgets, retrieval,
durable state, cost caps and evals are backend engineering problems. This repo
builds each one, runnable on a laptop with a local model.

The sibling repo, [engineering-with-spring-boot](https://github.com/rakheen-dama/engineering-with-spring-boot),
covers the system-design patterns underneath: contention, caching, durable
execution, idempotency, vector search and more.

## Modules

| Area | Module | Components | Status |
|---|---|---|---|
| Core concepts | [LLM fundamentals](core-concepts/llm-fundamentals) | model gateway, budgets, tokens & KV cache, sampling, reasoning, structured output, grounding, prompt caching, history | 🧪 11 components, build green, live-run on qwen3.5:4b |
| Core concepts | [Agents & harnesses](core-concepts/agents-and-harnesses) | durable run (Temporal), agent loop & run limits, metered gateway, run record & context, tool policy, workspace & path guard, sandbox, verifier, hash-bound approval & exactly-once publish, subagent, task suite | 🧪 11 components, build green, live-run on qwen3.5:4b and Claude Haiku 5.5 |
| Core concepts | [Context engineering](core-concepts/context-engineering) | preload vs lazy, narrow vs wide tools, lazy tool definitions, result limits, append-only updates & prefix caching, compaction + survival check, case-note memory, subagents | 🧪 12 components, build green, live-run on qwen3.5:4b |
| Core concepts | [RAG](core-concepts/rag) | source wiki & reconciler (compare-and-set publish), structure-aware chunks & parents, contextual retrieval, BM25 + vectors in ParadeDB, RRF, cross-encoder rerank, budgeted context, permissions at query time, grounded citations, agentic investigator, traces, retrieval eval | 🧪 14 components, build green, live-run on qwen3.5:4b |
| Core concepts | [Evals](core-concepts/evals) | scorecard, reviewed eval set with held-out cases, fixture worlds, durable trial runner, code graders, LLM judge calibrated on human labels, component evals, comparison & gate, A/B routing, shadow runs, feedback, review queue & promotion | 🧪 14 components, build green, live-run on qwen3.5:4b judged by gemma4:e2b |
| Core concepts | [Memory](core-concepts/memory) | the customer's sentences as the only text, facts that point at them with a first day and an end that is computed, keys that belong to a house, a model that describes and code that decides, a desk where a person corrects, a tidy-up that may only point, forgetting by subject that the database enforces, an exam against the whole dated record in one prompt (which did as well or better) | 🧪 10 components, build green, live-run on qwen3.5:4b and Claude Haiku 5.5 |
| Problem breakdowns | [Support agent](problem-breakdowns/support-agent) | a case per Temporal workflow, SSE with Last-Event-ID resume, router, context preload & compaction, guarded agent loop, hybrid policy search by applicability, resolution service with bound checks, risk tiers & an account ledger, a clean-slate policy judge, customer confirmation bound to item & amount, idempotent refunds across crashes, human handoff & ownership, sandbox suite | 🧪 14 components, build green, live-run on qwen3.5:4b |
| Problem breakdowns | [Personal assistant](problem-breakdowns/personal-assistant) | a database + role per user (cells), a conversation workflow with a constrained router and clarifying questions, a task workflow per task that voids pending approvals on change, a browser of numbered elements behind an egress proxy, a permission broker with a vault and hash-bound approvals, recovery by key / read-back / asking the user, a profile + notes memory with a single writer and forget, a benchmark of two memory versions + feedback to cases | 🧪 14 components, build green, live-run on qwen3.5:4b |
| Problem breakdowns | [Incident investigation agent](problem-breakdowns/incident-investigation-agent) | signed alert intake with correlation, a Temporal workflow per incident with soft and hard limits, models per role under one budget, read-only tools over a service catalog, log grouping and declared truncation, an evidence store every citation points into, typed findings and compaction, parallel subagents, a timeline check + independent verifier, a no-network sandbox experiment, Slack updates posted once, replay evals on snapshots without hindsight, feedback to notes and cases; optional Prometheus + Loki sources | 🧪 14 components, build green, live-run on Claude Haiku 5.5 (lead, verifier) + qwen3.5:4b |
| Problem breakdowns | [Code review bot](problem-breakdowns/code-review-bot) | signed webhook intake that never loses a request, a Temporal workflow per review, code read by commit from git's objects, a code graph from the Java compiler with an overlay per pull request, read-only tools, separate budgets for reviewing and verifying, a finding gate, a verifier that tries to disprove each finding, a before-and-after experiment in a sandbox, one posted review per request, a benchmark with proved answers, shadow runs, feedback and audits | 🧪 13 components, build green, live-run on Claude Haiku 5.5 + Sonnet 5.6 and qwen3.5:4b |
| Problem breakdowns | [Data analyst agent](problem-breakdowns/data-analyst-agent) | ten agreed figures with an owner and a version that code compiles to SQL, whole sentences agreed in advance or a reading that a person picks before there is a number, one-off SQL checked against Postgres's own plan and always marked, a login per access level, one read-only statement at a time with a clock outside the session, answers written by code from saved results, an exam that counts wrong numbers apart from "I don't know" | 🧪 10 components, build green, live-run on qwen3.5:4b and Claude Haiku 5.5 |
| Agentic patterns | [Routing](agentic-patterns/routing) | route registry, rules that must match the whole message, a model router that lists every route that fits, code that hands over or asks, per-route prompt, facts and tools, a report that tells a guess from a needless question | 🧪 build green, live-run on qwen3.5:4b |
| Agentic patterns | [Parallelization](agentic-patterns/parallelization) | bounded fan-out on virtual threads with a deadline per branch and per group, cancellation that hangs up the call, one shared budget, typed branch results, gaps named in the answer, votes counted against the number asked for | 🧪 build green, live-run on qwen3.5:4b |
| Agentic patterns | [Reflection](agentic-patterns/reflection) | code checks first, a clean-context critic whose findings must quote the draft, findings that close only when the words change, a version order without scores, a reviser that never sees the critic's prose, an open loop and a shared-context critic for comparison | 🧪 build green, live-run on qwen3.5:4b |
| Agentic patterns | [Planning and prioritization](agentic-patterns/planning) | typed steps with needs and due rules, a validator that is the only way to a runnable plan, a surprise that drops the steps not done, follow-up work named as data, labels from the model and an order from code, waiting jobs that age | 🧪 build green, live-run on qwen3.5:4b |
| Agentic patterns | [Goal monitoring](agentic-patterns/goal-monitoring) | a goal contract the agent never sees, a probe that measures the world after every turn, a proof only a full measurement can make, refused claims, a stall rule that first tells the agent its gaps and then hands over the best state, undo of a broken promise | 🧪 build green, live-run on qwen3.5:4b |
| Agentic patterns | [Resource-aware optimization](agentic-patterns/resource-aware-optimization) | a cascade from a fast tier to thinking, escalating only when code's check against the shop's own totals fails, one shared budget, service levels that cut back when money runs low, a policy report (opt-in Claude Haiku tier) | 🧪 build green, live-run on qwen3.5:4b |
| Agentic patterns | [Guardrails](agentic-patterns/guardrails) | five layers around a mail agent: details masked out of the prompt and a send guard that only knows recorded receivers (structure), a leak check, wrapped outside text and a screen (odds), measured on held-out letters with misses and needless refusals | 🧪 build green, live-run on qwen3.5:4b |
| Agentic patterns | [Exception handling and recovery](agentic-patterns/exception-handling-recovery) | an undo registered under its key before every call, one way out that runs the same undo for every ending, a recovery policy that ends with a person, suppliers with one fate per key, a closing report written by code from the ledger (Temporal) | 🧪 build green, live-run on qwen3.5:4b |
| Agentic patterns | [Human-in-the-loop](agentic-patterns/human-in-the-loop) | a risk policy over facts, cards bound to one proposal version, edits judged like proposals, a durable wait where silence is a no, a person's answer that counts for the whole request, an executor that runs once and only on the facts judged, a fatigue report (Temporal, Postgres) | 🧪 build green, live-run on qwen3.5:4b |
| Agentic patterns | [MCP](agentic-patterns/mcp) | two servers on the official Java SDK (a stdio child with an empty environment, Streamable HTTP), approvals pinned to one exact definition on one server and compared inside every call, names prefixed by server | 🧪 build green, live-run on qwen3.5:4b |
| Agentic patterns | [A2A](agentic-patterns/a2a) | an application (no model) giving a task to another organisation's agent on the A2A Java SDK: a partner directory that sends the token only to the configured origin, a follower that says "not arranged" only when nothing can have started or the partner's record says so, a check of the result against the order, and at the agent one message id = one task = one booking, owners recorded before work, cancels that stop the work | 🧪 build green, live-run on qwen3.5:4b |
| Agentic patterns | [GUI agent](agentic-patterns/gui-agent) | a Node + Playwright driver per run over stdin/stdout, a guard inside the page that checks every event of a press against what the agent was shown (one function writes the model's line and the guard's), verdicts where only "nothing delivered" allows a second press, site rules (free / ask / never), a card bound to the row and the day, a safe press that finds a moved row again, "done" only from a freshly loaded page, an egress wall below the page | 🧪 build green, live-run on qwen3.5:4b |
| Agentic patterns | [Prompt chaining](agentic-patterns/prompt-chaining) | fixed steps with a check in code between them, checked types as the only way on, one repair with the reason and then a stop, "I don't know" as an answer of its own, resuming without paying twice, one prompt and an unchecked chain for comparison | 🧪 build green, live-run on qwen3.5:4b |

The agentic patterns are planned in [agentic-patterns/CATALOGUE.md](agentic-patterns/CATALOGUE.md): what each module
is for, the failure it shows, its components and the build order.

## Prerequisites

- Docker (Testcontainers and each module's compose file)
- JDK 17+ to launch Gradle; the build uses a Java 25 toolchain (downloaded if missing)
- [Ollama](https://ollama.com), run natively, for live demos (`brew install ollama`), with the
  default model: `ollama pull qwen3.5:4b` (about 3–4 GB)
- Optional: an Anthropic API key in `.env` for Claude runs (see `.env.example`)

## Quick start

```bash
./gradlew build          # compiles and runs smoke tests against a scripted model: no model or API key needed
```
