# Support agent: design documents

The system design of the [support agent](../README.md) module, written against its code. The module's README is the
lesson's walkthrough (components, guarantees, demo, measured results); these documents are the architecture view:
the whole system first, then one deep dive per place where a guarantee depends on getting concurrency, retries or
ordering right.

## Reading order

1. [System design](system-design.md): problem and requirements, context, components and containers, the request
   path of a refund, the data model and the constraints that carry guarantees, the API and SSE events, cross-cutting
   concerns (identity, budgets, observability, failure handling, configuration), deployment on the laptop vs in
   production, and the list of hotspots.
2. Deep dives, in request-path order:

| Document | Covers |
|---|---|
| [Case workflow](deep-dives/case-workflow.md) | The case as a Temporal workflow: Update-with-start, the single writer, Updates interleaving with the agent turn, ownership and the rep claim, the execution thread, durable timers, retry policies, resuming a step from its saved output, continue-as-new |
| [Event log and streaming](deep-dives/event-log-and-streaming.md) | Seq allocation under the case row lock, dedupe keys, visibility, subscribe-before-replay, deltas vs committed events, `Last-Event-ID`, stream lifetime, slow clients, fan-out across instances |
| [Context and compaction](deep-dives/context-and-compaction.md) | The prompt layout for prefix caching, preloaded orders and past cases, live action status, the block window, the state record and its seq pointer, the cache miss at a fold, harness notes |
| [Agent loop and routing](deep-dives/agent-loop-and-routing.md) | The loop step by step, the tool gate and argument validation, the progress guard, limits and the harness handoff, the router and its forced rule, the model gateway |
| [Policy search and judge](deep-dives/policy-search-and-judge.md) | The policy store and derived index, applicability from the order, full text + vectors + RRF, exact codes, the judge's review packet and its validation |
| [Refund lifecycle](deep-dives/refund-lifecycle.md) | The action state machine, the binding hash, risk tiers, the monthly exposure ledger, expiry, holds for a rep, idempotent submission, lost answers, the legacy endpoint, a crashed worker, commerce's own invariant |
| [Evals sandbox](deep-dives/evals-sandbox.md) | Scenarios, a fresh world per run, the simulated customer, grading from systems of record, resolution vs correctness, held-out handling, the budget cap, rep corrections approved by an expert, measured results |

If you read only one deep dive, read [refund lifecycle](deep-dives/refund-lifecycle.md): it is where the model's
mistakes would cost money, and every guarantee there is held by a constraint or a key rather than by the model.

## Conventions

- Code links are relative paths into `src/`; a claim names the class or SQL that enforces it.
- Numbers come only from the README's [measured results](../README.md#what-we-measured), with the model, hardware
  and date recorded there.
- The problem's source is credited in the system design; its requirements are summarised in our own words.
