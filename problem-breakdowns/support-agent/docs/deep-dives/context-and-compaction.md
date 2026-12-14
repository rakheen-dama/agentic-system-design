# Deep dive: context assembly and compaction

Component 5. Code: [`ContextAssembler`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ContextAssembler.java),
[`ContextLoader`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ContextLoader.java),
[`BlockWindow`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/BlockWindow.java),
[`Compactor`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/Compactor.java),
[`Prompts`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/Prompts.java),
[`ModelStep`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ModelStep.java).

## The problem

The model remembers nothing between calls: every step sends the whole context again. That context has to hold the
customer's orders (so the agent can ask "which item?" without a lookup), the conversation so far, and the current
state of any refund, all within a small window (8,192 tokens here, with 1,024 reserved for the reply) and
preferably in a form the provider can cache.

Three things pull against each other:

- **Cost and latency** want a stable prefix. Providers cache the key/value state of a prompt prefix they have seen;
  a prompt that starts with the same bytes as the last one is mostly served from cache. Anything that changes early
  in the prompt (today's date, a status) invalidates everything after it.
- **The window** wants old turns removed. A long chat about one item fills it.
- **Correctness** wants nothing important removed. "Only the coffee maker, nothing else" said in turn 1 must still
  bind in turn 6. And refund status must never come from a summary: a summary written when the card was waiting for
  confirmation is wrong once the refund succeeded.

## The design

### The prompt, rebuilt every step

[`ModelStep`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ModelStep.java) asks
[`ContextLoader`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ContextLoader.java) for the
inputs and [`ContextAssembler.assemble`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ContextAssembler.java)
(pure: same inputs, same bytes) builds the messages:

```mermaid
flowchart TB
  subgraph SYS["1 System message: stable between compactions"]
    I["Instructions (Prompts.INSTRUCTIONS)"]
    P["Policy titles: newest version per policy, sorted by id"]
    O["Recent orders (4): ids, dates, promotion, lines with price paid"]
    H["Recent support history (3): other cases' checks and decisions"]
    R["State record, if any: covers case events 1 to N"]
  end
  subgraph HIST["2 History since the record: append-only"]
    M["customer / assistant messages"]
    TC["assistant tool calls, each followed by its result"]
    N["rep messages, notices, evidence, harness results as [bracketed] user lines"]
  end
  subgraph TAIL["3 Status block: changes every step"]
    D["Today's date"]
    A["Refunds on this case, live from the Resolution Service"]
    NT["Notes for this step from the harness"]
  end
  SYS --> HIST --> TAIL
```

Tool definitions go with the request in the catalog's order (`Tools.only` keeps it), so they are stable too.

Why this order:

1. **The system message** changes only when the history is compacted (a new state record) or when something it
   summarises changes (a new order, another case's check). Today's date is deliberately not in it. The order lines
   show the price paid, not the amount refunded so far, so a refund on this case doesn't rewrite the prefix.
2. **The history** only grows at the end between compactions, so each step's prompt extends the last one.
3. **The status block** is the one part that changes every step, so it goes last, where it invalidates nothing.

The ordering test in C10 asserts that the system message of turn 3 and turn 4 is byte-identical (no compaction in
between), while turn 4's status block shows a refund that succeeded in the meantime.

### Preloaded orders and past cases

The customer's four most recent orders come from commerce (`recentOrders`), with their lines and prices, so the
model can see that "the coffee maker" means `I-1001-1` on `O-1001`, or that "my order arrived damaged" is ambiguous
across four orders and ask. The three most recent checks on the customer's *other* cases come from the Resolution
Service (`pastCases`), so a customer who was refused yesterday can't present the same request as new.

### Live action status

The status block lists every action on this case as the Resolution Service reports it now
(`Resolution.forCase`): item, order and item ids, decision, amount, status. Its heading says "live from the refund
system; trust this over anything above", and the instructions say the same. `action.updated` events are not
rendered into the history at all, so the only refund status the model sees is the live one. The compaction prompt
tells the compactor not to record statuses as final.

### History rendering

[`ContextAssembler.history`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ContextAssembler.java)
turns events into chat messages:

| Event | Message |
|---|---|
| `customer.message` | user |
| `agent.message` | assistant |
| `tool.request` (all of one step) | one assistant message with the step's tool calls, then one tool-result message per call, paired by `(turn, step, call_id)`; a missing result becomes "(no result recorded)" |
| `tool.result` with no request (a handoff the harness ran itself) | user, `[support system] handoff: ...` |
| `rep.message` | user, `[support specialist] ...` |
| `system.notice` | user, `[notice shown to the customer] ...` |
| `evidence.filed` | user, `[evidence filed by the customer for O / I] ...` |
| `action.updated`, `owner.changed`, `turn.ended`, `context.compacted` | not rendered |

Providers require every tool call to be followed by its result; the pairing guarantees it even when a call was
refused or never run (the loop appends a REFUSED result for those).

### The block window

The window advances in blocks rather than one turn at a time.
[`BlockWindow.plan`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/BlockWindow.java) is pure and
works on entries (seq, type, the tool call keys it requests or answers, estimated tokens):

1. Sum the estimated tokens of the history since the last record. At or under `compact-at` (3,000): no cut.
2. Otherwise walk forward. A cut may only fall **before a customer message that arrived while no turn was running**
   (after a `turn.ended`) **and with every earlier tool request answered**.
3. Return the oldest such cut that leaves at most `trim-to` (1,500) tokens verbatim; if none does, the last safe cut.

So whole exchanges are folded, a tool call is never separated from its result, and the newest customer message (the
one the turn is answering) always stays verbatim. Token estimates come from the gateway's estimator on each event's
one-line rendering (plus 6 tokens per message), the same estimate the window check uses.

The gap between 3,000 and 1,500 is hysteresis. Compacting whenever the history passed a single threshold would
compact on nearly every turn, and every compaction rewrites the system message, which throws away the provider's
cached prefix. Folding down to half the threshold buys several turns of append-only growth before the next fold.

### The state record

At the start of each turn, after routing, the `compact` activity
([`Compactor`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/Compactor.java)) runs:

1. If this turn already compacted (dedupe key `t<turn>/compact`), return that result.
2. Load the latest record and the events after it; ask `BlockWindow` for a cut. None: nothing to do.
3. Render the folded events as lines ("Customer: ...", "Assistant called check_refund {...}", "Result of
   check_refund (OK): ...") and send the previous record plus the block to a compaction call: its own system prompt,
   a JSON schema, thinking off, temperature 0, at most 800 output tokens, charged to the case's budget.
4. Accept the reply only if it is an object with four arrays of strings: `items_in_question`,
   `customer_constraints`, `verified_facts`, `open_questions`.
5. Append `context.compacted` with `through_seq` (the last folded event's seq) and the record.

From then on `ContextLoader` uses the latest `context.compacted` event: the record goes into the system message
("State record of the earlier conversation (case events 1-N, no longer shown verbatim)"), and the history starts
after `through_seq`. The seq pointer makes the cut exact and auditable: a rep can see in the log what was folded and
what the record says about it. Each new record is written from the previous one plus the next block, and the prompt
tells the compactor to keep what is still true.

```mermaid
sequenceDiagram
  participant WF as Workflow (turn 3)
  participant C as Compactor
  participant BW as BlockWindow
  participant GW as Gateway
  participant L as Event log
  WF->>C: compact(turn 3)
  C->>L: latest record and events after it
  C->>BW: plan(entries, 3000, 1500)
  BW-->>C: cut through seq 9 (turns 1 and 2)
  C->>GW: previous record + folded block, schema, thinking off
  GW-->>C: record JSON
  C->>L: context.compacted(through_seq 9, record)
  Note over WF: the agent step builds its prompt from the record and events after 9
```

### The cache miss at a fold

A fold changes the system message, so the next call can't reuse the cached prefix: compaction trades one cache miss
(and one compaction call) for a smaller prompt afterwards. Measured in the README's demo run (Apple M1 Pro, 32 GB,
Ollama 0.40.22, `qwen3.5:4b`, `num_ctx` 8192, 2026-12-13/14): six turns about the coffee maker; history passed 3,000
tokens and turns 1-2 were folded; the record kept "only a refund for the coffee maker, nothing else". Input tokens per
call grew from 1,977 to 4,004, then fell to 2,853 after the fold. Ollama's prefix cache served most of each prompt
before the fold (3,476 of 4,004, for example) and almost none right after it. That is why compaction waits for a
threshold.

### Harness notes

Instructions that apply to one step only go in the status block's "Notes for this step", never in the system
message, so they don't break the cache:

| Note | When |
|---|---|
| Your last tool call could not be read (...) | The provider couldn't parse a tool call |
| Your last answer was empty | No text and no tool call |
| You have called X with the same arguments more than once | The progress guard's nudge |
| Offer the customer a support specialist | Three turns in a row changed nothing on the case |
| Refund A-... is now STATUS: tell the customer, using only this status | An action finished executing |
| The customer declined refund A-... | A decline |
| Refund A-... waits for a specialist's approval | A confirmation held for a rep |
| A specialist rejected refund A-... | A rep's rejection |

### The window check

Separately from compaction, the gateway refuses any call whose estimated input plus its reply allowance exceeds the
context window (Ollama's MLX runner ignores `num_ctx`, so the app enforces it). An agent step refused this way stops
the turn with OVERFLOW and the harness hands the case to a person.

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| The model sees live refund status every step, never a summary's | Status block from `Resolution.forCase`; `action.updated` not rendered |
| The system message is byte-identical between compactions | Pure assembler; date and per-step notes in the tail; preload shows prices paid, not refunded |
| A tool call is never separated from its result | Results paired by key; cuts only where no request is unanswered |
| The message being answered is never folded | Cuts only before a customer message, at an index after 0 |
| Folds happen in blocks, with hysteresis | `compact-at` 3,000, `trim-to` 1,500 |
| What was folded is recorded exactly | `context.compacted.through_seq` |
| A failed compaction changes nothing | Any exception or an invalid record returns "not compacted"; no event appended |
| A retried compaction doesn't fold twice | Dedupe key `t<turn>/compact` |
| No call exceeds the window | Gateway window check; OVERFLOW handoff |

## Races and failure cases

| Scenario | What happens | What guarantees it |
|---|---|---|
| The compaction call fails (budget, provider, window) | The old record and full history stand; the turn continues | `catch (RuntimeException)` in `compact` |
| The compactor returns something that isn't a record | Ignored | `isRecord` check |
| The `compact` activity is retried | The saved cut is returned | Dedupe key |
| A refund succeeds after the record said "waiting for confirmation" | The tail says SUCCEEDED; the instructions say trust the tail | Live status block |
| A turn's tool calls straddle the threshold | The cut falls before the next customer message, never between call and result | `BlockWindow` rules |
| History is still too large after the safest fold | The agent step is refused (OVERFLOW); a person takes over | Gateway window check |
| The harness ran a handoff with no model request | Rendered as a `[support system]` line, not an orphan tool result | `placed` set in `history()` |

## Tests that prove it

| Test | Shows |
|---|---|
| C10 [`compactionKeepsTheCustomersConstraintAndTheLiveRefundStatus`](../../src/test/java/com/agenticsystemdesign/supportagent/conversation/ContextTest.java) | No fold under 3,000 tokens; at turn 3 turns 1-2 are folded with `through_seq` just before the third message; the compactor saw the constraint and the tool call; the record keeps "only the coffee maker"; folded text is gone from the prompt; after the refund succeeds the record still says "waiting" but the tail says SUCCEEDED; system message identical between turns 3 and 4 |
| C2 [`eachMessageGetsOneTurnAndTheReplyIsSavedForTheNextCall`](../../src/test/java/com/agenticsystemdesign/supportagent/conversation/CaseWorkflowTest.java) | The next call is rebuilt from saved events, after the preloaded orders and the past case from another chat |

## Known limits and the production gap

- **The record is only as good as the compactor.** The structure gives the constraint a field and keeps the record
  out of the refund-status business, but a 4B model fills it. The live demo kept the constraint; the core test uses a
  scripted record.
- **Token estimates, not counts.** The estimator errs high on purpose; thresholds are scaled to an 8K window.
- **The preload can still change the prefix**: a new order, or a check on another case, rewrites the system message.
- **The same model compacts.** A cheaper dedicated model would do in production.
- **Laptop stand-in:** both providers are budgeted as an 8K window so they face the same pressure; Claude's real
  window is far larger.

Built in more depth in [context-engineering](../../../../core-concepts/context-engineering) (compaction strategies,
hysteresis, cache-friendly ordering, preload vs lazy tools) and
[llm-fundamentals](../../../../core-concepts/llm-fundamentals) (tokens, the KV cache, `num_ctx` on Ollama's MLX runner).
