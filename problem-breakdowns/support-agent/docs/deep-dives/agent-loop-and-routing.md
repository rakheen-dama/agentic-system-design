# Deep dive: the agent loop and routing

Components 4 (router), 6 (agent loop and tool gate), 7 (model gateway), and the handoff side of 13.
Code: [`AgentLoop`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/AgentLoop.java),
[`ToolGate`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ToolGate.java),
[`ProgressGuard`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ProgressGuard.java),
[`Tools`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/Tools.java),
[`ToolRunner`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ToolRunner.java),
[`ModelStep`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ModelStep.java),
[`RouteRules`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/RouteRules.java),
[`Router`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/Router.java),
[`ModelGateway`](../../src/main/java/com/agenticsystemdesign/supportagent/gateway/ModelGateway.java),
[`BudgetLedger`](../../src/main/java/com/agenticsystemdesign/supportagent/gateway/BudgetLedger.java),
[`OllamaModel`](../../src/main/java/com/agenticsystemdesign/supportagent/gateway/OllamaModel.java).

## The problem

An agent turn is a loop: call the model; if it asks for tools, run them and call it again; stop when it answers. Left
alone, that loop has no reason to stop. A 4B model will repeat the same search, write a tool call its provider can't
parse, call a tool it wasn't offered, invent arguments, or keep going past any sensible time or cost. And the loop is
where safety has to hold no matter what the model does: the cheapest route must not be able to move money, a case
waiting for a person must not keep acting, and a turn that goes nowhere must end with a person, not silence.

## The design

### The loop, step by step

`AgentLoop.run(turn, notes)` runs in workflow code; each model call and each tool call is an activity.

```mermaid
flowchart TD
  A(["turn starts"]) --> R["route activity"]
  R --> C["compact activity"]
  C --> S{"step <= 8?"}
  S -->|no| HS["handoff: STEP_LIMIT"]
  S -->|yes| O{"owner REP?"}
  O -->|yes| RT(["REP_TOOK_OVER"])
  O -->|no| T{"over 3 min?"}
  T -->|yes| HT["handoff: TIME_LIMIT"]
  T -->|no| M["agentStep: offered = ToolGate.offered(route, owner)"]
  M --> X{"stop?"}
  X -->|"BUDGET, OVERFLOW, MODEL_DOWN"| HX["handoff: that reason"]
  X -->|"REP"| RT
  X -->|"malformed or empty"| F{"3 failures in a row?"}
  F -->|yes| HR["handoff: REPAIR_LIMIT"]
  F -->|"no: note for next step"| S
  X -->|"reply, no calls"| D(["REPLIED"])
  X -->|"tool calls"| K["for each call"]
  K --> G{"owner REP?"}
  G -->|yes| RF["refuse the rest"] --> RT
  G -->|no| P{"same call 4th time?"}
  P -->|yes| HP["refuse the rest, handoff: REPEATING"]
  P -->|no| V["ToolGate.check against offered(route, owner now)"]
  V -->|allowed| RUN["runTool activity"]
  V -->|"ERROR or REFUSED"| RES["append the result"]
  RUN --> Q{"failed 3 in a row?"}
  RES --> Q
  Q -->|yes| HR
  Q -->|"no; 2nd identical: nudge note"| K
  K -->|"all done"| S
```

1. **Route and compact** once, at the start of the turn.
2. **Before each step**: a rep owns the case, stop (REP_TOOK_OVER); past the turn's time limit, hand off.
3. **The step**: `ToolGate.offered(route, owner)` decides which tool definitions the model is shown; `agentStep`
   builds the context, calls the gateway and saves the output.
4. **Stops from the step**: BUDGET (the case's money is spent), OVERFLOW (the context doesn't fit), MODEL_DOWN (the
   provider kept failing) hand off; REP stops quietly (a rep claimed during the step; nothing was saved).
5. **A garbled step**: a tool call the provider couldn't parse, or an empty answer, becomes a note for the next step
   and counts as a failure.
6. **A reply with no tool calls** ends the turn: REPLIED.
7. **Tool calls run one by one.** Before each: the owner check, the repeat check, then the gate against the tools
   offered *now* (a `handoff` earlier in the same step has made the case QUEUED, which is read-only). An allowed call
   runs as an activity; a disallowed one gets an ERROR or REFUSED result appended so the model sees why.
8. **After the steps run out**: STEP_LIMIT handoff.

Every handoff by the harness skips itself when a rep already owns the case: the turn ends REP_TOOK_OVER, and nothing
is queued.

### The tool gate: deny by default

[`ToolGate.offered`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ToolGate.java):

| Owner | Route | Tools offered |
|---|---|---|
| REP | any | none (no AI step runs) |
| QUEUED | any | `search_policy`, `get_order` |
| AI | CHEAP | `search_policy`, `get_order`, `handoff` |
| AI | STRONG | `search_policy`, `get_order`, `check_refund`, `issue_refund`, `handoff` |

`check_refund` and `issue_refund` are the write tools (`Tools.WRITE`): they move toward money. `handoff` changes the
case too, but asking for a person is always allowed on both routes.

[`ToolGate.check`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ToolGate.java), per call:

| Check | Result | Example message to the model |
|---|---|---|
| The tool exists in the catalog | ERROR | "There is no tool named 'x'. Use one of: ..." |
| It was offered on this step, to this owner | REFUSED | "'check_refund' is not available here. You may use: ..." |
| The arguments are a JSON object | ERROR | "The arguments for 'get_order' are not a JSON object: ..." |
| Required fields present and non-blank; every field a string; enum values valid | ERROR | "Fix the arguments for 'check_refund': 'reason' must be one of [...], not 'BROKEN'" |

The messages are written for the model, so it can fix the call on its next step. The schemas never contain the
customer, the case or an amount: [`ToolRunner`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ToolRunner.java)
takes the customer and case from the workflow, and services take amounts from the order. Beyond the schema, the
services check what the gate can't: `get_order` refuses an order that isn't the customer's, `search_policy` refuses
another customer's order id, `issue_refund` accepts only a check id of this case and customer. A service's refusal
(`IllegalArgumentException`) becomes an ERROR result the model can read.

### The progress guard

[`ProgressGuard`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ProgressGuard.java) is one
instance per turn, in workflow state:

- **Repeats.** Each call is keyed by its tool name and its arguments parsed as JSON, so `{"a":1,"b":2}` and
  `{ "b": 2, "a": 1 }` are the same request. The 2nd identical call adds a nudge for the next step ("don't call it
  again: ask the customer for the missing detail, or explain what is blocking"); the 4th is not run: it and the rest
  of the step's calls get REFUSED results, and the harness hands off (REPEATING).
- **Failures in a row.** An ERROR or REFUSED call, a malformed tool call or an empty answer counts; an OK call resets
  the count. At 3, the harness hands off (REPAIR_LIMIT).

A third guard works across turns, in the workflow: a turn in which no tool call changed the case (no check, no card,
no handoff) counts as stalled. After 3 stalled turns in a row, the next turn carries the note "offer the customer a
support specialist (handoff) if you can't resolve it now", and the count resets.

### Limits and the harness handoff

| Limit | Default | Where it is checked | Outcome |
|---|---|---|---|
| Model calls per turn | 8 | loop counter | STEP_LIMIT |
| Active time per turn | 3 minutes | before each step, workflow time | TIME_LIMIT |
| Failed calls in a row | 3 | `ProgressGuard.failed` | REPAIR_LIMIT |
| Identical calls | nudge at 2, stop at 4 | `ProgressGuard.call` | REPEATING |
| Budget | $1.00 per case | gateway reservation | BUDGET |
| Context window | 8,192 tokens | gateway window check | OVERFLOW |
| Provider failures | 3 attempts per call | gateway retries | MODEL_DOWN |
| An activity fails for good | per retry policy | workflow `runTurn` | HARNESS_ERROR |

Each outcome ends in `AgentLoop.handOff`: the harness runs the `handoff` tool itself, with reason `CANNOT_RESOLVE` and
a summary it writes (`Prompts.harnessStop`: "Stopped by the harness: the model kept making the same call. Read the
conversation and take it from here."). The model's own handoff and the harness's leave the same trail.

### The handoff

`handoff{reason, summary}` in [`ToolRunner`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ToolRunner.java):

1. Refused if the case's projection already says REP (a rep has it).
2. `SupportPlatform.enqueue`: a ticket; the partial unique index `one_open_ticket_per_case` turns a second handoff
   into a lookup of the first.
3. `cases.owner = QUEUED`, an `owner.changed` event.
4. A `system.notice` written by the harness from the platform's answer: "You're number 2 in the queue for a support
   specialist. There's no reliable wait estimate right now; ..." The platform gives a wait estimate only when it has
   at least 5 past assignments to take a median from.
5. The result tells the model the customer has seen their place in the queue and never to promise a wait time.

The model never writes the queue position or a wait time; the notice is the harness's.

### The router

[`Router`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/Router.java) runs once per turn:

1. **Rules first** ([`RouteRules.forced`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/RouteRules.java)):
   if any action on the case is CHECKED or open (AWAITING_CONFIRMATION, AWAITING_REP_APPROVAL, SUBMITTING, PENDING,
   REVIEW), the route is STRONG and the router model isn't asked. A refund in progress may need a write tool next.
2. **The router call**: system prompt `Prompts.ROUTER` (CHEAP for reading-only questions: delivery, policies, order
   details, greetings, asking for a person; STRONG for anything that may need a refund, return or judgment; "when
   unsure, choose STRONG"); user message with the latest customer message, the number of earlier messages and the
   number of checks; JSON schema `{route, reason}`; thinking off; temperature 0; 120 output tokens.
3. **Fail safe**: a reply that doesn't parse is STRONG; any exception (budget, window, provider) is STRONG.

| Route | Thinking | Tools | Used for |
|---|---|---|---|
| CHEAP | off | read-only + `handoff` | tracking, policy questions, asking for a person |
| STRONG | on | all | investigations and actions |

The router only saves money; it is not trusted with safety. A misrouted refund request lands on CHEAP, where
`check_refund` isn't offered and a call to it is REFUSED: the worst a router mistake costs is a missed action the
customer can ask for again, never a wrong one. The forced rule makes even that rare once a refund is underway.

### The model gateway

[`ModelGateway.complete`](../../src/main/java/com/agenticsystemdesign/supportagent/gateway/ModelGateway.java) is the
only way to a model, for agent, router, judge and compaction calls alike:

```mermaid
sequenceDiagram
  participant S as ModelStep
  participant G as ModelGateway
  participant B as BudgetLedger
  participant M as Adapter (Ollama)
  participant H as Live hub
  S->>G: complete(request, sink)
  G->>G: estimate input, check input + reply fit 8192 (else OVERFLOW)
  G->>G: worst case = input x dearest input rate + reply x output rate
  G->>B: reserve(case, call key, worst case)
  B-->>G: reserved, or BudgetExceeded (nothing sent)
  G->>M: POST /api/chat, stream true, think on or off
  M-->>H: text pieces via the sink (thinking never)
  M-->>G: tool calls, token counts
  G->>B: settle(case, call key, actual cost)
  G->>G: model_calls row, llm.calls log line
  G-->>S: response
```

- **Window check.** Estimated input (messages and tool definitions) plus the reply allowance must fit the window;
  Ollama's MLX runner ignores `num_ctx`, so the app enforces it.
- **Reservation before sending.** In one transaction, [`BudgetLedger.reserve`](../../src/main/java/com/agenticsystemdesign/supportagent/gateway/BudgetLedger.java)
  inserts a `budget_reservations` row keyed by the call (`<purpose>/<case>/<turn>/<step>`) and then runs
  `update budgets set reserved_usd = reserved_usd + :w where budget_key = :k and reserved_usd + spent_usd + :w <= limit_usd`.
  No row updated: `BudgetExceededException`, the reservation row rolls back with it, and the call is never sent. The
  table's check constraint makes an overspent row unrepresentable, so concurrent calls on one case can't both take
  the last dollar. If the call's reservation row already exists (an earlier attempt of the same call whose worker
  died before settling), that reservation stands for this attempt: a crash never leaves a reservation that nothing
  will settle.
- **Settlement.** The call's reservation row is deleted, `reserved_usd` reduced by its amount, and the real cost (from
  the provider's token counts and `agent.pricing`) added to `spent_usd`, in one transaction. A call that failed but
  may have been billed (a timeout after sending, a garbled tool call) is charged its worst case, so a retry can't
  spend the same allowance again.
- **Retries.** 429, 5xx and network errors are retried up to 3 attempts with exponential backoff (500 ms base,
  capped at 8 s, plus jitter, never less than `Retry-After`); the sink is reset before a retry (`delta.reset`). A
  malformed tool call is not retried: it is the model's mistake, and the loop tells it.
- **Streaming.** For free-text calls (no response schema), the Ollama adapter reads newline-delimited JSON and passes
  each visible text piece to the sink as it arrives; thinking is collected separately, counted as reasoning tokens,
  and never streamed or saved. When Ollama's parser fails on the model's tool call (`XML syntax error ...`, seen with
  qwen3.5), the adapter raises a malformed-tool-call error instead of a server error. On Claude
  ([`AnthropicModel`](../../src/main/java/com/agenticsystemdesign/supportagent/gateway/AnthropicModel.java)), a call that
  continues a tool loop (the last assistant message asked for tools) runs without thinking, because Claude expects
  its signed thinking blocks back and the case log doesn't keep them.
- **Trace.** Every attempt that returns, or fails with a provider error, writes a `model_calls` row (ok or failed)
  and a log line with tokens, cost and timings, never the prompt. A call refused by the window check or the budget
  was never sent and writes no row.

[`ModelStep`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ModelStep.java) wraps one agent
call: if this (turn, step) already saved its output, return it without calling the model; otherwise call the
gateway, and save the reply or all of the step's tool requests in one transaction, unless a rep owns the case. Tool
calls without an id from the provider get `call_<n>`.

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| A tool runs only if offered on this step to this owner, with valid arguments | `ToolGate.offered` + `ToolGate.check` per call |
| The cheap route can't take an action | CHEAP's tool list has no write tool |
| A queued case is read-only, from the call after the handoff | Gate re-evaluated per call with the current owner |
| A refund in progress always gets the strong route | `RouteRules.forced` before the router is asked |
| A router failure is never less safe | Unparseable or failed router: STRONG |
| A turn can't spin | Step, time, repeat and repair limits |
| A turn that stops ends with a person | `handOff` runs the `handoff` tool with the harness's summary |
| No call is sent past the case's budget | Reservation by conditional UPDATE; check constraint |
| A crashed call doesn't leak its reservation | One `budget_reservations` row per call, reused by a retry, deleted at settlement |
| No call exceeds the window | Gateway window check |
| A saved step is never re-asked | `ModelStep.saved` by dedupe key |
| Reasoning never reaches the customer | Thinking kept out of the sink and the saved events |
| Queue position and wait times come from the platform | Harness-written notice; model told not to promise times |

## Races and failure cases

| Scenario | What happens | What guarantees it |
|---|---|---|
| The model hands off and asks for a check in the same step | The check is REFUSED: the case became QUEUED | Per-call gate with the current owner |
| A rep claims during a step | Output dropped, or committed and its calls refused; no handoff | Owner checks; `appendUnlessRepOwns`; early return in `handOff` |
| The worker dies after a step saved its tool requests | The retried step returns the saved calls; tools run once each | Dedupe keys for requests and results |
| Ollama returns 500 with an XML parse error | A note to the model; counts toward the repair limit | `malformedToolCall` |
| The budget runs out mid-turn | The router falls back to STRONG; the agent step stops BUDGET; handoff (no model call needed) | Reservation refused before sending |
| The router says CHEAP for a refund request | `check_refund` not offered; a call to it REFUSED | CHEAP tool list |
| The same search four times, spaced differently | Nudge at 2, stop at 4 | Arguments compared as parsed JSON |
| A provider retry after half a reply streamed | `delta.reset`, then the new text | `sink.reset()` |
| Laptop sleeps mid-turn | Workflow time jumps; the next boundary sees the time limit; handoff | Turn limit on workflow time |

## Tests that prove it

| Test | Shows |
|---|---|
| C4 [`aGarbledToolCallGoesBackToTheModelAndTheLoopStopsAtItsLimits`](../../src/test/java/com/agenticsystemdesign/supportagent/conversation/AgentLoopTest.java) | Non-JSON arguments: an ERROR result the model reads; Ollama's parse error: a note; three in a row: REPAIR_LIMIT handoff with a harness summary and notice; eight tool steps: STEP_LIMIT handoff |
| C12 [`anAgentThatRepeatsItselfIsNudgedThenHandedToAPerson`](../../src/test/java/com/agenticsystemdesign/supportagent/conversation/AgentLoopTest.java) | Same search four times (spacing differs): nudge on step 3, the 4th REFUSED, handoff REPEATING |
| C11 [`theCheapRouteCannotTakeAnAction`](../../src/test/java/com/agenticsystemdesign/supportagent/conversation/RouterTest.java) | CHEAP offers no write tool, thinking off, the check REFUSED; an open refund forces STRONG without a router call |
| [`callsAfterAHandoffInTheSameStepAreReadOnly`](../../src/hardeningTest/java/com/agenticsystemdesign/supportagent/conversation/ConversationHardeningTest.java) | handoff then check_refund in one step: the check is REFUSED |
| C13 [`onceARepIsAssignedTheAiNeitherRepliesNorActs`](../../src/test/java/com/agenticsystemdesign/supportagent/conversation/HandoffTest.java) | A claim between steps stops the turn |

## Measured

From the [README](../../README.md#what-we-measured): Apple M1 Pro, 32 GB, macOS 26.5, Ollama 0.40.22, `qwen3.5:4b`,
`num_ctx` 8192, suite run with 2 trials, 2026-12-14.

| Calls | n | p50 time to first token | p50 total | Reasoning tokens (avg) | Input tokens (avg) |
|---|---|---|---|---|---|
| Router | 25 | 0.7 s | 2.5 s | 0 | 145 |
| Agent, CHEAP route (thinking off) | 6 | 9.7 s | 15.4 s | 0 | 1,603 |
| Agent, STRONG route (thinking on) | 54 | 40.7 s | 44.3 s | 417 | 2,424 |

- "Has my espresso machine been delivered?" went CHEAP and was answered from `get_order`.
- The happy path took 9 model calls (3 router, 6 agent), $0.0016 shadow.
- What the 4B got wrong: asked about the bundle grinder, it twice searched without the order id, so the order-scoped
  filter (and the promotion's terms) never came into play; the tool description now says to pass it, and a search
  without an order id is labelled as today's general policies.
- Across the suite, 4 of 27 turns hit the 3-minute limit and were handed off (strong-route calls at about 44 s each).

## Known limits and the production gap

- **One model on both routes.** The cost lesson of "a cheaper model for simple questions" shows only as thinking off
  vs on (and Claude when opted in). Production routes to two hosted models.
- **The turn limit is checked between steps**, so one slow step can overrun it.
- **Argument validation is shallow**: required, strings, enums. Ids are validated by the services, not the gate.
- **Repeats are counted per turn**; a model that repeats itself across turns is caught only by the stalled-turn note.
- **Latency.** The strong route's first token is far from the lesson's 3-second target on this laptop.

Built in more depth in [llm-fundamentals](../../../../core-concepts/llm-fundamentals) (the gateway, cost, thinking,
structured output), [context-engineering](../../../../core-concepts/context-engineering) (deny-by-default tool loops)
and [agents-and-harnesses](../../../../core-concepts/agents-and-harnesses) (repair limits, a metered gateway that
reserves before sending).
