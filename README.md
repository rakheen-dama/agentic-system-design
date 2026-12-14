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
| Problem breakdowns | [Support agent](problem-breakdowns/support-agent) | a case per Temporal workflow, SSE with Last-Event-ID resume, router, context preload & compaction, guarded agent loop, hybrid policy search by applicability, resolution service with bound checks, risk tiers & an account ledger, a clean-slate policy judge, customer confirmation bound to item & amount, idempotent refunds across crashes, human handoff & ownership, sandbox suite | 🧪 14 components, build green, live-run on qwen3.5:4b |
| Problem breakdowns | [Personal assistant](problem-breakdowns/personal-assistant) | a database + role per user (cells), a conversation workflow with a constrained router and clarifying questions, a task workflow per task that voids pending approvals on change, a browser of numbered elements behind an egress proxy, a permission broker with a vault and hash-bound approvals, recovery by key / read-back / asking the user, a profile + notes memory with a single writer and forget, a benchmark of two memory versions + feedback to cases | 🧪 14 components, build green, live-run on qwen3.5:4b |
| Problem breakdowns | [Incident investigation agent](problem-breakdowns/incident-investigation-agent) | signed alert intake with correlation, a Temporal workflow per incident with soft and hard limits, models per role under one budget, read-only tools over a service catalog, log grouping and declared truncation, an evidence store every citation points into, typed findings and compaction, parallel subagents, a timeline check + independent verifier, a no-network sandbox experiment, Slack updates posted once, replay evals on snapshots without hindsight, feedback to notes and cases; optional Prometheus + Loki sources | 🧪 14 components, build green, live-run on Claude Haiku 5.5 (lead, verifier) + qwen3.5:4b |
| Problem breakdowns | Code review bot | sandboxed verification, code navigation | ⚪ planned |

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
