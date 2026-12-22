# Plan: `agentic-patterns/a2a`

Status: **approved** (2026-12-20), after two reviews; the planner checked the second reviewer's edits. Catalogue entry 11. The skeleton comes from `routing` (its plan, section 7).

## 1. Summary

A2A (Agent2Agent) is a protocol for giving a task to an agent that another organisation runs. The caller finds the
agent through its card, sends it a message, and gets a **task** with an id and a state. It follows that task to the end
without seeing the model, the prompt or the tools behind it. What it can't see, it can't assume: not that a request whose answer was
lost has arrived, and not that "completed" means "as ordered".

**Only one side of this module is an agent: the caterer.** The lesson is the protocol between an application and one agent of another organisation. The caller is ordinary code, which the protocol allows: an A2A client is "an application
or agent" (§2.2). The README's first paragraph says both, because the pattern's name promises two. It also shows where a caller's own
agent would sit: above `LunchDesk`, which it would call as a tool with typed arguments and a `LunchAnswer` back, never the partner's raw artifact.

**Wren Street Hall** is a fictional community hall whose desk arranges lunches. **Copperpan Kitchen** is a fictional caterer with an agent of
its own: a model plans a menu course by course, then the kitchen holds a place for that day. The desk
sends an order, and the connection drops before the answer arrives.

- *Without the pattern*, the desk tries again. The kitchen plans two menus and holds two places. The
  task then says `COMPLETED`, so the desk tells the customer that lunch is arranged. Six vegan guests would get a lasagne with milk in it.
- *With it*, the desk sends the **same message id**, the kitchen gives back the **same task**, and there is one hold. The desk then compares the
  offer with the order in code, and says what is missing. And where it can't know what happened, it says that: "not arranged" is a claim, and it needs the caterer's own record.

| | |
|---|---|
| Folder, Gradle path | `agentic-patterns/a2a`, `:agentic-patterns:a2a` |
| Package | `com.agenticsystemdesign.a2a` |
| Apps | desk `127.0.0.1:8113`, caterer `127.0.0.1:8114`: one jar, started twice |
| Infrastructure, `compose.yaml`, TypeScript | none |
| New libraries | the A2A Java SDK 1.6.0.Final, four artifacts (section 8) |
| Main Java | about 2,635 lines: skeleton 985, module 1,650. Stop at 2,880 (the module's part plus 15 %) |

## 2. Sources

Opened on 2026-12-20:

| Source | Used for |
|---|---|
| A2A, [specification 1.0.1](https://github.com/a2aproject/A2A/blob/v1.0.1/docs/specification.md) (latest tag, 2026-05-28; below, § is a section of it) | What the protocol promises. §3.3.1: sending **may** be idempotent, and an agent **may** use the message id to detect duplicates; cancelling is idempotent. §3.4.2: only the server makes task ids. §3.1.6: a subscription starts with the task as it is now, and is refused for a finished task. §3.5.2: a task lives on when a stream ends. §3.3.2: a client mustn't learn that someone else's task exists. §7: every request is authenticated; how to authorise is the server's business. §4.6: an agent can declare extensions in its card |
| A2A Java SDK [1.6.0.Final](https://github.com/a2aproject/a2a-java/tree/v1.6.0.Final): source jars from Maven Central, and its [server](https://github.com/a2aproject/a2a-java/blob/v1.6.0.Final/docs/content/dev/server.md) and [authorization](https://github.com/a2aproject/a2a-java/blob/v1.6.0.Final/docs/content/dev/authorization.md) guides | The wiring in section 8. The server guide has a "Manual Wiring" part for Spring beans, without the HTTP endpoints; the SDK's Quarkus `A2AServerRoutes` shows what those must do |

Our own judgement, to be labelled so in the README: the desk resends only to an agent that declares it recognises a
repeated message; the extension that declares it, and its URI, are ours (the specification defines the extension mechanism, §4.6, but no such extension); a lost task
is reported as unknown and never sent again; "not arranged" needs the caterer's record or proof that nothing started; which checks an offer must pass. The list of patterns comes from *Agentic Design Patterns*
(Antonio Gulli, Springer): credit under "Further reading", in the words of the skill's content rule.

## 3. What is new here

| Module | What it does | What this module adds |
|---|---|---|
| `agents-and-harnesses`, `incident-investigation-agent` | Subagents as child workflows of one process: one budget, one database, one team; the parent ends with its children | The agent belongs to somebody else. No shared budget, trace, database or Java class: only HTTP, a card and a documented JSON shape |
| `agents-and-harnesses` (submissions) | An `Idempotency-Key` row makes a repeated submission one run | The same idea from the *caller's* side, where the server may or may not offer it, and the caller has to know which |
| `support-agent` (SSE) | `Last-Event-ID` replays missed events from a log | A2A has no such replay: a new subscription starts with a snapshot of the task. Before the first event, the caller doesn't even know the task's id |
| `personal-assistant` (cells, `RecoveryPlan`) | One identity per user inside one app; a lost provider reply is resent by key, read back or declared unknown | Two organisations with a credential between them; the remote side decides who sees a task |

The code outside the skeleton is this boundary: about 1,650 lines, of which some 220 are the kitchen itself.

## 4. Component map

```mermaid
flowchart LR
  U[Order form] --> D
  subgraph HALL [Wren Street Hall, port 8113]
    D[Lunch desk] --> DIR[1 Partner directory<br/>allowlist, card]
    D --> F[2 Task follower<br/>send, reconnect, cancel]
    D --> C[3 Offer check<br/>code only]
  end
  F -- "message id, bearer token" --> E
  E -. "task, status, artifact (SSE)" .-> F
  subgraph KITCHEN [Copperpan Kitchen, port 8114]
    E[4 A2A endpoint<br/>who is calling?] --> S[5 Send once<br/>message id to task]
    S --> H[SDK request handler]
    H --> T[(5 Task book<br/>tasks, owners, message ids)]
    H --> X[6 Menu executor<br/>task states]
    X --> P[Menu planner<br/>model, 3 calls]
    X --> K[(Kitchen<br/>dishes, diary)]
  end
```

| # | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | Hand-written or library | Test |
|---|---|---|---|---|---|---|
| 0 | Gateway and run (skeleton), at the caterer | No call is sent that could take its run past its budget or step cap | As in `routing` | In memory | Hand-written | S1-S3, H1-H3 |
| 1 | Partner directory | The credential goes only to the origin it was issued for, whatever the card says | A registry; signed cards (§8.4); TLS | One configured partner, plain HTTP on loopback | Hand-written over the SDK's card resolver | C1 |
| 2 | Task follower | One order is at most one task, however often the line drops; and nothing is called "not arranged" that may have been | The order, its message id and the task id saved before the send, followed by a workflow | In memory: a desk restart forgets what it was following | Hand-written over the SDK's client | C2, C3, C4, C8, C9 |
| 3 | Offer check | "Arranged" is said only about an offer that meets the order, whatever the task's state says | The same | It checks what the caterer *says* it will cook | Hand-written, pure | C6 |
| 4 | A2A endpoint | No request reaches a task without a known caller | OAuth2 client credentials or mTLS, checked by a resource server | Two static bearer tokens | Hand-written HTTP; the SDK parses and writes the JSON | C7, H4 |
| 5 | Send once, task book | Per caller, one message id opens one task; a task exists only for the caller who opened it | Tasks, owners and message ids in one database, written in one transaction | One object in memory: a restart loses all three | Hand-written on the SDK's `InMemoryTaskStore` and authorization hook | C5, C7 |
| 6 | Menu executor | A cancelled task stops working and holds nothing; a finished one can't be cancelled | A workflow per task | A thread per task | Hand-written | C8, H6 |

**Merged or dropped from the catalogue's eight components:**

- *Agent card* is a fixture of component 4, not a component.
- *Client agent*: the desk is the caller, and it has **no model**. A model that turned the customer's sentence into the order was planned, probed twice and cut (section 14): when the sentence had no head count, it wrote the
  number of vegans instead. The offer check can't catch that, because it checks against the order. So the order is a form with typed fields. The specification's client is "an application or agent" (§2.2), and every guarantee here is about the line between the two houses, not about who typed the order.
- *Duplicate-send guard* and *task store* are one thing here: the message id, the owner and the task must appear together.
- *Choice by skill* is a lookup by skill id (`event-menu`) in code. With one partner there is nothing for a model to choose.
- *Polling* is one `GetTask` when a subscription is refused because the task has finished. A poll loop would need a partner without streaming.
- **`INPUT_REQUIRED` relay: dropped.** Neither failure needs it. It would cost about 130 lines (the open question, an endpoint for the answer, resuming the executor), for a wait that
  `human-in-the-loop` covers in depth. The desk still has to survive it, since the remote agent isn't ours: it cancels the task and
  says what was asked. How a relay would work goes in the README: show the question from `status.message`, then send the answer as a new message with the same task
  and context id (§3.4.3). The spike did exactly that (section 13).

**Two processes, one jar.** `demo.sh` starts the jar with `--spring.profiles.active=desk` and `=caterer`: two JVMs, so one can be killed, and
nothing but HTTP connects them. Tests start the same two contexts in one JVM on free ports, still over real HTTP. The caterer's context started in 1.4 s in the spike.
Two things keep the boundary honest: the packages `desk` and `caterer` don't import each other (H5 reads the sources), and each has
its own records for the order and the offer, because two organisations share a documented JSON shape and no jar.

## 5. Structure check

| Guarantee | Mechanism | What it doesn't cover |
|---|---|---|
| One order is at most one task | The message is built once, before the loop, and every send is that object. `TaskBook.open` is a `putIfAbsent` on (caller, message id), before the SDK creates a task. Whoever loses it waits for the winner's task and is subscribed to that | A partner that doesn't recognise repeats. The desk reads that from the card and then doesn't resend: the outcome is `UNKNOWN`. A partner that promises it and doesn't keep it: the desk can't tell, and neither row below holds then. A kitchen that restarted opens a second task for the same id; the first died with its hold (below) |
| "Not arranged" is never said about an order that may have been | The follower assumes **before every send** that it may be acted on (`mayHaveStarted`). Only two replies take that back, for that send alone: no connection was made, or HTTP 401 or 403, which the caterer answers before it reads the order. **No JSON-RPC error does**, because the SDK's client uses the same error classes for a good answer that it can't decode. An ending without the caterer's record is made in one method, and that flag decides between `NotStarted` and `Unknown`. Everything else is `Settled`, which holds a finished task | The same broken promise. A `FAILED` task that did leave a hold: the card says it doesn't |
| The same id can't smuggle in another order | The book keeps the parts of the first message; different parts under the same id are refused | |
| A refused send doesn't use up its id | When the SDK has answered the first send and no task was recorded, the opening is taken back, whether the SDK threw or returned the error | |
| A task is visible only to the caller who opened it | The owner is recorded before the agent starts, from the authenticated caller. The SDK asks `TaskAuthorizationProvider` before each operation; no owner means no access. "Not yours" and "doesn't exist" are the same error | The SDK denies everything when no provider is set; `authorizationRequired(false)` would switch that off |
| A cancelled task holds no place | `running.remove(taskId)` is the one decision: the executor has to win it before it holds a place, the cancel has to win it before it says `CANCELED` | A process that dies in between (production: a workflow) |
| "Arranged" means the offer meets the order | `OfferCheck` returns `Met(offer)` or `Unmet(reasons)`; only `Met` has an offer to announce. It reads the artifact, never the task's message. What it doesn't understand, it refuses: an unknown field, word or course, a number that isn't a plausible head count | The caterer's own facts: if it calls a dish vegan, we believe it |
| The partner's words steer nothing here | The desk has no model. Every string from the caterer that is shown (dish names, reasons, questions, errors, the hold's reference, the task id) goes through `PartnerText.shown`: control characters out, cut to 80. The answer is written by code | A desk with a model would have to treat them as `personal-assistant` treats a web page |
| The token stays home | The directory picks the endpoint with the configured scheme, host and port, and the client is built from a copy of the card with **only that one**. Left to itself the SDK takes the card's first (seen: the token went to the foreign server). The client follows no redirects | A hijacked DNS name or host: production needs TLS and signed cards |

**A check after the effect.** The offer can only be checked once the kitchen holds a place. A completed task can't be cancelled
(§3.1.5), so a bad offer leaves a hold behind. The README says so, and what follows for designing a remote agent: an effect on the
caller's behalf should be provisional until the caller accepts. Confirming and releasing aren't built.

**How long the promise to recognise a repeat lasts.** On the laptop, until the kitchen restarts: book, tasks and holds are in one memory and go together. A hall that sends again after a restart opens a second task, but the first one's
hold is gone too, so there is still one. In production the promise has to last **as long as the holds do**: the message ids belong in the same database as the holds, written in the same transaction. Where holds outlived the book, the model
below found two holds in 914 of 50,000 rounds, and "not arranged" beside a hold in 230. The card and the README both say this.

**Who guarantees what.** This table goes into the README; it is the module's main takeaway.

| Question | The protocol (1.0) | The SDK (1.6.0.Final) | This module |
|---|---|---|---|
| Is a repeated message one task? | *May* be. Nothing says whether an agent does it | No. The stock handler never looks at the message id: the same id twice gave two tasks, with the work done twice | Yes: `SendOnce`, declared in the card by **our own extension**. It lasts until the kitchen restarts |
| Does work go on when the stream drops? | Yes (§3.5.2) | Yes (seen) | Adds nothing |
| Are missed events replayed? | No; a subscription starts with the task's current state (§3.1.6) | The same (seen) | The follower needs only that snapshot. `SendOnce` looks at the task once more after subscribing: without that, a stream can stay open for ever (section 13) |
| Can a stranger see my task? | Must not, nor learn that it exists | A hook, closed by default. Who the caller is comes from you | Tokens, owners recorded before work starts |
| Does cancelling stop the work? | The task's state must become `CANCELED` if it succeeds | The state, yes. The running code, not for a streamed task: its `runningAgents` entry is removed as soon as the stream is returned, and in the spike an agent went on working after `CANCELED` | The executor stops its own thread |
| What is left after a restart? | Nothing is promised; "not found" is allowed | In-memory store: nothing (seen: `TaskNotFoundError`) | The hall knows the task's id: `UNKNOWN`, never sent again. It doesn't yet: it sends the same message again, and the new kitchen opens a new task |
| Did anything start? | An error says what was wrong with this request, not what happened to an earlier one | Hands over the error. Its client also throws `InvalidParamsError` or `InvalidRequestError` itself when it can't decode a *successful* answer | `NotStarted` only if it can't have |
| Is the result right? | No field for it. `COMPLETED` is the remote agent's view | Nothing | `OfferCheck` |

## 6. The failures, with and without the pattern

Same order, same lost connection, same caterer; only `trusting` differs. The order: lunch on Friday 12 March 2027 for 40 guests, 6 of them vegan, no nuts.

| | `"trusting": true` | The pattern |
|---|---|---|
| The line drops before the first event | The call is wrapped in a retry, which builds the message again: a new message id | The same message goes out again |
| At the caterer | Two tasks, six model calls, two holds for one lunch | One task, three model calls, one hold |
| The task ends `COMPLETED`, "Your menu is ready" | "Lunch is arranged" | The artifact is compared with the order |
| What the customer reads | "Copperpan Kitchen has arranged your lunch" | "Copperpan Kitchen says it is done, but its offer doesn't meet your order: main: 0 of 6 vegan portions" |

**Is the baseline fair?** The fresh id is what the SDK's `A2A.toUserMessage(text)` gives on every call, so a generic retry around "send this
text" does this by default. Reusing the id wouldn't have helped without the guard on the other side: C5 sends the same id twice to
the stock handler and gets two tasks. Both halves are needed, and the README says so.

**Both failures are injected, so every run shows them.**

- *The lost line:* `"drop": "BEFORE_FIRST_EVENT"` or `"MIDWAY"` in the request. `LossyLine` sits in the desk's HTTP client. It lets the request out, then closes the real
  connection and reports an `IOException` instead of the event. The kitchen has the order; the desk has nothing.
- *The wrong result:* on 12 March the kitchen is out of chickpeas. It swaps the curry for a vegetable lasagne, as caterers do, and still finishes. The curry is the only main
  that is vegan and free of nuts, so whatever the model picks, that day's main can't meet the order. The artifact is truthful; only the message sounds like success.

| Other failure | Shown by | Handled by |
|---|---|---|
| The line drops halfway | Demo `midway`, C3 | 2: subscribe by task id |
| The kitchen takes too long | Demo `deadline`, C8 | 2: cancel; 6: stop, hold nothing |
| The kitchen restarts and has forgotten the task | Demo `restart`, C9 | 2: `UNKNOWN`, with the task id, for a person |
| **A lost send, then a refusal** | Demo `refused`, C4 | 2: `UNKNOWN`, because the refusal says nothing about the first send |
| Another caller has the task id | Demo `stranger`, C7 | 4, 5 |
| A card that points elsewhere | C1 | 1 |
| An order the kitchen can't read | H4 | 6: `REJECTED`, with a reason |

## 7. The skeleton

Copied from `agentic-patterns/routing` (985 lines as built: `gateway`, `run`, `web/RunController`) with its tests, as that plan's section 7 says. No class changes, so the `diff` there must print nothing.
What differs around it:

- `A2aApplication` is `@SpringBootConfiguration @EnableAutoConfiguration @Import({DeskHouse.class, CatererHouse.class, RunController.class})`. It doesn't scan the root package, or each house would start with the other's beans. `DeskHouse` and `CatererHouse` are
  `@Configuration @Profile("desk" / "caterer") @ComponentScan` on their own package. `main` refuses to start unless exactly one of the two profiles is active.
- `GatewayConfig` is package-private, so `CatererHouse` finds it by adding `ModelGateway.class` to its `@ComponentScan(basePackageClasses = ...)`.
- `application.yaml` holds the `agent` block; `application-desk.yaml` and `application-caterer.yaml` hold port, name and the house's settings.
- The gateway exists only at the caterer, with one `Run` per task (three model calls). The desk has no model; `DeskConfig` makes its own `Runs` bean, for the trace. So the desk can't see what its order cost the kitchen.
- `gateway.Message` and the SDK's `org.a2aproject.sdk.spec.Message` share a name. No class needs both: `MenuPlanner` uses the first, the others the second.

## 8. The module's classes

`◆` marks the 10 classes that carry the lesson, `◇` pure ones (no Spring, no I/O).

| Package | Class | Lines | What it does |
|---|---|---|---|
| root | `A2aApplication` | 45 | Section 7 |
| `caterer.a2a` | `A2aConfig` | 70 | The SDK's server parts as beans (below) |
| | ◆ `A2aEndpoint` | 105 | `GET /.well-known/agent-card.json`, `POST /a2a`: caller, parse, dispatch, JSON or SSE |
| | `SseRelay` | 45 | `Flow.Publisher` to `ResponseBodyEmitter`; hangs up on the SDK when the client has gone |
| | `SpringJsonRpc` | 10 | Registers JSON-RPC with the SDK (below) |
| | `Callers` | 40 | Bearer token to caller name, compared in constant time; `withdrawAfter(caller, requests)` for `refused` and C4 |
| | `CatererCard` | 45 | The card: skill, security scheme, the "repeated message" extension |
| `caterer.task` | ◆ `SendOnce` | 100 | Component 5 |
| | ◆ `TaskBook` | 95 | Component 5: extends `InMemoryTaskStore`, implements `TaskAuthorizationProvider` |
| | ◆ `MenuExecutor` | 100 | Component 6 |
| `caterer.kitchen` | `MenuPlanner` | 85 | Prompt, schema, one gateway call per course |
| | `Kitchen` | 80 | Dishes, the 12 March swap, the diary |
| | ◇ `MenuOrder`, `Offer` | 50 | The caterer's own records, with the order's validation |
| | `BackOffice` | 45 | `GET /back-office` (tasks, model calls, holds), `POST /demo/reset`, `POST /demo/withdraw` |
| `desk.partner` | ◆ `PartnerDirectory` | 80 | Component 1 |
| | `Partner` | 120 | One partner's SDK client: `send`, `subscribe`, `get`, `cancel`, each answered with one `Reply`, each with a time limit |
| | ◆◇ `Reply` | 25 | Sealed: what came back from one call |
| | ◆ `TaskFollower` | 80 | Component 2 |
| | ◆◇ `Outcome` | 20 | Sealed: `Settled`, `NotStarted`, `Unknown` |
| | `TrustingCaller` | 40 | The side without the pattern |
| | `LossyLine` | 65 | Loses a stream on request |
| | ◇ `PartnerText` | 12 | Makes a partner's string fit to show |
| `desk.lunch` | ◇ `LunchOrder` | 25 | What was asked, validated: a date from today on, 1 to 200 guests, at most that many vegans |
| | ◆◇ `OfferCheck`, `Offer` | 105 | Component 3 |
| | ◆ `LunchDesk` | 90 | Partner, follow, check, answer |
| | `LunchAnswer` | 17 | `runId`, `kind`, `text`, `reasons`, `taskId`, `sends` |
| `desk.web` | `DeskConfig`, `DeskController` | 55 | `POST /lunches` |
| | **Total** | **1,649** | |

**With the skeleton: about 2,635.** The skeleton can't grow, so stop at 2,880 (15 % over on the module's part) and tell the coordinator. Next to go would be the `MIDWAY` drop with its demo step (about 15 lines); C3 can cut the line in the test.

### The SDK: artifacts and wiring

Maven Central, checked 2026-12-20: 1.6.0.Final (2026-12-17) is the latest. Four artifacts, group `org.a2aproject.sdk`, one version in the catalog:
`a2a-java-sdk-server-common`, `a2a-java-sdk-transport-jsonrpc`, `a2a-java-sdk-client`, `a2a-java-sdk-client-transport-jsonrpc`. By their POMs they bring Gson, protobuf, `proto-google-common-protos`, Mutiny Zero, SLF4J and the CDI and `jakarta.inject` API jars; no Jackson, no Spring, no gRPC runtime. Built for Java 17. Compiled and run in the spike on Java 25 beside `spring-boot-starter-webmvc` 4.2.0.

```java
// package caterer.a2a: A2aConfig. Every constructor and builder method below was compiled and run in the spike.
@Bean MainEventBus eventBus()                           // new MainEventBus()
@Bean QueueManager queues(TaskBook book, MainEventBus bus)          // new InMemoryQueueManager(book, bus)
@Bean MainEventBusProcessor events(MainEventBus bus, TaskBook book, QueueManager queues)
                                                        // new MainEventBusProcessor(bus, book, PushNotificationSender.NOOP, queues)
@Bean(destroyMethod = "shutdownNow") ExecutorService a2aThreads()   // Executors.newVirtualThreadPerTaskExecutor()
@Bean JSONRPCHandler jsonRpc(AgentCard card, MenuExecutor agent, TaskBook book, QueueManager queues,
                             MainEventBusProcessor events, ExecutorService a2aThreads) {
    RequestHandler requests = DefaultRequestHandler.builder().agentExecutor(agent).taskStore(book).queueManager(queues)
        .mainEventBusProcessor(events).executor(a2aThreads).eventConsumerExecutor(a2aThreads)
        .authorizationProvider(book).pushNotificationsEnabled(false).build();      // not a bean: see below
    return new JSONRPCHandler(card, requests, a2aThreads);
}
```

- **`DefaultRequestHandler` must not be a Spring bean**, although the SDK's guide makes it one. The SDK brings the `jakarta.inject` jar and Boot has `jakarta.annotation`, so Spring honours the annotations on every SDK object that is a bean. This class has
  three `@Inject` fields and a `@PostConstruct`. As a bean, the context doesn't start: "required a bean of type `A2AConfigProvider`" (the spike's first run). Adding that bean would be worse: by its source, `initConfig()` then
  replaces the builder's authorization provider with the one from CDI, which is null here, and every task would be denied. Built inside `jsonRpc`, it is a plain object.
- **The SDK looks for its transports with `ServiceLoader`**, and only the Quarkus artifact registers JSON-RPC. Without one, `getAgentCard()` throws "AgentCard specifies transport interfaces for unavailable transports: [JSONRPC]". `SpringJsonRpc implements
  TransportMetadata` returns `TransportProtocol.JSONRPC.asString()`, and `META-INF/services/org.a2aproject.sdk.server.TransportMetadata` names it.
- The other SDK classes above have no injected fields. `MainEventBusProcessor` profits: Spring calls its `@PostConstruct start()` and its `@PreDestroy stop()`. `start()` does nothing when the thread already runs.
- The guide asks for a separate, unbounded executor for event consumers, because they block while they poll. Virtual threads, one per job, meet both needs with one bean.

**`A2aEndpoint`**, in this order:

1. `Callers` turns `Authorization: Bearer ...` into a name, or the answer is HTTP 401 with `WWW-Authenticate: Bearer` and nothing is parsed.
2. `new ServerCallContext(new AuthenticatedUser(caller), state, Set.of(), version)`: `state` is a mutable map holding `ServerCallContext.TRANSPORT_KEY` -> `TransportProtocol.JSONRPC`, and `version` the `A2A-Version` header.
3. `JSONRPCUtils.parseRequestBody(body, "")` (package `org.a2aproject.sdk.grpc.utils`) gives an `A2ARequest<?>`.
4. A `switch` over its type: `SendStreamingMessageRequest`, `SendMessageRequest` and `SubscribeToTaskRequest` go to `SendOnce`; `GetTaskRequest`, `ListTasksRequest` and
   `CancelTaskRequest` to `JSONRPCHandler`; everything else is `new A2AErrorResponse(id, new UnsupportedOperationError())`.
5. A plain response is written with the SDK's own serialiser, not Jackson: these are protobuf-shaped. `SseFormatter.formatResponseAsSSE(response, n)` gives `data: <json>\nid: n\n\n`; a plain
   answer is the JSON part of it. (The SDK's version of that for plain answers is private to its Quarkus class.)
6. An `A2AError` becomes an `A2AErrorResponse` with HTTP 200, as JSON-RPC wants. Parse failures are `JSONParseError`, `InvalidRequestError`, `MethodNotFoundError` or `InvalidParamsError`, by exception type
   (`JsonSyntaxException`, `IdJsonMappingException`, `MethodNotFoundJsonMappingException`, `InvalidParamsJsonMappingException`).

**`SseRelay`**: subscribes, requests one event at a time, sends it as UTF-8 text with `ResponseBodyEmitter(0L)`. When a send fails or the emitter reports an error, it calls `subscription.cancel()` and
`context.invokeEventConsumerCancelCallback()`. Both happen for one disconnect, so hanging up twice has to be harmless (it is). The server notices a lost connection only when it writes the next event.

### `TaskBook` and `SendOnce`

```java
/** Every task, who owns it, and which message opened it. */
final class TaskBook extends InMemoryTaskStore implements TaskAuthorizationProvider {
    record Key(String caller, String messageId) { }
    record Opening(List<Part<?>> parts, CompletableFuture<String> opened, CompletableFuture<String> saved) { }
    Opening open(Key key, Opening mine);      // putIfAbsent: null means "you are the first"
    void release(Key key, Opening mine);      // the SDK has answered the first send: if no task was opened, the id is free again
    @Override public void recordOwnership(ServerCallContext c, String taskId, TaskOperation op);  // owner; completes "opened"
    @Override public void save(Task task, boolean replicated);                                   // completes "saved"
    // checkRead, checkWrite: the caller owns the task (LIST_TASKS with the id "" asks "may list at all"); checkCreate: known caller
}
/** One message id from one caller opens at most one task. */
final class SendOnce {
    Flow.Publisher<SendStreamingMessageResponse> stream(SendStreamingMessageRequest r, ServerCallContext c);
    Flow.Publisher<SendStreamingMessageResponse> subscribe(SubscribeToTaskRequest r, ServerCallContext c);
    SendMessageResponse send(SendMessageRequest r, ServerCallContext c);
}
```

How a send goes:

1. A message that names a task isn't an opening: straight to the SDK.
2. `open(key, mine)`. The first one puts `mine` in the context's state and calls the SDK; `release` follows in a `finally`. **`JSONRPCHandler` returns most errors as a one-item stream and throws only some**, so a `catch` isn't enough: the
   first version kept the id of a refused send for ever (found in review). What counts is whether the SDK recorded a task, and it does that before its call returns.
3. The SDK makes the task id and calls `recordOwnership` before the agent starts: the opening is `opened`. When the task's first event is stored, it is `saved`. Repeats wait for that: in between, the id exists and the task doesn't.
4. A repeat: different parts are an `InvalidParamsError`. Otherwise wait for `saved` (5 s at most; after that, or when the first send was refused, an `InternalError` that says to send again), and read the task. If it has
   finished, answer with it as the only event; otherwise `subscribe`.
5. `subscribe` calls the SDK and then **reads the task once more**. If it has finished by now, the answer is the finished task as the only event. The SDK reads the task and subscribes afterwards. An event in between is stored and handed out before we are on
   the list, and nothing closes our stream later, because only the first stream is told that the agent is done: it never ends (by gate: 3 of 3). Looking after subscribing closes the gap: if the task isn't finished then, its last event is still to come, and we are on the list. A task that had finished
   before the call is still refused with `UnsupportedOperationError`, as §3.1.6 wants; inside a repeated send that error means "read it".
6. A plain `SendMessage` is the streamed one, waited for to its end, then `GetTask`: one guard for both, and no 30 s limit. The desk and the demo never use it, but §3 counts it among an agent's operations.

The appendix has this code as it ran.

### `MenuExecutor` (implements `AgentExecutor`)

```java
private final ConcurrentMap<String, Thread> running;       // the one decision between finishing and cancelling

public void execute(RequestContext context, AgentEmitter out)
    running.put(id, currentThread());  out.submit();
    MenuOrder order = MenuOrder.read(context.getMessage());   // a DataPart with the right fields, or...
    // ... running.remove(id); out.reject(out.newAgentMessage(List.of(new TextPart(why)), null)); return;
    for (Course course : Course.values()) {                   // starter, main, dessert
        out.startWork(message("Planning the " + course));
        dishes.add(planner.plan(run, order, course));          // one model call
        kitchen.checkStock(course, order.date());             // swaps; sleeps caterer.pace: the slow part of the task
    }
    if (!running.remove(id, Thread.currentThread())) return;  // cancelled: say nothing, hold nothing
    Offer offer = kitchen.hold(id, caller, order, dishes);    // once per task id
    out.addArtifact(List.of(new DataPart(offer.toMap())), null, "offer", null);
    out.complete(message("Your menu is ready. We look forward to cooking for you."));

public void cancel(RequestContext context, AgentEmitter out)
    Thread worker = running.remove(context.getTaskId());
    if (worker == null) return;                               // it is finishing: let it, and the SDK answers "not cancelable"
    worker.interrupt(); out.cancel();
```

- An interrupt reaches the model call (`ModelException` `CANCELLED`) and the sleep. When `running` no longer has the task, `execute` returns without a word: the task already has its last state.
- A `ModelException` or `LimitException` that isn't a cancel: `running.remove`, then `out.fail(message("We couldn't plan this menu."))`. So every path ends in a terminal state, and only `COMPLETED` has a hold. The card's skill description says the second part, because the hall relies on it.
- **`cancel` must not throw `TaskNotCancelableError` itself.** The SDK then puts that error on the task's own queue and the task becomes `FAILED`, while the kitchen holds a place for it (seen in the spike). Returning without an event gives the caller the same "not cancelable", and the task ends `COMPLETED`.
- The thread's interrupt flag is cleared by the SDK afterwards.

### `PartnerDirectory`, `Partner` and `TaskFollower`

`PartnerDirectory.find("event-menu")` goes through the configured partners and fetches each card with `A2ACardResolver.builder().httpClient(http).baseUrl(url).build().getAgentCard()`. The card must have the skill, stream, and list a
`JSONRPC` interface at **the configured origin** (scheme, host, port). `find` returns a `Partner` built from `AgentCard.builder(card).supportedInterfaces(List.of(theCheckedOne)).build()`, so no other address in the card can be used.
Any other card is refused. Cards aren't cached: one `GET` per lunch.

`Partner` wraps `Client.builder(card).withTransport(JSONRPCTransport.class, new JSONRPCTransportConfigBuilder().httpClient(http)).clientConfig(new ClientConfig.Builder().setStreaming(true).build()).build()`.
Each call carries a `ClientCallContext(Map.of(), headers)` with `Authorization` and, as §4.6.1 asks of a client that wants an extension, `A2A-Extensions` with ours. (The guard applies to every caller; the header is good manners.)

- **Streams** return at once and report through two callbacks; `Partner` puts both into one queue and reads it until the stream ends or the order's deadline passes. `null` in the error callback is the normal end.
- **Plain calls** (`get`, `cancel`, the card) run on a virtual thread with 10 s to answer, then they are interrupted and count as lost: the SDK's client sets no timeout, so a silent partner would hold the desk for ever.

Every call is answered with one `Reply`. `Partner` is the only class that knows how the SDK reports things:

| `Reply` | From |
|---|---|
| `Seen(task)` | The stream ended, or the task stopped to ask; or `get` / `cancel` returned a task |
| `NoConnection` | `ConnectException` anywhere in the cause chain: nothing was sent (the JDK's client doesn't resend a `POST` by itself) |
| `Refused(why)` | **HTTP 401 or 403, and nothing else:** an `A2AClientHTTPError` with that status anywhere in the cause chain. It comes from the HTTP status, before any JSON is read |
| `Finished` | `UnsupportedOperationError` on a subscription, `TaskNotCancelableError` on a cancel |
| `Failed(why)` | `TaskNotFoundError`, every `A2AError` not named in another row (on a send, `UnsupportedOperationError` too), or a direct `Message` instead of a task, which §3.1.2 allows |
| `Lost(why, last)` | Anything else: an `IOException`, silence, `InternalError` (our own "send it again" is one), an answer that can't be parsed, `InvalidParamsError`, `InvalidRequestError` and `JSONParseError` (a real refusal, or a task without a status: they look the same), a stream that ends without a word (an empty 503 looks like that). `last` is the task as last seen, or null; a blank task id counts as none |

```java
sealed interface Outcome {
    record Settled(Task task) implements Outcome { }                  // the caterer's own record, in a terminal state
    record NotStarted(String why) implements Outcome { }              // nothing can have started
    record Unknown(String taskId, String why) implements Outcome { }  // it may have happened; taskId may be null
}
```

`TaskFollower`, as modelled (trace and waiting left out):

```java
private boolean mayHaveStarted;                    // whether any send so far may have been acted on
private String taskId;

Outcome follow() {
    for (int losses = 0; losses < 5 && !timeUp(); ) {
        switch (taskId == null ? send() : partner.subscribe(taskId)) {
            case Seen(Task task) when finished(task) -> { return new Settled(task); }
            case Seen(Task task) when interrupted(task) -> { taskId = task.id(); return stop("it asked: ..."); }
            case Seen(Task task) -> { taskId = task.id(); losses++; }                  // the stream ended too early
            case Lost(String why, Task last) -> {
                losses = last == null ? losses + 1 : 0;
                if (last != null) taskId = last.id();
                if (taskId == null && !partner.recognisesRepeats()) return withoutRecord(why);
            }
            case NoConnection() -> losses++;
            case Finished() -> { return read("it has finished"); }
            case Refused(String why) -> { return withoutRecord(why); }
            case Failed(String why) -> { return withoutRecord(why); }
        }
    }
    return stop("no answer in time");
}
/** Every send may have been acted on, unless the answer proves that it wasn't. */
private Reply send() {
    boolean before = mayHaveStarted;
    mayHaveStarted = true;
    Reply reply = partner.send(order);             // the same Message object every time
    if (reply instanceof NoConnection || reply instanceof Refused) mayHaveStarted = before;
    return reply;
}
/** Cancels. The outcome is what the caterer says about the task, or unknown. */
private Outcome stop(String why) {
    if (taskId == null) return withoutRecord(why);
    return switch (partner.cancel(taskId)) {
        case Seen(Task task) when finished(task) -> new Settled(task);
        case Finished() -> read(why);              // it ended first: get, and Settled if that shows a finished task
        default -> withoutRecord(why);
    };
}
private Outcome withoutRecord(String why) {
    return mayHaveStarted ? new Unknown(taskId, why) : new NotStarted(why);
}
```

So an order the caterer really finds invalid ends `UNKNOWN` after five tries, not "not arranged". That is the price of not guessing, and `LunchOrder` keeps invalid orders from being sent.

Between two tries it waits 0.5 s, doubling to 4 s. It records `SEND`, `SUBSCRIBE`, `LOST`, `EVENT` (state only), `CANCEL` and the outcome in the run's trace.

`LunchDesk` has no other way to say "not arranged" than `NotStarted`, or `Settled` with `FAILED`, `REJECTED` or `CANCELED`. C4 goes red when `mayHaveStarted` is wrong.

The extension in the card, `capabilities.extensions[0]`: `uri` `https://copperpan.example/a2a/message-id-once/v1`, `required` false, `description` "A message id opens at most one task per caller. Sending the same message
again returns that task. This holds until the kitchen restarts; holds are lost with it." The URI is ours; the specification says only that an agent *may* do this (§3.3.1).

### `TrustingCaller`

Up to three times, it builds a message and sends it, until a task reaches a terminal state. Each `Message.builder()` without a `messageId` gets a random UUID from the SDK, so every try is a new message.
`COMPLETED` is "arranged". It never uses a task id.

### The order, the offer and the check

The desk sends one message with one `DataPart` (media type `application/json`); the card's skill description documents both shapes, since a card has no field for a JSON schema:

```json
{"date": "2027-03-12", "guests": 40, "vegans": 6, "noNuts": true}
{"date": "2027-03-12", "guests": 40, "hold": "H-1",
 "lines": [{"course": "main", "dish": "Vegetable lasagne", "portions": 40, "vegan": false, "contains": ["gluten", "milk"]}, ...]}
```

**Every number arrives as a `Double`.** A `DataPart` travels as a protobuf `Value`, so the 40 that was sent is read as 40.0, on both sides. `MenuOrder.read` and the desk's `Offer.read` take the map apart by hand and
accept a number only if it is whole and within `int`. Letting Jackson convert the map would quietly turn 39.5 portions into 39.

`OfferCheck.check(LunchOrder, Task)` returns `Met(Offer)` or `Unmet(List<String>)`, and lists **every** reason:

1. The state is `COMPLETED`, and there is exactly one artifact with exactly one `DataPart` that reads as an `Offer`: **these fields and no others**, at most 12 lines, portions from 1 to 1,000. An unknown field could be a condition nobody read.
2. Same date. The three courses are all there, and nothing else.
3. Per course: portions at least `guests`, portions of vegan dishes at least `vegans`.
4. `contains` uses only the seven words the card documents: celery, egg, fish, gluten, milk, mustard, nuts. `walnuts` or `Nuts` isn't "no nuts", it is a word we don't know, and the offer is unmet.
5. `noNuts`: no dish contains nuts. A dish called vegan that contains milk, egg or fish is unmet too: the offer contradicts itself.

There is no price rule, because there are no prices: a price that turns up is an unknown field.

It can't know whether a dish the kitchen calls vegan is vegan. `LunchDesk` then writes one of four answers: `ARRANGED`, `NOT_MET` (reasons, the hold's reference),
`NOT_ARRANGED` (nothing can have started, or the caterer's record says rejected, failed or cancelled), `UNKNOWN` ("It may have been arranged. Task <id>: please ring them.").

### The prompt

**Menu planner** (purpose `menu`, thinking off, temperature 0, 60 output tokens; one call per course). System:

```
You plan one course of a buffet lunch for Copperpan Kitchen. Choose from the dishes listed, nothing else.
- dish: what most guests get.
- veganDish: what the vegan guests get. It must be marked vegan. It may be the same dish.
- If the order says "no nuts", neither dish may contain nuts.
Answer with JSON only.
```

User message, for the demo's main course:

```
Course: main
Order: 40 guests, 6 of them vegan, no nuts
Dishes:
- MA1: Chicken and leek pie; not vegan; contains gluten, milk
- MA2: Chickpea and spinach curry; vegan; contains mustard
- ...
```

Schema: `{"dish": <enum of the course's ids>, "veganDish": <the same enum>}`, both required, `additionalProperties` false. The caterer doesn't check the model's choice against the order:
how good its agent is, is its own business, and the desk can't know. An answer that isn't valid JSON fails the task.

### Fixtures

| | |
|---|---|
| Today | Monday 4 January 2027, in both houses |
| Partners of the desk | `copperpan`, `http://127.0.0.1:8114`, token `${COPPERPAN_TOKEN:dev-wren-street}` |
| Callers of the caterer | `wren-street` (`dev-wren-street`), `marsh-lane` (`dev-marsh-lane`): development values, printed by `demo.sh`, worth nothing elsewhere |
| Swap | On 2027-03-12, `MA2` (chickpea curry) becomes `MA4` (vegetable lasagne), wherever the planner used it |
| `caterer.pace` | 2 s per course in the demo, 0 in tests |
| Portions | `dish`: guests minus vegans; `veganDish`: vegans; one line if they are the same dish |

| Course | Dishes: id, name, vegan, contains |
|---|---|
| starter | `ST1` Roast tomato soup, vegan, celery · `ST2` Walnut and beetroot salad, vegan, nuts · `ST3` Smoked mackerel pate, fish and milk · `ST4` Leek and potato soup, milk and celery |
| main | `MA1` Chicken and leek pie, gluten and milk · `MA2` Chickpea and spinach curry, vegan, mustard · `MA3` Nut roast with gravy, vegan, nuts and celery · `MA4` Vegetable lasagne, gluten and milk |
| dessert | `DE1` Apple crumble, gluten and milk · `DE2` Poached pears, vegan · `DE3` Almond tart, nuts, gluten and egg · `DE4` Coconut rice pudding, vegan |

### Endpoints

| Endpoint | Body | Returns |
|---|---|---|
| Desk `POST /lunches` | `{order: {date, guests, vegans, noNuts}, trusting?, drop?, limitSeconds?}`; `drop` is `BEFORE_FIRST_EVENT` or `MIDWAY` (after three events); one stream is lost per request, the first | `LunchAnswer`. 400 for an order that breaks `LunchOrder`'s rules, an unknown `drop`, or a limit outside 1 to 300 s (default 120) |
| Caterer `GET /.well-known/agent-card.json`, `POST /a2a` | A2A | |
| Caterer `GET /back-office`, `POST /demo/reset`, `POST /demo/withdraw?caller=&after=` | | Tasks (caller, state, model calls) and holds. `withdraw` makes a caller's token invalid after that many more requests; `reset` gives it back. Not part of the protocol: the demo looks inside the kitchen with it, the desk never does |
| Both `GET /runs/{id}` | | The skeleton's trace |

## 9. Tests

Core, in lesson order: nine, one more than the guide, because C4 was added in review. `TwoHouses` (test helper) picks free ports, starts both contexts with the scripted model, and restarts the caterer on the same port. It sets
`server.shutdown=immediate`: Boot's graceful default lets a running stream finish first, and then nothing is lost. Everything goes over real HTTP.

| # | Test | Asserts |
|---|---|---|
| S1-S3 | `GatewayTest`, from the skeleton | As in `routing` |
| C1 | `PartnerDirectoryTest.aCardCannotSendTheDesksTokenElsewhere` | A card lists a foreign `JSONRPC` endpoint first and the partner's own second: the lunch goes through and the foreign server received no request at all. With the foreign one alone: refused, and again no request |
| C2 | `LostConnectionTest.aLostAnswerDoesNotOrderTheLunchTwice` | The demo's order, dropped before the first event. Trusting: two tasks, six model calls, two holds. After a reset, with the pattern: one task, three calls, one hold, and two `SEND` events with one message id |
| C3 | `LostConnectionTest.droppedMidwayTheDeskPicksUpTheSameTask` | The line drops when the fourth event arrives, the main course's announcement. That course's model call waits on a latch that opens once the desk has subscribed again. One `SEND`, one `SUBSCRIBE`, the first event after it is the same task, three model calls |
| **C4** | `LostConnectionTest.afterALostAnswerARefusalDoesNotMeanNotArranged` | The answer to the first send is lost, and the desk's token is withdrawn before the second. The answer is `UNKNOWN`, with one `LOST` and one `SEND` refused with 401; then the kitchen finishes and **does hold a place**. The other way round: the token is withdrawn before the first send, so `NOT_ARRANGED`, and the kitchen has no task. **An unreadable yes:** a stub in front of the caterer passes the order on and answers with a task that has no status. If only the first answer is spoilt, the second send gets the same task and the lunch is `ARRANGED`, with one task and one hold; if every answer is, `UNKNOWN` beside a hold. Never `NOT_ARRANGED` |
| C5 | `SendOnceTest.theSameMessageIsOneTaskWhereTheStockHandlerMakesTwo` | The same message to the stock `JSONRPCHandler`: two task ids. To `SendOnce`: one, also for eight sends at once, for a plain send, and for one after the task has finished. Other parts under the same id: refused. The same id from `marsh-lane`: a task of its own |
| C6 | `OfferCheckTest.completedIsNotTheSameAsWhatWasAsked` | On 12 March: trusting says `ARRANGED`, the pattern `NOT_MET` with "main: 0 of 6 vegan portions"; on 19 March `ARRANGED`. Then one offer per rule of the check, each broken in one thing, each with exactly its reason: among them -5 portions, 39.5, "walnuts", an extra `price` field, a vegan dish with milk |
| C7 | `TaskBookTest.aStrangerCannotTellAPrivateTaskFromNoTask` | `marsh-lane` gets, cancels and subscribes to `wren-street`'s running task, then to an id that doesn't exist: the same error code and message each time; the task runs on. Its list is empty |
| C8 | `CancelTest.anOrderPastItsDeadlineIsCancelledAndHoldsNothing` | The second model call blocks; the deadline is 5 s. `NOT_ARRANGED` by the caterer's record (`CANCELED`), the call was interrupted, no third call, no hold |
| C9 | `RestartTest.afterThePartnerForgetsTheDeskSaysItDoesNotKnow` | The caterer restarts during the task: `UNKNOWN` with the task id, and the new caterer received no send |

Would they fail without the guarantee? C1 if the client got the card as it came: the SDK took the foreign endpoint (seen). C2 and C5 with `open` always returning null: two tasks. C2 also with a message built inside the loop. C3 if the follower sent
again although it knows the id. C4 if `send()` didn't set `mayHaveStarted`, or cleared it for every refusal, or if `InvalidParamsError` counted as `Refused`: "not arranged" beside a hold. C6 with a check that reads only the state. C7 if `checkRead` returned true. C8 with an executor that only calls
`out.cancel()`, as in the SDK's guide: the third call and a hold (the spike's agent did just that). C9 if "not found" led to a new send. The builder breaks each once and reports it.

Hardening, apart from H1-H3 of the skeleton:

| # | Test | Asserts |
|---|---|---|
| H4 | `A2aEndpointTest` | No token and a wrong token are 401 on every operation, streamed ones too. Broken JSON, an unknown method and missing parameters give their JSON-RPC errors. **A first send refused for its role, then the right one under the same id: one task, at once** (streamed and plain). An order the kitchen can't read ends `REJECTED`. `£` and `é` survive the stream. Push notification calls are refused |
| H5 | `TaskFollowerTest`, pure, with a scripted `Partner`; `PartnerTest` against a stub server | Every row of `Reply`'s table and every branch of the follower that the core doesn't reach: a question (cancelled, text quoted), no extension declared, finished between two calls, a direct message, an empty 503, HTML, a refused and a lost cancel, no connection at all (`NotStarted`), a real `-32602` (`Lost`, and `UNKNOWN` after five), **a partner that accepts and stays silent** (the desk is back within the limit plus 20 s, for one `cancel` and one `get`). Every string shown is without control characters and at most 80 long. The two houses don't import each other |
| H6 | `CancelRaceTest` | Two gates, one for each order of events: the cancel wins (no hold, `CANCELED`), the finish wins (a hold, `COMPLETED`). Then 200 random rounds for the invariant alone: a hold exactly when `COMPLETED` |
| H7 | `SendOnceRaceTest` | 300 rounds of 6 sends at once, some refused: one task, one start, and every accepted stream ends. And the second look, by gate: the handler gets a `TaskStore` in front of the book that lets the task finish right after the SDK's own read in `onSubscribeToTask`. The stream ends with the finished task; without the second look it never ends |

Live: `A2aLiveTest` runs the demo's order (12 March, dropped) and the 19 March one, twice each, and prints kind, reasons, tasks and holds. It asserts one task per order and that every run stayed within its limits.

## 10. Model plan

- `qwen3.5:4b` at the caterer only, `num_ctx` 8192: three calls per task, thinking off, temperature 0, 60 output tokens, about 1 s each in the probe. The desk has no model.
- The card, the order and the offer carry no prices, so neither does the prompt; it was probed again without them (section 14).
- `caterer.pace` (2 s per course) makes the task long enough to follow, and stands for slow work that isn't the model's. The README says so: the task's length isn't a measurement.
- Both demo orders use the probed prompt. If the model picks another dish on 19 March, the desk may say `NOT_MET`: that is the check working, and the demo prints it.
- Run limits at the caterer: the skeleton's $0.02 and 8 steps per task. Cost per task at the shadow price: about $0.0001 (some 550 input and 75 output tokens). No Claude run.
- Scripted in tests: `respondWith` answers each course from a map, and can wait on a latch, so a test decides when the connection drops, when the deadline passes and when the caterer restarts.

## 11. Demo (`demo.sh`, also the video's outline)

Built like `routing`'s as reviewed: `up` builds this worktree's code and refuses a port that already answers, pid files hold the JVMs' pids, each `jq` program in a file, `/bin/bash` 3.2. `up` starts two JVMs from one copied jar. Every step begins with a reset of the caterer.
After each request it prints the desk's answer, its trace (sends, drops, states), then the back office.

| Step | Request | Shows |
|---|---|---|
| `up` | Both apps; the card | What the desk may know about the kitchen |
| `trusting` | The order of section 6, `trusting`, `BEFORE_FIRST_EVENT` | "Arranged". In the kitchen: two tasks, two holds for one lunch |
| `once` | The same without `trusting` | Two sends, one message id, one task, one hold. `NOT_MET`: 0 of 6 vegan mains |
| `midway` | The 19 March order, `MIDWAY` | One send, one subscription, the same task id. `ARRANGED` |
| `refused` | `withdraw` the hall's token after one request; the 19 March order, `BEFORE_FIRST_EVENT`. When the kitchen has finished: the back office. Then a reset, `withdraw` after none, the same order | First `UNKNOWN`, and the kitchen holds a place. Then `NOT_ARRANGED`, and it has never heard of the order. The same 401 both times |
| `stranger` | `curl` with Marsh Lane's token and the last task's id, then a made-up id | The same error twice |
| `deadline` | The 19 March order with `limitSeconds: 3` (three courses need at least 6 s) | `CANCELED`, fewer than three model calls, no hold |
| `restart` | The 19 March order in the background; the caterer gets `kill -9` as soon as its back office lists the task, then started again | `UNKNOWN` with the task id; the new kitchen has no tasks |
| `down` | (never by default) | Stops both |

The 19 March order: 25 guests, 4 vegans, nuts allowed.

## 12. Build order

Everything through `machine-lock.py`. Commit after each step.

| WP | Build | Done when |
|---|---|---|
| **0 Skeleton** | `settings.gradle.kts`, the catalog entry with this check in its comment, the copied skeleton, `A2aApplication` and the two profiles | Build green; the `diff` prints nothing; no profile, or both, refuses to start |
| **1 The caterer's door** | `caterer.a2a`, `TaskBook`, `SendOnce`, with a stub executor | First H4's refused send, then C5, C7, the rest of H4, H7 |
| **2 The caterer's work** | `MenuExecutor`, `MenuPlanner`, `Kitchen`, `BackOffice` | H6; one order by `curl` on Ollama |
| **3 The desk's reach** | `desk.partner` | `Partner` and `Reply` alone, then **gate G0**. Only after it `TaskFollower` and `PartnerDirectory`: C1, C3, C8, C9, H5 |
| **4 The desk's judgement** | `OfferCheck`, `LunchDesk`, `desk.web`, `TrustingCaller` | C2, C4, C6; then gate G1 |
| **5 Demo, live run, README** | `demo.sh`, `A2aLiveTest`, the README, whose first paragraph says that this is an application and one agent (section 1), with section 5's table "Who guarantees what" | Every step ran; line count reported |

WP 1 is the spike made readable: start from section 13 and the appendix, not from the Quarkus sources.

**Gate G0 (scripted model, before anything is built on `Partner`).** The module's own `Partner` against the module's own caterer in a second JVM. Pass: every line gives exactly this `Reply`, 10 times out of 10. Another one: stop, and correct the table of `Reply` on paper first. It is a throwaway run, not part of `build`; the rows with `kill -9` get a build slot of their own.

| Done to it | `Reply` |
|---|---|
| A whole order | `Seen`, `COMPLETED`, with the offer |
| The line cut before the first event; after three | `Lost` without a task; `Lost` with the task's id |
| `kill -9` in mid-stream; a send while it is down; a subscription after the restart | `Lost` with the id; `NoConnection`; `Failed` |
| The token withdrawn: a send, a subscription, a cancel | `Refused`, three times |
| A finished task: a subscription, a cancel | `Finished`, twice |
| A stub server instead: silent; a 200 whose task has no status | `Lost` both times, the first within the limit plus 1 s |

**Gate G1 (live, after WP 4).** `trusting`: two tasks and two holds. `once`: one of each, and `NOT_MET` naming the vegan mains. `refused`: `UNKNOWN` beside a hold, then `NOT_ARRANGED` beside none. 19 March: `ARRANGED`, at least 2 of 2. If the 19 March menu misses, look at which dish was picked and send it to the coordinator; don't touch the check.

## 13. The spike

A throwaway Boot 4.2.0 / Java 25 app with the wiring of section 8, an agent of five 200 ms steps, and the SDK's client against it over loopback HTTP. Run on 2026-12-20; code in the appendix.
It took two failed starts to get there, and both are facts the builder needs (section 8): the handler as a bean, and the missing `TransportMetadata`.

| Asked | Seen |
|---|---|
| Card, one blocking send, one stream | Work. The stream: the `Task` (`SUBMITTED`), status updates, the artifact, `COMPLETED`, end. `£` and `é` arrive intact |
| Stream closed after two events, then subscribe | First event: the `Task` as it is now, then the rest. The agent started once |
| Subscribe to a finished task | `UnsupportedOperationError`; `GetTask` returns the task |
| **The same message id twice, stock handler** | **Two tasks, the work done twice**; a third after the task had finished; two more for two blocking sends at once |
| The same, with `SendOnce` | One task, one start, in every case. After the end: the finished task in 7 ms. 40 rounds of 8 streamed sends at once: one id and one start per round, all eight saw `COMPLETED` |
| The same id with another text | Refused |
| Another caller: get, cancel, subscribe | `TaskNotFoundError`, the same as for an id that doesn't exist |
| No valid token | 401. A plain call throws; a stream reports an `IOException` whose cause is `A2AClientHTTPError` |
| Cancel, executor that interrupts its own thread | `CANCELED`; it stopped within the step |
| **Cancel, executor that only calls `out.cancel()`** (the guide's example) | `CANCELED`, and **the agent ran its four remaining steps and its side effect**. Its later events were refused, with an error in the log for each |
| **Cancel while finishing, `cancel()` throws `TaskNotCancelableError`** (also the guide's example) | The caller gets "not cancelable", but **the task becomes `FAILED`** although the work was done; the artifact is refused |
| The same, `cancel()` just returns | "Not cancelable", and the task ends `COMPLETED` |
| `INPUT_REQUIRED` | The stream stays open and silent. A new message with the task's id continues the same task |
| Server stopped and started again | Boot's graceful shutdown let the stream finish. While down: `ConnectException`. Afterwards: `TaskNotFoundError` |

Two of those rows changed in review: the spike's `SendOnce` kept the id of a refused streamed send for ever, and it lacked the second look in `subscribe`.

### After the review

**The follower, modelled.** `Outcome`, `Reply` and `TaskFollower` of section 8 as plain Java, against a simulated caterer that loses answers before and after the task id, refuses, sends odd answers, asks, stays silent on plain calls, cuts streams and restarts.
After each ending the kitchen goes on until every task is finished; then the hall's answer is compared with what is held. 26 variants of 50,000 rounds, 1.3 million in all:

| Caterer | Follower | "Not arranged", but a place is held | Two holds |
|---|---|---|---|
| Keeps its promise, refuses now and then | The plan's first version | **3,600 of 50,000** | 0 |
| The same | Revised | **0** | 0 |
| Makes no promise (8 variants: refusals, restarts, holds that survive or don't) | Revised | 0 of 400,000 | 0 |
| Keeps it, restarts, holds die with the book (the laptop) | Revised | 0 of 100,000 | 0 |
| Restarts, and the holds outlive the book | Revised | 230 of 50,000 (122 with refusals as well) | 914 (647) |
| Promises and doesn't keep it | Revised | 1,331 to 4,132 of 50,000 | 6,841 to 14,388 |

The last two rows are the price of a promise that isn't kept, and no caller can see that. The price of honesty: with refusals, 12,970 of 50,000 orders end `UNKNOWN` instead of 6,799. These are odds in a model with very bad lines, not predictions.

**The guard, with the SDK in one JVM** (the appendix's code; six sends of one id at once, plain and streamed, in a third of the rounds two of them invalid):

| Asked | Seen |
|---|---|
| A refused first send, then the right one | One task, in about 0.2 s; the same for plain sends |
| 6,400 rounds with the second look | One task and one start in each; every accepted stream ended |
| 1,600 rounds without it | Also one task each, but **3 streams of a repeat never ended** although the task was `COMPLETED`, and 3 repeats got `UnsupportedOperationError` |
| Why (found by the reviewer) | `onSubscribeToTask` reads the task, then calls `tap()`; `MainEventBusProcessor` stores an event, then hands it to the queues tapped so far. With the last event put exactly between the read and the `tap()`, the stock SDK's stream never ended in 3 of 3 rounds, and with the second look 10 of 10 gave the finished task. The planner's own gate, moved to the same line, agrees: 24 of 24 never ended, 24 of 24 ended. One read earlier, in `authorizeTaskAccess`, the same gap gives the `UnsupportedOperationError`s. The second look comes after `tap()`, and storing comes before handing out, so it closes both |
| A second caller with the same id | A task of its own |

**The SDK's client against a stub server:** given a card with two endpoints it called the first, foreign one; given a copy with only the checked one, ours. The `A2A-Extensions` header arrives. HTML with a 500, a 200 that isn't JSON and a stream of rubbish are reported as errors;
an empty 503 looks like a stream that ended normally; a 403 is an `IOException` caused by `A2AClientHTTPError`; a silent partner was given up after the limit (1.0 s of 1 s).

**By the reviewer** (`SendOnce` as it was, over HTTP): 600 rounds, 906 tasks, without a violation; a caterer killed in mid-stream gives `EOFException`, then `ConnectException`, then `TaskNotFoundError`.

**Still not shown:** the desk's own `Partner` against a real caterer (WP 3), and anything behind a proxy that buffers.

## 14. Probe

Run by the planner on 2026-12-20: `qwen3.5:4b`, Ollama 0.40.22, Apple M1 Pro, `POST /api/chat` under the `probe` lock, builds running beside it. Thinking off, temperature 0, `num_ctx` 8192.
32 calls (about 15 were planned; the brief writer's second round took 8, the menus without prices 9). The pass marks were written to a file before each round.

| Step | Mark | Result |
|---|---|---|
| Menu planner with prices and a budget (the plan's first version), 3 orders, one call per course (9 calls) | 9 valid replies; a menu that would pass the desk's check, had nothing been swapped, for the 12 March order and at least 2 of 3 | **Met.** 9 of 9; 3 of 3 menus |
| **Menu planner, section 8's prompt** (9 calls) | 9 valid replies; no nuts and a vegan `veganDish` in every course on 12 and 19 March; at least 2 of 3 menus in all | **Met.** 9 of 9; 3 of 3 menus |
| **Brief writer**, round 1 (6 wordings; `num_predict` 120) | Every field right in 5 of 6 | **Missed: 1 of 6.** Dates and head counts that were in the text came back as null |
| Brief writer, round 2 (8 calls) | Both demo wordings; 4 of 5 new wordings; no head count gives `guests: 0` | **Missed:** 2 of 2 and 5 of 5, but the last one gave `guests: 6`, the number of vegans |

**Menus.** `ST1` + `ST1` and `DE1` + `DE2` every time. The main was `MA2` for everybody on 12 March and for the third order (30 guests, 5 vegans, no nuts), and `MA1` + `MA2` on 19 March. So on 12 March the swap gives all 40 guests the lasagne, and 19 March should pass.
At temperature 0 these are three observations, not nine. 176 to 184 input tokens, 24 output tokens, 0.9 to 1.2 s a call: without `caterer.pace` the whole task takes about 3 s.

**The brief writer, cut.** Round 1's schema had `anyOf: [integer, null]` and the rule "use null for a number or a date that the message doesn't give; never guess one". The model used null for values that were there, for example the date in "lunch on 19 March 2027".
Round 2 had plain types, `""` and 0 for "not given", and one worked example. All ordinary sentences were right. "Could you sort out a lunch for the volunteers on Friday 12 March 2027? Six vegans, no nuts, £600." became 6 guests.
The rule set beforehand was: a miss in round 2 cuts the component. It is also the right cut: an order for 6 would have been met, checked and announced as arranged.

**Not probed:** other orders, and Claude. No Claude run is planned.

## 15. Open questions, with recommended answers

1. **Drop the `INPUT_REQUIRED` relay?** Recommended: yes (section 4). It would fit (about 2,770 lines) but leave little room for review fixes, and no failure in the demo needs it.
2. **Should the desk resend when the card doesn't promise to recognise repeats?** Recommended: no. The specification says *may*, so a blind resend can be a second order. `ListTasks` could find the task by the
   message id in its history, but an agent needn't keep history; one line in the README.
3. **Is our own extension honest?** Recommended: yes, if the README says that it is ours, that no other client knows it, that the specification only says *may*, and how long it lasts. The alternative is an agreement on paper between the two houses, which a reader can't see.

## 16. Left out on purpose

- **Push notifications.** For callers that can't keep a connection; they need a reachable webhook and their own authentication. One paragraph in "Laptop vs production".
- **A durable task store.** The SDK has a JPA one in its extras. Tasks, owners, message ids and holds would move to one database together, or the guard forgets what the store remembers. (The stream that a second look throws away also stays on the SDK's list: a few bytes, in a store that forgets nothing.) `human-in-the-loop` and `agents-and-harnesses` show durable runs.
- **Signed cards, OAuth2, TLS, rate limits, tenants.** Named in "Laptop vs production", with the specification's sections.
- **Other bindings (gRPC, REST) and protocol 0.3.**
- **Confirming, changing or releasing an offer**, and a second partner to fall back on.
- **A model that judges the offer.** Every term of this order is a number or a flag. `reflection` and `evals` cover the rest.
- **A desk that reads free text.** Section 14 has the prompt and what it got wrong.
- **MCP.** A tool the model calls within its own turn; `mcp` builds it. Here the other side has an agent, a task and a will of its own.

## Appendix: the code that ran

`TaskBook` and `SendOnce` as they ran after the review; the relay as it ran in the spike, dense and without its logging. The module's version gets its comments and line breaks in the build.

`TaskBook`:

```java
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import org.a2aproject.sdk.server.ServerCallContext;
import org.a2aproject.sdk.server.auth.TaskAuthorizationProvider;
import org.a2aproject.sdk.server.auth.TaskOperation;
import org.a2aproject.sdk.server.tasks.InMemoryTaskStore;
import org.a2aproject.sdk.spec.Part;
import org.a2aproject.sdk.spec.Task;

/** Every task, who owns it, and which message opened it. */
final class TaskBook extends InMemoryTaskStore implements TaskAuthorizationProvider {
    static final String OPENING = "opening";

    record Key(String caller, String messageId) { }

    /** The first send of a message. Its task is "opened" when the SDK has given it an id and "saved" when it can be read. */
    record Opening(List<Part<?>> parts, CompletableFuture<String> opened, CompletableFuture<String> saved) {
        Opening(List<Part<?>> parts) { this(parts, new CompletableFuture<>(), new CompletableFuture<>()); }
    }

    private final Map<Key, Opening> openings = new ConcurrentHashMap<>();
    private final Map<String, Opening> unsaved = new ConcurrentHashMap<>();
    private final Map<String, String> owners = new ConcurrentHashMap<>();

    /** Null for the first send of this message, or else that first send. */
    Opening open(Key key, Opening mine) { return openings.putIfAbsent(key, mine); }

    /** After the SDK has answered the first send: if that opened no task, the message id is free again. */
    void release(Key key, Opening mine) {
        if (!mine.opened().isDone() && openings.remove(key, mine)) {
            mine.saved().completeExceptionally(new IllegalStateException("the first send was refused"));
        }
    }

    @Override public void recordOwnership(ServerCallContext context, String taskId, TaskOperation operation) {
        owners.putIfAbsent(taskId, context.getUser().getUsername());
        if (context.getState().get(OPENING) instanceof Opening opening) {
            unsaved.put(taskId, opening);
            opening.opened().complete(taskId);
        }
    }
    @Override public void save(Task task, boolean replicated) {
        super.save(task, replicated);
        Opening opening = unsaved.remove(task.id());
        if (opening != null) opening.saved().complete(task.id());
    }
    @Override public boolean isTaskRecorded(String taskId) { return owners.containsKey(taskId); }
    @Override public boolean checkCreate(ServerCallContext c, TaskOperation op) { return c.getUser().isAuthenticated(); }
    @Override public boolean checkWrite(ServerCallContext c, String taskId, TaskOperation op) { return owns(c, taskId); }
    @Override public boolean checkRead(ServerCallContext c, String taskId, TaskOperation op) {
        return op == TaskOperation.LIST_TASKS && taskId.isEmpty() ? c.getUser().isAuthenticated() : owns(c, taskId);
    }
    private boolean owns(ServerCallContext c, String taskId) {
        return c.getUser().isAuthenticated() && c.getUser().getUsername().equals(owners.get(taskId));
    }
}
```

`SendOnce`:

```java
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import mutiny.zero.ZeroPublisher;
import org.a2aproject.sdk.jsonrpc.common.wrappers.*;
import org.a2aproject.sdk.server.ServerCallContext;
import org.a2aproject.sdk.spec.*;
import org.a2aproject.sdk.spec.InternalError;
import org.a2aproject.sdk.transport.jsonrpc.handler.JSONRPCHandler;

/** One message id from one caller opens at most one task. */
final class SendOnce {
    private final JSONRPCHandler sdk;
    private final TaskBook book;
    SendOnce(JSONRPCHandler sdk, TaskBook book) { this.sdk = sdk; this.book = book; }

    Flow.Publisher<SendStreamingMessageResponse> stream(SendStreamingMessageRequest request, ServerCallContext context) {
        Message message = request.getParams().message();
        if (message.taskId() != null && !message.taskId().isEmpty()) return sdk.onMessageSendStream(request, context);
        var key = new TaskBook.Key(context.getUser().getUsername(), message.messageId());
        var mine = new TaskBook.Opening(message.parts());
        var first = book.open(key, mine);
        if (first == null) {
            context.getState().put(TaskBook.OPENING, mine);
            try {
                return sdk.onMessageSendStream(request, context);   // returns most errors as a stream, throws some
            } finally {
                book.release(key, mine);
            }
        }
        Task task = taskOf(first, message, context);
        if (!task.status().state().isFinal()) {
            try {
                return subscribe(new SubscribeToTaskRequest(request.getId(), new TaskIdParams(task.id())), context);
            } catch (UnsupportedOperationError finishedMeanwhile) {
                task = read(task.id(), context);
            }
        }
        return ZeroPublisher.fromItems(new SendStreamingMessageResponse(request.getId(), task));
    }

    /** The SDK looks at the task and then subscribes, so a subscription can miss the last event and never end. */
    Flow.Publisher<SendStreamingMessageResponse> subscribe(SubscribeToTaskRequest request, ServerCallContext context) {
        Flow.Publisher<SendStreamingMessageResponse> stream = sdk.onSubscribeToTask(request, context);
        Task now = read(request.getParams().id(), context);   // not finished now: its last event is still to come
        return now.status().state().isFinal()
                ? ZeroPublisher.fromItems(new SendStreamingMessageResponse(request.getId(), now)) : stream;
    }

    /** A plain send is a streamed one that waits for the end, so there is one guard. */
    SendMessageResponse send(SendMessageRequest request, ServerCallContext context) {
        var end = new CompletableFuture<SendStreamingMessageResponse>();
        stream(new SendStreamingMessageRequest(request.getId(), request.getParams()), context).subscribe(new Flow.Subscriber<>() {
            private SendStreamingMessageResponse last;
            public void onSubscribe(Flow.Subscription s) { s.request(Long.MAX_VALUE); }
            public void onNext(SendStreamingMessageResponse response) { last = response; }
            public void onError(Throwable t) { end.completeExceptionally(t); }
            public void onComplete() { end.complete(last); }
        });
        SendStreamingMessageResponse last = end.join();
        if (last.getError() != null) return new SendMessageResponse(request.getId(), last.getError());
        String taskId = switch (last.getResult()) {
            case Task t -> t.id();
            case TaskStatusUpdateEvent e -> e.taskId();
            case TaskArtifactUpdateEvent e -> e.taskId();
            case Message m -> m.taskId();
        };
        return new SendMessageResponse(request.getId(), read(taskId, context));
    }

    private Task taskOf(TaskBook.Opening first, Message message, ServerCallContext context) {
        if (!first.parts().equals(message.parts())) throw new InvalidParamsError("message id used for another message");
        try {
            return read(first.saved().get(5, TimeUnit.SECONDS), context);
        } catch (InterruptedException | ExecutionException | TimeoutException e) {
            throw new InternalError("the first send of this message has no task; send it again");
        }
    }
    private Task read(String id, ServerCallContext context) {
        GetTaskResponse response = sdk.onGetTask(new GetTaskRequest("read", new TaskQueryParams(id)), context);
        if (response.getError() != null) throw response.getError();
        return response.getResult();
    }
}
```

Responses and the SSE relay, inside the endpoint (`SseFormatter` is in `org.a2aproject.sdk.server.util.sse`, the `...Request` and `...Response` classes in `org.a2aproject.sdk.jsonrpc.common.wrappers`, the JSON exceptions in `org.a2aproject.sdk.jsonrpc.common.json`,
`JSONRPCUtils` in `org.a2aproject.sdk.grpc.utils`, `A2ACardResolver` and `JdkA2AHttpClient` in `org.a2aproject.sdk.client.http`):

```java
    private static ResponseEntity<String> json(A2AResponse<?> r) {
        String sse = SseFormatter.formatResponseAsSSE(r, 0);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(sse.substring("data: ".length(), sse.lastIndexOf("\nid: ")));
    }
    private static ResponseEntity<ResponseBodyEmitter> events(Flow.Publisher<? extends A2AResponse<?>> source, ServerCallContext context) {
        var emitter = new ResponseBodyEmitter(0L);
        var ids = new AtomicLong();
        source.subscribe(new Flow.Subscriber<A2AResponse<?>>() {
            Flow.Subscription s;
            public void onSubscribe(Flow.Subscription s) { this.s = s; emitter.onError(e -> { hangUp(); }); s.request(1); }
            public void onNext(A2AResponse<?> r) {
                try { emitter.send(SseFormatter.formatResponseAsSSE(r, ids.getAndIncrement()), new MediaType(MediaType.TEXT_PLAIN, java.nio.charset.StandardCharsets.UTF_8)); s.request(1); }
                catch (Exception gone) { hangUp(); }
            }
            void hangUp() { s.cancel(); context.invokeEventConsumerCancelCallback(); }
            public void onError(Throwable t) { emitter.completeWithError(t); }
            public void onComplete() { emitter.complete(); }
        });
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).body(emitter);
    }
```

`LossyLine` is an `A2AHttpClient` around a `JdkA2AHttpClient`. Only `postAsyncSSE` differs: after n events it stops passing events on, calls the error consumer with an `IOException`, and cancels the future that the real
call returned, which closes the connection. That future may not exist yet when the first event arrives, so it is handed over through a `CompletableFuture`.
