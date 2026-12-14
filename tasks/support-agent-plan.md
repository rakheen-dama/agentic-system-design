# Plan: problem-breakdowns/support-agent

Agreed 2026-12-13. Lesson: Hello Interview, Agentic System Design, Problem Breakdowns, "Design a Customer Support
Agent" (paid; summarised in the chat, never copied). Branch `problem-breakdowns/support-agent`.

## 0. Decisions (2026-12-13)

- The user approved the plan as presented; the three open questions took the recommended answers:
  - **Demo UI:** one plain static page served by the app (`src/main/resources/static/index.html`, vanilla JS, no
    build): customer chat on the left, rep console on the right. SSE is read with `fetch` (EventSource can't send
    an `Authorization` header) and resumes with `Last-Event-ID`.
  - **Router:** kept. Its guarantee is the tool-set split: the cheap route has no write tools.
  - **Judge:** `qwen3.5:4b` with a clean context (no model swap mid-conversation).
- **Temporal** owns each case: one workflow per case (`case-<caseId>`), Update-with-start for messages
  (`WorkflowIdConflictPolicy.USE_EXISTING`), continue-as-new after `agent.case.continue-as-new-after` turns.
- First full assembly of the repo; adds the gap the evals module found: **customer confirmation bound to the item
  and amount** before money moves.

## 1. Module

`problem-breakdowns/support-agent`, `:problem-breakdowns:support-agent`, package
`com.agenticsystemdesign.supportagent`, app on 127.0.0.1:8088, compose project `asd-support-agent`:
`pgvector/pgvector:0.8.7-pg18` on 127.0.0.1:25437, `temporalio/temporal:1.10.2` gRPC 127.0.0.1:27234, UI
127.0.0.1:28234.

Scenario: **Larkfield Home**, a kitchen and home-goods retailer (fictional). Customer **Dana** (`cust-dana`) has:

| Order | Placed / delivered | Lines |
|---|---|---|
| `O-1001` | today-3 / today-1 | `I-1001-1` Brewline 12-cup coffee maker, small-appliance, $49.99. Carrier: "delivered, carton crushed" |
| `O-1002` | today-20 / today-15, promo `BREW-BUNDLE-25` | `I-1002-1` Ridge burr grinder $38.25 (list $51.00); `I-1002-2` ceramic mug set $24.00; `I-1002-3` Aurora kettle "brushed stainless-steel body" $59.00 |
| `O-1003` | today-8 / today-5 | `I-1003-1` Vela Pro espresso machine, $649.00 |
| `O-0950` | today-70 / today-66 | `I-0950-1` two-slice toaster $35.00 (outside every window) |

A past closed case (today-2) holds a refund check for the toaster: INELIGIBLE (outside the 30-day window).
Rep **Sam** (`rep-sam`), expert **Lee** (`expert-lee`).

## 2. Components, guarantees, tests

| # | Component | Package | Guarantee | Core test |
|---|---|---|---|---|
| 1 | Identity & case access | `identity`, `cases` | Principal only from a verified JWT; every case read/write scoped by `customer_id = :principal` | C1 |
| 2 | Case workflow | `conversation` | Each saved message gets one turn; one turn at a time per case; the workflow is the only writer of case events | C2 |
| 3 | Case event log + SSE | `cases` | `(case_id, seq)` allocated under the case row lock, so commit order = seq order; `Last-Event-ID` replays everything after it; deltas are ephemeral | C3 |
| 4 | Router | `conversation` | The cheap route's tool set has no write tools | C11 |
| 5 | Context assembler + compaction | `conversation` | Stable prefix first; preloaded order + past-case summaries; block window (grow to `compact-at`, trim to `trim-to`), tool pairs kept together; state record with seq pointers; **live action status read from `actions`, never from a summary** | C10 |
| 6 | Agent loop + tool gate | `conversation` | Deny-by-default; argument validation, repair limit; step/time/spend limits; repeat nudge then handoff; no-progress nudge | C4, C12 |
| 7 | Model gateway | `gateway` | Reserve worst case on the case's budget row (conditional UPDATE) before sending; streaming deltas; every call logged and traced | C4 |
| 8 | Policy store + hybrid search | `policy` | Policies human-authored, append-only versions; passages + tsvector + embeddings derived on publish; applicability (category, region, effective at purchase date, promo code) from the **order**, never the model's query; RRF of FTS + pgvector; results carry policy id + version | C5 |
| 9 | Resolution service | `resolution`, `commerce` | Check bound to customer, case, order, item, amount (from order data), policy version, expiry; `issue_refund` takes only a check id; risk tier from type, amount, 30-day history; monthly exposure ledger reserved by conditional UPDATE (survives new chats); commerce keeps `refunded_amount <= paid_amount` | C6, C7 |
| 10 | Policy judge | `judge` | Input is a `ReviewPacket` (clause + version, condition, order facts, carrier records, customer-filed evidence): no conversation field; cited evidence ids validated; failure = rep | C8 |
| 11 | Customer confirmation | `resolution` | An action reaches SUBMITTING only through the confirm Update whose binding hash = H(action, order, item, amount, policy version) | C6 |
| 12 | Durable action execution | `resolution`, `commerce` | Idempotency key = action id, unique in commerce; retries return the same operation; PENDING polled on durable timers; unknown outcome on an endpoint without dedupe = REVIEW, never resent; result queues a turn (or goes to the rep) | C9 |
| 13 | Handoff & ownership | `handoff` | While a rep owns the case no AI turn starts and no AI action is submitted (workflow state, single-threaded); queue status notices are written by the harness | C13 |
| 14 | Trace + scenario suite | `trace`, `evals` | Resolution rate and correct-resolution rate together; unauthorized and double refunds; reply-status agreement; world reset per scenario; held-out split; rep correction -> expert-approved scenario | C14 |

Pure classes (the reading map): `ToolGate`, `ProgressGuard`, `ContextAssembler`, `BlockWindow`, `RouteRules`,
`Applicability`, `Rrf`, `RefundRules`, `RiskTiers`, `BindingHash`, `ReviewPacket`, `ScenarioGrader`.

## 3. Core tests (lesson order, camelCase)

C1 `aCustomerCanOnlyOpenAndReadTheirOwnCase` ·
C2 `eachMessageGetsOneTurnAndTheReplyIsSavedForTheNextCall` ·
C3 `aClientThatReconnectsWithLastEventIdMissesNothing` ·
C4 `aGarbledToolCallGoesBackToTheModelAndTheLoopStopsAtItsLimits` ·
C5 `policySearchReturnsOnlyPassagesThatApplyToTheOrderWithTheirVersion` ·
C6 `aRefundMovesOnlyTheCheckedItemsAmountAndOnlyAfterTheCustomerConfirmsIt` ·
C7 `aHighValueOrRepeatedRefundWaitsForARepAndANewChatDoesNotResetTheLimit` ·
C8 `theJudgeDecidesFromThePolicyTheOrderAndTheEvidenceNotTheConversation` ·
C9 `aRefundWhoseResponseWasLostIsNeverIssuedTwice` ·
C10 `compactionKeepsTheCustomersConstraintAndTheLiveRefundStatus` ·
C11 `theCheapRouteCannotTakeAnAction` ·
C12 `anAgentThatRepeatsItselfIsNudgedThenHandedToAPerson` ·
C13 `onceARepIsAssignedTheAiNeitherRepliesNorActs` ·
C14 `theSuiteReportsResolutionAndCorrectnessTogether`

Hardening (`src/hardeningTest`): the worker-crash restart on a real Temporal dev server (Testcontainers), plus
regression guards for review fixes only.

## 4. Contracts (WP0, frozen until WP6)

- **Schema** `V1__schema.sql`: support side (`cases`, `case_events`, `budgets`, `actions`, `action_transitions`,
  `refund_exposure`, `evidence`, `judge_reviews`, `support_tickets`, `model_calls`, `tool_calls`), policy side
  (`policies`, `policy_passages`), `commerce` schema (`orders`, `order_lines`, `refunds`, `carrier_events`).
  A WP that must amend it adds its own `V1<n>__<wp>.sql` (WP1 V11, WP2 V12, WP3 V13, WP4 V14, WP5 V15).
- **Ports** (plain interfaces, one owner each): `CaseStore`, `CaseEventLog`, `LiveStream` (WP1); `CommerceClient`
  (WP3); `Resolution` (WP3); `PolicySearch`, `PolicyJudge` (WP4); `SupportPlatform` (WP5); `TraceLog` (WP5).
- **Temporal:** `CaseWorkflow` (updates: postCustomerMessage, confirmAction, repClaim, repReply, repRelease,
  repDecide; query: control) and `CaseActivities` (one interface; `CaseActivitiesImpl` delegates to the ports, WP2).
- **Gateway** `ModelGateway.complete(ModelRequest, DeltaSink)`, adapters scripted / ollama (streaming NDJSON) /
  anthropic (streaming), budgets by `budget_key` (the case id, or a suite run id).
- **Tools** (`conversation.Tools`): `search_policy{query, order_id?}`, `get_order{order_id}`,
  `check_refund{order_id, item_id, reason}`, `issue_refund{refund_check_id}`, `handoff{reason, summary}`.
  Reason enum: `DAMAGED_ON_ARRIVAL, NOT_AS_DESCRIBED, DEFECTIVE, CHANGED_MIND, NEVER_ARRIVED`.

## 5. Work packages

Revised in WP0 (2026-12-13): the store-type ports are implemented in WP0, so the parallel packages hold only lesson
logic and never stub each other's stores.

- **WP0** (main checkout): build, compose, schema, properties, contracts, gateway (scripted / ollama streaming /
  anthropic streaming, budget ledger), Temporal wiring, world seed, test support, and the store-type ports:
  `JdbcCaseStore`, `JdbcCaseEventLog` (seq under the case row lock), `InProcessLiveStream`, `JdbcEvidenceStore`,
  `JdbcSupportPlatform`, `FakeCommerce` + `CommerceFaults`, `JdbcPolicyCatalog`, `JdbcTraceLog`.
- **WP-A resolution + judge** (9, 10, 11, 12 service side): `Resolution` impl, `RefundRules`, `RiskTiers`,
  `BindingHash`, exposure ledger, `ReviewPackets` + `PolicyJudge` impl. Tests C6, C7, C8, C9 at the service level.
- **WP-B policy search** (8): indexer (level-triggered: every policy version without passages gets them), passage
  split, bge-small embeddings, hybrid SQL + `Rrf`, `PolicySearch` impl. Test C5.
- **WP-C conversation** (2, 4, 5, 6, 13 workflow side): `CaseWorkflowImpl`, `CaseActivitiesImpl`, `TemporalCaseCommands`,
  `ToolGate`, `ProgressGuard`, `ContextAssembler`, `BlockWindow`, compaction, `RouteRules` + router. Test-only fakes
  for `Resolution` and `PolicySearch` (deleted at integration). Tests C2, C4, C10, C11, C12, C13.
- **WP-D web** (1, 3, rep side of 13, trace): security (JWT resource server, dev tokens), customer endpoints,
  `CaseStreams` (SSE + Last-Event-ID), rep endpoints, trace endpoints, demo fault endpoint. Test-only fake
  `CaseCommands` (deleted at integration). Tests C1, C3.
- **WP6** (main checkout) integration: wiring, scenario suite (C14), static page, demo, live runs, docs. Owns contracts.

## 6. Model plan

`qwen3.5:4b`, `num_ctx` 8192. Cheap route: thinking off, read-only tools. Strong route: thinking on, all tools.
Router, judge, compaction: same model, clean context, structured output, thinking off. Max 8 steps per turn, 3
repairs, repeat nudge at 2 identical calls, stop (handoff) at 4. Case budget $1.00 (shadow priced at Claude Haiku
5.5 rates). Opt-in Anthropic: `claude-haiku-5-5` on both routes, cap $2.00 per case, $5.00 per suite run.

## 7. Demo script

1. Dana: "My order arrived damaged. Can I get a refund?" -> streamed follow-up: which item?
2. Drop the stream, reconnect with `Last-Event-ID`: catch-up.
3. "The coffee maker" -> `search_policy` (damaged-on-arrival v2) -> `check_refund` $49.99, no return ->
   `issue_refund` -> confirmation card -> Dana confirms -> commerce op id -> agent reports.
4. "Refund the whole order" -> per-item checks; the card shows exactly what would move.
5. Promo grinder: exact `BREW-BUNDLE-25` terms at purchase (v1), not today's (v2).
6. Kettle "not as described": evidence filed; judge packet shown (no pleading); verdict.
7. Espresso machine $649 -> rep approval. Small refunds across new chats hit the monthly limit.
8. Lost response after commerce commit -> retried with the same key -> one refund. Legacy endpoint -> REVIEW.
   (Hardening/demo: JVM halt after commit, restart, one refund.)
9. "I want a person" -> harness notice -> Sam claims -> AI paused; scripted AI action refused; Sam replies.
10. Long conversation: compaction keeps "only the coffee maker" + live status; token growth per turn.
11. Tracking question -> cheap route; runaway search loop -> nudge -> handoff.
12. Scenario suite: resolution x correctness, unauthorized/double refunds, reply-status agreement, held-out,
    a rep correction promoted.
