# Personal assistant: design documents

These are the design documents of the [personal assistant](../README.md) module, written against its code. The
module's README walks through the lesson: components, guarantees, the demo and measured results. These documents give
the architecture view instead: the whole system first, then one deep dive per place where a guarantee depends on
isolation, approval, retries or ordering being right.

## Reading order

1. [System design](system-design.md) covers:
   - the problem and its requirements;
   - the context;
   - the trusted plane and the user cells;
   - the request paths of a booking and of a change of mind;
   - both data models, and the constraints that carry guarantees;
   - the API and SSE events;
   - cross-cutting concerns;
   - deployment on the laptop vs in production;
   - the list of hotspots.
2. Deep dives, in request-path order:

| Document | Covers |
|---|---|
| [User cells and isolation](deep-dives/user-cells-and-isolation.md) | A database and LOGIN role per user, CONNECT revoked everywhere, a worker per cell, a broker session bound to its user, task ids that name their user, and what one JVM leaves open |
| [Conversation and tasks](deep-dives/conversation-and-tasks.md) | The conversation workflow and its router (labelled choices in a schema enum, clarifying questions, the yes/no answer check), the task loop (inbox first, saved before tools run, voids on change, follow-up, limits per turn), context assembly, the event log and SSE |
| [Permission broker and browser](deep-dives/permission-broker-and-browser.md) | Proposals only, the approval policy and binding hash, the action state machine, the user's own channel, the vault, the egress proxy, the browser's numbered elements, untrusted content and prompt injection |
| [Action recovery](deep-dives/action-recovery.md) | "Sent, but the reply was lost": keys saved first, what each provider can promise, `RecoveryPlan`, the attempt token, UNKNOWN and the user's word, reading back before a retry, following up abandoned actions |
| [Memory](deep-dives/memory.md) | The profile and the notes, one writer per user, one job per run, the rules for a profile change, hybrid search, forget and tombstones |
| [Evals and feedback](deep-dives/evals-and-feedback.md) | Cases, a fresh cell per trial, the scripted user, grading on the world (unauthorized changes included), versions compared, feedback confirmed before it becomes a case |

If you read only one deep dive, read [permission broker and browser](deep-dives/permission-broker-and-browser.md).
It is where a model that a web page has steered (as the 4B was, live) would act in the user's name, and every
guarantee there is held by the broker's records and the user's own channel, not by the model.

## Conventions

- Code links are relative paths into `src/`; a claim names the class or SQL that enforces it.
- Numbers come only from the README's [measured results](../README.md#what-we-measured), with the model, hardware
  and date recorded there.
- The problem's source is credited in the system design, and its requirements are summarised in our own words.
