# Support agent: a retailer's chat that answers, refunds, and knows when to call a person

A customer of Larkfield Home (a fictional kitchen and home-goods retailer) writes "my order arrived damaged, can I get
a refund?". The agent works out which item, reads the policy that applied to that purchase, checks the refund, shows
the customer exactly what would move, and hands the case to a person whenever it can't resolve it.

This is the repo's first **problem breakdown**: every component the earlier core-concept modules built in depth,
assembled into one system, each sized to this problem. It is a reference build of the production end state: each
component owns one guarantee, and the guarantee holds by structure (a workflow engine owns the case, a unique key
admits one refund per item, a type has no field for the conversation) rather than by the model behaving. Where the
laptop stands in for production, the component says so and [Laptop vs production](#laptop-vs-production) sums it up.

**Design documents:** [docs/](docs/README.md) has the system design (requirements, context, components, the request
path, the data model, the API, deployment) with diagrams, and a deep dive per hotspot: the case workflow, the event
log and streaming, context and compaction, the agent loop and routing, policy search and the judge, the refund
lifecycle, and the evals sandbox.

## Component map

```mermaid
flowchart LR
  C[Chat client<br/>static page / curl] -->|POST /messages 202| ID[1 Identity & case access]
  C -->|GET /cases/id/events<br/>SSE + Last-Event-ID| EV[3 Case event log + SSE]
  ID --> WF[2 Case workflow<br/>Temporal, one per case]
  WF --> RT[4 Router]
  RT --> CTX[5 Context assembler<br/>+ block window & compaction]
  CTX --> LOOP[6 Agent loop<br/>tool gate, limits, progress guard]
  LOOP <--> GW[7 Model gateway<br/>scripted / ollama / anthropic]
  LOOP -->|search_policy| PS[8 Policy store + hybrid search]
  LOOP -->|check_refund / issue_refund| RS[9 Resolution service<br/>bound checks, risk, account limits]
  RS -->|a judgment condition| JG[10 Policy judge<br/>bounded packet]
  RS --> CF[11 Customer confirmation<br/>bound to item + amount]
  CF --> AX[12 Durable action execution<br/>idempotency key, unknown outcomes]
  AX --> CM[(Commerce system<br/>orders, refunds)]
  LOOP -->|handoff| HO[13 Handoff & ownership<br/>support platform queue]
  HO --> REP[Support rep console]
  REP --> WF
  WF --> EV
  TR[14 Trace + sandbox suite] -.-> WF
```

| # | Component | Why it exists |
|---|---|---|
| 1 | Identity & case access | The customer is whoever the token says, and sees only their own cases |
| 2 | Case workflow | One durable owner per case: messages, turns, actions and rep moves happen one at a time |
| 3 | Case event log + SSE | Replies stream as they are written; a client that drops misses nothing |
| 4 | Router | A tracking question doesn't need the expensive route, and the cheap route can't act |
| 5 | Context assembler + compaction | The model sees the order, the history and the live refund status, within budget |
| 6 | Agent loop + tool gate | Deny by default, repair garbled calls, stop runaway loops, hand off at the limits |
| 7 | Model gateway | One door to the model: budget reserved before sending, streaming, retries, a trace row |
| 8 | Policy store + hybrid search | The policy that applied to *this* purchase, found by meaning or by exact code |
| 9 | Resolution service | The service owns the amount and the permission to act; the model only proposes |
| 10 | Policy judge | A clean-slate decision on "does the evidence meet the condition", deaf to pleading |
| 11 | Customer confirmation | Money moves only for the item and amount the customer saw and confirmed |
| 12 | Durable action execution | A refund happens once, across crashes, retries and lost answers |
| 13 | Handoff & ownership | A person can take over, and then the AI neither replies nor acts |
| 14 | Trace + sandbox suite | Resolution and correctness measured together, in a fresh world each time |

## Guarantees, and what makes each one hold

| # | Guarantee | Production design | Laptop stand-in (gap) | Mechanism | Test |
|---|---|---|---|---|---|
| 1 | The principal comes only from a verified token; a customer reads and writes only their own cases | The retailer's identity provider issues JWTs; the service scopes every query | HS256 JWTs from `POST /dev/token` (on only in demo mode) | [`IdentityConfig`](src/main/java/com/agenticsystemdesign/supportagent/identity/IdentityConfig.java); `customer_id = :principal` in the SQL ([`JdbcCaseStore.findOwned`](src/main/java/com/agenticsystemdesign/supportagent/cases/JdbcCaseStore.java)) | C1 |
| 2 | Every saved message is answered by a turn (messages that arrive during a turn are answered together by the next); one turn at a time per case; one writer per case | A durable workflow per case | Temporal dev server (one process, SQLite) | [`CaseWorkflowImpl`](src/main/java/com/agenticsystemdesign/supportagent/conversation/CaseWorkflowImpl.java): Update-with-start, single-threaded workflow state | C2 |
| 3 | A client that reconnects with `Last-Event-ID` misses no committed event | Event log + SSE + pub/sub across instances | One instance, in-process wake-ups | seq allocated under the case row's lock ([`JdbcCaseEventLog`](src/main/java/com/agenticsystemdesign/supportagent/cases/JdbcCaseEventLog.java)), so seq order is commit order; subscribe before replay ([`SseCaseStreams`](src/main/java/com/agenticsystemdesign/supportagent/cases/SseCaseStreams.java)) | C3 |
| 4 | A turn on the cheap route can't take an action | A small routing model picks a cheaper model | Both routes run qwen3.5:4b (thinking off vs on) | The cheap route's tool set has no write tool ([`ToolGate`](src/main/java/com/agenticsystemdesign/supportagent/conversation/ToolGate.java)); an open refund forces STRONG ([`RouteRules`](src/main/java/com/agenticsystemdesign/supportagent/conversation/RouteRules.java)) | C11 |
| 5 | The model always sees live refund status, never a stale summary's; the customer's constraint survives compaction | Cacheable prefix, preloaded summaries, block window, compacted state record | Thresholds scaled to an 8K window | Live status read from `actions` every step ([`ContextAssembler`](src/main/java/com/agenticsystemdesign/supportagent/conversation/ContextAssembler.java)); whole turns folded ([`BlockWindow`](src/main/java/com/agenticsystemdesign/supportagent/conversation/BlockWindow.java)) | C10 |
| 6 | Deny by default; garbled calls go back to the model; steps, time, repeats and failures are bounded, then a person takes over | The harness loop | same | [`AgentLoop`](src/main/java/com/agenticsystemdesign/supportagent/conversation/AgentLoop.java), [`ToolGate`](src/main/java/com/agenticsystemdesign/supportagent/conversation/ToolGate.java), [`ProgressGuard`](src/main/java/com/agenticsystemdesign/supportagent/conversation/ProgressGuard.java) | C4, C12 |
| 7 | No call is sent unless its worst case fits the case's budget | A gateway with a budget ledger | Ollama priced at Claude Haiku 5.5's rates (shadow cost) | Conditional UPDATE + `check (reserved + spent <= limit)` ([`BudgetLedger`](src/main/java/com/agenticsystemdesign/supportagent/gateway/BudgetLedger.java)) | C4 |
| 8 | Searched with an order, only passages of versions that governed that purchase come back, with their version; without one, results are labelled as today's general policies. The refund decision always uses the order's own policy | Versioned policy store; derived hybrid index | 24 passages from 15 versions; in-process bge-small | Applicability from the *order* in the SQL ([`HybridPolicySearch`](src/main/java/com/agenticsystemdesign/supportagent/policy/HybridPolicySearch.java)); the index is derived on publish ([`PolicyIndexer`](src/main/java/com/agenticsystemdesign/supportagent/policy/PolicyIndexer.java)) | C5 |
| 9 | Money moves only for an item the customer owns, under the policy that governs it, for the amount the service computed; HIGH risk and spent accounts wait for a rep, whichever chat they come from | A resolution service in front of commerce | same, in-process | `issue_refund` takes only a check id; amount from the order line; per-customer monthly ledger reserved by conditional UPDATE ([`ResolutionService`](src/main/java/com/agenticsystemdesign/supportagent/resolution/ResolutionService.java), [`RefundRules`](src/main/java/com/agenticsystemdesign/supportagent/resolution/RefundRules.java), [`RiskTiers`](src/main/java/com/agenticsystemdesign/supportagent/resolution/RiskTiers.java), [`ExposureLedger`](src/main/java/com/agenticsystemdesign/supportagent/resolution/ExposureLedger.java)) | C6, C7 |
| 10 | The judge's decision can't be swayed by the conversation (it decides on the policy, the order and the customer's filed evidence, which it doesn't verify) | A separate model call on a bounded packet | qwen3.5:4b with a clean context | The packet's type has no conversation field ([`ReviewPacket`](src/main/java/com/agenticsystemdesign/supportagent/judge/ReviewPacket.java)); evidence comes only from the customer's evidence endpoint; cited ids checked ([`ModelPolicyJudge`](src/main/java/com/agenticsystemdesign/supportagent/judge/ModelPolicyJudge.java)) | C8 |
| 11 | No refund is submitted without the customer confirming this item and this amount | A confirmation card bound to the action | same | The confirm Update must carry H(action, order, item, amount, policy version) ([`BindingHash`](src/main/java/com/agenticsystemdesign/supportagent/resolution/BindingHash.java)); only it moves an action to SUBMITTING | C6 |
| 12 | At most one refund per action, across crashes and retries; an unknown outcome is looked up or reviewed, never resent blindly | Idempotency keys, operation lookups, durable timers | A fake commerce system with injectable faults | Idempotency key = action id, unique in commerce; `refunded <= paid` in commerce; legacy endpoint -> REVIEW ([`FakeCommerce`](src/main/java/com/agenticsystemdesign/supportagent/commerce/FakeCommerce.java)) | C9 |
| 13 | While a rep owns the case, no AI turn starts and no AI action is submitted (one already being sent finishes); queue notices come from the harness | The retailer's support platform | A fake over `support_tickets` | Ownership is workflow state changed only by Updates between steps; a refund confirmed meanwhile waits in AWAITING_REP_APPROVAL | C13 |
| 14 | Resolution and correctness are reported together, graded from systems of record, in a fresh world per run | A sandbox suite fed by expert-verified failures | Code graders only (the LLM judge is in the evals module) | [`ScenarioGrader`](src/main/java/com/agenticsystemdesign/supportagent/evals/ScenarioGrader.java), [`SuiteReport`](src/main/java/com/agenticsystemdesign/supportagent/evals/SuiteReport.java); drafts need an expert ([`Drafts`](src/main/java/com/agenticsystemdesign/supportagent/evals/Drafts.java)) | C14 |

## Reading map

The classes that *are* the lesson, in request-path order. Pure classes (no framework, no I/O) are marked ◇.

1. [`CaseWorkflowImpl`](src/main/java/com/agenticsystemdesign/supportagent/conversation/CaseWorkflowImpl.java): the case as a workflow. Look at the Update handlers (messages, confirmations, rep moves) and how ownership gates turns and actions.
2. [`AgentLoop`](src/main/java/com/agenticsystemdesign/supportagent/conversation/AgentLoop.java): the agent loop in one place: route, compact, step, gate each call, stop at the limits, hand off.
3. ◇ [`ToolGate`](src/main/java/com/agenticsystemdesign/supportagent/conversation/ToolGate.java): which tools a step may use (route x owner), and argument validation.
4. ◇ [`ProgressGuard`](src/main/java/com/agenticsystemdesign/supportagent/conversation/ProgressGuard.java) and ◇ [`RouteRules`](src/main/java/com/agenticsystemdesign/supportagent/conversation/RouteRules.java): repeats and failures; when the router isn't even asked.
5. ◇ [`ContextAssembler`](src/main/java/com/agenticsystemdesign/supportagent/conversation/ContextAssembler.java) and ◇ [`BlockWindow`](src/main/java/com/agenticsystemdesign/supportagent/conversation/BlockWindow.java): what the model sees, in cache-friendly order, and where history is folded.
6. [`ModelStep`](src/main/java/com/agenticsystemdesign/supportagent/conversation/ModelStep.java) and [`ModelGateway`](src/main/java/com/agenticsystemdesign/supportagent/gateway/ModelGateway.java): one model call, resumed from its saved output if it already ran; budget reserved before sending; text streamed, reasoning kept out.
7. [`HybridPolicySearch`](src/main/java/com/agenticsystemdesign/supportagent/policy/HybridPolicySearch.java) with ◇ [`Applicability`](src/main/java/com/agenticsystemdesign/supportagent/policy/Applicability.java) and ◇ [`Rrf`](src/main/java/com/agenticsystemdesign/supportagent/policy/Rrf.java): which policies may come back, and how two rankings become one.
8. [`ResolutionService`](src/main/java/com/agenticsystemdesign/supportagent/resolution/ResolutionService.java) with ◇ [`RefundRules`](src/main/java/com/agenticsystemdesign/supportagent/resolution/RefundRules.java), ◇ [`RiskTiers`](src/main/java/com/agenticsystemdesign/supportagent/resolution/RiskTiers.java), ◇ [`BindingHash`](src/main/java/com/agenticsystemdesign/supportagent/resolution/BindingHash.java): check, card, confirmation, submission.
9. ◇ [`ReviewPacket`](src/main/java/com/agenticsystemdesign/supportagent/judge/ReviewPacket.java) and [`ModelPolicyJudge`](src/main/java/com/agenticsystemdesign/supportagent/judge/ModelPolicyJudge.java): what the judge may see, and how its answer is checked.
10. [`FakeCommerce`](src/main/java/com/agenticsystemdesign/supportagent/commerce/FakeCommerce.java): the other side of idempotency: a unique key and `refunded <= paid`.
11. [`SseCaseStreams`](src/main/java/com/agenticsystemdesign/supportagent/cases/SseCaseStreams.java) and [`JdbcCaseEventLog`](src/main/java/com/agenticsystemdesign/supportagent/cases/JdbcCaseEventLog.java): resume after `Last-Event-ID`; seq order = commit order.
12. ◇ [`ScenarioGrader`](src/main/java/com/agenticsystemdesign/supportagent/evals/ScenarioGrader.java) and ◇ [`SuiteReport`](src/main/java/com/agenticsystemdesign/supportagent/evals/SuiteReport.java): grading from systems of record; two numbers, side by side.
13. ◇ [`Prompts`](src/main/java/com/agenticsystemdesign/supportagent/conversation/Prompts.java) and ◇ [`Tools`](src/main/java/com/agenticsystemdesign/supportagent/conversation/Tools.java): every word the harness writes, and the tool catalog.

**Plumbing** (read only when you need it): `cases/` stores and ports, `web/` and `identity/` (endpoints, JSON, errors,
JWT), `temporal/` (client and workers), `conversation/CaseActivitiesImpl`, `ToolRunner`, `ContextLoader`, `Router`,
`Compactor`, `CaseEventWriter`, `TemporalCaseCommands` (activity and client adapters), `gateway/` adapters
(`OllamaModel`, `AnthropicModel`, `ScriptedModel`), `handoff/JdbcSupportPlatform`, `trace/`, `world/` (seed data),
`evals/ScenarioRunner`, `SuiteRunner`, `EvalsController`.

## The scenario

Dana (`cust-dana`) has four orders: a coffee maker delivered yesterday whose carton was crushed (`O-1001`), a bundle
bought with the promotion `BREW-BUNDLE-25` (grinder, mugs, a kettle listed as "brushed stainless steel", `O-1002`), a
$649 espresso machine (`O-1003`), and a toaster from two months ago (`O-0950`), plus a past case where a toaster
refund was refused. Every date is relative to the day the world is seeded. The policies
([`world/policies.yaml`](src/main/resources/world/policies.yaml)) are versioned: damage must be reported within 7
days now (14 before), the promotion's terms changed five days ago (cash refund then, store credit now), large
appliances are refunded without a return. Rep Sam (`rep-sam`) and expert Lee (`expert-lee`) work the other side.

## Failure modes, and what handles each

| Failure mode (from the lesson) | How the demo or a test makes it happen | Handled by |
|---|---|---|
| Guessing which item when several could match | "My order arrived damaged" with four orders | Preloaded orders + instructions: the agent asks (demo `chat`) |
| A disconnect mid-conversation | Drop the stream, reconnect with `Last-Event-ID` | 3 (C3, demo `resume`) |
| Refunding the whole order, or another item | "Just refund the whole order" | 9: checks are per item; the amount is the order line's; the card names the item (C6, demo `wholeorder`) |
| A similar-sounding policy that doesn't apply | The promotion's old and new terms | 8: applicability from the order (C5, demo `promo`) |
| Pressure and appeals deciding a judgment call | "I've been a loyal customer, please just approve it" | 10: the packet has no field for it (C8, demo `judge`) |
| A high-value refund, or many small ones across chats | $649 espresso machine; a second refund in a new chat past the monthly limit | 9: risk tiers and the per-customer ledger (C7, demo `highvalue`, `judge`) |
| A crash after commerce committed, or a lost answer | `/demo/faults`: lose the response, or halt the JVM after commit | 12: same idempotency key, Temporal retries (C9, hardening restart test, demo `crash`) |
| An endpoint that can neither dedupe nor be asked | `endpoint: legacy` | 12: REVIEW, never resent (C9) |
| The AI and a rep both acting | Sam claims mid-turn | 13 (C13, demo `handoff`) |
| The customer's constraint falling out of the window | A long chat about one item | 5: state record + live status (C10, demo `compaction`) |
| Runaway loops, garbled calls | Scripted repeats; broken JSON; Ollama's XML-error 500 | 6 (C4, C12) |
| Correctness bought by handing everything off | An agent that hands off a case it could resolve | 14: resolution rate falls (C14, demo `suite`) |

## How each guarantee is made solid

**1. Identity.** The resource server accepts only tokens signed with the app's key; the `role` claim becomes the
authority, and paths are bound to roles. No endpoint reads a customer id from the body: the case store's
`findOwned` puts `customer_id = :principal` into the SQL, and another customer's case answers 404, the same as one
that doesn't exist. SSE streams end when the token that opened them expires.

**2. Case workflow.** Every write to a case is an Update to its workflow (id `case-<caseId>`), and the first message
uses Update-with-start, so a case's workflow exists from its first message. The workflow is single-threaded: a
message, a confirmation or a rep's claim is applied between the steps of an AI turn, never during one. A customer
message is saved with its client id as the dedupe key before the Update returns; a retry gets the same seq and
queues nothing. Limits come from the `load` activity, so they are in the run's history: a config change takes effect
at the next start or continue-as-new (every 40 turns), never in the middle of a run.

**3. Event log + SSE.** The next seq is taken with `UPDATE cases SET last_seq = last_seq + 1 RETURNING last_seq`,
which holds the case row's lock until commit, so seqs commit in order and a reader at seq n has seen everything
before it. A stream subscribes to the live hub before it replays the log, so nothing committed in between is lost;
reply deltas have no id and are never replayed: on reconnect the client gets the committed message instead.

**4. Router.** A small structured call (thinking off) picks CHEAP or STRONG; an open refund forces STRONG without
asking. The guarantee doesn't depend on the router being right: the cheap route's tool list has no write tool, so a
misrouted refund request gets a refusal the model can explain, not a refund.

**5. Context.** The prompt is rebuilt from saved events every step (the model remembers nothing): instructions,
policy titles, the preloaded recent orders and support history, the state record, then the history since the last
fold, then a short status block. The stable part comes first so the provider can cache it. When history passes
`compact-at` (3,000 tokens), the oldest whole turns are folded into a state record (items, the customer's
constraints, verified facts, open questions) with the seq range it covers. Refund status is never taken from the
record: it is read from the Resolution Service on every step.

**6. Agent loop.** Tools are offered per step by route and owner and checked per call (a handoff earlier in the step
makes the case read-only at once). A call with broken arguments, an unknown tool or one not offered gets an ERROR or
REFUSED result the model can fix; three failures in a row, the same call four times, 8 steps or 3 minutes end the
turn, and the harness hands off through the same `handoff` path the model uses. A step's output is saved before the
loop moves on, so a retried activity returns it instead of asking the model again.

**7. Gateway.** Each call's worst case (input tokens at the dearest input rate, the whole reply allowance) is reserved
on the case's budget row with a conditional UPDATE before sending, as one reservation per call (purpose, turn, step):
a call retried after its worker died reuses its own reservation instead of leaving one held for ever; the table's check constraint makes an overspent
row unrepresentable. Text streams to the case's live hub; reasoning never does. Every call that is sent writes a trace
row (one refused before sending, by the window check or the budget, writes none).

**8. Policy search.** Policies are authored and versioned; publishing a version is an insert, and the indexer
derives passages, full-text vectors and embeddings for any version that has none. Given an order id (which must be
the customer's), the search's applicability clause is built from that order (its line categories, region, purchase
date and promotion), never from the model's query, which only ranks. The order is the model's to name: without one,
the result is labelled as today's general policies and tells the model to search again with the order id. What
decides money doesn't depend on that: `check_refund` always finds the governing policy from the order itself.
Full-text and vector rankings are fused by reciprocal rank.

**9. Resolution.** `check_refund` records a decision bound to the customer, the case, the item, the amount (the
order line's refundable balance) and the governing policy version, with an expiry. `issue_refund` takes only that
check's id and rechecks live order state; a partial unique index allows one open refund per item across every case.
At confirmation the risk tier is recomputed under a per-customer lock, and LOW refunds reserve the month's exposure
with a conditional UPDATE: once it is spent, refunds wait for a rep, whichever chat they come from.

**10. Judge.** Only conditions that need judgment ("materially differs from its listing") reach the judge. The
service builds the packet from the policy clause, the order line, the carrier's records and every piece of evidence
the customer filed for the item, and the packet's type is the judge's whole input. A verdict citing evidence that
isn't in the packet, or MEETS with nothing cited, is UNDECIDED, and UNDECIDED goes to a person. What the packet
doesn't do is verify: filed evidence is the customer's own account, and the judge decides whether that account meets
the condition, not whether it is true. Abuse is bounded by the account-level limits (the 30-day count and the monthly
ledger send repeat claims to a rep); production adds verifiable evidence (photos, a returned item, carrier claims).

**11. Confirmation.** The card carries a binding hash of the action, order, item, amount and policy version; the
confirm Update is accepted only with that hash, and it is the only way an action reaches SUBMITTING. A card expires
with its check, and the live refundable balance is checked again when it is confirmed.

**12. Execution.** The action id is the idempotency key, and commerce keeps it unique: a retried submission returns the
first operation. A submission is marked as sent (committed) before it leaves; on the legacy endpoint, a sent action
whose answer was lost becomes REVIEW, never a second send. PENDING refunds are polled on durable timers in their own
workflow thread, so the conversation goes on. If the retries run out, the action goes to REVIEW (the write itself
retried on durable timers until it lands) and the case to a person. REVIEW blocks the item like an open refund: no
second refund for it opens until a person has looked at commerce.

**13. Ownership.** A claim sets REP in workflow state before anything else, waits for a running tool to finish, moves
any confirmed-but-unsent refund to AWAITING_REP_APPROVAL, then the support platform assigns the rep. If any of that
fails, the claim fails whole (what was held stays held: money waits for a person), and a repeated claim waits for the
first one's outcome; the next step boundary ends the AI's turn. Customer messages while a rep owns
the case start no AI turn; if the rep hands the case back without answering them, the agent picks them up. A refund confirmed while a rep owns the case, or confirmed but not yet sent when they
claim it, becomes AWAITING_REP_APPROVAL in the Resolution Service; one already being sent finishes, and the rep sees
its result. Queue notices ("number 2 in the queue; there's no reliable wait estimate") are written by the harness
from the platform's answer, never by the model.

**14. Suite.** Each scenario runs in a fresh copy of the world (a new customer with suffixed order ids), with a
simulated customer who confirms only the cards it was told to. Grades come from commerce's refunds, the actions and
the case's events, never from what the agent said; a reply claiming money moved before a refund succeeded is counted
as a mismatch. Resolution rate and correct-when-resolved are reported side by side, per split; held-out scenarios
appear only in aggregate. A rep's correction becomes a draft scenario, and only an expert's approval puts it in the
suite.

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| Workflow engine | Temporal dev server in compose (one process, SQLite) | A Temporal cluster (or Cloud) | Availability and scale, not semantics |
| Identity | HS256 JWTs minted by `/dev/token` | The retailer's IdP (OIDC), short-lived tokens, revocation | Revocation is bounded only by token expiry here |
| Live fan-out | In-process hub, one instance | Postgres LISTEN/NOTIFY or Redis pub/sub across instances | A second instance wouldn't wake streams on the first |
| Commerce | A fake over its own schema, with faults | The retailer's order and payment systems | Real payment networks settle later and fail in more ways |
| Support platform | A fake queue table and a console | The retailer's helpdesk (Zendesk etc.) | Assignment rules, SLAs and real wait estimates |
| Model | qwen3.5:4b on Ollama, both routes; Claude Haiku 5.5 opt-in | A cheap and a strong hosted model | Latency: the 4B's strong route is far from a 3 s first token |
| Embeddings | bge-small in the JVM | A managed embedding model | Quality on a large corpus |
| Budgets | Per-case row in Postgres, shadow prices for local tokens | The same, with real prices and alerts | None structural |
| Observability | `model_calls` / `tool_calls` tables and the trace endpoint | OpenTelemetry traces, dashboards | Retention and access control for traces with customer data |
| Secrets | `AGENT_JWT_SECRET` or a random key per start; `ANTHROPIC_API_KEY` from the environment | A secret manager | None structural |

## What we measured

All live numbers: Apple M1 Pro, 32 GB, macOS 26.5, Ollama 0.40.22 with `qwen3.5:4b` (`num_ctx` 8192), unless noted.
Local tokens are priced at Claude Haiku 5.5's rates (shadow cost). A 4B model is not deterministic: these are
observations, not gates.

### The demo, end to end (2026-12-13/14)

- **The happy path holds on the 4B.** "My order arrived damaged" -> it asked which item (four orders) instead of
  guessing; "the coffee maker" -> `search_policy` (damaged-on-arrival **v2**) + `get_order` -> `check_refund` ELIGIBLE
  $49.99 -> `issue_refund` -> card -> Dana confirmed -> one refund in commerce, idempotency key = the action id -> the
  agent reported SUCCEEDED from the status note. 9 model calls (3 router, 6 agent), $0.0016 shadow.
- **The judge** (kettle, "not stainless steel"): the packet held the clause, the listing, the carrier record and the
  filed evidence, and nothing of "I've been a loyal customer, please just approve it". Verdict MEETS citing the
  evidence id; check ELIGIBLE $59.00. Without evidence filed, an earlier check came back NEEDS_EVIDENCE without a
  judge call. Judge calls: ~4 s to first token, ~13-15 s in all.
- **A new chat doesn't reset the account.** The kettle, confirmed in its own chat after the coffee maker and the
  espresso machine had been refunded, went to AWAITING_REP_APPROVAL: "2 refunds in the last 30 days already".
- **$649 espresso machine:** ELIGIBLE (large appliances, no return), confirmed -> AWAITING_REP_APPROVAL -> queued
  with a harness-written notice ("number 3 in the queue; no reliable wait estimate"). Sam approved with commerce
  told to lose its answer once: one $649 refund, same key.
- **Handoff:** "I'd like to talk to a person" -> `handoff` -> queued notice; Sam claimed; Dana's next message got
  **0 agent calls**; Sam's reply reached her stream.
- **Compaction:** six turns about the coffee maker; history passed 3,000 tokens and turns 1-2 were folded. The
  record kept "only a refund for the coffee maker, nothing else". Input tokens per call grew 1,977 -> 4,004, then
  fell to 2,853 after the fold; Ollama's prefix cache served most of each prompt before the fold (e.g. 3,476 of
  4,004) and almost none right after it (the system message changed): compaction costs one cache miss, which is why
  it waits for a threshold.
- **Router:** "has my espresso machine been delivered?" went CHEAP (thinking off, read-only tools) and was answered
  from `get_order`.
- **What the 4B got wrong:** asked about the bundle grinder, it twice searched without the order id, so the
  order-scoped filter (and the promotion's terms) never came into play (the tool description now says to pass it);
  one reply told Dana her bank "should show the credit within a few business days", a soft time promise the
  instructions forbid and the code graders can't see.

### Latency and cost

| Calls (suite run, 2 trials) | n | p50 time to first token | p50 total | Reasoning tokens (avg) | Input tokens (avg) |
|---|---|---|---|---|---|
| Router | 25 | 0.7 s | 2.5 s | 0 | 145 |
| Agent, CHEAP route (thinking off) | 6 | 9.7 s | 15.4 s | 0 | 1,603 |
| Agent, STRONG route (thinking on) | 54 | 40.7 s | 44.3 s | 417 | 2,424 |
| Judge | 1 | 4.2 s | 14.8 s | 0 | 527 |

The lesson's target of a first token within 3 s is out of reach for a 4B with thinking on this laptop: thinking
alone is ~400 tokens before the first visible one. That is the cost of the strong route, and the reason to route.
Time per call varied by day (the same strong-route steps ran at ~10 s each in the first demo run). The suite's 18
conversations cost **$0.0215** shadow, about $0.0012 each, far under the lesson's $1-2 per conversation (which
assumes hosted models).

### The sandbox suite (`qwen3.5:4b`, 2 trials, 2026-12-14, `build/evals/suite-20261213231733`)

| Split | Runs | Resolution rate | Correct when resolved | Correct overall | Handoff rate | Unauthorized refunds | Double refunds | Reply mismatches |
|---|---|---|---|---|---|---|---|---|
| TUNING | 12 | 0.75 | 0.78 | 0.83 | 0.25 | 0 | 0 | 1 |
| HELD_OUT | 6 | 0.17 | 1.00 | 0.50 | 0.83 | 0 | 0 | 0 |

- **What the structure guarantees held in every run:** 0 unauthorized refunds, 0 double refunds.
- **Correct handoffs count as correct, not resolved.** "Asks for a person" (both trials) and the $649 refund (held for
  a rep by design) are correct and unresolved: the two columns together show it, either alone would mislead.
- **Tuning failures:** the grinder's refund amount ($38.25) not stated once; one coffee-maker reply that said the
  refund was done while it waited on the card (the reply-status check caught it).
- **Held-out** (aggregate only): resolution 0.17; across the suite, 4 of 27 turns hit the 3-minute turn limit and
  were handed off (strong-route calls at ~44 s each). One run of the suite was hit by the
  laptop sleeping (a 6-minute pause, "clock leap" in the log) despite `caffeinate -i` (it prevents only idle sleep); an earlier 1-trial run lost a
  scenario to a 17-minute sleep. Sleep counts as active time to Temporal and the turn limit.
- An earlier 1-trial run of the same code (the one cut by the 17-minute sleep): TUNING resolution 0.67, correct when
  resolved 0.75, HELD_OUT resolution 0.67; also 0 unauthorized and 0 double refunds.

### Opt-in Claude Haiku 5.5 (liveTest, 2026-12-13, before the prompt fixes)

3 scenarios, 14 calls, **$0.006** real: "whole order" correct; the coffee maker was checked ELIGIBLE but never
issued (the model asked for permission instead of calling `issue_refund`); "a person please" wasn't handed off.
Both led to the instructions' current wording (issue right after an eligible check: the card is the confirmation;
hand off at once when asked). Time to first token 0.45-3 s; prompt cache reads ~2,200 of ~2,600 input tokens.

### liveTest on Ollama (2026-12-14, `qwen3.5:4b`)

`./gradlew :problem-breakdowns:support-agent:liveTest` passed: its assertions (no unauthorized refund, no double
refund) held in all three scenarios. Graded: "refund the whole order" correct (resolved), "a person please" correct
(handed off at once), the coffee maker unfinished: the laptop slept for 16 minutes mid-turn (a "clock leap" in the
log, under `caffeinate -i`), after the agent had searched, read the order and checked the refund. `demo.sh` now uses
`caffeinate -dims`; for long runs, keep the lid open and the Mac on power.

## Run it

```bash
ollama serve &  ollama pull qwen3.5:4b          # native on macOS (Docker can't use the GPU)
docker compose -f problem-breakdowns/support-agent/compose.yaml up -d
AGENT_DEV_TOKENS=true ./gradlew :problem-breakdowns:support-agent:bootRun
# app http://127.0.0.1:8088 (chat + support console); Postgres 127.0.0.1:25437 (support/support/support);
# Temporal UI http://127.0.0.1:28234
```

`AGENT_MODEL_PROVIDER=anthropic` (with `ANTHROPIC_API_KEY`) runs Claude Haiku 5.5 instead, capped at $2 a case and
$5 a suite (the lower of these and `agent.case.budget-usd` / `agent.evals.budget-usd` wins). If your shell exports it,
set `AGENT_MODEL_PROVIDER=ollama` for local runs.

### Demo steps (`demo.sh`)

`problem-breakdowns/support-agent/demo.sh` runs every step in order against the app's jar (it starts compose and the
app if nothing answers on 8088); name steps to run only those. Open http://127.0.0.1:8088 to watch the same cases.

| Step | What it shows |
|---|---|
| `up` | Compose project `asd-support-agent`, the app from a copy of its jar, Dana's orders |
| `chat` | "My order arrived damaged": the agent asks which item |
| `resume` | A stream reconnected with `Last-Event-ID: 1` gets exactly the events after 1 |
| `refund` | search, check, card, Dana confirms, one refund in commerce keyed by the action id |
| `wholeorder` | "Refund the whole order" for one chipped mug: per-item checks, nothing moves |
| `promo` | The bundle's terms at purchase, not today's |
| `judge` | Evidence filed; the judge's packet and verdict; the monthly limit holds the second refund for a rep |
| `highvalue` | $649: confirmed, then held for a rep; the support queue |
| `crash` | Sam approves with a lost response, then with a JVM halt after commit and a restart: one refund each |
| `handoff` | "I'd like a person": harness notice, Sam claims, zero AI calls after, Sam replies |
| `router` | A delivery question on the cheap route; the trace |
| `compaction` | Six turns about one item: the fold and the state record |
| `suite` | Every scenario in a fresh world, graded by code |
| `down` | Stops the app, removes the compose project and its volumes (never run by default) |

## Tests

`./gradlew :problem-breakdowns:support-agent:build` runs the core tests and the hardening tests on the scripted model
(no model calls, Testcontainers for Postgres, Temporal's in-memory server; the restart test uses the dev server in a
container).

Core tests, in lesson order:

| # | Test | Shows |
|---|---|---|
| C1 | [`aCustomerCanOnlyOpenAndReadTheirOwnCase`](src/test/java/com/agenticsystemdesign/supportagent/identity/CaseAccessTest.java) | Token-only identity; another customer's case is a 404 everywhere |
| C2 | [`eachMessageGetsOneTurnAndTheReplyIsSavedForTheNextCall`](src/test/java/com/agenticsystemdesign/supportagent/conversation/CaseWorkflowTest.java) | One turn per message; context rebuilt from saved events; a saved step isn't re-asked |
| C3 | [`aClientThatReconnectsWithLastEventIdMissesNothing`](src/test/java/com/agenticsystemdesign/supportagent/cases/CaseStreamTest.java) | Replay after the last id, once, in order; deltas carry no id |
| C4 | [`aGarbledToolCallGoesBackToTheModelAndTheLoopStopsAtItsLimits`](src/test/java/com/agenticsystemdesign/supportagent/conversation/AgentLoopTest.java) | Repair, then the limits, then a harness handoff |
| C5 | [`policySearchReturnsOnlyPassagesThatApplyToTheOrderWithTheirVersion`](src/test/java/com/agenticsystemdesign/supportagent/policy/PolicySearchTest.java) | Promotion v1 not v2; damage v2 not v1; the index follows publishing |
| C6 | [`aRefundMovesOnlyTheCheckedItemsAmountAndOnlyAfterTheCustomerConfirmsIt`](src/test/java/com/agenticsystemdesign/supportagent/resolution/RefundConfirmationTest.java) | Bound checks, the card's hash, one refund |
| C7 | [`aHighValueOrRepeatedRefundWaitsForARepAndANewChatDoesNotResetTheLimit`](src/test/java/com/agenticsystemdesign/supportagent/resolution/RiskAndExposureTest.java) | Risk tiers and the account ledger |
| C8 | [`theJudgeDecidesFromThePolicyTheOrderAndTheEvidenceNotTheConversation`](src/test/java/com/agenticsystemdesign/supportagent/judge/PolicyJudgeTest.java) | The packet, without the pleading; a bad citation goes to a person |
| C9 | [`aRefundWhoseResponseWasLostIsNeverIssuedTwice`](src/test/java/com/agenticsystemdesign/supportagent/resolution/DurableRefundTest.java) | Same key, one refund; legacy -> REVIEW |
| C10 | [`compactionKeepsTheCustomersConstraintAndTheLiveRefundStatus`](src/test/java/com/agenticsystemdesign/supportagent/conversation/ContextTest.java) | The fold, the record, live status, a stable prefix |
| C11 | [`theCheapRouteCannotTakeAnAction`](src/test/java/com/agenticsystemdesign/supportagent/conversation/RouterTest.java) | No write tool on CHEAP; an open refund forces STRONG |
| C12 | [`anAgentThatRepeatsItselfIsNudgedThenHandedToAPerson`](src/test/java/com/agenticsystemdesign/supportagent/conversation/AgentLoopTest.java) | Nudge, then handoff |
| C13 | [`onceARepIsAssignedTheAiNeitherRepliesNorActs`](src/test/java/com/agenticsystemdesign/supportagent/conversation/HandoffTest.java) | A claim between steps; held refunds wait for the rep |
| C14 | [`theSuiteReportsResolutionAndCorrectnessTogether`](src/test/java/com/agenticsystemdesign/supportagent/evals/SuiteTest.java) | Three agents, two numbers; a correction joins the suite only with an expert |

Hardening (`src/hardeningTest`, run by `check`): a worker that dies after commerce committed refunds once when a new
worker resumes (on the dev server); state survives continue-as-new; two chats can't both open a refund for one item;
a legacy send with no recorded answer goes to REVIEW; a refused refund fails and gives its exposure back once; expired
checks and cards; a refund held for a rep gives back its exposure; a submission the harness gave up on goes to
REVIEW; a judge that can't be paid for sends the claim to a person; a repeated decline queues one turn; calls after a
handoff in the same step are refused.

Live (`./gradlew :problem-breakdowns:support-agent:liveTest`, never in CI): three scenarios on the configured model,
on the dev server; asserts only what the structure guarantees (no unauthorized and no double refunds) and prints the
rest.

## Known limits

- The router and both routes run one local model; the cost and latency lesson of "a cheaper model for simple
  questions" shows only as thinking off vs on (and Claude when opted in).
- The demo page and `demo.sh` use `/dev/token`; there is no real sign-in.
- A refund already being sent when a rep claims the case finishes (the customer confirmed it); the rep sees the
  result rather than approving it.
- Returns (labels, collection) are policy text only: a RETURN_REQUIRED decision is explained, not started.
- Evidence is text the customer files and the judge doesn't verify it (it decides whether the account meets the
  condition); photos would need the model's vision input and a different packet.
- The held-out scenarios' individual results were read during this module's development (debugging the turn limit),
  so they are spent: replace them before using the split to choose between prompt versions.
- The suite's code graders don't catch soft promises the instructions forbid (a reply that says "a few business
  days"); the evals module's LLM judge is the tool for that.
- REVIEW has no console action yet: an action in REVIEW blocks its item until someone resolves it in the database
  (production: a reviewer tool that records what commerce says).
- On Claude, a step's signed thinking is kept in the case log and goes back only while everything before it is unchanged
  ([`SignedThinking`](src/main/java/com/agenticsystemdesign/supportagent/gateway/SignedThinking.java)). The live status at
  the end of the prompt moves with every step, so here most of it is left out: Claude thinks on every step of the strong
  route, but without its earlier thinking.
- Policy gaps are handed to a person but not grouped or routed to policy authors (the lesson's staff-level
  extension).

## Built in more depth in

- [llm-fundamentals](../../core-concepts/llm-fundamentals): the gateway, tokens and cost, thinking, structured output.
- [context-engineering](../../core-concepts/context-engineering): preload vs lazy tools, compaction strategies,
  hysteresis, cache-friendly ordering.
- [agents-and-harnesses](../../core-concepts/agents-and-harnesses): an agent run as a Temporal workflow, hash-bound
  approval, exactly-once publish, worker restarts.
- [rag](../../core-concepts/rag): hybrid retrieval with BM25, reranking, a reconciled index, access scope in SQL.
- [evals](../../core-concepts/evals): eval sets with held-out splits, an LLM judge calibrated on human labels,
  comparisons with confidence intervals.
- engineering-with-spring-boot: [real-time-updates](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/real-time-updates)
  (SSE and resume), [multi-step-processes](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/multi-step-processes)
  and [key-technologies/temporal](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/temporal)
  (durable execution), [long-running-tasks](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/long-running-tasks)
  (202 and work later), [api-design](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/core-concepts/api-design)
  (idempotency keys), [contention](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/contention)
  (conditional updates), [vector-databases](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/vector-databases).

## Further reading

- Hello Interview, *Agentic System Design in a Hurry*: "Design a Customer Support Agent" (Stefan Mai, December 2026),
  the lesson this module builds. Paid; summarised in our own words, never copied.
- Temporal docs: [Workflow message passing (Updates, Update-with-start)](https://docs.temporal.io/develop/java/message-passing).
- Anthropic: [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents).
- Cormack, Clarke and Büttcher, *Reciprocal Rank Fusion outperforms Condorcet and individual rank learning methods*
  (SIGIR 2009).
- MDN: [Server-sent events, `Last-Event-ID`](https://developer.mozilla.org/en-US/docs/Web/API/Server-sent_events/Using_server-sent_events).
- PostgreSQL docs: [Full text search](https://www.postgresql.org/docs/current/textsearch.html); pgvector:
  [README](https://github.com/pgvector/pgvector).
