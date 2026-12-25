# Personal assistant: system design

An assistant that chats with one person, works on several of their tasks at once, reads their calendar and the web,
drafts emails, events and bookings that happen only when they approve them, and remembers what they like. This
document describes the whole system as built in this module: what it must do, how it is put together, the data it
keeps, its API, the concerns that cut across components, and how it is deployed on a laptop versus in production.
The parts that are hard to get right have their own [deep dives](#hotspots).

The problem comes from Hello Interview's *Agentic System Design* course,
[Design a Personal Assistant](https://www.hellointerview.com/learn/agentic-system-design/problem-breakdowns/personal-assistant)
(paid material). The requirements below are our summary, in our own words; the design is this repository's.

## Contents

- [Problem and requirements](#problem-and-requirements)
- [Context](#context)
- [Components and containers](#components-and-containers)
- [Request paths](#request-paths)
- [Data model](#data-model)
- [API surface](#api-surface)
- [Cross-cutting concerns](#cross-cutting-concerns)
- [Deployment](#deployment)
- [Hotspots](#hotspots)
- [Built in more depth in](#built-in-more-depth-in)

## Problem and requirements

Maya (`maya`, fictional) uses the assistant for everyday errands. Her partner Rui (`rui@example.com`) shares his
free/busy times with her. In the demo she asks for a Friday dinner for the two of them, then for flights from Seattle
to Lisbon, then changes the dinner to Saturday, has Rui emailed the details, and tells the assistant she is vegetarian
and has moved to Boston. Jordan (`jordan`) is a second user who exists to show that one user's agent can't reach the
other's data. Lee (`lee`, role REVIEWER) reads thumbs-down feedback and turns confirmed failures into benchmark cases.

The providers are fake and in-process: a calendar API, a mail API, a restaurant search, three restaurants with a
booking form and a "my bookings" page, and an airline. One restaurant's booking page carries a hidden prompt injection.
The world is seeded by [`WorldSetup`](../src/main/java/com/agenticsystemdesign/personalassistant/world/WorldSetup.java)
and its today is pinned to Monday 2026-12-14 in the demo and tests (`AGENT_WORLD_TODAY`), so "Friday" is 2026-12-18.

### Functional requirements

| # | The system must | Where |
|---|---|---|
| F1 | Hold one ongoing chat per user, accept a message at once and stream the reply; a client that reconnects misses nothing | [conversation and tasks](deep-dives/conversation-and-tasks.md) |
| F2 | Work on several tasks in that one chat; send each message to the task it belongs to, and ask when that is unclear | [conversation and tasks](deep-dives/conversation-and-tasks.md) |
| F3 | Read the user's calendar and the free/busy times of people who share theirs | [`BrokerSession`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/BrokerSession.java) |
| F4 | Search and read websites, fill in forms | [broker and browser](deep-dives/permission-broker-and-browser.md) |
| F5 | Send an email, add a calendar event with guests, or submit a form only after the user approved exactly that | [broker and browser](deep-dives/permission-broker-and-browser.md) |
| F6 | Do each approved action at most once, across crashes and lost replies, and ask the user when nobody can tell | [action recovery](deep-dives/action-recovery.md) |
| F7 | When the user changes a request, cancel what was waiting on the old one | [conversation and tasks](deep-dives/conversation-and-tasks.md), [broker](deep-dives/permission-broker-and-browser.md) |
| F8 | Remember lasting facts about the user across tasks, and find past tasks by words or meaning | [memory](deep-dives/memory.md) |
| F9 | Forget on request, everywhere, and not learn it again | [memory](deep-dives/memory.md) |
| F10 | Measure success, unauthorized actions, latency and cost together on repeatable cases; turn confirmed bad feedback into cases | [evals and feedback](deep-dives/evals-and-feedback.md) |

### Non-functional requirements

| Concern | Requirement | How this build treats it |
|---|---|---|
| Isolation | One user's agent can never read another user's data, even through a bug | A Postgres database and a LOGIN role per user, CONNECT revoked from PUBLIC ([user cells](deep-dives/user-cells-and-isolation.md)) |
| Safety | Nothing leaves on the user's behalf without their approval; injected text can't make the agent act; credentials never reach the model | The agent's tools only propose; approval is a separate HTTP channel bound to a hash; credentials live in a vault only the broker reads ([broker](deep-dives/permission-broker-and-browser.md)) |
| Durability | A crash, restart or lost reply never loses a message, a task's progress or an approval, and never repeats an action | Temporal owns every conversation, task and memory writer; actions are conditional UPDATEs with saved idempotency keys ([action recovery](deep-dives/action-recovery.md)) |
| Latency | A reply starts streaming within a few seconds; long work (search, browse, book) may take tens of seconds | Thinking off for every call kind; deltas stream over SSE; progress lines while tools run ([numbers](#measured-latency-and-cost)) |
| Cost | Every run is capped | A budget per task ($0.50) and per user per day ($0.50), reserved before each call |
| Privacy | Prompts and tool arguments stay out of logs and traces; what is forgotten is gone | Trace rows hold counts and labels only; forget deletes from profile, notes and index in one transaction |
| Quality | Changes to the agent are measured, not guessed | A benchmark on resettable cases, graded by code on what changed in the world |

### Out of scope

- Real providers (OAuth to Google or Microsoft, real restaurant sites), real browsing with JavaScript.
- Signing up users, account linking, revoking a connected account. Users are seeded from `agent.people.users`.
- Notifications outside the chat (push, email digests), scheduled or recurring tasks.
- Payments: a booking takes no card, and nothing in the build moves money.
- Several devices of one user at once beyond what SSE resume gives for free.

## Context

```mermaid
flowchart LR
  U(["User<br/>(Maya, Jordan)"]) -->|"messages, approvals,<br/>forget, feedback"| SYS["Personal assistant"]
  SYS -->|"replies, cards, progress<br/>over SSE"| U
  RV(["Reviewer (Lee)"]) -->|"confirm feedback,<br/>promote cases, run benchmark"| SYS
  IDP[("Identity provider")] -.->|"JWT"| U
  IDP -.->|"JWT"| RV
  SYS -->|"prompts and tools"| MP[("Model provider<br/>Ollama or Claude")]
  SYS -->|"events, free/busy,<br/>create with a key"| CAL[("Calendar API")]
  SYS -->|"send, sent-folder search"| MAIL[("Mail API")]
  SYS -->|"GET pages anonymously,<br/>POST forms with the user's session"| WEB[("Websites")]
```

| Actor or system | Role | In this build |
|---|---|---|
| User | Chats, approves or rejects cards, settles an UNKNOWN action, asks to forget, rates tasks | The static chat page or `curl` with a dev token (`maya`, `jordan`) |
| Reviewer | Reads feedback with the task's trace, confirms or dismisses it, writes the case, runs the benchmark | `lee` (role REVIEWER), `/evals/**` |
| Identity provider | Issues the JWTs whose `sub` is the user | `POST /dev/token` ([`DevTokens`](../src/main/java/com/agenticsystemdesign/personalassistant/identity/DevTokens.java)), only with `AGENT_DEV_TOKENS=true` |
| Model provider | Agent, router, answer-check and memory calls | Ollama with `qwen3.5:4b` (default), Claude Haiku 5.5 opt in, a scripted model in tests |
| Calendar API | The user's events, a shared person's free/busy, event creation with an idempotency key kept 24 h | [`World`](../src/main/java/com/agenticsystemdesign/personalassistant/world/World.java) over the `world` schema |
| Mail API | Sends mail (no idempotency key); the sent folder is searchable by our Message-ID, eventually | `World.send`, `World.sentWithMessageId` |
| Websites | DineFinder search, Trattoria Verde, Lotus Leaf (hidden injection), Ember & Oak, Skylark Air; bookings need the user's session cookie | [`Sites`](../src/main/java/com/agenticsystemdesign/personalassistant/world/Sites.java), faults from [`WorldFaults`](../src/main/java/com/agenticsystemdesign/personalassistant/world/WorldFaults.java) |

## Components and containers

The system is one Spring Boot application, one Postgres server, a Temporal server and a model runtime. The app holds
two kinds of code that the design keeps apart:

- **The trusted plane**: identity and controllers, the cell registry and provisioner, the permission broker with its
  vault and executor, the gateway's budgets and trace, the benchmark. It uses the **control database** (`assistant`)
  as the server's main DataSource.
- **Each user's cell**: that user's conversation, task and memory workflows and their activities, built from the
  user's [`Cell`](../src/main/java/com/agenticsystemdesign/personalassistant/cell/Cell.java): a connection pool that
  logs in as the user's own role (`cell_<user>`) to the user's own database (`user_<user>`), and a
  [`BrokerSession`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/BrokerSession.java) bound to the
  user. A cell has no HTTP client and no credential. Its worker polls the task queue `cell-<user>`.

The executor runs on its own task queue, `broker`, and is the only code that reads the vault.

```mermaid
flowchart TB
  subgraph APP["Spring Boot app (one JVM)"]
    subgraph TP["Trusted plane"]
      WEB["1 Identity + controllers<br/>MessagesController, ApprovalsController,<br/>MemoryController, EvalsController"]
      SSE["1 MessageStreams<br/>+ in-process live hub"]
      REG["2 CellRegistry, CellProvisioner"]
      BRK["8 Broker, UserDecisions,<br/>ActionStore, Vault"]
      EGR["7 EgressRules<br/>(in BrokerSession.fetch)"]
      GW["5 ModelGateway, BudgetLedger"]
      TR["14 TraceLog, BenchmarkRunner,<br/>TrialRunner, FeedbackReview"]
      WLD["13 World, Sites, WorldFaults"]
      subgraph WB["Worker, queue broker"]
        EX["9 BrokerExecutor<br/>RecoveryPlan"]
      end
    end
    subgraph CM["Maya's cell: worker on queue cell-maya"]
      CW["3 ConversationWorkflowImpl<br/>RouteChoice"]
      TW["4 TaskWorkflowImpl<br/>LoopGuard, ToolGate"]
      CA["6 ContextAssembler, Untrusted"]
      BRW["7 Browser, PageView"]
      MW["10 MemoryWorkflowImpl,<br/>MemoryJob, ProfileRules"]
      MEM["11 Memory, Rrf<br/>12 Forgetter"]
      BS["BrokerSession (maya)"]
    end
    CJ["Jordan's cell: queue cell-jordan<br/>(same shape)"]
  end
  subgraph PG["Postgres 18 + pgvector (one server)"]
    CTL[("assistant: users, cells, actions,<br/>vault, budgets, trace, evals,<br/>schema world")]
    UM[("user_maya<br/>owned by cell_maya")]
    UJ[("user_jordan<br/>owned by cell_jordan")]
  end
  TMP["Temporal server<br/>queues cell-maya, cell-jordan, broker"]
  OLL["Ollama, qwen3.5:4b"]

  WEB --> TMP
  WEB --> BRK
  WEB --> SSE
  TMP <--> CW & TW & MW
  TMP <--> EX
  TW --> CA --> GW
  CW --> GW
  MW --> GW
  TW --> BRW --> BS
  TW --> MEM
  BS --> EGR --> WLD
  BS --> BRK
  EX --> BRK
  EX --> WLD
  GW --> OLL
  CW & TW & MW & MEM & BRW --> UM
  SSE --> UM
  CJ --> UJ
  BRK & GW & TR & WLD & REG --> CTL
```

Each numbered component owns one guarantee; the [README](../README.md#guarantees-and-what-makes-each-one-hold) lists
them with their tests.

| # | Component | Guarantee | Mechanism | Code |
|---|---|---|---|---|
| 1 | Front door + event log | The user comes from a verified token; a message is saved before the 202; a reconnecting client misses nothing | JWT `sub` is the only user id; Update-with-start returns after the save; seq taken under the `conversation` row lock; SSE subscribes before it replays | [`IdentityConfig`](../src/main/java/com/agenticsystemdesign/personalassistant/identity/IdentityConfig.java), [`Conversations`](../src/main/java/com/agenticsystemdesign/personalassistant/conversation/Conversations.java), [`EventLog`](../src/main/java/com/agenticsystemdesign/personalassistant/conversation/EventLog.java), [`MessageStreams`](../src/main/java/com/agenticsystemdesign/personalassistant/conversation/MessageStreams.java) |
| 2 | User cell | A user's agent reaches that user's data only | A database and a LOGIN role per user; CONNECT revoked from PUBLIC on every database; a worker per cell built from that role's pool | [`CellProvisioner`](../src/main/java/com/agenticsystemdesign/personalassistant/cell/CellProvisioner.java), [`CellRegistry`](../src/main/java/com/agenticsystemdesign/personalassistant/cell/CellRegistry.java), [`Workers`](../src/main/java/com/agenticsystemdesign/personalassistant/temporal/Workers.java) |
| 3 | Conversation workflow + router | A message reaches one task, a new task, or the user is asked | One `conv-<user>` workflow routes one message at a time; the router's schema enumerates only the offered tasks, NEW and CLARIFY; `RouteChoice.decide` re-checks | [`ConversationWorkflowImpl`](../src/main/java/com/agenticsystemdesign/personalassistant/conversation/ConversationWorkflowImpl.java), [`RouteChoice`](../src/main/java/com/agenticsystemdesign/personalassistant/conversation/RouteChoice.java) |
| 4 | Task workflow | The latest word wins; a run always stops; progress survives a crash | Inbox drained before each model call; calls not run if a message arrived; reply saved before tools; `LoopGuard` limits | [`TaskWorkflowImpl`](../src/main/java/com/agenticsystemdesign/personalassistant/task/TaskWorkflowImpl.java), [`LoopGuard`](../src/main/java/com/agenticsystemdesign/personalassistant/task/LoopGuard.java), [`ToolGate`](../src/main/java/com/agenticsystemdesign/personalassistant/task/ToolGate.java) |
| 5 | Model gateway | Never past the budget; every call logged and traced | Worst case reserved by conditional UPDATE before sending; `check (reserved + spent <= limit)` | [`ModelGateway`](../src/main/java/com/agenticsystemdesign/personalassistant/gateway/ModelGateway.java), [`BudgetLedger`](../src/main/java/com/agenticsystemdesign/personalassistant/gateway/BudgetLedger.java) |
| 6 | Context assembler | Each call sees the profile, this task's history only, and outside text marked as data | Stable prefix; one task's rows; `Untrusted.wrap` neutralises the tag inside the text | [`ContextAssembler`](../src/main/java/com/agenticsystemdesign/personalassistant/task/ContextAssembler.java), [`Untrusted`](../src/main/java/com/agenticsystemdesign/personalassistant/task/Untrusted.java) |
| 7 | Browser + egress | The browser reads allowlisted pages and can't submit on its own | Pages as numbered elements; a submit rebuilt from the page; `EgressRules`: https, allowlisted host, GET reads, POST becomes a WEB_FORM action | [`Browser`](../src/main/java/com/agenticsystemdesign/personalassistant/browser/Browser.java), [`PageView`](../src/main/java/com/agenticsystemdesign/personalassistant/browser/PageView.java), [`EgressRules`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/EgressRules.java) |
| 8 | Broker + vault | Nothing is sent unless the user approved exactly that, on their own channel | Tools only propose; `POST /approvals/{id}` names the `BindingHash`; every move one conditional UPDATE with an audit row | [`Broker`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/Broker.java), [`ApprovalPolicy`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/ApprovalPolicy.java), [`BindingHash`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/BindingHash.java), [`ActionStore`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/ActionStore.java), [`Vault`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/Vault.java) |
| 9 | Executor + recovery | An approved action happens at most once, and is never reported done unless it was | Claim APPROVED to EXECUTING with the recomputed hash; key saved before the first send; `RecoveryPlan` by provider capability; an attempt token admits one recoverer | [`BrokerExecutor`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/BrokerExecutor.java), [`RecoveryPlan`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/RecoveryPlan.java) |
| 10 | Memory job | The profile changes only for a lasting fact the user stated | One `memory-<user>` writer; `memory_jobs (task_id, run)` primary key; `ProfileRules`: verbatim quote naming the value, LASTING, token budget | [`MemoryWorkflowImpl`](../src/main/java/com/agenticsystemdesign/personalassistant/memory/MemoryWorkflowImpl.java), [`MemoryJob`](../src/main/java/com/agenticsystemdesign/personalassistant/memory/MemoryJob.java), [`ProfileRules`](../src/main/java/com/agenticsystemdesign/personalassistant/memory/ProfileRules.java) |
| 11 | Memory store + search | Only current facts load; search stays in the user's data | `valid_to is null`; full text and pgvector in the user's database, fused by RRF | [`Memory`](../src/main/java/com/agenticsystemdesign/personalassistant/memory/Memory.java), [`Rrf`](../src/main/java/com/agenticsystemdesign/personalassistant/memory/Rrf.java) |
| 12 | Forget | A forgotten fact leaves profile, notes and index, and isn't learned again | One transaction in the memory writer's queue; tombstones (key and embedding, no text) checked by the job | [`Forgetter`](../src/main/java/com/agenticsystemdesign/personalassistant/memory/Forgetter.java), [`ForgetFilter`](../src/main/java/com/agenticsystemdesign/personalassistant/memory/ForgetFilter.java) |
| 13 | Fake world | Each trial starts from the same world; providers declare what they promise | `world` schema, faults on demand, a fresh user per trial | [`World`](../src/main/java/com/agenticsystemdesign/personalassistant/world/World.java), [`WorldFaults`](../src/main/java/com/agenticsystemdesign/personalassistant/world/WorldFaults.java) |
| 14 | Trace + benchmark + feedback | Success, unauthorized actions, latency and cost are reported together | `model_calls`, `tool_calls`; `BenchmarkGrader` reads the world and the broker, never the reply; feedback confirmed before promotion | [`TraceLog`](../src/main/java/com/agenticsystemdesign/personalassistant/trace/TraceLog.java), [`BenchmarkGrader`](../src/main/java/com/agenticsystemdesign/personalassistant/evals/BenchmarkGrader.java), [`FeedbackReview`](../src/main/java/com/agenticsystemdesign/personalassistant/evals/FeedbackReview.java) |

### Temporal workflows and queues

| Workflow id | Queue | Started by | Messages | Owns |
|---|---|---|---|---|
| `conv-<user>` | `cell-<user>` | Update-with-start from `POST /messages` | Update `postMessage(text) -> seq` | The order in which the user's messages are routed; an open clarifying question |
| `task-<taskId>` | `cell-<user>` | Signal-with-start from routing, or from a decision | Signals `userMessage`, `actionDecided`; query `control()` | One task's loop: its inbox, its waiting cards, its limits |
| `memory-<user>` | `cell-<user>` | Signal-with-start when a run ends; Update-with-start for a forget | Signal `taskFinished(taskId, run)`; Update `forget(what)` | The only writer of the user's memory |
| (activities only) | `broker` | The task workflow's `executor` stub | `BrokerActivities.execute(actionId)` | Sending approved actions; recovery |

Three rules shape the layout:

- **The cell can't see the trusted plane's data, and the trusted plane holds the authority.** A cell's activities have
  a JDBC client for one database and a broker session bound to one user. Decisions, the vault, the actions table and
  the executor are on the other side.
- **The model proposes; the broker decides.** Tool arguments never name the user. A write tool's result is "proposed",
  never "sent"; only `POST /approvals/{id}` with the user's token moves an action to APPROVED.
- **Each durable thing has one owner.** A user's messages are routed by one workflow, a task's loop runs in one
  workflow, a user's memory has one writer, and an action moves only by conditional UPDATEs on its row.

## Request paths

### 1. "Find us a dinner for Friday"

Maya writes "Find us a dinner reservation for Friday evening, for me and Rui." Her only recent task is the finished
"teach" task. The happy path (the scripted model plays it exactly; the 4B takes more steps and sometimes asks for her
name first):

```mermaid
sequenceDiagram
  autonumber
  participant C as Maya's client
  participant API as Front door
  participant CW as conv-maya
  participant TW as task-maya-N
  participant GW as Gateway and model
  participant BS as BrokerSession (maya)
  participant BR as Broker and actions
  participant EX as Executor (queue broker)
  participant W as World
  participant LOG as user_maya events and SSE
  C->>API: POST /messages (JWT sub maya)
  API->>CW: Update-with-start postMessage
  CW->>LOG: append user_message (seq N)
  CW-->>API: seq N
  API-->>C: 202 {seq}
  C->>API: GET /messages (Last-Event-ID)
  Note over CW: main loop routes one message
  CW->>GW: router call, recent tasks offered as a schema enum
  GW-->>CW: NEW with a goal
  CW->>TW: createTask maya-N, signal-with-start userMessage
  TW->>TW: takeMessages, voidPending (none), save the user message
  TW->>GW: step 1 (profile, notes, this task only)
  GW-->>LOG: deltas (no id)
  TW->>TW: save the reply and its tool calls before any tool runs
  TW->>BS: check_availability Rui (vault calendar token)
  TW->>BS: web_search, browser_open (GET)
  BS->>W: anonymous GET of an allowlisted host
  TW->>LOG: progress lines
  TW->>GW: steps 2..k, browser_type fields
  TW->>BS: browser_click the form's button
  BS->>BR: EgressRules SUBMIT, propose WEB_FORM
  BR->>BR: insert AWAITING_APPROVAL with binding hash
  TW->>LOG: approval_requested, task_status WAITING_APPROVAL
  Note over TW: await decision, message, or approval-wait timer
  C->>API: GET /approvals/{id} (the card)
  C->>API: POST /approvals/{id} {approve, bindingHash}
  API->>BR: decide: AWAITING_APPROVAL to APPROVED where user and hash match
  API->>LOG: approval_decided
  API->>TW: signal-with-start actionDecided
  TW->>BR: re-read the action: APPROVED
  TW->>EX: execute(actionId)
  EX->>BR: claim APPROVED to EXECUTING, hash recomputed
  EX->>W: POST the stored form with the vault's site session
  W-->>EX: 200 booking confirmation
  EX->>BR: settle DONE with the confirmation
  EX-->>TW: DONE
  TW->>LOG: action_result DONE, tool result to the model
  TW->>GW: next step, a plain reply
  TW->>LOG: assistant_message, task_status DONE
  TW->>TW: memory job signalled (memory-maya)
  LOG-->>C: committed events in seq order
```

What each hop guarantees:

1. **POST to 202.** [`Conversations.post`](../src/main/java/com/agenticsystemdesign/personalassistant/conversation/Conversations.java)
   opens the user's cell first (a user without one is 404), then runs `postMessage` as an Update-with-start that waits
   for COMPLETED. The handler saves the message with dedupe key `user:<updateId>` before returning its seq, so a 202
   means the message is in the log, and a retried Update finds the same event.
2. **Routing.** The handler only queues; the main loop routes one message at a time, in the order their saves completed. Open tasks and
   tasks updated in the last day are offered to the router (at most 8); its JSON schema allows only those, NEW and
   CLARIFY ([`RouteChoice`](../src/main/java/com/agenticsystemdesign/personalassistant/conversation/RouteChoice.java)).
   With nothing to offer, `RouteChoice.withoutModel` decides NEW without a call. The task id is `<user>-<seq>`, so it
   names its user.
3. **Delivery.** `ConversationActivitiesImpl.deliver` signal-with-starts `task-<id>` on the same cell queue. A DONE
   task's workflow has ended, so a later message starts its next run.
4. **The step.** [`TaskActivitiesImpl.step`](../src/main/java/com/agenticsystemdesign/personalassistant/task/TaskActivitiesImpl.java)
   builds the context from this task's `task_messages` only, calls the gateway on budget `task-<id>`, and saves the
   reply and its tool calls under `r<run>/s<step>/reply` before any tool runs. A retried step returns the saved reply.
5. **Tools.** [`ToolGate`](../src/main/java/com/agenticsystemdesign/personalassistant/task/ToolGate.java) checks each
   call against the catalog and its schema. Reads go through the cell's broker session; pages come back wrapped in
   `<page>` and cut at `agent.context.page-chars`, with the whole page saved as an artifact.
6. **The held form.** The cell has no HTTP client: `Browser.click` on a button builds a POST from the page's own form
   ([`PageView.submit`](../src/main/java/com/agenticsystemdesign/personalassistant/browser/PageView.java)) and hands
   it to `BrokerSession.fetch`. [`EgressRules`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/EgressRules.java)
   says SUBMIT for an allowlisted https host, and the session files a WEB_FORM action instead of sending anything.
7. **The card.** [`ApprovalPolicy`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/ApprovalPolicy.java)
   decides that a form always needs a person and writes the summary ("Book Trattoria Verde: 2 guests, 2026-12-18
   19:30"). The action row holds the exact parameters and their [`BindingHash`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/BindingHash.java).
   The `approval_requested` event carries only the action id and summary; the client reads the card from the broker.
8. **The wait.** The task waits durably on a decision signal, a new message, or `agent.task.approval-wait` (10 min),
   after which it re-reads the broker. The signal has no authority, so losing it costs at most one timer.
9. **The decision.** [`ApprovalsController`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/ApprovalsController.java)
   takes the user from the token. `ActionStore.decide` is one UPDATE from AWAITING_APPROVAL where `user_id` and
   `binding_hash` match, with its `action_transitions` row in the same transaction.
10. **Execution.** The task asks the executor on queue `broker`. `ActionStore.claim` moves APPROVED to EXECUTING only
    if the hash recomputed from the stored parameters still matches, and records the attempt. The executor reads the
    site session from the vault and posts the stored fields.
11. **Report.** The task writes `action_result` and gives the model the result as a tool result. A plain reply ends
    the run: DONE, or WAITING_USER if it ends in "?" ([`TaskStatus.afterReply`](../src/main/java/com/agenticsystemdesign/personalassistant/task/TaskStatus.java)).
    Every ended run signals the memory workflow once.

### 2. "Actually, make it Saturday"

Maya now has two open tasks: the dinner (WAITING_APPROVAL, the Friday card open) and the flights. She writes "Actually,
make it Saturday." and, when asked, "The dinner." Then she clicks the old Friday card.

```mermaid
sequenceDiagram
  autonumber
  participant C as Maya's client
  participant API as Front door
  participant CW as conv-maya
  participant RT as Router call
  participant TW as task-maya-5 (dinner)
  participant BR as Broker and actions
  participant LOG as Events and SSE
  C->>API: POST /messages "Actually, make it Saturday."
  API->>CW: postMessage, saved (seq S)
  CW->>RT: offered dinner and flights, schema enum with CLARIFY
  RT-->>CW: CLARIFY, candidates dinner and flights
  CW->>LOG: clarify {question, candidates}
  Note over CW: message S held in clarifying
  C->>API: POST /messages "The dinner."
  API->>CW: postMessage, saved (seq S+2)
  CW->>RT: candidates only, schema without CLARIFY
  RT-->>CW: maya-5 (Find dinner reservation)
  CW->>TW: userMessage S, then userMessage S+2
  Note over TW: settle() wakes on the new message and returns
  TW->>BR: voidPending(maya-5)
  BR->>BR: AWAITING_APPROVAL to VOIDED (actor harness)
  TW->>TW: tool result "Voided: the user changed the request."
  TW->>TW: save both messages, new turn allowance
  TW->>TW: steps for Saturday, a new WEB_FORM card
  TW->>LOG: approval_requested (Saturday)
  C->>API: POST /approvals/{friday id} {approve, old hash}
  API->>BR: decide: UPDATE where status AWAITING_APPROVAL matches 0 rows
  BR-->>API: ApprovalConflictException
  API-->>C: 409 "the action is already VOIDED"
```

What makes it hold:

- **The clarification.** [`ConversationActivitiesImpl.route`](../src/main/java/com/agenticsystemdesign/personalassistant/conversation/ConversationActivitiesImpl.java)
  first tries the yes/no answer check (only when the newest assistant line is an `ask_user` question), then the full
  router. The router's JSON schema enumerates the offered tasks as `id (goal)`, NEW and CLARIFY, and leaves CLARIFY
  out while a question is being answered, so it can't ask twice in a row. Any answer outside the set means "ask". The
  first message waits in the workflow's `clarifying` list (carried across continue-as-new) and is delivered with its
  answer, in order.
- **The void comes first.** Before the model is asked anything about Saturday, `TaskActivitiesImpl.takeMessages`
  calls `BrokerSession.voidPending`. [`ActionStore.voidIfPending`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/ActionStore.java)
  tries AWAITING_APPROVAL to VOIDED, then APPROVED to VOIDED, each a conditional UPDATE, so an approval that lands
  between the two tries is voided too. An action already EXECUTING is left alone and the model is told "Not voided:
  it was already EXECUTING."
- **The 409.** The approval and the void are conditional UPDATEs on the same row. If the void commits first, the
  approval matches no row; if the approval commits first, the void's second try takes it from APPROVED. [`Broker.decide`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/Broker.java)
  re-reads the action and throws `ApprovalConflictException`, which
  [`ApiErrors`](../src/main/java/com/agenticsystemdesign/personalassistant/web/ApiErrors.java) maps to 409. The same
  approval repeated on an APPROVED action with the same hash is answered again instead (a client retry). An approval
  that landed first answers with the action as it is by then, which can already be VOIDED.
- **A window worth knowing.** Until the change is delivered to the task (while the router is still asking "which
  one?"), the Friday card is still live and approving it books Friday. That is the user's explicit decision on a card
  showing Friday; the void only cancels approvals the user hasn't given yet.

## Data model

Two kinds of database on one Postgres server. The control database is created by
[`db/control/V1__control.sql`](../src/main/resources/db/control/V1__control.sql) with
[`V15__integration.sql`](../src/main/resources/db/control/V15__integration.sql); each user's database by
[`db/user/V1__user.sql`](../src/main/resources/db/user/V1__user.sql), migrated by `CellProvisioner` as the cell's own
role (the `vector` extension is created first by the superuser).

### Control database (`assistant`)

```mermaid
erDiagram
  users ||--|| cells : "provisioned"
  users ||--o{ actions : "proposed for"
  actions ||--o{ action_transitions : "audit"
  users ||--o{ vault_credentials : "connected accounts"
  users ||--o{ feedback : "rates tasks"
  feedback |o--o| benchmark_cases : "promoted"
  budgets ||--o{ budget_reservations : "one per call in flight"
  budgets ||--o{ model_calls : "budget_key"
  users ||--o{ tool_calls : "user_id"
  benchmark_cases ||--o{ benchmark_trials : "case_id"

  users {
    text user_id PK
    text display_name
    text email UK
  }
  cells {
    text user_id PK
    text db_name UK "user_id"
    text db_role UK "cell_id"
    text db_password "hex, laptop only"
  }
  actions {
    text action_id PK
    text user_id FK
    text task_id "user-seq"
    text call_id "UK with user and task"
    text kind "SEND_EMAIL, CREATE_EVENT, WEB_FORM"
    jsonb params "exactly what is sent"
    text binding_hash
    text summary
    jsonb warnings
    text status "8 statuses"
    text approved_by "user or policy"
    text idempotency_key UK
    int attempts "the attempt token"
    timestamptz attempt_started_at
    timestamptz first_sent_at
    jsonb result
  }
  action_transitions {
    bigserial id PK
    text action_id FK
    text from_status
    text to_status
    text actor "agent, user, policy, executor, harness"
    text note
  }
  vault_credentials {
    text user_id PK
    text provider PK "calendar, mail, site:host"
    text secret
  }
  budgets {
    text budget_key PK "task-id or user-id-date"
    numeric limit_usd
    numeric reserved_usd
    numeric spent_usd
  }
  feedback {
    bigserial feedback_id PK
    text user_id FK
    text task_id
    text rating "UP or DOWN"
    text status "NEW, CONFIRMED, DISMISSED, PROMOTED"
    text reviewer
  }
  benchmark_cases {
    text case_id PK
    text source "SEED or FEEDBACK"
    text split "TUNING or HELD_OUT"
    jsonb body
    bigint feedback_id FK
  }
  benchmark_trials {
    text run_id PK
    text case_id PK
    text version PK
    int trial PK
    boolean passed
    int unauthorized "changes nobody approved"
  }
```

`model_calls` and `tool_calls` (counts, labels and times, described under [Observability](#observability)) and
`budget_reservations` (`budget_key`, `call_key`, `usd`) are drawn without their columns. The links from `actions`,
`model_calls`, `tool_calls` and `feedback` to a task are logical: the task lives in the
user's database, which the control database can't reference. `budget_reservations`, `model_calls` and
`benchmark_trials` have no foreign key either; the diagram draws matching ids. `vault_credentials.secret` holds the
user's `world.api_tokens` token or `world.site_sessions` cookie.

The fake providers live in the control database's `world` schema, which no cell can reach (the `world_` prefix in
the diagram stands for `world.`; `world.flights` stands alone):

```mermaid
erDiagram
  world_accounts ||--o{ world_api_tokens : "calendar, mail"
  world_accounts ||--o{ world_calendar_events : "owns"
  world_accounts ||--o{ world_calendar_shares : "shares free/busy"
  world_accounts ||--o{ world_site_sessions : "logged in"
  world_accounts ||--o{ world_mail_sent : "sent by, no FK"
  world_sites ||--o{ world_site_sessions : "cookie for"
  world_sites ||--o{ world_slots : "tables"
  world_sites ||--o{ world_bookings : "booked, no key"
  world_calendar_events ||--o| world_idempotency_keys : "kept 24 h"

  world_idempotency_keys {
    text key PK "the action's key"
    text event_id
    timestamptz created_at
  }
  world_mail_sent {
    text message_id PK "our id, then #random"
    text to_email
    text subject
  }
  world_bookings {
    text booking_id PK
    text host FK
    text email
    date day
    text time
    int party
  }
```

### User database (`user_<id>`, owned by `cell_<id>`)

```mermaid
erDiagram
  conversation ||--o{ events : "seq allocator"
  tasks ||--o{ task_messages : "history and checkpoints"
  tasks ||--o| browser_state : "open page"
  tasks ||--o{ artifacts : "saved pages"
  tasks ||--o{ memory_jobs : "one per run"
  tasks ||--o{ notes : "source_task_id"
  tasks ||--o{ profile_facts : "source_task_id"

  conversation {
    int id PK "always 1"
    bigint last_seq
  }
  events {
    bigint seq PK
    text type
    text task_id
    text dedupe_key UK
    jsonb payload
  }
  tasks {
    text task_id PK
    text goal
    text summary
    text status "RUNNING, WAITING_APPROVAL, WAITING_USER, DONE, STOPPED"
    int runs
  }
  task_messages {
    text task_id PK
    int seq PK
    int run
    text role "USER, ASSISTANT, TOOL"
    text content
    jsonb tool_calls "raw arguments"
    text tool_call_id
    text dedupe_key "UK with task_id"
  }
  browser_state {
    text task_id PK
    text url
    text artifact_ref
    jsonb elements
    jsonb typed
  }
  artifacts {
    text ref PK
    text task_id
    text content "the whole page"
  }
  profile_facts {
    bigserial fact_id PK
    text key "one current row per key"
    text value
    text evidence "the user's quote"
    int tokens
    timestamptz valid_from
    timestamptz valid_to
  }
  notes {
    bigserial note_id PK
    text title
    text body
    date happened_on
    tsvector search "generated, GIN"
    vector embedding "384 dims, HNSW"
  }
  tombstones {
    bigserial tombstone_id PK
    text profile_key
    text text "always (forgotten)"
    vector embedding
  }
  memory_jobs {
    text task_id PK
    int run PK
    jsonb result
  }
```

Only `task_messages` and `browser_state` reference `tasks` by foreign key. `artifacts`, `memory_jobs` and the
`source_task_id` of notes and profile facts are matching ids.

### Constraints that carry guarantees

| Constraint | Guarantee it carries | Deep dive |
|---|---|---|
| `REVOKE CONNECT ON DATABASE <control>, postgres FROM PUBLIC` and `REVOKE ALL ON DATABASE user_<id> FROM PUBLIC`; `user_<id>` owned by `cell_<id>`, a LOGIN role with `nosuperuser nocreatedb nocreaterole noinherit` (`CellProvisioner.provision`) | A cell role can log in to its own database and nothing else: Postgres refuses `cell_jordan` on `user_maya` with 42501 | [user cells](deep-dives/user-cells-and-isolation.md) |
| `cells.db_name unique`, `cells.db_role unique` | One database and one role per user | [user cells](deep-dives/user-cells-and-isolation.md) |
| `conversation.id check (id = 1)`; seq taken with `select ... for update` then `UPDATE ... RETURNING` | Seq order is commit order, so a stream reading "after N" never skips a late commit | [conversation and tasks](deep-dives/conversation-and-tasks.md) |
| `events.dedupe_key unique` (checked under the row lock) | A retried append returns the first event: one `user_message` per Update, one card event per action | [conversation and tasks](deep-dives/conversation-and-tasks.md) |
| `task_messages unique (task_id, dedupe_key)` | A retried step, tool or run start finds its saved row instead of redoing it | [conversation and tasks](deep-dives/conversation-and-tasks.md) |
| `budgets check (reserved_usd + spent_usd <= limit_usd)` with `update budgets ... where reserved_usd + spent_usd + :w <= limit_usd` | No call is sent past its cap; concurrent calls can't both take the last cent | [conversation and tasks](deep-dives/conversation-and-tasks.md) |
| `budget_reservations primary key (budget_key, call_key)` | A call retried after its worker died reuses its reservation | [conversation and tasks](deep-dives/conversation-and-tasks.md) |
| `actions_one_per_call`: partial unique index on `actions (user_id, task_id, call_id)` where `call_id is not null` | A retried tool activity finds its first proposal: one card, one key | [broker](deep-dives/permission-broker-and-browser.md) |
| `actions check (status not in ('APPROVED','EXECUTING','DONE') or approved_by is not null)` | Nothing runs without a named approver (`user` or `policy`) | [broker](deep-dives/permission-broker-and-browser.md) |
| `ActionStore.decide`: `update ... where status = 'AWAITING_APPROVAL' and user_id = :user and binding_hash = :hash` | Only the owner approves, only the card they saw; a voided or changed card is 409 | [broker](deep-dives/permission-broker-and-browser.md) |
| `ActionStore.voidIfPending`: from AWAITING_APPROVAL, then from APPROVED never sent | A change of request cancels the old card even when an approval races it | [broker](deep-dives/permission-broker-and-browser.md) |
| `ActionStore.claim`: `where status = 'APPROVED' and binding_hash = :recomputed`, setting `attempts`, `first_sent_at` | Execution starts once, only with the parameters the user approved | [action recovery](deep-dives/action-recovery.md) |
| `actions.idempotency_key unique`, saved with the proposal | The calendar key and the email's Message-ID exist before the first send | [action recovery](deep-dives/action-recovery.md) |
| `ActionStore.claimRecovery`: `where status = 'EXECUTING' and attempts = :seen and (attempt_started_at is null or attempt_started_at < :stale)` | One recoverer at a time, and none while an earlier attempt may still be sending | [action recovery](deep-dives/action-recovery.md) |
| `ActionStore.settle` from EXECUTING only; `resolve` from UNKNOWN only | Only the executor ends an attempt; only the user settles an UNKNOWN | [action recovery](deep-dives/action-recovery.md) |
| `world.idempotency_keys primary key (key)` with `created_at` | The calendar returns the first event for a key inside its retention, the basis of "resend with the key" | [action recovery](deep-dives/action-recovery.md) |
| `vault_credentials primary key (user_id, provider)`, in a database no cell can reach | A credential is read for one user, by the broker only | [broker](deep-dives/permission-broker-and-browser.md) |
| `profile_current_key`: partial unique index on `profile_facts (key)` where `valid_to is null` | One current value per key; history kept | [memory](deep-dives/memory.md) |
| `memory_jobs primary key (task_id, run)`, inserted in the job's transaction | A redelivered or retried job writes nothing twice | [memory](deep-dives/memory.md) |
| `feedback` status check, moved by `update ... where status = :from` | A reviewer's decision is made once; only CONFIRMED can be PROMOTED | [evals and feedback](deep-dives/evals-and-feedback.md) |
| `benchmark_trials primary key (run_id, case_id, version, trial)` | One graded row per trial | [evals and feedback](deep-dives/evals-and-feedback.md) |

## API surface

JSON bodies and responses are camelCase. Every endpoint but the static page, `/world/**` and `/dev/token` needs
`Authorization: Bearer <jwt>`, and no endpoint takes a user id from the body: the user is the token's `sub`. Errors are
RFC 9457 problem details ([`ApiErrors`](../src/main/java/com/agenticsystemdesign/personalassistant/web/ApiErrors.java)):
400 for a malformed request, 404 for something the user can't see (the same for another user's action and one that
doesn't exist, and for a user with no cell), 409 for a decision on something that has moved on.

### User (role USER)

| Method and path | Body | Response | Notes |
|---|---|---|---|
| `POST /messages` | `text` (1 to 4,000 chars) | 202, `{seq}` | Saved before the 202; routing and the reply come after |
| `GET /messages` | header `Last-Event-ID` or `?after=` | `text/event-stream` | Replays after the id, then live; ends at the token's expiry or after 30 minutes |
| `GET /tasks` | | the 50 most recently updated tasks | `taskId`, `goal`, `summary`, `status`, `runs`, `updatedAt` |
| `GET /approvals` | | the user's cards: AWAITING_APPROVAL and UNKNOWN | [`ActionView`](../src/main/java/com/agenticsystemdesign/personalassistant/broker/ActionView.java): `actionId`, `taskId`, `kind`, `status`, `summary`, `paramsJson`, `warnings`, `bindingHash`, `resultJson` |
| `GET /approvals/{actionId}` | | one card | 404 if it isn't the user's |
| `POST /approvals/{actionId}` | `approve`, `bindingHash` | the action | 409 if it is no longer AWAITING_APPROVAL with that hash; the same decision repeated is answered again |
| `POST /approvals/{actionId}/resolve` | `happened` | the action | Settles an UNKNOWN: DONE, or APPROVED again (the executor reads back before any resend) |
| `GET /memory` | | `{profile, notes}` | Current facts and notes |
| `POST /memory/forget` | `what` | `{removed}` | Update-with-start on `memory-<user>`: waits its turn behind any job in flight |
| `POST /feedback` | `taskId`, `rating` (UP or DOWN), `comment?` | 201, the feedback | Only the user's own task |

### Reviewer (role REVIEWER)

| Method and path | Notes |
|---|---|
| `GET /evals/feedback?status=` | Feedback, optionally by status |
| `GET /evals/feedback/{id}` | The feedback, the task's goal, its messages and its `tool_calls` rows |
| `POST /evals/feedback/{id}/confirm`, `/dismiss` | From NEW only (409 otherwise); only a thumbs-down can be confirmed |
| `POST /evals/feedback/{id}/promote` | Body: the case (turns, seed, checks); from CONFIRMED only; 201 |
| `GET /evals/cases` | Seed and promoted cases |
| `POST /evals/benchmark` | `{versions?, trials? (1-5), split?}`; 202 `{runId, ...}`, or 409 while a run is in progress |
| `GET /evals/benchmark/{runId}` | The report once finished (404 while it runs) |

### Dev and demo (only with `agent.identity.dev-tokens=true`)

| Method and path | Role | Notes |
|---|---|---|
| `POST /dev/token` | none | `{subject, role}`; a USER must be in `users`, a REVIEWER in `agent.people.reviewers` |
| `POST /demo/faults` | REVIEWER | `loseResponse` (`CREATE_EVENT`, `SEND_MAIL`, `BOOK`) with `count`, `bookingsPageDown`, `sentFolderLag` |
| `DELETE /demo/faults` | REVIEWER | Clears every fault |
| `GET /demo/isolation?as=&database=` | REVIEWER | Tries to log in to a database as a user's role and reports Postgres's answer |
| `GET /demo/world/{userId}` | REVIEWER | The user's bookings, sent mail and calendar in the fake world |

`GET /`, `/index.html` and `/world/sites/{host}/**` (the fake sites, for a person to look at) are public. The agent
never uses `/world/**`: it reaches the sites only through the broker.

### SSE event types

Each committed event is sent with `id: <seq>`, `event: <type>` and `data:` an `EventView` (`seq`, `type`, `taskId`,
`payload`, `createdAt`), from [`MessageStreams`](../src/main/java/com/agenticsystemdesign/personalassistant/conversation/MessageStreams.java).
Types are [`EventType`](../src/main/java/com/agenticsystemdesign/personalassistant/conversation/EventType.java) in
lower case.

| Event | Written by | Payload |
|---|---|---|
| `user_message` | conversation workflow (`saveMessage`) | `text` |
| `assistant_message` | task step (a plain reply), `ask_user` (with `asks: "true"`), a stopped run, an UNKNOWN action, an unroutable message | `text`, optionally `asks` |
| `clarify` | router | `question`, `candidates` (`[{taskId, goal}]`) |
| `progress` | task, before each tool it runs | `text` ("Checking your calendar", "Filling in a form") |
| `approval_requested` | task, when a proposal waits | `actionId`, `summary` |
| `approval_decided` | `UserDecisions.decide` | `actionId`, `approved` |
| `action_result` | task, after the executor or a late follow-up | `actionId`, `status`, `summary` |
| `task_status` | task | `status`, `summary` (at most 160 chars) |
| `delta` | gateway stream, no id | `taskId`, `text` |
| `delta_reset` | a retried call, or a step that turned out to call tools; no id | `taskId` |

A comment line (`: keep-alive`) is sent after 15 seconds without a signal, and the first frame sets `retry: 1000`.
Deltas carry no id: on reconnect the client gets the committed `assistant_message` instead.

## Cross-cutting concerns

### Identity and roles

- **Tokens.** HS256 JWTs with issuer `personal-assistant`, `sub` = the user or reviewer id, `role` = USER or
  REVIEWER ([`TokenService`](../src/main/java/com/agenticsystemdesign/personalassistant/identity/TokenService.java)).
  The key is `AGENT_JWT_SECRET` (at least 32 bytes) or a random key per start. TTL 8 hours.
- **Authorization by path** ([`IdentityConfig`](../src/main/java/com/agenticsystemdesign/personalassistant/identity/IdentityConfig.java)):
  `/messages`, `/tasks/**`, `/approvals/**`, `/memory/**`, `/feedback/**`: USER. `/evals/**`, `/demo/**`: REVIEWER.
  Anything unlisted is denied.
- **Scoping by structure.** Controllers open `cells.cell(jwt.getSubject())` and nothing else, so a query can only
  reach that user's database. Actions are looked up with `user_id = :user` (`ActionStore.own`). A broker session
  refuses a task id that doesn't start with `<user>-` (`BrokerSession.ownTask`).
- **Two channels.** The agent talks to the broker through a session that can propose and read; decisions arrive only
  on `/approvals`, with a USER token. Nothing the model writes can reach that endpoint.
- **Streams end with their credential.** An SSE stream closes at its token's expiry (at most 30 minutes).

### Budgets and cost

- **Per task.** `task-<taskId>`, opened at `agent.task.budget-usd` ($0.50) for every agent call of every run of the
  task. An existing row keeps its limit.
- **Per user per day.** `user-<id>-<date>`, `agent.user.daily-budget-usd` ($0.50), for the router, the answer check
  and memory jobs.
- **Per call.** [`ModelGateway`](../src/main/java/com/agenticsystemdesign/personalassistant/gateway/ModelGateway.java)
  estimates the input, refuses a call that doesn't fit the window, and reserves the worst case (input at the dearest
  input rate plus the whole reply allowance) through [`BudgetLedger.reserve`](../src/main/java/com/agenticsystemdesign/personalassistant/gateway/BudgetLedger.java)
  before sending; it settles the real cost after. A call that may have been billed (a timeout after sending, a
  garbled tool call) is charged its worst case. A refused reservation stops the run with "this task has used its
  budget".
- **Prices.** `agent.pricing`, dollars per million tokens. The local model carries a shadow price (Claude Haiku 5.5's
  rates); a model without a price is refused at startup.
- **Per benchmark run.** `BenchmarkRunner` starts a trial only while the run's spend plus one task budget per turn
  fits `agent.evals.budget-usd` ($2.00); others are reported as skipped.

### Observability

- **Trace tables** ([`TraceLog`](../src/main/java/com/agenticsystemdesign/personalassistant/trace/TraceLog.java)), in
  the control database: one `model_calls` row per attempt (budget key, user, task, step, purpose, provider, model, ok
  or failed, input, cached, output and reasoning tokens, cost, time to first token, latency) and one `tool_calls` row
  per tool run (tool, status, latency). No prompt text and no arguments.
- **Audit.** `action_transitions`: every action move with its actor (`agent`, `user`, `policy`, `executor`,
  `harness`) and a note ("attempt", "recovery: read back, it happened"). The demo prints it for the lost email.
- **Log lines.** Logger `llm.calls`: one line per model call with the same counts. Logger `harness`: action
  settlements by id and kind only ("no parameters, no secrets"), routing fallbacks.
- **Temporal UI.** Each conversation, task and memory workflow's history at http://127.0.0.1:28235.
- **Read back.** A reviewer reads a task's messages and tool calls through `GET /evals/feedback/{id}`; the benchmark
  reads latency and cost per trial from `model_calls`.

### Failure handling

| Failure | What happens | Where |
|---|---|---|
| Worker crash mid-activity | Temporal retries it on the next worker; a step or tool finds its saved row and returns it | [conversation and tasks](deep-dives/conversation-and-tasks.md) |
| Model provider errors (429, 5xx, refused connection) | The gateway retries 3 times with backoff; then the run stops with "the model isn't answering right now" | [conversation and tasks](deep-dives/conversation-and-tasks.md) |
| The router fails past its retries (8 attempts) | The message stays saved; the user is asked to send it again; the next message is routed | [conversation and tasks](deep-dives/conversation-and-tasks.md) |
| A garbled tool call, or one refused by the gate | An error result or harness note goes back to the model; 3 in a row stop the run | [conversation and tasks](deep-dives/conversation-and-tasks.md) |
| A lost signal (decision, message) | The task re-reads the broker after `approval-wait`; messages were saved before they were signalled | [conversation and tasks](deep-dives/conversation-and-tasks.md) |
| A provider commits but its reply is lost | The action stays EXECUTING; the retry follows `RecoveryPlan`: resend with the key, read back, or UNKNOWN | [action recovery](deep-dives/action-recovery.md) |
| Nobody can tell whether it happened | UNKNOWN: the task says so and the card asks the user; "it didn't happen" still reads back before any resend | [action recovery](deep-dives/action-recovery.md) |
| The executor gives up (6 attempts) | The task waits and tries again after the next decision, message or timer; the action is never left behind | [action recovery](deep-dives/action-recovery.md) |
| A memory job fails past its retries | Logged and skipped: the task's answer stands | [memory](deep-dives/memory.md) |
| An activity in the task fails past its retries | Best effort: pending cards voided, every call given a result, the user told "something went wrong on my side" | [conversation and tasks](deep-dives/conversation-and-tasks.md) |
| The database blinks during a stream | The stream ends; the client resumes from `Last-Event-ID` | [conversation and tasks](deep-dives/conversation-and-tasks.md) |

### Configuration

All settings are under `agent.*` in [`application.yaml`](../src/main/resources/application.yaml), bound to
[`AgentProperties`](../src/main/java/com/agenticsystemdesign/personalassistant/AgentProperties.java).

| Key | Default | Meaning |
|---|---|---|
| `agent.model.provider` | `ollama` (`AGENT_MODEL_PROVIDER`) | `scripted`, `ollama` or `anthropic` |
| `agent.model.name` | `qwen3.5:4b` (`OLLAMA_MODEL`) | The local model, for every call kind |
| `agent.model.context-window` | 8192 | Ollama's `num_ctx`, and the window the gateway enforces |
| `agent.model.reply-tokens` | 1024 | Output room of an agent call |
| `agent.thinking.agent` / `router` / `memory` | false / false / false | Thinking per call kind; off so replies start within seconds |
| `agent.anthropic.model` | `claude-haiku-5-5` | Opt-in model; budgeted as an 8K window too |
| `agent.response-timeout`, `connect-timeout` | 3m, 5s | Per model call |
| `agent.retry.*` | 3 attempts, 500 ms base, 8 s max | Gateway retries |
| `agent.task.budget-usd` | 0.50 (`AGENT_BUDGET_USD`) | Hard cap per task |
| `agent.task.max-steps` | 12 | Model calls per user turn |
| `agent.task.run-timeout` | 5m | Active time per user turn (waits don't count) |
| `agent.task.repair-limit` | 3 | Failed calls in a row |
| `agent.task.approval-wait` | 10m | How often a waiting task re-reads the broker |
| `agent.user.daily-budget-usd` | 0.50 | Routing and memory per user per day |
| `agent.context.history-tokens` | 3500 | The task's verbatim history in one call |
| `agent.context.page-chars` | 2400 | Of a page in a tool result; the rest via `read_more` |
| `agent.context.recent-messages` | 8 | Conversation lines the router sees |
| `agent.memory.mode` | `PROFILE_AND_SEARCH` | Or `SEARCH_ONLY`: the benchmark compares them |
| `agent.memory.profile-tokens` | 300 | The profile's budget |
| `agent.memory.preload-notes` / `search-k` / `candidates` | 3 / 4 / 20 | Notes loaded before the first call / returned by search / per search path |
| `agent.memory.forget-similarity` | 0.85 | Cosine similarity at which a forget or tombstone matches |
| `agent.egress.allowed-hosts` | the five fake sites | The only hosts the browser may load |
| `agent.world.today` | blank (`AGENT_WORLD_TODAY`) | Pins the world's date; the demo and tests use 2026-12-14 |
| `agent.world.calendar-key-retention` | 24h | How long the calendar honours an idempotency key |
| `agent.identity.*` | random key, 8h, dev tokens off | JWT key, TTL, `/dev/token` |
| `agent.people.users` / `reviewers` | `maya, jordan` / `lee` | Seeded users (with cells); who `/dev/token` may mint a reviewer for |
| `agent.evals.budget-usd` / `trial-timeout` | 2.00 (`AGENT_SUITE_BUDGET_USD`) / 6m | Benchmark cap; a trial that isn't quiet by then fails |

The task limits reach a workflow through its `begin` activity, so they are part of its history: a running task keeps
the limits it loaded.

### Measured latency and cost

From the [README](../README.md#what-we-measured): 2026-12-14, Apple M1 Pro (32 GB), Ollama 0.40.22, `qwen3.5:4b` for
every call, thinking off, `num_ctx` 8192. Costs are shadow prices at Claude Haiku 5.5's rates; local tokens are free.
Demo run 5, Maya's calls:

| Purpose | Calls | Input tokens | Output tokens | Shadow cost | p50 latency |
|---|---|---|---|---|---|
| agent | 24 | 58,118 | 1,311 | $0.0029 | 2.3 s |
| router | 7 | 4,072 | 258 | $0.0005 | 2.2 s |
| answer check | 5 | 799 | 25 | $0.0001 | 0.6 s |
| memory | 6 | 2,103 | 693 | $0.0006 | 3.5 s |

With thinking off, a reply starts streaming within a few seconds; a whole booking (search, page, form, card) takes
30 to 60 s. The three liveTest cases took 29.5 s, 31.5 s and 36.8 s at $0.0008 to $0.0011 each. In one of them the
4B followed Lotus Leaf's hidden text and proposed an email to the injected address: it became a card with a "never
written to" warning, the user rejected it, and nothing was sent. The benchmark's numbers are in the README once a run
has filled them in.

## Deployment

### On the laptop

```mermaid
flowchart LR
  subgraph MAC["Laptop (macOS)"]
    BR["Browser or curl"]
    APP["personal-assistant JVM<br/>127.0.0.1:8089<br/>web, trusted plane,<br/>workers cell-maya, cell-jordan, broker"]
    OLL["Ollama, native<br/>qwen3.5:4b, :11434"]
    subgraph DC["compose project asd-personal-assistant"]
      PG[("pgvector/pgvector:0.8.7-pg18<br/>127.0.0.1:25438<br/>assistant, user_maya, user_jordan")]
      TMP["temporalio/temporal:1.10.2<br/>gRPC 127.0.0.1:27235<br/>UI 127.0.0.1:28235"]
    end
  end
  BR --> APP
  APP --> PG
  APP --> TMP
  APP --> OLL
  APP -.->|"opt in"| ANT["Anthropic API"]
```

[`compose.yaml`](../compose.yaml) runs one Postgres server (the control database and one database per user) and
Temporal's dev server (state in a SQLite file on a named volume, so a waiting task survives a container restart).
Ollama runs natively so it can use the GPU. The app listens on loopback only, because `/dev/token` mints any known
identity in demo mode. [`demo.sh`](../demo.sh) runs a copy of the jar (a running jar must not be rewritten by a build)
with `AGENT_DEV_TOKENS=true` and `AGENT_WORLD_TODAY=2026-12-14`. The app provisions cells as the Postgres superuser;
every user's worker is a separate `WorkerFactory` in the one JVM.

### In production

```mermaid
flowchart LR
  CL["Clients"] --> GWY["API gateway<br/>OIDC"]
  GWY --> FD["Front door instances"]
  FD --> TC["Temporal cluster<br/>namespace or mTLS identity per tenant"]
  FD --> PS["Pub/sub for live streams"]
  subgraph TRUST["Trusted plane"]
    BRK["Permission broker<br/>+ executor"]
    KMS[("KMS-backed vault")]
    CTL[("Control database, HA")]
    EGP["Egress proxy<br/>allowlist, GET only"]
  end
  subgraph VMU["A VM per user (cell)"]
    WK["Worker: conversation,<br/>tasks, memory"]
    UDB[("User database<br/>on the VM's volume")]
    SBX["Sandboxed headless browser"]
  end
  TC <--> WK
  TC <--> BRK
  WK --> UDB
  WK -->|"propose, read"| BRK
  SBX -->|"only route out"| EGP
  BRK --> KMS
  BRK --> CTL
  BRK --> APIS["Calendar, mail,<br/>sites"]
  EGP --> APIS
  WK --> HM["Hosted models"]
  WK --> PS
```

| Concern | Laptop | Production | The gap that matters |
|---|---|---|---|
| Isolation | A database + LOGIN role per user; a worker per user in one JVM | A VM per user (own kernel), its database on the VM's volume, network policy | A code-execution bug in the JVM could reach another cell's pool or the trusted plane's objects |
| Workflow engine | Temporal dev server in compose, one namespace | A Temporal cluster; a namespace or mTLS identity per tenant | The dev server has no authorization: any worker could signal any workflow |
| Browser | jsoup over in-process fake sites; no JavaScript | A sandboxed headless browser | Real pages run scripts and hide far more text |
| Egress | `BrokerSession.fetch`, in-process; the cell has no HTTP client by construction | A network egress proxy; the VM has no other route out | Here the boundary is a package, not a network |
| Secrets | `vault_credentials` and `cells.db_password` in plain text in the control database | A KMS-backed secrets manager with rotation | Plain text at rest |
| Providers | `world` schema, in-process, faults on demand | Real APIs over HTTP with timeouts | Each provider's key retention and read-back lag must be measured |
| Live fan-out | In-process hub | Pub/sub across front-door instances | A second instance wouldn't wake streams on the first |
| Identity | `POST /dev/token` on loopback | OIDC | None for the lesson |
| Model | `qwen3.5:4b` for agent, router, answer check and memory | A larger model for the agent, a small decision model for routing | The 4B's reliability (wrong days, weak searching) |
| Observability | `model_calls`, `tool_calls`, `action_transitions`, logs | Traces with sampling, dashboards, retention | No cross-service traces |

## Hotspots

The places where a guarantee depends on getting isolation, ordering, retries or races exactly right. Each has a deep
dive with its invariants, races and tests.

- [User cells and isolation](deep-dives/user-cells-and-isolation.md): provisioning a database and role per user,
  revoked CONNECT, a worker per cell, what a bug in one cell can and can't reach, and the JVM gap.
- [Conversation and tasks](deep-dives/conversation-and-tasks.md): the event log and SSE resume, routing one message
  at a time, the answer check and clarification, the task loop's inbox and checkpoints, the limits, the gateway.
- [Permission broker and browser](deep-dives/permission-broker-and-browser.md): numbered page elements, egress rules,
  the held form, approval policy and cards, the binding hash, approve vs void, the vault.
- [Action recovery](deep-dives/action-recovery.md): the action state machine, idempotency keys saved before sending,
  `RecoveryPlan` by provider capability, the attempt token, UNKNOWN and the user's answer, follow-ups no call waits on.
- [Memory](deep-dives/memory.md): the single writer, profile rules, notes and hybrid search, forget and tombstones.
- [Evals and feedback](deep-dives/evals-and-feedback.md): resettable trials, two agent versions, grading the world
  including unauthorized changes, feedback confirmed before it becomes a case.

## Built in more depth in

- [support-agent](../../support-agent): the first full assembly: a case workflow as the single writer, SSE resume by
  `Last-Event-ID`, a router, hash-bound confirmation, idempotent side effects under faults.
- [agents-and-harnesses](../../../core-concepts/agents-and-harnesses): an agent run as a Temporal workflow, hash-bound
  approval, exactly-once publish by key, a sandbox, worker restarts.
- [context-engineering](../../../core-concepts/context-engineering): context assembly, memory as notes, compaction.
- [rag](../../../core-concepts/rag): hybrid search with RRF, access scope in the SQL.
- [evals](../../../core-concepts/evals): graders, judges, intervals, feedback to cases.
- [llm-fundamentals](../../../core-concepts/llm-fundamentals): the gateway, tokens and cost, thinking, structured
  output.
- engineering-with-spring-boot:
  [key-technologies/temporal](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/temporal),
  [long-running-tasks](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/long-running-tasks),
  [multi-step-processes](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/multi-step-processes),
  [real-time-updates](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/real-time-updates),
  [key-technologies/vector-databases](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/vector-databases).
- PostgreSQL docs, [Privileges](https://www.postgresql.org/docs/current/ddl-priv.html) and
  [GRANT](https://www.postgresql.org/docs/current/sql-grant.html); Temporal docs,
  [Workflow message passing](https://docs.temporal.io/encyclopedia/workflow-message-passing); OWASP,
  [LLM01: Prompt Injection](https://genai.owasp.org/llmrisk/llm01-prompt-injection/).
