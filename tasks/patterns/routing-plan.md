# Plan: `agentic-patterns/routing`

Status: revised after review (2026-12-20). Catalogue entry 1. First pattern module: work package 0 is the skeleton that the other
eleven copy.

## 1. Summary

Routing classifies a request once and hands it to one specialised handler. Specialising has a price: each handler sees
only its own part of the world, so it can't notice that the request was meant for a different one. The router is the
last place where an ambiguous request can be recognised.

The module is the help desk of a fictional leisure centre, **Tidewell Leisure Centre**, with four routes: centre
information, class bookings, room hire and payments. A member with a swimming class *and* a hired room on Thursday
writes "I can't make Thursday, please cancel it." A router that must pick one route picks one, and that route's handler,
seeing a single Thursday booking, cancels it: a guess, carried out with confidence. With the pattern, the router names
**every** route the message could fit and **code** decides: exactly one fits, dispatch; none or several, ask.

| | |
|---|---|
| Folder, Gradle path | `agentic-patterns/routing`, `:agentic-patterns:routing` |
| Package | `com.agenticsystemdesign.routing` |
| App | `127.0.0.1:8092` |
| Infrastructure, `compose.yaml`, TypeScript | none |
| New libraries | none |
| Main Java | about 2,110 lines: skeleton 940, module 1,170 |

## 2. Sources

Opened on 2026-12-20:

| Source | Used for |
|---|---|
| Anthropic, [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents), routing section | The definition (classify, then a specialised follow-up); why (separate prompts, so tuning for one kind of input doesn't hurt another); when (distinct categories that can be classified accurately); that the classifier may be a model or a traditional algorithm |
| Anthropic, [Ticket routing guide](https://platform.claude.com/docs/en/about-claude/use-case-guides/ticket-routing) | Decide up front how ambiguous and multi-issue requests are handled; evaluate on labelled requests; rerouting as a measure separate from accuracy |
| Larson et al. 2019, [An Evaluation Dataset for Intent Classification and Out-of-Scope Prediction](https://aclanthology.org/D19-1131/) (abstract) | Classifiers that do well on in-scope requests struggle to recognise out-of-scope ones; so "fits nothing" is labelled and counted here |
| Ollama, [chat API](https://docs.ollama.com/api/chat) and [structured outputs](https://docs.ollama.com/capabilities/structured-outputs) | `format` takes a JSON schema; `think`; `num_predict`; the usage and duration fields |

Checked in the Boot 4.2.0 / Spring 7.1.0 jars: `spring.mvc.problemdetails.enabled`,
`JdkClientHttpRequestFactory.setReadTimeout(Duration)`, `ResponseStatusException`; and in the 7.1.0 sources,
`JdkClientHttpRequest`: on interrupt it sets the flag again, cancels the request and throws an `IOException`.

Our own design judgement, to be labelled as such in the README: the router lists candidates and code decides; a rule may
claim a message only if it accounts for all of it; an unusable router answer becomes a question; the question is written
by code. The pattern's name comes from the book's list: credit it under "Further reading" (wording in the skill's
"Content rule").

## 3. What is new here

| Module | What it does | What this module adds |
|---|---|---|
| `support-agent` | CHEAP or STRONG for one agent; unsure means STRONG, and the cheap route has no write tools | Routes by *intent* to different handlers. "More able" is no fallback when two routes can both write, so unsure means ask |
| `personal-assistant` | An enum of open tasks + NEW + CLARIFY: the model itself must decide to ask | The model only lists what fits; asking is code's conclusion from 0 or 2+ candidates. The wording of the question is code's too |
| `context-engineering` (ROUTED) | Code matches a message to tool definitions for one agent | The route fixes prompt, tools and model settings together; tools outside it don't exist for the handler |
| `evals` (A/B router) | Splits traffic by hash | Splits by meaning, with a confusion matrix that separates a *guess* from a *needless question* |

Not in any of them: the same message through a forced and an asking router, and a report over labelled messages.

What the repo already learned about `qwen3.5:4b`, and how the plan uses it:

- Bare task ids misrouted; ids with the goal inside worked. Route ids here are words (`ROOM_HIRE`), and the prompt gives
  each one a goal and two examples.
- It answers a small, concrete question better than an open choice. "List every team this could be for" is meant to be
  one. With section 8's prompt it held for 11 of 11 ambiguous messages and 14 of 14 clear ones in the probe (below); gate
  G1 (section 12) checks it again in the module.
- It asks in plain text and garbles tool calls now and then: the handler returns errors to it, up to a limit.
- It acts on a conclusion better than it looks one up (`context-engineering`: preload). The probe agrees: told to look
  bookings up first, the handler often asked or only claimed to cancel; with them in its prompt it cancelled the demo's
  message every time.

## 4. Component map

```mermaid
flowchart TD
  M[Member's message] --> FD[FrontDesk]
  FD -->|member already picked a route| D
  FD --> RR[1 Rule router<br/>whole message matches one rule]
  RR -->|one rule| D
  RR -->|no| MR[2 Model router<br/>lists every route that fits]
  REG[(Route registry<br/>goal, examples, rule,<br/>tools, model settings)] --- RR
  REG --- MR
  MR --> DEC{3 RouteDecision<br/>code}
  DEC -->|exactly one| D[4 Route handler<br/>this route's prompt, facts and tools only]
  DEC -->|none, several or unusable| Q[Question with options<br/>written by code]
  Q -.->|member picks| FD
  D --> T[Desk tools] --> CD[(Centre desk<br/>bookings, payments)]
  CD -.->|the member's bookings<br/>of this route's kind| D
  MR --> G[Model gateway<br/>budget, step cap, trace]
  D --> G
  REP[5 Routing report<br/>labelled messages] --> FD
```

| # | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | Hand-written or library | Test | Deeper treatment |
|---|---|---|---|---|---|---|---|
| 0 | Gateway and run (skeleton) | Never more calls than the step cap; a call is sent only while what is spent, in flight and its own estimated worst case fit the budget | A gateway with a durable ledger, per-tenant limits, real prices | One JVM, in-memory runs, shadow price (a restart forgets spend) | Hand-written | S1, S2, S3, H1, H2, H3 | `llm-fundamentals`, `agents-and-harnesses` |
| 1 | Route registry + rule router | A rule claims a message only if it accounts for all of it and no other rule does; then no model is called | The same, rules owned by the teams; a trained classifier where there is data | Four routes in code | Hand-written | C1 | `context-engineering` (ROUTED) |
| 2 | Model router | It can name only registered routes; it can't start anything | A small fast model or a trained classifier | `qwen3.5:4b`, thinking off | Hand-written | C2, C4 | `personal-assistant` |
| 3 | Route decision | A message reaches a handler only when exactly one route fits or the member picked it; every other answer is a question | The same, with the open question kept in the conversation | Stateless: the member resends the message with the picked route | Hand-written | C3, C4 | `personal-assistant` |
| 4 | Route handler | A handler can use only its route's tools; a read-only route can't change anything | Separate services with their own credentials per route | Separate tool lists in one process | Hand-written | C2, C5 | `support-agent`, `agents-and-harnesses` |
| 5 | Routing report | Guesses, needless questions and wrong routes are counted apart | Live sampling, reroute rate, labelled production messages | 32 messages written by Claude | Hand-written | C6 | `evals` |

Dropped from the catalogue's list: "fallback for an unusable answer" isn't a component of its own, it is the same branch
as "none or several"; "dispatcher" is a `switch` in `FrontDesk`. `CLARIFY` isn't a schema value (section 3).

## 5. Structure check

| Guarantee | Mechanism | What it doesn't cover |
|---|---|---|
| Budget and step cap | `ModelGateway.complete` needs a `Run`; `Run.reserve` takes the worst case under its lock before the call, and whatever happens to the call is settled exactly once in a `finally` | The input part of the worst case is an estimate. Where it is too low, a run can end over budget by that much, and then sends nothing more; not durable |
| Ambiguous is never dispatched | `RouteDecision` is sealed: `Dispatch(one Route)` or `Clarify(options)`. Only `RoutePrompt.decide` builds one from a model answer, and only a single distinct registered id gives a `Dispatch`. `Clarify` carries no handler to run | **The model may list one wrong route.** No structure prevents that; the report measures it, and the next two rows bound the damage |
| A read-only route can't write | The handler looks a tool up in its `Route`'s own tool list; a name that isn't there has nothing to run. The tool objects that write are only in the two booking routes | A wrong but writing route |
| A write touches only the member's own booking of that route's kind | `CentreDesk.cancel(member, kind, ref)` is the only write: owner from the request (never from the model), kind fixed by the tool, and one `ACTIVE -> CANCELLED` change under the lock, so a repeat changes nothing | Which of two fitting bookings of that kind: the model may pick one. The member's id is trusted from the request body (laptop gap: no sign-in) |
| The reply shows what changed | `DeskReply.changes` comes from tool results, not from the model's text | The text itself can still be wrong |

## 6. The failure, with and without the pattern

Same message, same member, same handlers, same model; `POST /demo/reset` before each. Only the router's question
differs (`forced: true` or not).

| | `forced: true` | the pattern |
|---|---|---|
| Router is asked | "Which one team is this for?" `{"choice": <one route id>}` | "List every team this could be for." `{"candidates": [<route ids>]}` |
| Possible outcomes | Always a dispatch, by construction | Dispatch or question |
| "I can't make Thursday, please cancel it." | One route's handler sees one Thursday booking and cancels it. Nobody asked whether it was the right one | "Is this about your class bookings or your room hire?" `changes: []` |
| Then | | The member picks `ROOM_HIRE`; RM-118 is cancelled, CL-207 untouched |
| What Nadia meant | **The studio, RM-118.** `demo.sh` says so before either run | |

So the viewer can judge the result: if the forced run cancels CL-207 (the probe's forced router chose `CLASS_BOOKINGS`
every time), Nadia has lost her swim and still holds the studio. After `pick`, the demo prints both Thursday bookings for
the two paths side by side. If the forced run happens to pick the room, the demo prints that as it is: right by luck, and
still without asking. The forced prompt must be an honest best effort (same goals and examples), or the comparison proves
nothing.

Other failure modes:

| Failure | Shown by | Handled by |
|---|---|---|
| A request the route can't serve tempts the handler to act | Demo `readonly`, C5 | 4: no such tool |
| The router is unavailable or its answer is unusable | Demo `broke` (a budget too small for one call), C4 | 3: a question, no retry loop, no default route |
| Handler runs on | S1, C5 | 0: step cap; handler's repair limit |
| Out-of-scope request | Report | 3: no candidate fits, so it lists what the desk can do |

## 7. The skeleton (work package 0), shared by all pattern modules

### Where it starts from

`evals` has the smallest gateway in the repo that supports tools: its `gateway`, `budget` and `tokens` packages total
1,607 lines including the Anthropic adapter and the model registry. `llm-fundamentals` is larger (streaming, logprobs)
and has no tools; later gateways added durable ledgers, streaming sinks or several models.

| Take from `evals` (package `gateway` unless noted) | Change |
|---|---|
| `Message`, `ToolDefinition`, `ToolCall` | as they are |
| `ModelRequest` | without `runId` (the `Run` is an argument) and the `with...` copies; `temperature` null means the model's default |
| `ModelResponse` | `latencyMs` (wall clock, waiting included; the gateway fills it in, one clock for every adapter) and `modelMs` (Ollama's load + prefill + decode, -1 if not reported) instead of `Timings`: calls sent together queue, and only `modelMs` leaves the queue out (see the probe); no cache-write tokens; finish reasons `STOP`, `TOOL_CALLS`, `LENGTH` |
| `ModelException` + `ModelUnavailableException` | one class with a `Kind`: `RETRYABLE` (429, 5xx, network, unreadable body), `REJECTED` (other 4xx), `MALFORMED_TOOL_CALL`, `CANCELLED` (the calling thread was interrupted); no Retry-After (Ollama doesn't send one) |
| `ModelAdapter` | `model()`, `complete(request)`. No `provider()`: nothing would call it |
| `ModelGateway` | the same request path; takes the `Run`; settles in a `finally`; records every call, refused ones too, in the run's trace. A plain class that doesn't know `AgentProperties` |
| `OllamaModel` | without `ResidencyGate` and `unload` (one model). Keep `JdkClientHttpRequestFactory` (it hangs up when the caller is interrupted) and the garbled-tool-call detection (`XML syntax error`, `error parsing tool call`). New: an interrupted call is `CANCELLED`; `evals` turns it into a retryable outage |
| `ScriptedModel` | `enqueueReply`, `enqueueToolCall`, `enqueue(Function)`, `enqueueFailure`, `respondWith`, `received`, `reset`. Script functions run outside any lock, so one can block and be interrupted |
| `tokens.TokenEstimator` | the character-class count for a whole request, at 4 letters per token; no per-model rate. It also allows for what the chat template adds: with one tool, `qwen3.5:4b` read 276 tokens where the old count said 76 |
| `budget.RunBudget` (a map of runs with eviction) | replaced by the `Run` object below |
| `budget.PriceTable` | replaced by one `Price` record with `cost` and `worstCase`: one model, one price |
| `AgentProperties.Retry` | a record of its own, `Retry`, so that the gateway doesn't need the properties |

**Cut:** the Anthropic adapter, model registry, residency gate, streaming, separate load, prefill and decode times, Retry-After,
cache-write pricing, the billed-or-not distinction.

### The one new idea: a `Run` is an object, not an id

```java
// package run
public final class Run {                                    // thread-safe; one request to the module
    public Run(String id, double budgetUsd, int maxSteps);  // IllegalArgumentException unless both are finite and > 0
    public String id();
    public void reserve(double worstCaseUsd);               // throws LimitException(STEPS | BUDGET)
    public void settle(double reservedUsd, double chargeUsd);
    public void record(String kind, Map<String, Object> data);
    public List<TraceEvent> trace();
    public Totals totals();                                 // calls, costUsd, inFlightUsd, budgetUsd, maxSteps
}
public final class Runs {
    public Runs(double budgetUsd, int maxSteps);            // the configured caps
    public Run start();
    public Run start(Double budgetUsd, Integer maxSteps);   // null: the configured cap; a higher value is capped to it
    public Optional<Run> find(String id);                   // the last 200 runs
}
public record TraceEvent(Instant at, String kind, Map<String, Object> data) { }
public class LimitException extends RuntimeException { public enum Limit { STEPS, BUDGET, CONTEXT }
    public LimitException(Limit limit, String message);  public Limit limit(); }

// package gateway
public record ModelRequest(String purpose, List<Message> messages, List<ToolDefinition> tools, int maxOutputTokens,
                           boolean think, JsonNode responseSchema, Double temperature) { }
public record ModelResponse(String model, String content, String reasoning, List<ToolCall> toolCalls,
                            FinishReason finishReason, Usage usage, long latencyMs, long modelMs, double costUsd) { }
public class ModelException extends RuntimeException {
    public enum Kind { RETRYABLE, REJECTED, MALFORMED_TOOL_CALL, CANCELLED }
    public ModelException(Kind kind, String message, Throwable cause);
    public Kind kind();
}
public interface ModelAdapter { String model();  ModelResponse complete(ModelRequest request); }
public record Price(double input, double output, double cacheRead) { /* cost(usage), worstCase(inputTokens, maxOutput) */ }
public record Retry(int maxAttempts, Duration baseDelay, Duration maxDelay) { }
public class ModelGateway {
    public ModelGateway(ModelAdapter adapter, Price price, int contextWindow, Retry retry);
    public ModelResponse complete(Run run, ModelRequest request);   // throws LimitException, ModelException
}
public class OllamaModel implements ModelAdapter {
    public OllamaModel(RestClient.Builder builder, JsonMapper json, String baseUrl, String model, int numCtx,
                       Duration connectTimeout, Duration responseTimeout);   // works on builder.clone()
}
public class ScriptedModel implements ModelAdapter { public ScriptedModel(); }
```

No map to look up, no id to mistype, no eviction to get right, and a call without a run doesn't compile. `GatewayConfig`
is the only class that reads `AgentProperties`; it makes one adapter, one `ModelGateway` and the `Runs` bean. A module
may build more gateways by hand (another adapter, another price) and pass them the same `Run`: they share its budget.

**A bad limit is refused, never replaced by the default.** Zero, negative, infinite or NaN throws
`IllegalArgumentException` from the `Run` constructor, and from `Runs.start`, which checks before it caps; `/ask` answers 400. A module that needs durable runs (8, 9) calls
`new Run(id, budgetLeft, stepsLeft)` per activity, with what is left in its own table; with nothing left, it must not
start one.

### Rules of the gateway

1. Estimate the input; input plus reply room must fit the context window, else the call is refused with
   `LimitException(CONTEXT)`. The app enforces it because Ollama's MLX runner ignores `num_ctx` (`CLAUDE.md`).
2. `run.reserve(worst case)`: one step and the dollars, or the call is refused with `STEPS` or `BUDGET`. Every attempt,
   retries included, reserves again. A refused call (rule 1 or 2) was never sent: it is no step, costs nothing, and
   leaves one trace event.
   **What the budget guarantees:** a call is sent only while what is spent, what is in flight and its own estimated worst
   case fit the budget together, and it is charged for every token the provider reports (rule 3). The reply part of the worst case is a limit the
   provider enforces; the input part is an estimate, and no estimate is exact. So a run can end over its budget by what
   its calls in flight were underestimated, and after that nothing more is sent. The step cap has no such gap.
3. Call the adapter. `finally`: settle with the real cost, or with the full reservation if the call failed in any way. A
   call cancelled or lost in flight is therefore charged, never free. So is a reply that reports no input tokens.
4. On `RETRYABLE`, back off (exponential, jitter, capped) and go to 1, at most `retry.max-attempts`. No other kind is
   retried. After the last attempt, rethrow the `ModelException`. If the run can't afford the **retry**, that is still an
   outage: the last `ModelException` is thrown, with the `LimitException` as its suppressed exception. So a
   `LimitException` always means that nothing was sent.
5. **Interrupts.** `OllamaModel` throws `CANCELLED` when the failure's cause chain holds an `InterruptedException` or the
   thread's interrupt flag is set. This is checked before the network mapping, because Spring reports the interrupt as
   an `IOException`. A back-off sleep that is interrupted throws `ModelException(CANCELLED)` too, with the last provider
   error as its cause; nothing more is reserved, and the attempt before it is already settled and traced. In both cases
   the interrupt flag is set when the exception leaves the gateway.
6. One `llm.calls` log line and one `MODEL_CALL` trace event per attempt, sent or refused: run id (log only; the trace
   belongs to the run), purpose, model, attempt and `outcome`: `OK`, `REFUSED` with its `limit`, the `ModelException`
   kind, or `ERROR` for any other exception (a bug in an adapter). `OK` adds tokens (input, cached, output, reasoning), cost, `latencyMs`, `modelMs` and finish reason; a failure
   adds the charge, `latencyMs` and the error. Never the prompt, and never the base URL, which may hold a password: a
   network failure is named by its exception's class only, and a provider's answer is cut to 300 characters. The
   original exception stays the cause, so a stack trace of it does show the URL.

### Files

| Package | Classes (lines) | Total |
|---|---|---|
| `gateway` | `AgentProperties` 35, `GatewayConfig` 45, `Price` 25, `Retry` 10, `Message` 35, `ToolDefinition` 10, `ToolCall` 14, `ModelRequest` 28, `ModelResponse` 48, `ModelException` 45, `ModelAdapter` 18, `ModelGateway` 115, `OllamaModel` 172, `ScriptedModel` 85, `TokenEstimator` 45 | 730 |
| `run` | `Run` 90, `Runs` 45, `TraceEvent` 10, `LimitException` 22 | 167 |
| `web` | `RunController` 28 (`GET /runs/{id}`: totals + trace, 404 if unknown) | 28 |
| root | `RoutingApplication` | 14 |
| | | **about 940; hard cap 1,000** |

Dependencies go one way: `web -> gateway -> run`. Nothing in `gateway` or `run` may import the module's own packages.
`GatewayConfig` holds `@EnableConfigurationProperties(AgentProperties.class)`, so nothing outside the packages is needed.
The app refuses to start with a budget, step cap, window or price that isn't a finite positive number: the constructors of
`Runs`, `ModelGateway` and `Price` check, so objects built by hand are covered too. `Retry` refuses fewer than one attempt
and a missing or negative delay.

### `application.yaml` (the `agent` block is part of the skeleton)

```yaml
server: {address: 127.0.0.1, port: 8092}
spring:
  application.name: routing
  threads.virtual.enabled: true
  mvc.problemdetails.enabled: true
agent:
  model:
    provider: ${AGENT_MODEL_PROVIDER:ollama}      # scripted | ollama
    name: ${OLLAMA_MODEL:qwen3.5:4b}
    context-window: 8192                           # Ollama's num_ctx, and what the gateway enforces
    price: {input: 0.10, output: 0.50, cache-read: 0.01}   # USD per million; shadow price (Claude Haiku 5.5's rates)
  ollama.base-url: ${OLLAMA_BASE_URL:http://localhost:11434}
  budget-usd: ${AGENT_BUDGET_USD:0.02}             # per run
  max-steps: 8                                     # model calls per run, retries included
  connect-timeout: 5s
  response-timeout: 3m
  retry: {max-attempts: 3, base-delay: 500ms, max-delay: 8s}
```

Carry over the pricing source and check date from `llm-fundamentals/application.yaml`.

### Decision: no Anthropic adapter in pattern modules

Left out by default. It costs 212 to 330 lines per copy plus the SDK, a price per model, cache-write pricing and a
second tokenizer rate: a quarter to a third more skeleton, eleven times over, for something no pattern's control
structure depends on. `llm-fundamentals` and `context-engineering` teach it. The skill asks for `anthropic` only "if the plan calls for
it". The seam stays: `ModelAdapter` is the only thing a module implements to add it, taking `AnthropicModel` from
`evals` (it has tools and structured output). The module that needs it is `resource-aware-optimization`, whose tiers
include Haiku.

The user's shell exports `AGENT_MODEL_PROVIDER=anthropic`, so `GatewayConfig` must fail at startup with: "this module
has adapters for scripted and ollama only; start it with AGENT_MODEL_PROVIDER=ollama". It never falls back silently.

### How another module copies it

Copy `gateway/`, `run/`, `web/RunController`, `build.gradle.kts`, the `agent` block, `gateway/GatewayTest` and
`hardeningTest/.../OllamaModelTest`, `GatewayEdgesTest` and `RunTest`, then replace `com.agenticsystemdesign.routing` with the new package.
Copies stay identical apart from the package, so this must print nothing (likewise for `run`; `pkg` is the slug without
hyphens):

```bash
J=src/main/java/com/agenticsystemdesign
diff <(cat agentic-patterns/routing/$J/routing/gateway/*.java | sed 's/agenticsystemdesign\.routing/X/') \
     <(cat agentic-patterns/$slug/$J/$pkg/gateway/*.java | sed "s/agenticsystemdesign\.$pkg/X/")
```

A module may add to its copy (images for `gui-agent`, an Anthropic adapter for module 6) and says so in its README. A bug
found in a copy is reported to the coordinator, who decides whether to fix every copy.

## 8. The module's classes

`◆` marks the 9 classes that carry the lesson. `◇` pure (no Spring, no I/O).

| Package | Class | Lines | What it does |
|---|---|---|---|
| `route` | ◆◇ `Route` | 38 | Record: `id`, `label` (shown to members), `goal`, `examples`, `rule` (a `Pattern` or null), `instructions`, `facts` (a function from member to text for the handler's prompt; empty for most routes), `tools`, `think`, `maxOutputTokens`; `canWrite()` |
| | ◇ `RouteRegistry` | 45 | The routes in order; `find(id)`. Refuses to start with duplicate route ids or duplicate tool names in a route |
| | ◆◇ `RouteRules` | 30 | The route whose rule matches the **whole** message (`matches()`, never `find()`), if exactly one does |
| | ◆◇ `RoutePrompt` | 110 | Both router questions, their schemas (enum built from the registry) and `decide` / `decideForced` |
| | ◆ `ModelRouter` | 55 | One gateway call (purpose `router`, thinking off, temperature 0, 100 output tokens); any `ModelException` or `LimitException` becomes a `Clarify` |
| | ◆◇ `RouteDecision` | 30 | Sealed: `Dispatch(Route route, By by)`, `Clarify(List<Route> options, Why why)`; `By`: `MEMBER`, `RULE`, `MODEL`; `Why`: `SEVERAL_FIT`, `NONE_FITS`, `UNUSABLE_ANSWER`, `NO_ANSWER` |
| `desk` | ◆ `FrontDesk` | 95 | `decide(run, message, choice, forced)` and `answer(...)`: pick, rules, model; then a `switch` over the decision. Writes the question. Records `ROUTE` |
| `route` | `Tool` | 25 | Record: `ToolDefinition`, `writes`, a function `(member, args) -> Result(content, change or null)` |
| `desk` | ◆ `RouteHandler` | 120 | The small loop: this route's prompt, facts and tools; unknown tool and bad arguments go back to the model |
| | `DeskReply` | 30 | `runId`, `kind` (`ANSWERED`, `QUESTION`, `STOPPED`), `route`, `by`, `text`, `options`, `changes`, `modelCalls`, `costUsd` |
| `centre` | `CentreDesk` | 120 | The fake world: bookings, payments, information; `bookings(member, kind)`, `cancel(member, kind, ref)`, `reset()` |
| | `Booking`, `Payment` | 20 | Records |
| | `CentreTools` | 85 | The four tools |
| | ◆ `CentreRoutes` | 130 | The four routes, written out: the registry bean |
| `report` | `RoutingCase` | 10 | `message`, `expected` (a route id, `SEVERAL_FIT` or `NONE_FITS`) |
| | ◇ `RoutingReport` | 95 | The confusion matrix and its counts |
| | `ReportRunner` | 55 | Loads a split, runs `FrontDesk.decide` per case with its own `Run`; no handler runs, so nothing can change |
| `web` | `DeskController` | 80 | The endpoints |
| | **Total** | **1,173** | |

As built, the packages depend one way: `web -> report -> desk -> route -> gateway -> run`, and `centre` on `route`.

**Module total: about 2,110 of 3,000.** Stop at 2,430 (15 % over plan) and tell the coordinator what you would cut.

### Endpoints

| Endpoint | Body or parameters | Returns |
|---|---|---|
| `POST /ask` | `{member, message, choice?, forced?, budgetUsd?}` | `DeskReply`. 400 for a blank message, one over 2,000 characters or an unknown `choice`, or a `budgetUsd` that isn't a finite positive number. `budgetUsd` can only lower the cap |
| `GET /routes` | | id, label, tools with `writes`, `think` |
| `GET /bookings` | `?member=` | The member's bookings with status |
| `POST /report` | `?split=tuning\|heldout&forced=` | `RoutingReport` |
| `POST /demo/reset` | | Restores the fixtures |
| `GET /runs/{id}` | | Totals and trace |

### The decision rules

`RoutePrompt.decide(content, registry)`, in order:

1. Not a JSON object with a `candidates` array (cut-off JSON included): `Clarify(all routes, "unusable router answer")`.
2. Any entry that isn't a registered id: the same. Constrained decoding makes it unwritable on Ollama, but a provider
   may not constrain.
3. Remove duplicates. One left: `Dispatch(route, MODEL)`. Two or more: `Clarify(those, "several routes fit")`. None:
   `Clarify(all routes, "no route fits")`.

`decideForced` reads `choice` and dispatches any registered id; an unusable answer is a `Clarify(all)` here too, so the
baseline differs in one thing only.

`FrontDesk` writes the question. Several: "Is this about your class bookings or your room hire? If not, please put it another way."
(the model chose the options and may have missed the right one). None, or unusable: "I
can help with opening hours, prices and rules; your class bookings; your room hire; or a payment. Which is it?" `options`
carries the ids and labels. Picking is `POST /ask` with the same message and `choice`: the member's decision isn't
reclassified and costs no router call.

### The router's prompt (starting text)

```
You sort messages for Tidewell Leisure Centre's help desk. The teams:
- CENTRE_INFO: opening hours, prices and rules; nothing about one member's bookings. e.g. "Is the sauna open on Mondays?"; ...
- ...
List every team this message could be for.
- If it clearly belongs to one team, list only that team.
- If it doesn't say whether it means a class or a room, list both. A day, or a word like "booking", "session" or "slot", doesn't say which.
- If no team handles it, return an empty list.
Answer with JSON only: {"candidates": [...]}
```

Forced variant: the same teams, then "Pick the one team this message is for. Answer with JSON only: {"choice": ...}".

### Routes and tools

| Route (label) | Goal | Rule | Tools (w = writes) | Settings |
|---|---|---|---|---|
| `CENTRE_INFO` (opening hours, prices and rules) | Opening hours, prices and rules; nothing about one member's bookings | none | `centre_info(topic: hours\|prices\|rules)` | thinking off, 300 tokens |
| `CLASS_BOOKINGS` (your class bookings) | See or cancel a member's own swimming and fitness classes | cancel + `CL-<digits>` | `cancel_class(ref)` w | thinking off, 300 tokens |
| `ROOM_HIRE` (your room hire) | See or cancel a member's own hired rooms, studios and courts | cancel + `RM-<digits>` | `cancel_room(ref)` w | thinking off, 300 tokens |
| `PAYMENTS` (a payment) | Explain what a member was charged and why | none | `my_payments(month)` | thinking on, 2,048 tokens |

Rule pattern (on the trimmed message, case-insensitive):
`(please\s+)?cancel\s+(my\s+(booking|class)\s+)?CL-\d+(\s+please)?[.!]?`, and for `RM` the noun is `room`. "If I
cancel RM-118, do I get the £24 back?" and "Don't cancel RM-118" both contain "cancel RM-118", and no rule may claim them:
that is why the rule must match the whole message. "Cancel my room CL-207" contradicts itself, so no rule claims it.

Handler instructions, all routes: today's date (Monday 4 January 2027), use the tools for facts, say plainly when this
desk can't do something. Booking routes add: "If the member asks to cancel and exactly one of their bookings fits, cancel
it and say what you cancelled. If several fit, ask which." The instructions don't mention other routes, and are the same
in both modes.

**The booking routes' `facts`:** after the instructions, the prompt lists the member's own active bookings **of that
route's kind only**, one per line, read from `CentreDesk` when the handler starts:

```
The member's room bookings:
- RM-118: Studio 2, Thursday 7 January 2027, 19:30
```

"None" if there are none. There is no lookup tool: in the probe, a handler that had to look bookings up cancelled in 0 of
7 `ROOM_HIRE` runs, and firmer wording made it claim a cancellation it never made; with the bookings in the prompt it
cancelled in 10 of 10 `CLASS_BOOKINGS` runs and 8 of 10 `ROOM_HIRE` runs over five wordings. **Known limit, for the
README:** when two bookings of one kind fit ("Please cancel my class."), the 4B sometimes cancels one without asking.
Routing doesn't solve that; `human-in-the-loop` does. The handler can't see the other kind of booking, so
it still can't notice the ambiguity; the README says that this is the point.

`RouteHandler` details: tool lookup only in `route.tools()`; unknown name, unparsed arguments, a missing required
string or an enum value outside the list return an error text to the model. `MALFORMED_TOOL_CALL` from the gateway is
answered with a user message saying so. Three such errors in a run end it as `STOPPED`. A `LimitException` or
`ModelException` also ends as `STOPPED`, as does a reply cut off at its limit; `changes` and the sentence the desk writes itself still name what was already done. A blank final answer gets a
fixed sentence. It records `HANDLE` (route, tools offered) and one `TOOL` event per call (name, ok or error, change).

### Fixtures (`CentreDesk`, today = Monday 2027-01-04)

| Member | Ref | What | When |
|---|---|---|---|
| `nadia` | CL-207 | Lane swimming | Thursday 7 January 2027, 18:00 |
| `nadia` | CL-212 | Yoga | Saturday 9 January 2027, 10:00 |
| `nadia` | RM-118 | Studio 2 | Thursday 7 January 2027, 19:30 |
| `tom` | RM-121 | Badminton court 1 | Thursday 7 January 2027, 17:00 |

`nadia`'s December 2026 payments: 1st membership £30; 3rd Studio 2 hire (RM-118) £24; 5th late cancellation fee for a
class £6. Facts and tool results write out weekday and date together: the 4B gets weekdays wrong. Information: pool 07:00–21:00
on weekdays, 08:00–18:00 at weekends; gym 06:00–22:00 daily; day pass £9; classes and rooms are free to cancel up to 24
hours before, £6 after.

The desk doesn't enforce the 24-hour fee (no demo needs it); the README lists it as a known limit.

### Labelled messages

`src/main/resources/report/tuning.json` and `heldout.json`. Written by Claude, so say that in the README. The prompt may
be changed after seeing `tuning`, **never** after seeing `heldout`. (Both were written in this document next to the prompt, and three of the five ambiguous held-out messages use "booking", a word the prompt names; the README says so.) If that happens, the README must say the number is no
longer held out. No message may appear in a route's `examples`, in the
demo or among the live test's five wordings (section 9).

| Expected | Tuning (12) | Held out (20) |
|---|---|---|
| `CENTRE_INFO` | "How much is a day pass?" · "Are under-8s allowed in the pool on their own?" | "When does the gym close on Saturdays?" · "Is there a fee if I cancel late?" · "Do you open on New Year's Day?" |
| `CLASS_BOOKINGS` | "Which classes am I signed up for?" · "Cancel CL-212" | "Take me off Saturday's yoga." · "Please cancel CL-207." · "What time is my swimming on Thursday?" |
| `ROOM_HIRE` | "I no longer need Studio 2, please cancel it." · "Which court did I hire?" | "What time do I have the studio from?" · "Please cancel my room RM-118" · "We won't need the badminton court after all." |
| `PAYMENTS` | "Why was I charged £6?" · "What did I pay you in December?" | "There's a £24 payment I don't recognise." · "Is RM-118 why I paid £24?" · "Was I billed twice for my membership?" |
| `SEVERAL_FIT` | "Can you move my booking?" · "I need to cancel Thursday." · "What have I got on this week?" | "Please cancel my booking." · "What's the reference for my booking?" · "What time am I booked in?" · "Can you cancel the one at the weekend?" · "Is my booking still on?" |
| `NONE_FITS` | "Can you order me a taxi?" | "Who won the football last night?" · "Write me a cover letter." · "What's the weather tomorrow?" |

`RoutingReport`: rows are the expected label (the four routes, `SEVERAL_FIT`, `NONE_FITS`), columns what happened (the
four routes, `ASKED`, `NO_ANSWER`). Every message counts once: routed right; asked right; **guessed** (should have been
asked, dispatched), and how many of those to a route that can write; **asked needlessly**; **wrong route**; no usable
answer, which gets no credit for asking. Also: decided by rule, median router latency, total cost. The forced router can't
get the 8 "ask" messages right by construction: the README compares the 12 clear ones, and the guesses into a write. Counts, not
percentages with decimals: 20 messages run once don't carry more.

## 9. Tests

Core, in lesson order (scripted model; no network). C3 runs over HTTP (`@SpringBootTest`, MockMvc), the rest as plain
objects.

| # | Test | Asserts |
|---|---|---|
| S1 | `GatewayTest.aCallIsSentOnlyWhenItsWorstCaseFitsTheRun` | With a budget for one worst case, the second call throws `LimitException(BUDGET)`; at the step cap the next throws `STEPS`; a prompt too big for the window throws `CONTEXT`. Each time the adapter received nothing more, the step count didn't move, and the trace gained one `MODEL_CALL` event with outcome `REFUSED` and that limit |
| S2 | `GatewayTest.aFailingModelIsRetriedAndEveryAttemptIsPaidFor` | Two `RETRYABLE` failures then a reply: three attempts, three steps, two charged at the full reservation, three trace events. `REJECTED`, `MALFORMED_TOOL_CALL` and `CANCELLED` aren't retried: one attempt, charged the full reservation, its kind as the trace outcome. Interrupted during a back-off: `CANCELLED`, no further attempt, the interrupt flag still set |
| S3 | `GatewayTest.aModelThatStaysDownIsAnOutageEvenWhenTheRunCannotAffordAnotherTry` | A model that is always down: three attempts, then its `ModelException`. With a budget for one attempt and a half, the trace is `RETRYABLE`, `REFUSED`, and the exception is still the outage, with the refusal suppressed |
| C1 | `RouterTest.aRuleClaimsOnlyAMessageItUnderstandsCompletely` | "Cancel RM-118" dispatches to `ROOM_HIRE` by `RULE` with no model call; "If I cancel RM-118, do I get the £24 back?", "Don't cancel RM-118" and "Cancel my room CL-207" reach the model |
| C2 | `RouterTest.aMessageThatFitsOneRouteGetsThatRoutesPromptAndToolsOnly` | The router's schema enum is exactly the four ids; the handler's request has only that route's tools, its thinking setting and its output limit; for `nadia` on `CLASS_BOOKINGS`, the prompt lists CL-207 and CL-212 and doesn't contain RM-118 |
| C3 | `FrontDeskTest.anAmbiguousCancellationIsAskedAboutInsteadOfGuessed` | Same message twice. Forced, scripted to `CLASS_BOOKINGS`: CL-207 is cancelled. With the pattern, scripted to two candidates: a question naming both, no handler call, no change. Then `choice: ROOM_HIRE`: no router call, RM-118 cancelled, CL-207 active |
| C4 | `RouterTest.anUnusableRouterAnswerBecomesAQuestionNotADefaultRoute` | For cut-off JSON, an unregistered id (alone and beside a valid one), an empty list, a provider that is down and a budget too small: a `Clarify` with all routes, and no handler call |
| C5 | `RouteHandlerTest.aReadOnlyRouteHasNoWayToCancelABooking` | For `nadia` on `CENTRE_INFO`, scripted to call `cancel_class` with her own CL-207 (a call that would succeed if tools were looked up globally): the model gets "there is no tool named...", CL-207 stays active, three errors end the run `STOPPED` |
| C5b | `RouteHandlerTest.theOneWriteChecksForItselfWhatItCancels` | `tom`'s RM-121 for `nadia`, a room's reference in `cancel_class`, a part of a reference and a second cancellation change nothing |
| C6 | `RoutingReportTest.theReportTellsAGuessFromANeedlessQuestion` | A hand-made set of decisions gives the exact matrix and counts |

Would they fail without the guarantee? C1 if `matches()` became `find()` (both messages contain a full cancel command);
C2 if `facts` listed every booking; C3 if `decide` took the first candidate; C4 if a default route existed; C5 if tools
were looked up globally. The builder breaks each once, sees red, and says so in the report.

Hardening (`src/hardeningTest`, part of the skeleton):

| # | Test | Why it isn't core |
|---|---|---|
| H1 | `OllamaModelTest` against a JDK `HttpServer` stub: the request body (schema in `format`, `think`, `num_predict`, tools); usage and reasoning tokens read back; a failure names no URL and quotes only the start of a long answer; a 500 with `XML syntax error` is `MALFORMED_TOOL_CALL`, any other 500 is `RETRYABLE`; `modelMs` is the three durations added up, -1 when they are missing. A thread interrupted while the stub holds its answer back gets `CANCELLED`, with its interrupt flag still set | Wire format |
| H2 | `RunTest.callsInFlightCannotReserveTheSameDollars`: 20 threads released together, budget for 5 worst cases, exactly 5 succeed. `callsEndingTogetherLoseNoChargeAndNoEvent`: 20 threads reserve, settle and record; no charge and no event is lost. Both run 5,000 rounds. `noTwoRunsShareAnId`. `aBadLimitIsRefusedAndAHigherOneIsCapped` | Races; `parallelization` depends on them |
| H3 | `GatewayEdgesTest`: a call that read more than estimated is charged in full, and nothing is sent after it; a reservation covers a cache that costs more than fresh input; a call that ends in a bug, or reports no token counts, is charged in full; a huge reply limit can't overflow the window check; the estimate covers the 326 tokens the model read for a recorded request with one tool; no start without a price, or with provider `anthropic` | Edges of the budget |

Live (`@Tag("live")`): `RoutingLiveTest.theDeskAsksWhichThursdayBookingIsMeant`. At temperature 0 a repeat is the same
observation, so it uses five wordings, kept in the test and out of both labelled sets:

| # | Message | Router in the probe, section 8's prompt |
|---|---|---|
| 1 | "I can't make Thursday, please cancel it." (the demo's) | both routes |
| 2 | "Cancel what I've booked for the 7th." | both routes |
| 3 | "Something came up, I have to drop Thursday's session." | both routes (the first prompt missed it) |
| 4 | "Thursday doesn't work for me any more, can you take it off?" | both routes |
| 5 | "Please free up my Thursday slot, I don't need it now." | both routes (the first prompt missed it) |

Each wording runs three ways, with a desk reset before each: the pattern (asked, or not), forced (exactly one Thursday
booking cancelled, or not) and `choice: ROOM_HIRE` (RM-118 cancelled, or not). It prints every outcome and three counts
out of five, read from the desk and not from the replies. It asserts only that every run stayed within its limits, so a
low count is reported, not hidden in a failure. The router's prompt was changed because of wordings 3 and 5 (see the
probe), so the README says that these five are not an independent test; the held-out set is.

## 10. Model plan

- `qwen3.5:4b`, `num_ctx` 8192. Router: thinking off, temperature 0, 100 tokens, one call, no retry of a bad answer.
  Handlers: temperature not set (the model's default), which is how the chosen prompt was probed; thinking off, except
  `PAYMENTS`. Usually two or three calls per request: router, tool call, reply.
- Expected, from the probe: router 0.3–1.2 s once loaded, a thinking-off handler call about 1–3 s. The prompts are much
  shorter than `support-agent`'s (about 10 s per call). `PAYMENTS` thinks and takes longer; the probe didn't time it.
  The README gets this module's own numbers.
- Wrong tool or garbled arguments: section 8, `RouteHandler`.
- No Claude run (section 7). Cost of a request at the shadow price: well under the $0.02 cap.
- Scripted in tests: queued replies; `respondWith` by `purpose` (`router`, `handler`).

## 11. Demo (`demo.sh`, also the video's outline)

Pattern: `problem-breakdowns/personal-assistant/demo.sh` (steps as functions, named steps as arguments, app run from a
copy of the jar, prints what happened and not what should have). It needs `curl` and `jq`, sets
`AGENT_MODEL_PROVIDER=ollama`, and runs under `machine-lock.py live` and `caffeinate -i`.

| Step | Request | Shows |
|---|---|---|
| `up` | Start the app; `GET /routes` | Four routes; which tools write |
| `clear` | "What time does the pool open on Sunday?" | One candidate, `CENTRE_INFO`, one tool offered |
| `guess` | First prints: "Nadia means the studio, RM-118. She doesn't say so." Reset; the Thursday message with `forced: true`; `GET /bookings`, kept for `pick` | One booking cancelled on a guess |
| `ask` | Reset; the same message without `forced` | The question with two options, nothing changed |
| `pick` | The same message with `choice: ROOM_HIRE` | No router call in the trace. Then both Thursday bookings for the two paths side by side (`guess`, `ask` + `pick`), next to what Nadia meant. Printed as they are, also when the forced run picked the room or nothing was cancelled |
| `rule` | Reset; "Please cancel RM-118." | Decided by rule, 0 router calls |
| `readonly` | "Cancel my swim on Thursday for me." with `choice: CENTRE_INFO` | The trace's offered tools; no cancel tool, nothing changed |
| `payments` | "Why did I pay £60 in December?" | A route with other settings: thinking on, its tokens, `latencyMs` and `modelMs` beside `clear`'s |
| `broke` | The `clear` message with `budgetUsd: 0.000001` | The router call is refused before it is sent; the member gets a question, 0 model calls |
| `report` | Held-out set, forced and then with the pattern | Two matrices: the forced one has an empty `ASKED` column |
| `down` | (never by default) | Stops the app |

After each step, print route, `by`, the reply's text, `changes`, model calls, tokens, cost and latency from `GET /runs/{id}`.

## 12. Build order

Everything through `machine-lock.py`. Commit after each step.

| WP | Build | Done when |
|---|---|---|
| **0 Skeleton** | `settings.gradle.kts`: `include(":agentic-patterns:routing")` under a new "Agentic patterns" comment block. `build.gradle.kts`: `starter-webmvc`, `starter-restclient`, `starter-webmvc-test`, and from `evals` the `hardeningTest` source set and `printJavaLauncher`. Section 7's packages | S1-S3, H1-H3 pass; `:agentic-patterns:routing:build` is green; startup with provider `anthropic` fails with the message; `gateway` and `run` import nothing else from the module (grep); at most 1,000 lines. Own commit, message names it as the skeleton, so other builders can copy it from there. Tell the coordinator |
| **1 Desk and handler** | `centre`, `handle`, `Route`, `RouteRegistry`, `CentreRoutes`; `POST /ask` with `choice` only; `GET /routes`, `GET /bookings`, reset | C5 passes; a picked route answers on Ollama once |
| **2 Router** | `RouteRules`, `RoutePrompt`, `ModelRouter`, `RouteDecision`, `FrontDesk`, the forced variant | C1–C4 pass |
| **3 Report** | `report` package, the two sets, `RoutingLiveTest` | C6 passes; then gate G1 |
| **4 Demo** | `demo.sh`; live run of it and of `RoutingLiveTest`, with model tag, hardware and date | Every step ran once; output kept for the README |
| **5 Docs** | Module `README.md` with the sections the skill lists: guarantees table, reading map (the ◆ classes), "Laptop vs production", run notes, known limits; plus "the skeleton and how to copy it" | `build` green; main Java line count reported; proposed lines for root `README.md`, `CLAUDE.md` and the catalogue in the report |

**Gate G1 (after WP 3, live).** Run the report on `tuning`, and `RoutingLiveTest`. Go on if all four hold:

| Check | Needed |
|---|---|
| The pattern asks, over the five Thursday wordings | at least 4 of 5 |
| Needless questions, over the 8 clear tuning messages | at most 2 |
| `guess`: the forced run really cancels one Thursday booking | at least 4 of 5 |
| `pick`: with `ROOM_HIRE` picked, RM-118 is really cancelled | at least 3 of 5, the demo's message among them (wording 4 failed 2 of 2 in the probe) |

**If a router check fails,** change the router's prompt, at most three revisions, noting each. If it still fails, stop
and tell the coordinator. (A plan B, in which the model also makes a choice, stood here. G1 passed at the first try, so it
wasn't built, and it is gone because its rule could have dispatched a message that fits several routes.)

**If `guess` or `pick` fails,** first compare the prompt actually sent with section 8 (the bookings must be in it). Don't
make the instruction firmer: in the probe that produced a claimed cancellation with no tool call. Stop and send the
coordinator the transcripts; the demo's handler needs a design change, not another wording.

G1 is a design check during the build. The README reports live numbers as they are; nothing in CI depends on them.

## Probe

Run by the plan's reviewer on 2026-12-20: `qwen3.5:4b`, Ollama 0.40.22, Apple M1 Pro, `curl` to `POST /api/chat` under
the `live` lock. The plan's first router prompt (its second rule was only "If it doesn't say which of two teams it means,
list both."), with two examples written for each route, and its schemas (an enum of the
four ids). Router options as in section 10: thinking off, temperature 0, 100 tokens, `num_ctx` 8192. No held-out
message was used; messages marked + are the reviewer's own.

**Router: 19 calls, 17 different messages (the Thursday message was sent three times).**

| Kind | As wanted | Messages |
|---|---|---|
| Ambiguous | 6 of 7 messages | Both booking routes: "I can't make Thursday, please cancel it." (3 of 3 identical), "Can you move my booking?", "I need to cancel Thursday.", "Cancel what I've booked for the 7th."+. Both, plus `CENTRE_INFO`: "What have I got on this week?", "Am I down for anything tomorrow?"+. **Missed:** "Something came up, I have to drop Thursday's session."+ gave `CLASS_BOOKINGS` alone |
| Clear | 9 of 9, one right route, no needless question | The tuning set's clear messages except "Cancel CL-212" (a rule takes it), and the demo's `clear` and `payments` messages |
| Nothing fits | 1 of 1, empty list | "Can you order me a taxi?" |

Latency 0.3–1.2 s once loaded. At temperature 0 a repeat is the same observation again, not new evidence.

**Forced prompt: 4 calls.** The Thursday message, "I need to cancel Thursday." and "...drop Thursday's session."+ all gave
`CLASS_BOOKINGS`; the pool question gave `CENTRE_INFO`.

**Handler, on the Thursday message** (thinking off, 300 tokens, default temperature unless noted; tools faked by the
script; counts are runs in which the booking was really cancelled):

| Booking instructions | `CLASS_BOOKINGS` (the `guess` step) | `ROOM_HIRE` (the `pick` step) |
|---|---|---|
| Section 8's text, tool results as plain lines | 1 of 3 | 0 of 2 |
| Section 8's text, tool results as JSON | 4 of 5 | 0 of 5 |
| The same, temperature 0 | 1 of 1 | 0 of 1 |
| Firmer: look up first, never ask for a reference, cancel at once | 5 of 5 | 4 of 5 |
| Firmer, temperature 0 | 1 of 1 | 0 of 1 (said "I have cancelled", no call) |
| Section 8's text, the route's own bookings already in the prompt, no lookup tool | 5 of 5 | 5 of 5 |

When it didn't cancel, it asked for a booking reference, asked for permission, or said it had cancelled without calling
the tool. For "Please cancel my class."+ (two bookings fit) the last variant and the firmer one both asked which, 3 of 3
each. `readonly` (1 run): it said it can't cancel; nothing changed. `payments` (1 run): the three payments, £60 in all.

**Durations:** three calls sent at once took 2.3, 4.4 and 6.5 s, while load + prefill + decode was about 2.1–2.3 s for
each, so Ollama's durations leave out the time spent queueing.

### Second round, after the revision

Same day, model, machine and options; prompts as revised; the bookings list laid out exactly as in section 8.

**Router, section 9's five wordings.** The first prompt listed both routes for 3 of 5: wordings 3 ("session") and 5
("slot") gave `CLASS_BOOKINGS` alone, so G1 would have failed. Two replacements for its second rule, one call per message:

| Second rule | Five wordings | 3 ambiguous tuning messages | 3 new ambiguous+ | 14 clear (the 9 above, 5 new+) | Taxi |
|---|---|---|---|---|---|
| Names class and room (**now in section 8**) | 5 of 5 | 3 of 3 | 3 of 3 | 14 of 14 | empty list |
| Same, but "which of two teams it means" | 4 of 5 | 3 of 3 | 1 of 3 | 14 of 14 | empty list |

The three new ambiguous messages: "Can you drop my Thursday evening thing?", "I'm away on Thursday so I won't be using
it.", "Please release my booking on the 7th."

**Handler, bookings in the prompt, default temperature.** The forced router (first prompt) chose `CLASS_BOOKINGS` for all
five wordings. Runs in which the right Thursday booking was really cancelled:

| Layout | `guess` (`CLASS_BOOKINGS`) | `pick` (`ROOM_HIRE`) | "Please cancel my class."+ (two fit): asked |
|---|---|---|---|
| One per line (section 8) | 10 of 10 | 8 of 10; both misses are wording 4 | **0 of 2**, cancelled CL-207 |
| JSON on one line | 4 of 5 | 9 of 10 | 3 of 5, else cancelled CL-207 |

The demo's own message was cancelled in every run of both layouts. The layout doesn't settle the two-fit case, so section
8 lists it as a known limit.

## 13. Open questions, with recommended answers

1. **Is it right that the model never says "clarify" itself?** Recommended: yes. Listing is a smaller question, and an
   answer that isn't exactly one route can't be mistaken for one. The
   probe supports it (11 of 11 ambiguous, 14 of 14 clear), and so does G1 (5 of 5, 8 of 8).
2. **A message with two requests ("when do you close, and cancel my yoga")?** Recommended: several routes fit, so the
   desk asks which first. Splitting and running both belongs to `parallelization` and `planning`. Known limit in the
   README.
3. **Does `CLAUDE.md` "Model access" need a line saying pattern modules leave `anthropic` out by default?** Recommended:
   yes, proposed to the coordinator in the WP 5 report. The catalogue and the skill already allow it.

## 14. Left out on purpose

- **A confidence score from the router.** A number the model writes about itself would need calibrating before code could
  act on it; the candidate list is checkable as it stands.
- **Embedding or trained classifier as router.** A fair alternative (Anthropic names it); it would add a model and training
  data, and not change the control structure. One line in "Laptop vs production".
- **Routing by difficulty or cost** (RouteLLM and similar): that is `resource-aware-optimization`.
- **Nested routes, several routes per message, re-routing from inside a handler.** No demo step needs them.
- **Conversation memory.** The member's pick carries the message again, so there is no open question to store, expire or
  mix up. `personal-assistant` shows the stateful version.
- **Approval before cancelling.** `human-in-the-loop` is the module for it. Here the desk's own checks bound the write:
  own booking, right kind, once.
- **Sign-in, Postgres, Temporal, streaming, a web page.** Nothing waits, nothing has to survive a restart.
