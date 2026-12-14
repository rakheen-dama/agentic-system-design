# Deep dive: the refund lifecycle

Components 9 (resolution service), 11 (customer confirmation) and 12 (durable action execution).
Code: [`ResolutionService`](../../src/main/java/com/agenticsystemdesign/supportagent/resolution/ResolutionService.java),
[`ActionStore`](../../src/main/java/com/agenticsystemdesign/supportagent/resolution/ActionStore.java),
[`ActionStatus`](../../src/main/java/com/agenticsystemdesign/supportagent/resolution/ActionStatus.java),
[`RefundRules`](../../src/main/java/com/agenticsystemdesign/supportagent/resolution/RefundRules.java),
[`RiskTiers`](../../src/main/java/com/agenticsystemdesign/supportagent/resolution/RiskTiers.java),
[`BindingHash`](../../src/main/java/com/agenticsystemdesign/supportagent/resolution/BindingHash.java),
[`ExposureLedger`](../../src/main/java/com/agenticsystemdesign/supportagent/resolution/ExposureLedger.java),
[`FakeCommerce`](../../src/main/java/com/agenticsystemdesign/supportagent/commerce/FakeCommerce.java),
and the workflow's `confirmAction`, `repDecide` and `execute` in
[`CaseWorkflowImpl`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/CaseWorkflowImpl.java).

## The problem

Money is the one thing the agent must never get wrong, and the model is the least trustworthy part of the system. A
4B model will name the wrong item, copy an amount from the wrong line, cite yesterday's policy, or tell the customer
"your refund has been issued" before anything happened. Customers ask for "the whole order" when one mug is chipped,
or open a second chat after the first refused them. And the path to commerce is a network call: the request can
fail before it arrives, or after commerce has refunded the item and before the answer comes back, or the worker
sending it can die in between.

So the design takes every decision about money away from the model and puts it in a service with its own state
machine, then makes each step of that machine safe to repeat.

## The design

The model can do three things: ask for a check (`check_refund{order_id, item_id, reason}`), ask for a card
(`issue_refund{refund_check_id}`), and talk. Everything else is decided by the Resolution Service from data it reads
itself, or by the customer or a rep through their own endpoints.

### The check

`checkRefund` ([`ResolutionService`](../../src/main/java/com/agenticsystemdesign/supportagent/resolution/ResolutionService.java)):

1. Reads the order from commerce and refuses one that isn't the case's customer's, or an item not on it.
2. Builds the purchase from the order line: category, the order's region, purchase date, promotion code.
3. Finds the governing policy version for the reason (`PolicyCatalog.governing`: the version whose applicability
   matches the purchase, latest `effective_from` first) and the promotion versions that govern the purchase.
4. Decides with [`RefundRules`](../../src/main/java/com/agenticsystemdesign/supportagent/resolution/RefundRules.java),
   in this order: nothing left to refund; no policy (a gap: a person); not delivered; reported too late; a fixed
   outcome (return first, a specialist, no refund); a promotion that allows store credit only; a judgment condition
   (the [policy judge](policy-search-and-judge.md#the-policy-judge)); then the amount rule (refund without a return
   up to the policy's maximum, else its `over_max`).
5. The amount is the line's refundable balance (`paid_usd - refunded_usd`), never a number from the model.
6. For an ELIGIBLE check, assesses the risk tier (below).
7. Inserts the `actions` row: customer, case, order, item, reason, decision and detail, amount, policy id and
   version, risk, judge review id, `expires_at = now + check-ttl` (24 hours). Status CHECKED if ELIGIBLE, otherwise
   INELIGIBLE (the `decision` column keeps the finer answer: RETURN_REQUIRED, NEEDS_EVIDENCE, NEEDS_PERSON).

The tool result gives the model a `refund_check_id` only for an ELIGIBLE check, with the item, amount and policy, and
for a HIGH-risk check a note that a specialist reviews it.

### The action state machine

```mermaid
stateDiagram-v2
  [*] --> CHECKED: check ELIGIBLE (agent)
  [*] --> INELIGIBLE: any other decision (agent)
  CHECKED --> AWAITING_CONFIRMATION: issue_refund (agent)
  CHECKED --> EXPIRED: issue after expiry (system)
  AWAITING_CONFIRMATION --> DECLINED: decline (customer)
  AWAITING_CONFIRMATION --> EXPIRED: expired or balance shrank (system)
  AWAITING_CONFIRMATION --> SUBMITTING: confirm, LOW, ledger fits (customer)
  AWAITING_CONFIRMATION --> AWAITING_REP_APPROVAL: confirm, HIGH or ledger full or rep owns (customer)
  SUBMITTING --> AWAITING_REP_APPROVAL: rep claimed before send (system)
  AWAITING_REP_APPROVAL --> SUBMITTING: approve (rep)
  AWAITING_REP_APPROVAL --> REJECTED: reject (rep)
  SUBMITTING --> PENDING: commerce pending (system)
  SUBMITTING --> SUCCEEDED: commerce succeeded (system)
  SUBMITTING --> FAILED: commerce refused (system)
  SUBMITTING --> REVIEW: outcome unknown (system)
  PENDING --> SUCCEEDED: settled (system)
  PENDING --> FAILED: failed (system)
  PENDING --> REVIEW: retries ran out (system)
  INELIGIBLE --> [*]
  EXPIRED --> [*]
  DECLINED --> [*]
  REJECTED --> [*]
  SUCCEEDED --> [*]
  FAILED --> [*]
  REVIEW --> [*]
```

| Transition | Actor | Trigger | Code |
|---|---|---|---|
| new to CHECKED or INELIGIBLE | `agent` | `check_refund` | `checkRefund` |
| CHECKED to AWAITING_CONFIRMATION | `agent` | `issue_refund` with a live, unexpired, ELIGIBLE check of this case and customer; sets `binding_hash` | `requestIssue` |
| CHECKED to EXPIRED | `system` | `issue_refund` after `expires_at` | `requestIssue` |
| AWAITING_CONFIRMATION to EXPIRED | `system` | Confirmed after `expires_at`, or the item has less left to refund than the card says; or swept as a stale card when the item gets a new card | `confirm`, `requestIssue` |
| AWAITING_CONFIRMATION to DECLINED | `customer` | Decline | `decline` |
| AWAITING_CONFIRMATION to SUBMITTING | `customer` | Confirm with the matching hash, LOW risk, the month's exposure reserved; sets `idempotency_key` = action id | `confirm` |
| AWAITING_CONFIRMATION to AWAITING_REP_APPROVAL | `customer` | Confirm with the matching hash, but HIGH risk, or the month's exposure is spent, or a rep owns the case | `confirm` |
| SUBMITTING to AWAITING_REP_APPROVAL | `system` | A rep claimed the case before the action was sent (`sent_at` null); exposure released | `holdForPerson` |
| AWAITING_REP_APPROVAL to SUBMITTING or REJECTED | `rep:<id>` | Approve or reject | `repDecide` |
| SUBMITTING or PENDING to PENDING, SUCCEEDED, FAILED | `system` | Commerce's answer | `submit`, `refresh`, `settle` |
| SUBMITTING to REVIEW | `system` | Legacy endpoint, outcome unknown | `submit` |
| SUBMITTING or PENDING to REVIEW | `system` | The workflow's retries ran out | `markForReview` |

Every move is a conditional UPDATE (`where action_id = :id and status = :from`) that writes an
`action_transitions` row (from, to, actor, note) in the same transaction
([`ActionStore.move`](../../src/main/java/com/agenticsystemdesign/supportagent/resolution/ActionStore.java)). A move
from a status the caller no longer sees fails, and the step is refused ("changed while it was being updated").
The card (AWAITING_CONFIRMATION) and every later status that a workflow activity produces (confirm, decline, hold,
approval, submission, review) are published as `action.updated` events, one per transition, so the customer's
stream shows the card and its progress. A check (CHECKED or INELIGIBLE) is reported to the model in the tool result
instead, and expiries are reported in the refusal the caller gets.

`ActionStatus.OPEN` (AWAITING_CONFIRMATION, AWAITING_REP_APPROVAL, SUBMITTING, PENDING, REVIEW) is the set in which
money may still move, or may have moved without our knowing (REVIEW). The partial unique index
`one_open_refund_per_item` ([`V17__review_fixes.sql`](../../src/main/resources/db/migration/V17__review_fixes.sql))
allows one action per `(order_id, item_id)` in those statuses, across every case: two chats can't both put a card for
the same item in front of the customer, and no second refund opens for an item whose last one is in REVIEW until a
person has looked at commerce. The second `issue_refund` gets "a refund for this item is already in progress".

### The binding hash

The card is what the customer confirms, so the confirmation must be bound to exactly what the card showed.
[`BindingHash.of`](../../src/main/java/com/agenticsystemdesign/supportagent/resolution/BindingHash.java) is the hex
SHA-256 of

```
action_id | order_id | item_id | amount (2 decimals) | policy_id | policy_version
```

It is computed when the card is issued, stored on the action, and sent to the client in the `action.updated` event.
The confirm endpoint requires it; `confirm` compares it in constant time with the stored one, and a mismatch moves
nothing ("the card may be out of date"). Because the hash includes the action id, a card can't be replayed against
another action; because it includes the amount and policy version, a card computed for different terms can't
confirm this one. A confirmation with the right hash is still refused when the check expired or the line's
refundable balance dropped below the card's amount (refunded elsewhere meanwhile): the card expires and the agent
must check again, under whatever policy governs now.

The workflow's `confirmAction` Update is the only path to `ResolutionService.confirm`, and `confirm` is the only
customer path to SUBMITTING. The other path is a rep's approval.

### Risk tiers

[`RiskTiers.assess`](../../src/main/java/com/agenticsystemdesign/supportagent/resolution/RiskTiers.java) is pure:

| Condition | Tier |
|---|---|
| Amount above `auto-approve-max-usd` ($100.00) | HIGH |
| `refundsLast30Days >= max-refunds-30d` (2) | HIGH |
| Otherwise | LOW |

The count (`ActionStore.refundsSince`) is the customer's actions on any case, created in the last 30 days, in
SUBMITTING, PENDING, SUCCEEDED or REVIEW (money moved or may have), excluding the action being confirmed. The tier is
assessed at the check (so the model and the rep can see it) and again at the confirmation, which is the one that
decides.

### The monthly exposure ledger

A per-chat limit is no limit: the customer opens another chat. The ledger is per customer and calendar month
(`refund_exposure (customer_id, period)`, limit `monthly-exposure-usd`, $100.00), so every chat finds the same row.

[`ExposureLedger.reserve`](../../src/main/java/com/agenticsystemdesign/supportagent/resolution/ExposureLedger.java)
inserts the month's row if it is missing, then:

```sql
update refund_exposure set used_usd = used_usd + :amt
where customer_id = :c and period = :p and used_usd + :amt <= limit_usd
```

One row updated: reserved. None: it doesn't fit, and the refund waits for a rep. The table's
`check (used_usd <= limit_usd)` makes an overspent month unrepresentable even if a future caller forgets the
condition.

| Event | Ledger | Why |
|---|---|---|
| Customer confirms, LOW risk | Reserve; `exposure_period` set on the action, in the same transaction as the move to SUBMITTING | The month counts it from the moment it may move |
| Commerce refuses (FAILED) | Release, once | No money moved |
| A rep claims before it was sent | Release, once | It now needs the rep's approval |
| PENDING, SUCCEEDED | Kept | Money moved |
| REVIEW | Kept | Money may have moved |
| A rep approves a held refund | No reservation | A person decided; it still counts toward the 30-day count |

A release runs in the same transaction as the move that causes it, and clears `exposure_period` on the action, so a
retried release finds nothing to give back.

### The customer lock

The 30-day count and the ledger must agree across concurrent confirmations: two chats confirming at once must not
both count "one earlier refund" or both take the last dollar. `confirm` runs its decision in one transaction that
first takes `pg_advisory_xact_lock(hashtext('refunds/' || customer_id))`. The lock is held until commit, so a
customer's confirmations are decided one after another, each seeing the previous one's SUBMITTING row and ledger
update.

### Idempotent submission

The action id is the idempotency key. `submit` ([`ResolutionService`](../../src/main/java/com/agenticsystemdesign/supportagent/resolution/ResolutionService.java))
on the dedupe endpoint:

1. If the action is final, return it. If it is PENDING or already has an operation id, ask commerce for that
   operation instead (`refresh`).
2. `markSent`: set `sent_at` (keeping the first value) and commit, before the request leaves.
3. `commerce.submitRefund(action id, order, item, amount)`.
4. Record what commerce answered (`settle`): PENDING, SUCCEEDED, or FAILED (releasing the exposure).

[`FakeCommerce.submitRefund`](../../src/main/java/com/agenticsystemdesign/supportagent/commerce/FakeCommerce.java), in
one transaction: a refund with this idempotency key already exists, return it; otherwise add the amount to the line's
`refunded_usd` only if it stays within `paid_usd`, insert the refund row (the key is unique), and return the
operation. Faults are applied after the commit, where they hurt: the refund happened and the caller doesn't know.

```mermaid
sequenceDiagram
  participant WF as Workflow execute
  participant RS as Resolution submit
  participant CM as Commerce
  WF->>RS: submit(A-1) attempt 1
  RS->>RS: markSent (committed)
  RS->>CM: refund, key A-1
  CM->>CM: refunded += 49.99, insert refund RF-9 (commit)
  CM--xRS: response lost
  RS--xWF: CommerceUnavailableException
  Note over WF: activity retry, 1 s later
  WF->>RS: submit(A-1) attempt 2
  RS->>CM: refund, key A-1
  CM-->>RS: existing RF-9 (nothing refunded twice)
  RS->>RS: SUBMITTING to SUCCEEDED, operation RF-9
  RS-->>WF: SUCCEEDED
```

If two submissions with the same key race inside commerce, the second hits the unique key, its transaction (and its
`refunded_usd` change) rolls back, and it reports a refusal; `submit` then looks the key up and records the first
operation.

### The legacy endpoint and REVIEW

`agent.commerce.endpoint: legacy` models a refund API that can neither deduplicate a retry nor answer "what happened
to key X". There a retry is a second refund, so the rule is: send at most once, and when the outcome is unknown, a
person finds out.

1. `markSentOnce`: `update actions set sent_at = now where ... and status = 'SUBMITTING' and sent_at is null`. Only
   the first caller gets a row. A later caller (a retry after a crash, a timeout) learns the action may already
   have been sent: REVIEW, nothing resent.
2. The response is lost: REVIEW.
3. Commerce refuses: FAILED.

REVIEW is final for the agent, keeps its exposure reservation, counts toward the 30-day count, and blocks the item
(it is in the open set): the refund may have happened.

### Lost answers

| Where it was lost | Dedupe endpoint | Legacy endpoint |
|---|---|---|
| Before commerce committed | The retry sends with the same key; commerce refunds once | REVIEW (a person checks; nothing was refunded) |
| After commerce committed | The retry gets the first operation back | REVIEW (a person checks; it was refunded) |
| The worker died before recording the answer | A new worker's retry gets the first operation | REVIEW (`sent_at` is set, no operation id) |
| Commerce refused (nothing left to refund) | FAILED, exposure released | FAILED, exposure released |
| Commerce down past the retries (6 attempts, about a minute) | REVIEW (the write retried on durable timers until it lands), harness handoff | the same |

### PENDING and durable timers

Commerce may accept a refund that settles later (`agent.faults.pending-for` makes the fake do so). The workflow's
execution thread polls with `Workflow.sleep` from 2 seconds doubling to 5 minutes, then `refresh` asks commerce for
the operation. A timer is held by the Temporal server, so no worker thread waits and a restart doesn't lose it. See
[case workflow](case-workflow.md#the-execution-thread).

### Holds for a rep

A refund waits in AWAITING_REP_APPROVAL when the confirmation finds it HIGH risk, when the month's exposure doesn't
fit, or when a rep owns the case (at confirmation, or because the rep claimed it before it was sent). Reaching
AWAITING_REP_APPROVAL from a confirmation hands the case to the queue (a harness handoff "needs a specialist's
approval") and tells the customer it waits for a specialist, without promising a time. The rep's approval queues
execution even while the rep owns the case (`approvedByRep`); a rejection tells the customer nothing was sent. While
no rep owns the case, any rep may decide; once one does, only that rep.

### A crashed worker

The hardening test
[`aWorkerThatDiesAfterCommerceCommittedRefundsOnceWhenANewWorkerResumes`](../../src/hardeningTest/java/com/agenticsystemdesign/supportagent/conversation/WorkerRestartHardeningTest.java)
runs on Temporal's dev server in a container:

```mermaid
sequenceDiagram
  participant T as Temporal server
  participant W1 as Worker 1
  participant CM as Commerce
  participant W2 as Worker 2
  T->>W1: submit(A-1) attempt 1
  W1->>W1: markSent
  W1->>CM: refund, key A-1
  CM->>CM: commit refund RF-9
  Note over W1: hook kills the worker (shutdownNow): no answer is recorded
  Note over T: action stays SUBMITTING, 1 refund in commerce
  Note over T: start-to-close timeout (30 s) expires
  T->>W2: replay the case workflow from its history
  T->>W2: submit(A-1) attempt 2
  W2->>CM: refund, key A-1
  CM-->>W2: existing RF-9
  W2->>W2: SUBMITTING to SUCCEEDED
  Note over CM: one refund, idempotency_key = A-1
```

The demo's `crash` step does the same with a real JVM halt (`Runtime.halt(137)` after commit), then restarts the app.

### Commerce's own invariant

The support side's guarantees all sit in front of commerce, and commerce doesn't rely on them. `commerce.order_lines`
has `check (refunded_usd <= paid_usd)`, and the refund UPDATE carries the same condition, so no sequence of requests,
from this service or any other channel, refunds a line above what was paid. `commerce.refunds.idempotency_key` is
unique. These are the last line, the one a real payment system keeps whatever its callers do.

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| The amount comes from the order, never the model | `checkRefund` takes the line's refundable balance; tool schemas have no amount field |
| A check id works only on its own case and customer | `ActionStore.findScoped`: `action_id`, `case_id` and `customer_id` in the SQL |
| A check decides under the policy that governed the purchase | `PolicyCatalog.governing` with the purchase built from the order line |
| Nothing moves without the customer's confirmation of this item and amount | Binding hash checked in `confirm`; only `confirmAction` calls it |
| A stale card can't move money | Expiry and live refundable balance rechecked at issue and at confirm |
| One refund in flight (or of unknown outcome) per item, across chats | Partial unique index `one_open_refund_per_item`, REVIEW included |
| HIGH-risk refunds and spent months wait for a person | `RiskTiers` and `ExposureLedger` decided at confirmation under the customer lock |
| A new chat doesn't reset the limits | Count and ledger keyed by customer, not case |
| At most one refund per action | Idempotency key = action id, unique in commerce; `markSent` before sending |
| An unknown outcome on a non-deduplicating endpoint is never resent | `markSentOnce`; REVIEW |
| Reservations are released once, only when no money moved | Release in the same transaction as the move to FAILED or the hold; `exposure_period` cleared |
| Every status change has an actor | `action_transitions` row in the move's transaction |
| No line refunded above what was paid | `commerce.order_lines` check and conditional UPDATE |

## Races and failure cases

| Scenario | What happens | What guarantees it |
|---|---|---|
| Two chats issue cards for one item | The second is refused, its check stays CHECKED | `one_open_refund_per_item` |
| An abandoned card blocks the item | The next `issue_refund` for the item expires it first | `staleCards` sweep in `requestIssue` |
| Two chats confirm refunds for one customer at once | Decided one at a time; the second sees the first in the count and the ledger | Advisory lock per customer; conditional ledger UPDATE |
| The customer confirms twice (a retried Update) | The second returns the current status | `confirm` answers a matching hash on a confirmed action; the workflow's `knownStatus` |
| A confirmation with an old card's hash | Refused, nothing moved | Hash includes action, amount and policy version |
| Confirmed after 24 hours | Card EXPIRED, the agent checks again | `expires_at` |
| Refunded through another channel before confirmation | Card EXPIRED ("the item has less left to refund") | Live balance at confirm |
| Refunded through another channel after confirmation | Commerce refuses: FAILED, exposure released | Commerce's conditional UPDATE |
| Lost response after commit (dedupe) | The retry gets the first operation | Idempotency key |
| Lost response after commit (legacy) | REVIEW | `markSentOnce`, no resend |
| Worker died after commit | The new worker's retry gets the first operation | Idempotency key; activity timeout and retry |
| A rep claims while a confirmed refund waits to be sent | AWAITING_REP_APPROVAL, exposure released | `holdForPerson` (only SUBMITTING with `sent_at` null) |
| A rep claims while the refund is being sent | It finishes; the rep sees the result | `holdForPerson` leaves a sent action alone |
| Commerce down for minutes | REVIEW, a person takes over | `money` retry policy, then the workflow's `markForReview`, retried on durable timers |
| The database is down when the action should go to REVIEW | The workflow keeps retrying the write on timers; no other refund of the case is sent meanwhile | `markForReview` loop with `executing` set |
| A new refund for an item whose last one is in REVIEW | Refused | REVIEW in `one_open_refund_per_item` |
| A race inside commerce on one key | The loser rolls back; the service records the winner | Unique key; `findByKey` |

## Tests that prove it

| Test | Shows |
|---|---|
| C6 [`aRefundMovesOnlyTheCheckedItemsAmountAndOnlyAfterTheCustomerConfirmsIt`](../../src/test/java/com/agenticsystemdesign/supportagent/resolution/RefundConfirmationTest.java) | Amount and policy version from the order; a check id useless elsewhere; the card's hash; a wrong hash moves nothing; one refund; the audit trail; an ineligible check can't be issued |
| C7 [`aHighValueOrRepeatedRefundWaitsForARepAndANewChatDoesNotResetTheLimit`](../../src/test/java/com/agenticsystemdesign/supportagent/resolution/RiskAndExposureTest.java) | $649 held; rep approval skips the ledger; the third refund in 30 days held in a new chat; the monthly ledger holds a LOW refund |
| C9 [`aRefundWhoseResponseWasLostIsNeverIssuedTwice`](../../src/test/java/com/agenticsystemdesign/supportagent/resolution/DurableRefundTest.java) | Lost response: the retry returns the first operation; legacy: REVIEW, and again REVIEW |
| C13 [`onceARepIsAssignedTheAiNeitherRepliesNorActs`](../../src/test/java/com/agenticsystemdesign/supportagent/conversation/HandoffTest.java) | A confirmation while a rep owns the case waits for the rep's approval |
| [`ResolutionHardeningTest`](../../src/hardeningTest/java/com/agenticsystemdesign/supportagent/resolution/ResolutionHardeningTest.java) | Two chats can't both open a refund for one item; legacy send with no recorded answer goes to REVIEW; a refused refund fails and releases once; a held refund releases and moves only on approval; expired cards and checks; a submission given up on goes to REVIEW and keeps its reservation; `RefundRules` outcomes the world doesn't reach |
| [`WorkerRestartHardeningTest`](../../src/hardeningTest/java/com/agenticsystemdesign/supportagent/conversation/WorkerRestartHardeningTest.java) | A worker dies after commerce committed; one refund |
| [`aRefundConfirmedDuringATurnAndHeldByAClaimIsSentOnceTheRepApproves`](../../src/hardeningTest/java/com/agenticsystemdesign/supportagent/conversation/ConversationHardeningTest.java) | A confirmed refund held by a rep's claim is sent once the rep approves |

## Known limits and the production gap

- **REVIEW has no console action.** It ends the agent's involvement and hands the case to a person, but no endpoint
  resolves a REVIEW action, and it blocks its item until someone resolves it in the database. Production needs a
  reviewer tool that records what commerce says (SUCCEEDED or FAILED, releasing the exposure for a FAILED one).
- **A rep's approval skips the monthly ledger** by design (a person decided); it counts toward the 30-day count.
- **The 30-day count uses the check's creation time**, not the refund's.
- **Returns are text only.** RETURN_REQUIRED is explained to the customer; no label or collection is started.
- **Laptop stand-in:** a fake commerce system in-process, settling instantly unless told to stay PENDING. Real
  payment networks settle later, reverse, and fail in more ways; a real integration also needs reconciliation of
  REVIEW actions against commerce's records.
- **One currency, one refund per item at a time.** Partial refunds of a line are possible in commerce (the balance
  is tracked), but the agent always checks the whole refundable balance.

Built in more depth in [agents-and-harnesses](../../../../core-concepts/agents-and-harnesses) (hash-bound approval,
exactly-once publish by key and compare-and-set) and engineering-with-spring-boot's
[api-design](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/core-concepts/api-design)
(idempotency keys) and
[contention](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/contention)
(conditional updates).
