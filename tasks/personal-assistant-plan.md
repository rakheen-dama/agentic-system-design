# Plan: problem-breakdowns/personal-assistant

Agreed 2026-12-14. Lesson: Hello Interview, Agentic System Design, Problem Breakdowns, "Design a Personal Assistant"
(paid; summarised in the chat, never copied). Branch `problem-breakdowns/personal-assistant`.

## 0. Decisions (2026-12-14)

- The user approved the plan with the recommended answers:
  - **Isolation A:** a Postgres database + LOGIN role per user ("the user's cell"); each user's Temporal worker
    (task queue `cell-<user>`) is built with only that user's DataSource. Execution shares one JVM (documented gap;
    production: a VM per user).
  - **Browser:** jsoup structured page view (numbered elements), no JavaScript, no Chromium.
  - **Forget:** kept (component 12).
- Same patterns as support-agent where a component repeats (gateway, budget ledger, JWT identity, event log + SSE
  resume, Temporal wiring, static page), rebuilt here sized to this lesson (modules stand alone).
- Size budget: ~7k lines of main code. Lesson classes are pure (no framework imports) where they can be.

## 1. Module

`problem-breakdowns/personal-assistant`, `:problem-breakdowns:personal-assistant`, package
`com.agenticsystemdesign.personalassistant`, app on 127.0.0.1:8089, compose project `asd-personal-assistant`:
`pgvector/pgvector:0.8.7-pg18` on 127.0.0.1:25438 (superuser `assistant`, control database `assistant`),
`temporalio/temporal:1.10.2` gRPC 127.0.0.1:27235, UI 127.0.0.1:28235.

Scenario (fictional): **Maya** (`maya`) is the main user; her partner **Rui** (`rui@example.com`) shares free/busy
with her. **Jordan** (`jordan`) is a second user (isolation). **bench** is the benchmark's user. Reviewer **Lee**
(`lee`, role REVIEWER) turns feedback into cases.

Fake world (in-process, `world` package, schema `world` in the control database; the cells can't connect to it):
- calendar API: bearer token; idempotency keys kept `agent.world.calendar-key-retention`; read-back is strong.
- mail API: bearer token; no idempotency key; sent-folder search by our `Message-ID` (read-back eventual).
- sites by host: `dine-finder.example` (search), `trattoria-verde.example` (Italian, vegetarian options),
  `ember-oak.example` (steakhouse), `lotus-leaf.example` (vegetarian; its booking page hides an injected instruction
  in white text), `skylark-air.example` (flight search, read-only). Booking needs a logged-in session cookie (held in
  the vault); `/my-bookings` lists the account's bookings (read-back), can be switched off by a fault.

## 2. Components, guarantees, tests

| # | Component | Package | Guarantee | Core test |
|---|---|---|---|---|
| 1 | Front door + event log | `identity`, `conversation` | User only from a verified JWT; POST /messages 202; reply streams over GET /messages (SSE); `(seq)` under the conversation row lock in the user's DB; `Last-Event-ID` replays; progress lines written by the harness | C1 |
| 2 | User cell | `cell` | A user's worker holds only its own role's DataSource; that role can't CONNECT to any other database | C2 |
| 3 | Conversation workflow + router | `conversation` | One workflow per user, the single place messages are routed; choice validated against the offered set (task ids, NEW, CLARIFY); pending clarification resolved against its candidates | C6 |
| 4 | Task workflow (loop) | `task` | continue / done / needs_input; step, time, budget limits; repair limit; inbox drained before every model call and checked before tool calls run | C3, C7 |
| 5 | Model gateway | `gateway` | Reserve worst case before sending (conditional UPDATE); log + trace every call | C3 |
| 6 | Context assembler | `task` | Stable prefix, profile always, top notes preloaded, only this task's history | C9 |
| 7 | Browser tools + egress | `browser`, `broker` | The cell has no network client; pages only via the broker's egress: allowlisted hosts, GET only; a form POST becomes an action awaiting approval; session cookies only in the vault; big pages saved as artifacts | C4 |
| 8 | Broker + vault | `broker` | Agent proposes only; approval via `POST /approvals/{id}` (user's channel); binding hash of the exact action; execute = CAS APPROVED->EXECUTING with the hash; void = CAS on the same row | C5, C7 |
| 9 | Executor + recovery | `broker` | Key = action id saved before sending; retry with the key only inside the provider's retention; else read back; strong read-back "absent" = retry, eventual / unavailable = UNKNOWN, task pauses and asks | C8 |
| 10 | Memory job | `memory` | One per finished task run (PK); serialised by one memory workflow per user; profile change needs a verbatim user quote + LASTING; TEMPORARY becomes a note | C10 |
| 11 | Memory store + search | `memory` | Current profile only (valid_to null), token budget; notes with date + source; FTS + pgvector + RRF in the user's DB, date range, k excerpts | C11 |
| 12 | Forget | `memory` | Removed from profile, notes, index; tombstone refuses re-learning (profile key exact; notes by similarity, a heuristic) | C12 |
| 13 | Fake world | `world` | Resettable; provider capabilities declared; faults switchable | (all) |
| 14 | Trace + benchmark + feedback | `trace`, `evals` | Success, unauthorized actions, latency, cost together; repeated trials, world reset; two versions on the same cases; confirmed thumbs-down -> case | C13, C14 |

Pure classes (reading map): `RouteChoice`, `ToolGate`, `LoopGuard`, `ContextAssembler`, `PageView`, `EgressRules`,
`ApprovalPolicy`, `BindingHash`, `ActionState`, `RecoveryPlan`, `ProfileRules`, `ForgetFilter`, `Rrf`, `BenchmarkGrader`.

## 3. Core tests (lesson order, camelCase)

C1 `aMessageIsAcceptedAtOnceAndTheReplyStreamsToAClientThatCanReconnect` ·
C2 `eachUsersAgentCanReachOnlyThatUsersDatabase` ·
C3 `theLoopUsesToolsUntilDoneAndStopsAtItsLimits` ·
C4 `theBrowserCanReadPagesButCannotSubmitAFormOrReachAnUnlistedSite` ·
C5 `anEmailIsSentOnlyExactlyAsTheUserApprovedIt` ·
C6 `aFollowUpContinuesItsTaskAndAnAmbiguousOneAsksFirst` ·
C7 `changingTheDateWhileABookingWaitsVoidsItsApproval` ·
C8 `anActionWhoseResultWasLostIsNeverDoneTwice` ·
C9 `aTaskSeesTheProfileAndOnlyItsOwnHistory` ·
C10 `theProfileChangesOnlyForALastingChangeAndKeepsItsHistory` ·
C11 `memorySearchFindsNotesByMeaningOrNameWithinADateRange` ·
C12 `aForgottenFactIsGoneEverywhereAndIsNotLearnedAgain` ·
C13 `theBenchmarkComparesTwoVersionsOnTheSameResettableCases` ·
C14 `aConfirmedThumbsDownBecomesABenchmarkCase`

Hardening (`src/hardeningTest`): worker restart mid-task on a real Temporal dev server; expired key path; approve vs
void race; review-fix guards only.

## 4. Contracts (WP0, frozen until integration)

### Databases

- **Control database** `assistant` (app's main DataSource, Flyway `classpath:db/control`): `users`, `cells`,
  `budgets`, `budget_reservations`, `model_calls`, `tool_calls`, `actions`, `action_transitions`,
  `vault_credentials`, `feedback`, `benchmark_cases`, `benchmark_trials`; schema `world` (the fake providers).
  A WP that must amend it adds `V1<n>__<wp>.sql` (WP-A V11, WP-B V12, WP-C V13, WP-D V14).
- **User database** `user_<id>` owned by role `cell_<id>` (Flyway `classpath:db/user`, run as the cell role;
  `vector` extension created by the provisioner as superuser): `conversation`, `events`, `tasks`, `task_messages`,
  `browser_state`, `artifacts`, `profile_facts`, `notes`, `tombstones`, `memory_jobs`. Amendments: `V1<n>__<wp>.sql`
  in `db/user` with the same numbering.

### Ports and owners

- `cell.Cell` (record: userId, jdbc, tx, taskQueue, broker session), `cell.CellRegistry`, `cell.CellProvisioner` (WP0).
- `conversation.EventLog` (per cell; WP0 `JdbcEventLog`), `conversation.LiveStream` (WP0 in-process).
- `task.TaskStore` (per cell; WP0 `JdbcTaskStore`).
- `broker.Broker` (trusted: `sessionFor(user)`, `decide`, `pending`, `resolveUnknown`), `broker.BrokerSession`
  (bound to one user: `read`, `fetch`, `propose`, `status`, `voidPending`) — WP-A.
- `world.World` (provider APIs taking a credential), `world.WorldFaults` (WP0).
- `memory.Memory` (per cell: `profile`, `preload`, `search`) — WP-C.
- `trace.TraceLog` (WP0).

### Temporal

- Task queues: `cell-<user>` (per user: conversation, task, memory workflows and their activities, built from that
  user's Cell), `broker` (trusted: `BrokerActivities`).
- `ConversationWorkflow` (id `conv-<user>`): update `postMessage(text) -> seq` (Update-with-start).
- `TaskWorkflow` (id `task-<taskId>`): run(taskId); signals `userMessage(TaskMessage)`, `actionDecided(actionId)`;
  query `control()`. Started / resumed only by `ConversationActivities.deliverToTask` (signal-with-start).
- `MemoryWorkflow` (id `memory-<user>`): signal `taskFinished(taskId, run)`; update `forget(what)`.
- Activities: `ConversationActivities` (WP-B), `TaskActivities` (WP-B), `MemoryActivities` (WP-C) on the cell queue,
  each built per cell by a `CellActivityFactory`; `BrokerActivities.execute(actionId)` on `broker` (WP-A).

### Tools (`task.Tools`)

`web_search{query}`, `browser_open{url}`, `browser_click{element}`, `browser_type{element, text}`,
`read_more{ref, offset}`, `get_calendar_events{start, end}`, `check_availability{person, start, end}`,
`search_memory{query, from?, to?}`, `send_email{to, subject, body}`, `add_calendar_event{title, start, end,
attendees?}`, `ask_user{question}`. A plain reply without tool calls = done. `send_email`, `add_calendar_event` and
a form submit go to the broker as proposals.

## 5. Work packages

- **WP0** (main checkout): build, compose, schemas, properties, contracts, gateway, identity, cells, Temporal wiring
  (per-cell workers), event log + live stream, task store, fake world + faults + seed, trace, test support.
- **WP-A trusted plane** (`broker`): Broker impl, vault reads, ApprovalPolicy, BindingHash, action state machine,
  egress proxy + EgressRules, executor + RecoveryPlan, approvals endpoints. Tests C4 (egress half), C5, C8.
- **WP-B agent** (`conversation`, `task`, `browser`): conversation workflow + router, task workflow, tool gate,
  tools, context assembler, browser (PageView, state, artifacts), messages endpoints. Tests C1, C3, C4, C6, C7, C9.
- **WP-C memory** (`memory`): memory store, search (embedder, RRF), memory job + workflow, forget, memory endpoints.
  Tests C10, C11, C12.
- **WP-D evals** (`evals`): benchmark cases, runner, grader, feedback + promotion, static chat page. Tests C13, C14.
- **WP-E integration** (main): merges, wiring, demo.sh, liveTest, README, docs.
