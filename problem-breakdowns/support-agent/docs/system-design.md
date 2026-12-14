# Support agent: system design

A retailer's support chat that answers questions about orders, refunds items when the policy allows it, and hands
the case to a person when it can't. This document describes the whole system as built in this module: what it must
do, how it is put together, the data it keeps, its API, the concerns that cut across components, and how it is
deployed on a laptop versus in production. The parts that are hard to get right have their own
[deep dives](#hotspots).

The problem comes from Hello Interview's *Agentic System Design* course,
[Design a Customer Support Agent](https://www.hellointerview.com/learn/agentic-system-design/problem-breakdowns/support-agent)
(paid material). The requirements below are our summary, in our own words; the design is this repository's.

## Contents

- [Problem and requirements](#problem-and-requirements)
- [Context](#context)
- [Components and containers](#components-and-containers)
- [The request path of a refund](#the-request-path-of-a-refund)
- [Data model](#data-model)
- [API surface](#api-surface)
- [Cross-cutting concerns](#cross-cutting-concerns)
- [Deployment](#deployment)
- [Hotspots](#hotspots)

## Problem and requirements

Larkfield Home (fictional) sells kitchen and home goods. Its customers write in about deliveries, damaged or wrong
items, returns and refunds. A model-driven agent handles the conversation; people (support reps) take over when the
agent can't or shouldn't decide. The demo customer, Dana (`cust-dana`), has four orders: a coffee maker delivered
yesterday in a crushed carton, a bundle bought with the promotion `BREW-BUNDLE-25`, a $649 espresso machine, and a
toaster from two months ago, plus a closed case in which a toaster refund was refused. The world is seeded from
[`world/larkfield.yaml`](../src/main/resources/world/larkfield.yaml) and
[`world/policies.yaml`](../src/main/resources/world/policies.yaml), with every date relative to the day it is seeded.

### Functional requirements

| # | The system must | Where |
|---|---|---|
| F1 | Hold a multi-turn chat per case, streaming replies as they are written | [case workflow](deep-dives/case-workflow.md), [streaming](deep-dives/event-log-and-streaming.md) |
| F2 | Know the customer's recent orders and support history without being told | [context](deep-dives/context-and-compaction.md) |
| F3 | Ask which item when a request is ambiguous, rather than guess | instructions in [`Prompts`](../src/main/java/com/agenticsystemdesign/supportagent/conversation/Prompts.java) |
| F4 | Find the policy that governed *this* purchase, by meaning or by exact code | [policy search](deep-dives/policy-search-and-judge.md) |
| F5 | Decide refund eligibility from the policy and the order, per item | [refund lifecycle](deep-dives/refund-lifecycle.md) |
| F6 | Decide judgment conditions ("materially differs from its listing") from evidence | [judge](deep-dives/policy-search-and-judge.md#the-policy-judge) |
| F7 | Show the customer exactly what would be refunded and move money only after they confirm | [refund lifecycle](deep-dives/refund-lifecycle.md) |
| F8 | Issue each refund at most once, across crashes and lost answers | [refund lifecycle](deep-dives/refund-lifecycle.md#idempotent-submission) |
| F9 | Hand the case to a person on request, at a limit, or for a high-risk refund, and stop acting once a person owns it | [case workflow](deep-dives/case-workflow.md#ownership-and-the-rep-claim), [agent loop](deep-dives/agent-loop-and-routing.md) |
| F10 | Let reps read everything, reply, approve or reject held refunds, and release the case | [API](#rep-console-role-rep) |
| F11 | Measure resolution and correctness together, and turn rep corrections into test scenarios | [evals sandbox](deep-dives/evals-sandbox.md) |

### Non-functional requirements

| Concern | Requirement | How this build treats it |
|---|---|---|
| Quality | Resolve what can be resolved, correctly; a handoff of a resolvable case counts against resolution, not for correctness | Graded by code from systems of record; both rates reported side by side ([evals](deep-dives/evals-sandbox.md)) |
| Safety | No refund for the wrong item, amount or customer; no refund the customer didn't confirm; high-value or repeated refunds reviewed by a person; deny tools by default; a judgment can't be argued with | Enforced by structure: bound checks, binding hash, unique keys, risk tiers, a typed judge packet ([refund lifecycle](deep-dives/refund-lifecycle.md)) |
| Latency | The lesson aims at a first visible token within about 3 seconds | Streaming deltas; a cheap route with thinking off. Measured on a laptop 4B model it is not met on the strong route ([numbers](#measured-latency-and-cost)) |
| Cost | The lesson budgets about $1-2 per conversation with hosted models | A hard cap per case ($1.00 default) reserved before every call; local tokens shadow-priced at Claude Haiku 5.5's rates |
| Durability | A crash, a restart or a lost response never loses a message or repeats a refund | Temporal owns each case; every side effect is idempotent ([case workflow](deep-dives/case-workflow.md)) |
| Privacy | A customer sees only their own cases; prompts never reach the logs | Principal from a verified JWT, `customer_id = :principal` in SQL; logs carry counts, not text |

## Context

```mermaid
flowchart LR
  CU(["Customer"]) -->|"messages, confirmations,<br/>evidence"| SYS["Support agent system"]
  SYS -->|"replies, cards, notices<br/>over SSE"| CU
  REP(["Support rep"]) -->|"claim, reply,<br/>approve or reject"| SYS
  EXP(["Support expert"]) -->|"approve scenario drafts"| SYS
  IDP[("Identity provider")] -.->|"JWT"| CU
  IDP -.->|"JWT"| REP
  SYS -->|"prompts and tools"| MP[("Model provider<br/>Ollama or Claude")]
  SYS -->|"orders, refunds<br/>with idempotency key"| CM[("Commerce system")]
  SYS -->|"tickets, queue position"| SP[("Support platform")]
```

| Actor or system | Role | In this build |
|---|---|---|
| Customer | Chats, confirms or declines refund cards, files evidence | The static page or `curl` with a dev token |
| Support rep | Works the queue, claims cases, replies, approves held refunds, files corrections | The same page's console; `rep-sam` |
| Support expert | Approves a rep's correction before it becomes a test scenario | `expert-lee`, evals endpoints |
| Identity provider | Issues the JWTs that name the principal | `POST /dev/token` (on only with `AGENT_DEV_TOKENS=true`) |
| Model provider | Router, agent, judge and compaction calls | Ollama with `qwen3.5:4b` (default), Claude Haiku 5.5 opt in, a scripted model in tests |
| Commerce system | Owns orders, payments and refunds; enforces its own limits | [`FakeCommerce`](../src/main/java/com/agenticsystemdesign/supportagent/commerce/FakeCommerce.java) over the `commerce` schema, with injectable faults |
| Support platform | The human queue: tickets, assignment, queue position | [`JdbcSupportPlatform`](../src/main/java/com/agenticsystemdesign/supportagent/handoff/JdbcSupportPlatform.java) over `support_tickets` |

## Components and containers

The system is one Spring Boot application (web, Temporal worker and all services in one JVM), one Postgres database
with two schemas, a Temporal server, and a model runtime. Each numbered component owns one guarantee; the
[README](../README.md#guarantees-and-what-makes-each-one-hold) lists them with their tests.

```mermaid
flowchart TB
  subgraph APP["Spring Boot app (one JVM)"]
    WEB["1 Identity + controllers"]
    CMDS["TemporalCaseCommands"]
    SSE["3 SSE streams<br/>+ in-process live hub"]
    subgraph WRK["Temporal worker, queue support-cases"]
      WF["2 CaseWorkflowImpl<br/>11 confirm, 13 ownership"]
      LOOP["6 AgentLoop<br/>ToolGate, ProgressGuard"]
      ACTS["CaseActivitiesImpl"]
    end
    RT["4 Router"]
    CTX["5 ContextAssembler<br/>BlockWindow, Compactor"]
    GW["7 ModelGateway<br/>BudgetLedger"]
    PS["8 HybridPolicySearch<br/>PolicyIndexer"]
    EMB["bge-small embedder"]
    RS["9, 12 ResolutionService"]
    JG["10 ModelPolicyJudge"]
    HO["13 Support platform fake"]
    CMF["Commerce fake"]
    EV["14 Trace + suite"]
  end
  subgraph PG["Postgres 18 + pgvector"]
    PUB[("public: cases, case_events,<br/>actions, budgets, policies, ...")]
    COM[("commerce: orders, order_lines,<br/>refunds, carrier_events")]
  end
  TMP["Temporal server"]
  OLL["Ollama, qwen3.5:4b"]
  ANT["Anthropic API, opt in"]

  WEB --> CMDS --> TMP
  WEB --> SSE
  TMP <--> WF
  WF --> LOOP --> ACTS
  ACTS --> RT & CTX & PS & RS & HO
  RT & CTX & JG --> GW
  ACTS --> GW
  RS --> JG
  RS --> CMF
  PS --> EMB
  GW --> OLL
  GW -.-> ANT
  ACTS --> PUB
  SSE --> PUB
  CMF --> COM
  RS --> PUB
  EV --> CMDS
```

| # | Component | Main classes | Why it exists |
|---|---|---|---|
| 1 | Identity and case access | [`IdentityConfig`](../src/main/java/com/agenticsystemdesign/supportagent/identity/IdentityConfig.java), [`CustomerCases`](../src/main/java/com/agenticsystemdesign/supportagent/web/CustomerCases.java) | The principal comes only from a verified token; every case query is scoped by it |
| 2 | Case workflow | [`CaseWorkflowImpl`](../src/main/java/com/agenticsystemdesign/supportagent/conversation/CaseWorkflowImpl.java) | One durable, single-threaded owner per case: messages, turns, confirmations and rep moves happen one at a time |
| 3 | Case event log and SSE | [`JdbcCaseEventLog`](../src/main/java/com/agenticsystemdesign/supportagent/cases/JdbcCaseEventLog.java), [`SseCaseStreams`](../src/main/java/com/agenticsystemdesign/supportagent/cases/SseCaseStreams.java) | Replies stream as they are written; a client that reconnects misses nothing |
| 4 | Router | [`RouteRules`](../src/main/java/com/agenticsystemdesign/supportagent/conversation/RouteRules.java), [`Router`](../src/main/java/com/agenticsystemdesign/supportagent/conversation/Router.java) | Ordinary questions take a cheaper route, and that route has no write tools |
| 5 | Context assembler and compaction | [`ContextAssembler`](../src/main/java/com/agenticsystemdesign/supportagent/conversation/ContextAssembler.java), [`BlockWindow`](../src/main/java/com/agenticsystemdesign/supportagent/conversation/BlockWindow.java), [`Compactor`](../src/main/java/com/agenticsystemdesign/supportagent/conversation/Compactor.java) | The model sees the orders, the history and live refund status, in cache-friendly order, within budget |
| 6 | Agent loop and tool gate | [`AgentLoop`](../src/main/java/com/agenticsystemdesign/supportagent/conversation/AgentLoop.java), [`ToolGate`](../src/main/java/com/agenticsystemdesign/supportagent/conversation/ToolGate.java), [`ProgressGuard`](../src/main/java/com/agenticsystemdesign/supportagent/conversation/ProgressGuard.java) | Deny by default, repair garbled calls, stop loops that go nowhere, hand off at the limits |
| 7 | Model gateway | [`ModelGateway`](../src/main/java/com/agenticsystemdesign/supportagent/gateway/ModelGateway.java), [`BudgetLedger`](../src/main/java/com/agenticsystemdesign/supportagent/gateway/BudgetLedger.java) | One door to the model: window check, budget reserved before sending, streaming, retries, a trace row |
| 8 | Policy store and hybrid search | [`HybridPolicySearch`](../src/main/java/com/agenticsystemdesign/supportagent/policy/HybridPolicySearch.java), [`PolicyIndexer`](../src/main/java/com/agenticsystemdesign/supportagent/policy/PolicyIndexer.java) | The passages of the policy versions that govern this purchase, found by meaning or exact code |
| 9 | Resolution service | [`ResolutionService`](../src/main/java/com/agenticsystemdesign/supportagent/resolution/ResolutionService.java), [`RefundRules`](../src/main/java/com/agenticsystemdesign/supportagent/resolution/RefundRules.java), [`RiskTiers`](../src/main/java/com/agenticsystemdesign/supportagent/resolution/RiskTiers.java) | The service owns the amount and the permission to act; the model only proposes |
| 10 | Policy judge | [`ReviewPacket`](../src/main/java/com/agenticsystemdesign/supportagent/judge/ReviewPacket.java), [`ModelPolicyJudge`](../src/main/java/com/agenticsystemdesign/supportagent/judge/ModelPolicyJudge.java) | A clean-context decision on a judgment condition, from a packet that has no field for the conversation |
| 11 | Customer confirmation | [`BindingHash`](../src/main/java/com/agenticsystemdesign/supportagent/resolution/BindingHash.java), `confirmAction` Update | Money moves only for the item and amount the customer saw and confirmed |
| 12 | Durable action execution | `CaseWorkflowImpl.execute`, `ResolutionService.submit`, [`FakeCommerce`](../src/main/java/com/agenticsystemdesign/supportagent/commerce/FakeCommerce.java) | One refund per action across crashes, retries and lost answers |
| 13 | Handoff and ownership | `repClaim` Update, [`ToolRunner`](../src/main/java/com/agenticsystemdesign/supportagent/conversation/ToolRunner.java) handoff, [`JdbcSupportPlatform`](../src/main/java/com/agenticsystemdesign/supportagent/handoff/JdbcSupportPlatform.java) | A person can take over, and then the AI neither replies nor acts |
| 14 | Trace and scenario suite | [`TraceReport`](../src/main/java/com/agenticsystemdesign/supportagent/trace/TraceReport.java), [`ScenarioGrader`](../src/main/java/com/agenticsystemdesign/supportagent/evals/ScenarioGrader.java), [`SuiteRunner`](../src/main/java/com/agenticsystemdesign/supportagent/evals/SuiteRunner.java) | Resolution and correctness measured together, in a fresh world per run |

Two rules shape the whole layout:

- **The workflow is the only writer of a case.** Controllers never append events or change actions themselves; every
  write goes through [`CaseCommands`](../src/main/java/com/agenticsystemdesign/supportagent/conversation/CaseCommands.java)
  to a Temporal Update, and the workflow's activities do the writing. Reads (case detail, SSE) go straight to Postgres.
- **The model proposes; services decide.** Tool arguments never carry the customer, the case or an amount. The
  customer and case come from the workflow; the amount comes from the order line; the policy comes from the order.

## The request path of a refund

Dana writes "the coffee maker from my latest order arrived damaged", and confirms the card she is shown. The happy
path, with the scripted or live model:

```mermaid
sequenceDiagram
  autonumber
  participant C as Customer client
  participant API as API
  participant T as Temporal
  participant WF as Case workflow
  participant A as Activities
  participant GW as Gateway and model
  participant RS as Resolution
  participant CM as Commerce
  participant LOG as Event log and SSE
  C->>API: POST /messages (client_message_id)
  API->>T: Update-with-start postCustomerMessage
  T->>WF: handler runs
  WF->>A: append customer.message
  A->>LOG: next seq under the case row lock
  WF-->>API: MessageAck(case_id, seq)
  API-->>C: 202 Accepted
  C->>API: GET /cases/id/events (SSE)
  Note over WF: main loop: a turn is due
  WF->>A: route
  A->>GW: router call, thinking off
  WF->>A: compact (nothing to fold yet)
  WF->>A: agentStep 1
  A->>GW: context and tools, thinking on
  A->>LOG: tool.request search_policy
  WF->>A: runTool search_policy
  WF->>A: agentStep 2, then runTool check_refund
  A->>RS: checkRefund(order, item, reason)
  RS-->>A: ELIGIBLE, 49.99, check id
  WF->>A: agentStep 3, then runTool issue_refund
  A->>RS: requestIssue(check id)
  A->>LOG: action.updated AWAITING_CONFIRMATION with binding hash
  LOG-->>C: the card
  WF->>A: agentStep 4, a reply
  GW-->>LOG: text deltas (no id)
  A->>LOG: agent.message
  C->>API: POST confirm(binding_hash)
  API->>T: Update confirmAction
  WF->>A: confirm
  A->>RS: hash check, risk, monthly exposure
  RS-->>WF: SUBMITTING
  Note over WF: execution runs in its own workflow thread
  WF->>A: submit
  A->>CM: refund, idempotency key = action id
  CM-->>A: operation SUCCEEDED
  A->>LOG: action.updated SUCCEEDED
  WF->>A: a new turn with the status note
  A->>LOG: agent.message "your refund went through"
  LOG-->>C: committed events, in seq order
```

What each hop guarantees:

1. **POST to 202.** The message is saved (with `msg/<client_message_id>` as its dedupe key) before the Update returns,
   so a 202 means the message is in the log. A retried POST gets the same seq back and queues nothing.
2. **Workflow to turn.** One turn runs at a time; messages that arrive meanwhile wait for the next one.
3. **Route.** A refund already in progress forces the strong route without asking the router.
4. **Agent steps.** Each step's output is saved before the loop moves on; a retried step returns the saved output.
5. **Tools.** Each call is checked by `ToolGate` against the tools offered on this step, for this owner.
6. **Check and card.** The amount is the order line's refundable balance, the policy is the one the order's purchase
   date selects, and the card carries a hash of exactly what would move.
7. **Confirm.** Only the `confirmAction` Update, with the matching hash, can move an action to SUBMITTING; risk and
   the monthly ledger are decided under a per-customer lock.
8. **Submit.** The action id is the idempotency key; commerce keeps it unique.
9. **Report.** The agent learns the outcome from a harness note and the live status block, never from memory.

## Data model

All tables are created by [`V1__schema.sql`](../src/main/resources/db/migration/V1__schema.sql), with additions in
[`V13__resolution.sql`](../src/main/resources/db/migration/V13__resolution.sql),
[`V16__evals.sql`](../src/main/resources/db/migration/V16__evals.sql) and
[`V17__review_fixes.sql`](../src/main/resources/db/migration/V17__review_fixes.sql). The support side and the policy store are in
the `public` schema; the fake commerce system has its own `commerce` schema, which the support side only reads and
asks (through [`CommerceClient`](../src/main/java/com/agenticsystemdesign/supportagent/commerce/CommerceClient.java)).

### Support side

```mermaid
erDiagram
  cases ||--o{ case_events : "log"
  cases ||--o{ actions : "checks and refunds"
  actions ||--o{ action_transitions : "audit"
  cases ||--o{ evidence : "filed"
  cases ||--o{ support_tickets : "queue"
  cases ||--o{ scenario_drafts : "corrections"
  actions |o--o| judge_reviews : "judge_review_id"
  cases ||--o| budgets : "budget_key = case_id"
  budgets ||--o{ budget_reservations : "one per call in flight"
  actions }o--o| refund_exposure : "customer_id, exposure_period"
  cases ||--o{ model_calls : "case_id"
  cases ||--o{ tool_calls : "case_id"

  cases {
    text case_id PK
    text customer_id "UK with first_client_message_id"
    text first_client_message_id
    text owner "AI, QUEUED, REP"
    text rep_id "set iff owner is REP"
    bigint last_seq "seq allocator"
    text status "OPEN, RESOLVED, CLOSED"
  }
  case_events {
    text case_id PK
    bigint seq PK
    text type
    text author
    text visibility "CUSTOMER or INTERNAL"
    text dedupe_key "UK with case_id"
    jsonb payload
  }
  actions {
    text action_id PK
    text case_id FK
    text customer_id
    text order_id
    text item_id
    text decision
    numeric amount_usd
    text policy_id
    int policy_version
    text risk "LOW or HIGH"
    text status "12 statuses"
    text binding_hash
    text idempotency_key UK
    text operation_id
    timestamptz expires_at
    timestamptz sent_at
    text exposure_period
  }
  action_transitions {
    text action_id FK
    text from_status
    text to_status
    text actor
    text note
  }
  refund_exposure {
    text customer_id PK
    text period PK "YYYY-MM"
    numeric used_usd
    numeric limit_usd
  }
  budgets {
    text budget_key PK
    numeric limit_usd
    numeric reserved_usd "sum of reservations"
    numeric spent_usd
  }
  budget_reservations {
    text budget_key PK
    text call_key PK "purpose/case/turn/step"
    numeric usd
  }
  evidence {
    text evidence_id PK
    text case_id FK
    text customer_id
    text order_id
    text item_id
    text text "1 to 1000 chars"
  }
  judge_reviews {
    text review_id PK
    text action_id
    text packet "exact text that was hashed"
    text packet_hash
    text verdict
    jsonb cited
  }
  support_tickets {
    text ticket_id PK
    text case_id FK
    text status "QUEUED, ASSIGNED, RELEASED"
    text rep_id
  }
  scenario_drafts {
    text draft_id PK
    text case_id FK
    jsonb scenario
    text status "DRAFT, APPROVED, REJECTED"
    text decided_by
  }
  model_calls {
    bigserial id PK
    text budget_key
    text purpose
    int input_tokens
    numeric cost_usd
  }
  tool_calls {
    bigserial id PK
    text tool
    text status
  }
```

### Policy store and commerce

```mermaid
erDiagram
  policies ||--o{ policy_passages : "derived"
  commerce_customers ||--o{ commerce_orders : "places"
  commerce_orders ||--o{ commerce_order_lines : "lines"
  commerce_orders ||--o{ commerce_carrier_events : "tracking"
  commerce_order_lines ||--o{ commerce_refunds : "refunded by"

  policies {
    text policy_id PK
    int version PK
    text_array categories
    text_array regions
    text promo_code
    date effective_from
    date effective_to
    jsonb rule
    text body
  }
  policy_passages {
    text passage_id PK "policy/vN/ordinal"
    text policy_id FK
    int version FK
    int ordinal
    tsvector tsv "generated, english"
    vector embedding "384 dims, HNSW"
  }
  commerce_customers {
    text customer_id PK
    text region
  }
  commerce_orders {
    text order_id PK
    text customer_id FK
    text region
    timestamptz placed_at
    timestamptz delivered_at
    text promo_code
  }
  commerce_order_lines {
    text order_id PK
    text item_id PK
    text category
    text listing_description
    numeric paid_usd
    numeric refunded_usd "never above paid_usd"
  }
  commerce_refunds {
    text operation_id PK
    text idempotency_key UK
    text order_id FK
    text item_id FK
    numeric amount_usd
    text status "PENDING, SUCCEEDED, FAILED"
  }
  commerce_carrier_events {
    text order_id FK
    timestamptz at
    text code
    text note
  }
```

The `commerce_` prefix in the diagram stands for the `commerce.` schema. Links drawn without a foreign key
(`budgets`, `budget_reservations`, `refund_exposure`, `model_calls`, `tool_calls`, `judge_reviews`, `actions` to `policies` and to commerce)
are logical: matching ids, no constraint.

### Constraints that carry guarantees

| Constraint | Guarantee it carries | Deep dive |
|---|---|---|
| `cases unique (customer_id, first_client_message_id)` | A retried first message finds the case it created instead of opening a second | [case workflow](deep-dives/case-workflow.md) |
| `cases check ((owner = 'REP') = (rep_id is not null))` | The owner projection can't say REP without a rep, or name a rep without REP | [case workflow](deep-dives/case-workflow.md) |
| `cases.last_seq`, taken with `UPDATE ... RETURNING` | Seqs of one case commit in seq order | [streaming](deep-dives/event-log-and-streaming.md) |
| `case_events primary key (case_id, seq)`, `unique (case_id, dedupe_key)` | One event per seq; a retried append returns the first event | [streaming](deep-dives/event-log-and-streaming.md) |
| `budgets check (reserved_usd + spent_usd <= limit_usd)` | An overspent budget is unrepresentable; with the conditional UPDATE, no call is sent past the cap | [agent loop](deep-dives/agent-loop-and-routing.md#the-model-gateway) |
| `budget_reservations primary key (budget_key, call_key)` | One reservation per model call: a call retried after its worker died reuses its reservation instead of leaking one | [agent loop](deep-dives/agent-loop-and-routing.md#the-model-gateway) |
| `actions check (decision <> 'ELIGIBLE' or amount_usd is not null)` | An eligible check always has its amount | [refund lifecycle](deep-dives/refund-lifecycle.md) |
| `one_open_refund_per_item`: partial unique index on `actions (order_id, item_id)` where status is AWAITING_CONFIRMATION, AWAITING_REP_APPROVAL, SUBMITTING, PENDING or REVIEW | At most one refund in flight (or of unknown outcome) per item, across every case | [refund lifecycle](deep-dives/refund-lifecycle.md) |
| `actions.idempotency_key unique` | One submission key per action | [refund lifecycle](deep-dives/refund-lifecycle.md#idempotent-submission) |
| `refund_exposure check (used_usd <= limit_usd)` | A customer's month can't be overspent without a rep, whichever chat asks | [refund lifecycle](deep-dives/refund-lifecycle.md#the-monthly-exposure-ledger) |
| `one_open_ticket_per_case`: partial unique index on `support_tickets (case_id)` where status is QUEUED or ASSIGNED | A second handoff finds the first ticket | [agent loop](deep-dives/agent-loop-and-routing.md#the-handoff) |
| `policies primary key (policy_id, version)`; versions only inserted | Policies are append-only; a change is a new version | [policy search](deep-dives/policy-search-and-judge.md) |
| `policy_passages foreign key (policy_id, version)`, `unique (policy_id, version, ordinal)` | The index can only describe published versions; a racing indexer inserts nothing twice | [policy search](deep-dives/policy-search-and-judge.md) |
| `commerce.order_lines check (refunded_usd <= paid_usd)` | Commerce's own invariant: no line refunded above what was paid, whoever asks | [refund lifecycle](deep-dives/refund-lifecycle.md#commerces-own-invariant) |
| `commerce.refunds.idempotency_key unique` | A resubmission with the same key can't create a second refund | [refund lifecycle](deep-dives/refund-lifecycle.md#idempotent-submission) |
| `scenario_drafts` status moves only from DRAFT (`where status = 'DRAFT'`) | An expert's decision is made once | [evals sandbox](deep-dives/evals-sandbox.md) |

`cases.status` exists in the schema, but no code in this build moves a case to RESOLVED or CLOSED (only the seeded
past case is CLOSED). See [known limits](deep-dives/case-workflow.md#known-limits-and-the-production-gap).

## API surface

JSON bodies and responses are snake_case
([`HttpJson`](../src/main/java/com/agenticsystemdesign/supportagent/web/HttpJson.java)). Every endpoint but the static
page and `/dev/token` needs `Authorization: Bearer <jwt>`. Errors are RFC 9457 problem details
([`ApiErrors`](../src/main/java/com/agenticsystemdesign/supportagent/web/ApiErrors.java)): 400 for a malformed field,
404 for a case or item the principal can't see (the same for someone else's case and a case that doesn't exist),
409 for a command the workflow refused (a stale binding hash, a rep who doesn't own the case).

### Customer (role CUSTOMER)

| Method and path | Body | Response | Notes |
|---|---|---|---|
| `POST /messages` | `case_id?`, `client_message_id`, `text` (max 4,000) | 202, `{case_id, seq}` | No `case_id`: opens a case (Update-with-start). A `customer_id` in the body is ignored |
| `GET /cases` | | the customer's 20 newest cases | |
| `GET /cases/{caseId}` | | `{case, events}` | CUSTOMER-visible events only |
| `GET /cases/{caseId}/events` | header `Last-Event-ID` or `?after=` | `text/event-stream` | Replays after the id, then live; ends at token expiry or after 30 minutes |
| `POST /cases/{caseId}/evidence` | `evidence_id?`, `order_id`, `item_id`, `text` (max 1,000) | 202, `{case_id, seq}` | The order line must be the customer's; the stored id is `<caseId>/<evidence_id or generated>` |
| `POST /cases/{caseId}/actions/{actionId}/confirm` | `binding_hash` | `{action_id, status, detail}` | SUBMITTING, or AWAITING_REP_APPROVAL |
| `POST /cases/{caseId}/actions/{actionId}/decline` | `binding_hash?` | `{action_id, status, detail}` | DECLINED; no hash needed |

### Rep console (role REP)

| Method and path | Notes |
|---|---|
| `GET /rep/queue` | Open tickets (QUEUED and ASSIGNED), oldest first |
| `GET /rep/cases/{caseId}` | All events (internal included), live actions, ticket status |
| `GET /rep/cases/{caseId}/events` | SSE with INTERNAL events too (tool calls, results, compaction, turn ends) |
| `POST /rep/cases/{caseId}/claim` | `repClaim` Update; the AI stops at its next step boundary |
| `POST /rep/cases/{caseId}/messages` | `client_message_id`, `text`; only the owning rep (202) |
| `POST /rep/cases/{caseId}/release` | Hands the case back to the AI; only the owning rep |
| `POST /rep/cases/{caseId}/actions/{actionId}/approve` | Optional `note`; AWAITING_REP_APPROVAL to SUBMITTING |
| `POST /rep/cases/{caseId}/actions/{actionId}/reject` | Optional `note`; to REJECTED |
| `GET /rep/cases/{caseId}/trace` | Model and tool calls with totals ([`TraceEndpoints`](../src/main/java/com/agenticsystemdesign/supportagent/trace/TraceEndpoints.java)) |
| `GET /rep/traces/top?limit=` | Cases by input tokens (limit clamped to 1-100) |
| `POST /rep/cases/{caseId}/corrections` | `expected_refunds`, `handoff`, `held_for_rep`, `note`: a draft scenario (201) |

### Evals (role REP or EXPERT)

| Method and path | Notes |
|---|---|
| `GET /evals/drafts` | Every draft, newest first |
| `POST /evals/drafts/{draftId}/approve`, `/reject` | EXPERT only (checked in [`EvalsController`](../src/main/java/com/agenticsystemdesign/supportagent/evals/EvalsController.java)); only a DRAFT changes |
| `POST /evals/runs` | `{trials}` (1-5); 202, or 409 while a run is in progress |
| `GET /evals/runs/latest` | Status, reports per split, tuning failures, skipped scenarios, cost, output folder |

### Dev and demo (only with `agent.identity.dev-tokens=true`)

| Method and path | Role | Notes |
|---|---|---|
| `POST /dev/token` | none | `{subject, role}`; the subject must exist (a commerce customer, or listed in `agent.people`) |
| `POST /demo/faults` | REP | `lose_responses`, `crash_after_commit`, `pending_seconds`, `endpoint` (`dedupe` or `legacy`) |
| `DELETE /demo/faults` | REP | Clears every fault |

The static page (`GET /`, `/index.html`) is public; it reads SSE with `fetch` so it can send the bearer token.

### SSE event types

Each committed event is sent with `id: <seq>`, `event: <type>` and `data:` the
[`EventView`](../src/main/java/com/agenticsystemdesign/supportagent/cases/EventView.java) (`seq`, `type`, `author`,
`payload`, `created_at`). Payload fields are listed in
[`EventType`](../src/main/java/com/agenticsystemdesign/supportagent/cases/EventType.java).

| Event | Visibility | Written by | Payload |
|---|---|---|---|
| `customer.message` | CUSTOMER | workflow (customer Update) | `text`, `client_message_id` |
| `agent.message` | CUSTOMER | agent step | `text`, `turn`, `route` |
| `rep.message` | CUSTOMER | workflow (rep Update) | `text`, `rep_id` |
| `system.notice` | CUSTOMER | harness | `code` (QUEUED, REP_JOINED, REP_LEFT), `text` |
| `evidence.filed` | CUSTOMER | workflow | `evidence_id`, `order_id`, `item_id`, `text` |
| `action.updated` | CUSTOMER | Resolution transitions | `action_id`, `status`, `order_id`, `item_id`, `item_name`, `amount_usd`, `binding_hash`, `detail` |
| `owner.changed` | CUSTOMER | harness | `owner`, `rep_id` |
| `tool.request` | INTERNAL | agent step | `turn`, `step`, `call_id`, `tool`, `arguments`, `text` |
| `tool.result` | INTERNAL | harness | `turn`, `step`, `call_id`, `tool`, `status`, `content`, `case_changed`, `owner_after` |
| `context.compacted` | INTERNAL | harness | `through_seq`, `record` |
| `turn.ended` | INTERNAL | harness | `turn`, `outcome`, `steps`, `route` |
| `delta` | both, no id | gateway stream | `turn`, `text` |
| `delta.reset` | both, no id | gateway retry, or a step that turned out to call tools | `turn` |

A comment line (`: keep-alive`) is sent after 15 seconds without a signal, and the first frame sets `retry: 1000`.

## Cross-cutting concerns

### Identity and roles

- **Tokens.** HS256 JWTs with issuer `larkfield-support`, `sub` = the principal id, `role` = CUSTOMER, REP or EXPERT
  ([`TokenService`](../src/main/java/com/agenticsystemdesign/supportagent/identity/TokenService.java)). The key is
  `AGENT_JWT_SECRET` (at least 32 bytes) or a random key per start. TTL 8 hours.
- **Authorization by path.** `/messages` and `/cases/**`: CUSTOMER. `/rep/**`: REP. `/evals/**`: REP or EXPERT
  (decisions on drafts: EXPERT). `/demo/**`: REP. Anything unlisted is denied.
- **Scoping by data.** Customers' case ids are looked up with `findOwned(caseId, principal)`
  ([`JdbcCaseStore`](../src/main/java/com/agenticsystemdesign/supportagent/cases/JdbcCaseStore.java)), so another
  customer's case is a 404. Tools take the customer from the workflow, not from arguments: `get_order`,
  `search_policy` with an order, and `check_refund` all refuse an order that isn't the case's customer's.
  Reps see every case.
- **Streams end with their credential.** An SSE stream closes at its token's expiry (at most 30 minutes), so a
  revoked or expired token stops reading within that bound; the client reconnects with a fresh token.

### Budgets and cost

- **Per case.** The `load` activity opens a `budgets` row keyed by the case id with `agent.case.budget-usd` ($1.00;
  on Claude the lower of that and `agent.anthropic.case-budget-usd`, $2.00). An existing row keeps its limit.
- **Per call.** Every model call (router, agent, judge, compaction) reserves its worst case (estimated input at the
  dearest input rate plus the whole reply allowance) with a conditional UPDATE before it is sent, and settles the
  real cost after ([`BudgetLedger`](../src/main/java/com/agenticsystemdesign/supportagent/gateway/BudgetLedger.java)).
  Each reservation is a `budget_reservations` row keyed by the call (purpose, case, turn, step), so a call retried
  after its worker died reuses its own reservation. A refused reservation stops the turn and hands the case to a
  person.
- **Prices.** `agent.pricing`, US dollars per million tokens. Local models carry a shadow price (Claude Haiku 5.5's
  rates); a model without a price is refused at startup
  ([`PriceTable`](../src/main/java/com/agenticsystemdesign/supportagent/gateway/PriceTable.java)).
- **Per suite run.** [`SuiteRunner`](../src/main/java/com/agenticsystemdesign/supportagent/evals/SuiteRunner.java)
  starts a scenario only while the run's spend plus one case's whole budget fits `agent.evals.budget-usd` ($3.00;
  on Claude also at most $5.00). This cap is arithmetic in the runner, not a ledger row.

### Observability

- **Trace tables.** One `model_calls` row per call attempt that reached the provider (purpose, route, provider,
  model, ok or failed, input, cached, output and reasoning tokens, cost, time to first token, latency) and one
  `tool_calls` row per tool run. No prompt or reply text.
- **Log lines.** Logger `llm.calls`: one line per call with the same counts; never the prompt.
- **Read back.** `GET /rep/cases/{id}/trace` returns calls with totals (average agent time to first token, share of
  the turn spent waiting on tools); `GET /rep/traces/top` lists the cases with the most input tokens.
- **Audit.** `action_transitions` records every action status change with its actor (`agent`, `customer`,
  `rep:<id>`, `system`); `judge_reviews` keeps each judge packet with its SHA-256.
- **Temporal UI.** Each case's workflow history (activities, Updates, timers) at http://127.0.0.1:28234.

### Failure handling

| Failure | What happens | Where |
|---|---|---|
| Worker crash mid-activity | The activity times out and Temporal retries it on a live worker; saved outputs are returned, not redone | [case workflow](deep-dives/case-workflow.md) |
| Model provider errors (429, 5xx, network) | The gateway retries 3 times with backoff; then the turn stops (MODEL_DOWN) and a person takes over | [agent loop](deep-dives/agent-loop-and-routing.md) |
| A garbled tool call | An ERROR result or a note goes back to the model; 3 in a row hand off | [agent loop](deep-dives/agent-loop-and-routing.md) |
| A lost commerce answer | Retried with the same idempotency key; on the legacy endpoint, REVIEW | [refund lifecycle](deep-dives/refund-lifecycle.md) |
| Commerce down for longer than the retries (6 attempts, about a minute) | The action goes to REVIEW (that write retried on durable timers until it lands) and the case to a person | [refund lifecycle](deep-dives/refund-lifecycle.md) |
| A judge call that fails or can't be trusted | UNDECIDED, so NEEDS_PERSON | [judge](deep-dives/policy-search-and-judge.md) |
| A compaction call that fails | Nothing changes: the old record and the full history stand | [context](deep-dives/context-and-compaction.md) |
| The database blinks during a stream | The stream ends; the client resumes from `Last-Event-ID` | [streaming](deep-dives/event-log-and-streaming.md) |
| A POST that fails or times out | The client retries with the same `client_message_id`; the dedupe key makes it safe | [case workflow](deep-dives/case-workflow.md) |

### Configuration

All settings are under `agent.*` in [`application.yaml`](../src/main/resources/application.yaml), bound to
[`AgentProperties`](../src/main/java/com/agenticsystemdesign/supportagent/AgentProperties.java).

| Key | Default | Meaning |
|---|---|---|
| `agent.model.provider` | `ollama` (`AGENT_MODEL_PROVIDER`) | `scripted`, `ollama` or `anthropic` (on Claude, a call that continues a tool loop runs without thinking) |
| `agent.model.name` | `qwen3.5:4b` (`OLLAMA_MODEL`) | The local model |
| `agent.model.context-window` | 8192 | Ollama's `num_ctx`, and the window the gateway enforces |
| `agent.model.reply-tokens` | 1024 | Output room of an agent call (thinking included) |
| `agent.routes.cheap.think` / `strong.think` | false / true | Thinking per route |
| `agent.anthropic.model` | `claude-haiku-5-5` | Opt-in model; budgeted as an 8K window too |
| `agent.response-timeout`, `connect-timeout` | 3m, 5s | Per model call |
| `agent.retry.*` | 3 attempts, 500 ms base, 8 s max | Gateway retries |
| `agent.case.budget-usd` | 1.00 (`AGENT_BUDGET_USD`) | Hard cap per case |
| `agent.case.max-steps` | 8 | Model calls per AI turn |
| `agent.case.turn-timeout` | 3m | Active time per AI turn |
| `agent.case.repair-limit` | 3 | Failed calls in a row |
| `agent.case.repeat-nudge-at` / `repeat-stop-at` | 2 / 4 | Identical calls in a turn |
| `agent.case.stalled-turns` | 3 | Turns without progress before "offer a person" |
| `agent.case.continue-as-new-after` | 40 | Turns per workflow run |
| `agent.context.compact-at` / `trim-to` | 3000 / 1500 | Block window, estimated tokens |
| `agent.context.recent-orders` / `past-cases` | 4 / 3 | Preloaded summaries |
| `agent.resolution.check-ttl` | 24h | Validity of a check and its card |
| `agent.resolution.auto-approve-max-usd` | 100.00 | Above: HIGH risk |
| `agent.resolution.max-refunds-30d` | 2 | Refunds in 30 days at which the next is HIGH |
| `agent.resolution.monthly-exposure-usd` | 100.00 | Refunds without a rep per customer per month |
| `agent.policy.candidates` / `top-k` | 20 / 4 | Per search path / returned |
| `agent.commerce.endpoint` | `dedupe` | `dedupe` or `legacy` |
| `agent.identity.*` | random key, 8h, dev tokens off | JWT key, TTL, `/dev/token` |
| `agent.people.reps` / `experts` | `rep-sam` / `expert-lee` | Who `/dev/token` may mint for |
| `agent.faults.*` | none | Lost responses, crash after commit, PENDING time |
| `agent.evals.budget-usd` | 3.00 (`AGENT_SUITE_BUDGET_USD`) | Suite cap |

The case limits reach a workflow through its `load` activity, so they are part of its history: a running workflow
keeps the limits it loaded until its next run (continue-as-new). The budget row keeps the limit it was opened with.

### Measured latency and cost

From the [README](../README.md#what-we-measured): Apple M1 Pro, 32 GB, macOS 26.5, Ollama 0.40.22 with `qwen3.5:4b`
(`num_ctx` 8192), suite run with 2 trials, 2026-12-14. Local tokens shadow-priced at Claude Haiku 5.5's rates.

| Calls | n | p50 time to first token | p50 total | Reasoning tokens (avg) | Input tokens (avg) |
|---|---|---|---|---|---|
| Router | 25 | 0.7 s | 2.5 s | 0 | 145 |
| Agent, CHEAP route (thinking off) | 6 | 9.7 s | 15.4 s | 0 | 1,603 |
| Agent, STRONG route (thinking on) | 54 | 40.7 s | 44.3 s | 417 | 2,424 |
| Judge | 1 | 4.2 s | 14.8 s | 0 | 527 |

The suite's 18 conversations cost $0.0215 shadow (about $0.0012 each). The 3-second first-token target is out of
reach for a 4B model with thinking on this laptop; that is the cost of the strong route and the reason to route.

## Deployment

### On the laptop

```mermaid
flowchart LR
  subgraph MAC["Laptop (macOS)"]
    BR["Browser or curl"]
    APP["support-agent JVM<br/>127.0.0.1:8088"]
    OLL["Ollama, native<br/>qwen3.5:4b"]
    subgraph DC["compose project asd-support-agent"]
      PG[("pgvector/pgvector:0.8.7-pg18<br/>127.0.0.1:25437")]
      TMP["temporalio/temporal:1.10.2<br/>gRPC 127.0.0.1:27234<br/>UI 127.0.0.1:28234"]
    end
  end
  BR --> APP
  APP --> PG
  APP --> TMP
  APP --> OLL
  APP -.->|"opt in"| ANT["Anthropic API"]
```

[`compose.yaml`](../compose.yaml) runs Postgres (with pgvector) and Temporal's dev server (one process, state in a
SQLite file on a named volume). Ollama runs natively so it can use the GPU. The app listens on loopback only, because
`/dev/token` mints any known identity in demo mode.

### In production

```mermaid
flowchart LR
  CL["Clients"] --> LB["Load balancer"]
  LB --> W1["API instance"] & W2["API instance"]
  W1 & W2 --> TC["Temporal cluster"]
  TC <--> WK["Worker fleet"]
  W1 & W2 & WK --> PGH[("Postgres, HA")]
  WK -->|"commit wake-ups"| PS["Pub/sub<br/>LISTEN/NOTIFY or Redis"]
  PS --> W1 & W2
  WK --> HM["Hosted models<br/>cheap and strong"]
  WK --> COMM["Commerce and payments"]
  WK --> HD["Helpdesk"]
  IDP["Identity provider"] -.-> CL
```

| Concern | Laptop | Production | The gap that matters |
|---|---|---|---|
| Workflow engine | Temporal dev server in compose | A Temporal cluster or Temporal Cloud | Availability and scale, not semantics |
| App | One JVM: web, worker, services | API instances and a worker fleet | Live fan-out across instances (below) |
| Live fan-out | In-process hub | LISTEN/NOTIFY or Redis pub/sub | A second instance wouldn't wake streams on the first |
| Identity | HS256 JWTs from `/dev/token` | The retailer's OIDC provider, short-lived tokens, revocation | Revocation is bounded only by token expiry here |
| Model | `qwen3.5:4b` on both routes; Claude Haiku 5.5 opt in | A cheap and a strong hosted model | Latency of the strong route |
| Embeddings | bge-small in the JVM | A managed embedding model | Quality on a large corpus |
| Commerce | A fake over its own schema, with faults | The retailer's order and payment systems | Real payments settle later and fail in more ways |
| Support platform | A fake queue table | The retailer's helpdesk | Assignment rules, SLAs, real wait estimates |
| Observability | `model_calls`, `tool_calls`, the trace endpoints | OpenTelemetry, dashboards, retention policy | Access control for traces with customer data |
| Secrets | Environment variables, or a random key per start | A secret manager | None structural |

## Hotspots

The places where a guarantee depends on getting concurrency, retries or ordering exactly right. Each has a deep dive
with its invariants, races and tests.

- [Case workflow](deep-dives/case-workflow.md): one Temporal workflow per case as the single writer; Updates
  interleave with the agent turn at step boundaries; ownership and the rep claim; durable execution of refunds.
- [Refund lifecycle](deep-dives/refund-lifecycle.md): the action state machine, the binding hash, risk tiers, the
  monthly exposure ledger, idempotent submission, lost answers and a crashed worker.
- [Event log and streaming](deep-dives/event-log-and-streaming.md): seq allocation under the case row lock, dedupe
  keys, subscribe-before-replay, deltas vs committed events, resume with `Last-Event-ID`.
- [Context and compaction](deep-dives/context-and-compaction.md): the prompt layout for prefix caching, live action
  status, the block window, the state record, and the cache miss a fold costs.
- [Agent loop and routing](deep-dives/agent-loop-and-routing.md): the loop step by step, the tool gate, argument
  validation, the progress guard, the limits and the harness handoff, the router, the gateway.
- [Policy search and judge](deep-dives/policy-search-and-judge.md): applicability from the order, hybrid search with
  RRF, exact codes, the judge's review packet and its validation.
- [Evals sandbox](deep-dives/evals-sandbox.md): scenarios in a fresh world, a simulated customer, grading from
  systems of record, resolution vs correctness, rep corrections that an expert approves.

## Built in more depth in

- [llm-fundamentals](../../../core-concepts/llm-fundamentals): the gateway, tokens and cost, thinking, structured output.
- [context-engineering](../../../core-concepts/context-engineering): compaction strategies, hysteresis, cache-friendly order.
- [agents-and-harnesses](../../../core-concepts/agents-and-harnesses): an agent run as a Temporal workflow, hash-bound
  approval, exactly-once publish, worker restarts.
- [rag](../../../core-concepts/rag): hybrid retrieval, reranking, a reconciled index, access scope in SQL.
- [evals](../../../core-concepts/evals): held-out splits, an LLM judge calibrated on human labels, comparisons.
- engineering-with-spring-boot:
  [real-time-updates](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/real-time-updates),
  [multi-step-processes](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/multi-step-processes),
  [key-technologies/temporal](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/temporal),
  [api-design](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/core-concepts/api-design),
  [contention](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/contention).
