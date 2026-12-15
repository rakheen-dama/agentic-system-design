# Incident investigation agent: design documents

These are the design documents of the [incident investigation agent](../README.md) module, written against its code.
The module's README walks through the lesson: components, guarantees, the demo and measured results. These documents
give the architecture view instead: the whole system first, then one deep dive per hotspot, the places where a
guarantee depends on retries, ordering, budgets or untrusted text being handled right.

## Reading order

1. [System design](system-design.md) covers:
   - the problem and its requirements;
   - the context;
   - the components, the Temporal workflows and queues;
   - the request paths of an investigation, a red herring, a hard limit and a related alert;
   - the data model, and the constraints that carry guarantees;
   - the API surface;
   - cross-cutting concerns (models per role, budgets, security, failure handling);
   - deployment on the laptop vs in production;
   - the list of hotspots.
2. Deep dives, in request-path order:

| Document | Covers |
|---|---|
| [Intake and the durable run](deep-dives/intake-and-the-durable-run.md) | The signed webhook, one investigation per alert, correlation and its race, a Temporal workflow per investigation, budget reservation, soft and hard limits, recovery after a crash, every write keyed by its call |
| [Tools and evidence](deep-dives/tools-and-evidence.md) | The read-only boundary, the deny-by-default gate, schemas as the validator, per-service metrics, result shaping and declared truncation, the untrusted wrapper and prompt injection, UNAVAILABLE vs empty, the head start, evidence cited by foreign key |
| [Lead loop, context and subagents](deep-dives/lead-loop-context-and-subagents.md) | The lead's step, the cacheable prefix, typed findings, compaction with hysteresis, per-role context budgets (and the live failure that forced them), delegation to child workflows under one budget |
| [Verification and the report label](deep-dives/verification-and-the-report-label.md) | The timeline check, a verdict for every outcome, the clean-context verifier, the sandbox experiment, how LIKELY is enforced, verifier on vs off as measured |
| [Responders and Slack](deep-dives/responders-and-slack.md) | The initial assessment by code, the update loop, the summarizer, posting once with read-back, escaping model and source text, the report, the Slack page, feedback and confirmation |
| [Evals and learning](deep-dives/evals-and-learning.md) | Frozen snapshots with no hindsight, cases and versions, the eval run as a workflow, grading by code with intervals, the measured results, notes and candidate cases from responders |
| [The observability switch](deep-dives/observability-switch.md) | Prometheus and Loki behind `AGENT_SOURCES`: ingesting history, reading as of a realm's clock, failures as UNAVAILABLE, why evals stay on snapshots |

If you read only one deep dive, read [verification and the report label](deep-dives/verification-and-the-report-label.md).
It is where a confident model could send responders after the wrong change, and every guarantee there (no cited change
that went out more than a minute after the measured onset, LIKELY only when checked) is held by code and the
database's constraints, not by the model.

## Conventions

- Code links are relative paths into `src/`; a claim names the class or SQL that enforces it.
- Numbers come only from the README's measured results, with the model, hardware and date recorded there.
- The problem's source is credited in the system design, and its requirements are summarised in our own words.
