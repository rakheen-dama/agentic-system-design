# Deep dive: action recovery

Component 9 (executor + recovery). An approved action must happen at most once, exactly as approved, and must never
be reported done unless it was, even when the provider did the work and its reply never came back. The executor saves
the idempotency key before the first send, and when it finds an action still EXECUTING it decides what to do from what
the provider can promise: resend with a key the provider still holds, read back, or stop and ask the user. An attempt
token admits one recoverer at a time. Code:
[`BrokerExecutor`](../../src/main/java/com/agenticsystemdesign/personalassistant/broker/BrokerExecutor.java),
[`RecoveryPlan`](../../src/main/java/com/agenticsystemdesign/personalassistant/broker/RecoveryPlan.java),
[`ActionStore`](../../src/main/java/com/agenticsystemdesign/personalassistant/broker/ActionStore.java) (`claim`,
`claimRecovery`, `endAttempt`, `settle`, `resolve`),
[`ActionKind`](../../src/main/java/com/agenticsystemdesign/personalassistant/broker/ActionKind.java),
[`Broker.resolveUnknown`](../../src/main/java/com/agenticsystemdesign/personalassistant/broker/Broker.java),
[`UserDecisions`](../../src/main/java/com/agenticsystemdesign/personalassistant/broker/UserDecisions.java), the task's
`settle` and `followUp` in
[`TaskWorkflowImpl`](../../src/main/java/com/agenticsystemdesign/personalassistant/task/TaskWorkflowImpl.java), and the
fake providers in [`World`](../../src/main/java/com/agenticsystemdesign/personalassistant/world/World.java),
[`Sites`](../../src/main/java/com/agenticsystemdesign/personalassistant/world/Sites.java) and
[`WorldFaults`](../../src/main/java/com/agenticsystemdesign/personalassistant/world/WorldFaults.java). How an action
gets approved is in [permission broker and browser](permission-broker-and-browser.md).

## The problem

The executor sends an approved email. The mail provider stores and delivers it, and then the reply times out, or the
worker dies before writing the result down. From the executor's side, three different worlds look the same:

| What really happened | A blind resend | Giving up ("failed") |
|---|---|---|
| The request never arrived | correct | safe, but the approved action never happens |
| It arrived and was done | **a second email** | wrong: the user is told it failed, and it went out |
| It was done, but doesn't show yet | **a second email** | the same |

A send can't be taken back, so "at most once" is the property to protect, and "done" must only be said when it's
known. The answer depends on the provider. A calendar API that honours an idempotency key makes a resend safe. A mail
API without one doesn't, but its sent folder can be searched, eventually. A restaurant's booking form has neither a
key nor anything but a "my bookings" page that may itself be down. And when nothing can tell, the only one who can
is the user, whose answer must not make things worse.

## The design

### The idempotency key, saved before the first send

`ActionStore.insert` generates `idempotency_key` (a UUID, `not null unique` in
[`V1__control.sql`](../../src/main/resources/db/control/V1__control.sql)) when the action is *proposed*, in the same
transaction as the row. Every attempt of every executor reads the same key, and no crash between "make a key" and
"send" can lose it. Each kind uses it differently:

- **Calendar:** sent as the idempotency key. `World.createEvent` returns the event already created with that key if it
  is younger than `agent.world.calendar-key-retention` (24 h), and stores the key with a new event.
- **Mail:** sent as the Message-ID header. The mail API has no key: every send is a new message (the fake appends a
  per-send suffix), but the sent folder can be searched by the header the sender chose
  (`World.sentWithMessageId`).
- **Form:** the site takes no key. The read-back matches the booking's party, day and time instead.

`claim` sets `first_sent_at = coalesce(first_sent_at, :now)` *before* the provider call, so it is never later than
the moment the provider first saw the key. `first_sent_at + retention` is therefore a conservative end of the key's
window.

### What each provider can promise

[`RecoveryPlan.of`](../../src/main/java/com/agenticsystemdesign/personalassistant/broker/RecoveryPlan.java) turns each
kind into `Capabilities(keyRetention, readBack)`, matching what the fake providers do:

| Kind | Key | Read-back | Strength | When it can't answer |
|---|---|---|---|---|
| `CREATE_EVENT` | kept 24 h | `findEvents(title, start)` | STRONG: shows every completed write | the calendar call fails |
| `SEND_EMAIL` | none | sent folder by Message-ID | EVENTUAL: may lag (`WorldFaults.sentFolderLag`) | the mail call fails |
| `WEB_FORM` | none | `GET https://<host>/my-bookings` with the user's session, a line ending `: <party> guests on <day> at <time>` | STRONG | the page isn't 200 (`bookingsPageDown` answers 503), or the form has no day, time and party |

Each read-back runs in the trusted plane with the user's credential from the vault (`BrokerExecutor.readBack`,
`myBookings`); any provider error becomes UNAVAILABLE.

### RecoveryPlan

```mermaid
flowchart TD
  A["Action found EXECUTING<br/>(an attempt died or lost its reply)"] --> T{"claimRecovery:<br/>attempt token"}
  T -- "another attempt may be sending" --> R["AttemptInProgress<br/>(retryable)"]
  T -- claimed --> K{"keyStillHeld?<br/>key taken and first_sent_at + retention > now"}
  K -- yes --> S1["RESEND with the same key<br/>(the provider returns the first result)"]
  K -- no --> RB{"read back"}
  RB -- FOUND --> D["DONE"]
  RB -- ABSENT --> ST{"read-back strong?"}
  ST -- yes --> S2["RESEND<br/>(it really didn't happen)"]
  ST -- "no (eventual)" --> U["UNKNOWN<br/>(it may just not show yet)"]
  RB -- UNAVAILABLE --> U
  U --> P["the user is asked: did it happen?"]
```

`keyStillHeld` and `afterReadBack` are pure; the only judgment is in the two capabilities. Absent on an eventual
read-back isn't evidence: a resend there is the one move that can't be undone. UNKNOWN goes to a person, never to a
blind retry.

### The executor: start, send, settle

[`BrokerExecutor.execute`](../../src/main/java/com/agenticsystemdesign/personalassistant/broker/BrokerExecutor.java)
is the activity `BrokerActivities.execute` on the trusted queue `broker`. It dispatches on the stored status:
APPROVED starts, EXECUTING recovers, and anything else (AWAITING_APPROVAL, VOIDED, UNKNOWN, a settled status) is
returned as it is. So a duplicate call sends nothing (`PermissionBrokerTest` executes a DONE email twice).

**Start.** `ActionStore.claim` moves APPROVED to EXECUTING only if `binding_hash` equals the hash recomputed from the
stored parameters (`attempts + 1`, `attempt_started_at = now`). If the claim fails and the action is still APPROVED,
the parameters no longer match what was approved: a non-retryable `BindingMismatch`, never sent. If it was voided or
started meanwhile, the current view is returned. When `first_sent_at` is already set, the action was sent before (see
[reading back before a retry](#unknown-and-the-users-answer)).

**Send.** The stored parameters, the user's credential from the vault, the saved key:

| Provider answer | Result |
|---|---|
| Success | DONE, with the message id, event id, or the site's confirmation text (cut at 300 characters) |
| `LOST_RESPONSE`, `UNAVAILABLE`, or a form answered 5xx | `endAttempt`, rethrow: the action stays EXECUTING and Temporal retries |
| Any other provider error, or a form answered 4xx | FAILED, with the reason |
| No credential connected | FAILED |

**Settle.** `ActionStore.settle` moves EXECUTING to DONE, FAILED or UNKNOWN with the result, and logs only the action
id, kind and status.

### The attempt token

Temporal retries an activity when an attempt fails or its start-to-close timeout (1 minute) passes. A timeout
doesn't mean the first attempt is dead: it may still be inside its provider call, and a recoverer that reads back
"absent" and resends would race it. The token is the `attempts` column plus `attempt_started_at`:

- `claim` and `claimRecovery` both set `attempts = attempts + 1, attempt_started_at = now`; the attempt number the
  caller read back is its token.
- `endAttempt(id, n)` sets `attempt_started_at = null` `where status = 'EXECUTING' and attempts = :n`: an attempt
  that knows its call is over (a lost reply) says so, and only the attempt holding the token can.
- `claimRecovery(id, seen, now, now - PROVIDER_CALL_LIMIT)` moves EXECUTING to EXECUTING only
  `where attempts = :seen and (attempt_started_at is null or attempt_started_at < :stale)`.

So two retries that read the same `attempts` can't both recover (the second finds `attempts` moved), and no retry
recovers while an earlier attempt may still be sending (`attempt_started_at` within the last
`PROVIDER_CALL_LIMIT`, 30 s). The loser throws the retryable `AttemptInProgress`, and its next try finds the action
settled, or the earlier attempt over. The limit sits under the 1-minute start-to-close on purpose: a worker that died
mid-call is retried only after its timeout, by which time its attempt is stale. Each recovery writes an
`EXECUTING -> EXECUTING` transition with note `recovery`, so the audit shows every attempt.

### A lost reply, recovered by read-back

The demo's email step, and part (b) of C8:

```mermaid
sequenceDiagram
  participant T as Task workflow
  participant EX as Executor (queue broker)
  participant DB as actions
  participant MAIL as Mail API
  T->>EX: execute(A), attempt 1
  EX->>DB: claim APPROVED to EXECUTING, attempts 1, first_sent_at set
  EX->>MAIL: send, Message-ID = key K
  MAIL->>MAIL: store and deliver the message
  MAIL--xEX: LOST_RESPONSE (timed out)
  EX->>DB: endAttempt: attempt_started_at = null where attempts = 1
  EX--xT: activity fails (retryable)
  Note over T: Temporal retries 1 s later
  T->>EX: execute(A), attempt 2
  EX->>DB: status EXECUTING, so recover
  EX->>DB: claimRecovery where attempts = 1, now 2
  EX->>EX: RecoveryPlan: mail takes no key, so read back
  EX->>MAIL: sent folder, Message-ID K
  MAIL-->>EX: found
  EX->>DB: settle DONE, "recovery: read back, it happened"
  EX-->>T: DONE (one email)
```

The action's `action_transitions`, as the code writes them and the demo prints them:

| to_status | actor | note |
|---|---|---|
| AWAITING_APPROVAL | agent | proposed |
| APPROVED | user | |
| EXECUTING | executor | attempt |
| EXECUTING | executor | recovery |
| DONE | executor | recovery: read back, it happened |

The calendar's version of the same failure (part (a) of C8) resends with the same key inside the 24 hours and gets
the first event back; past them it reads back, strongly.

### UNKNOWN and the user's answer

A booking whose reply was lost while "my bookings" is down, or an email whose sent folder lags, ends UNKNOWN with
`result.reason` "Sent, but the reply was lost and ...". In the task, `settle` keeps waiting on it (UNKNOWN isn't
`settled()`), and `TaskActivitiesImpl.actionUpdate` tells the user: "I couldn't confirm whether this went through:
\<summary\>. Please check, and tell me on its card whether it happened." `Broker.open` lists UNKNOWN actions with the
cards awaiting approval.

The user answers on `POST /approvals/{id}/resolve` with `{happened}`. `ActionStore.resolve` is one conditional UPDATE
from UNKNOWN (409 otherwise), by the owner:
- `happened: true`: UNKNOWN to DONE, actor `user`, "the user says it happened";
- `happened: false`: UNKNOWN to APPROVED, actor `user`, "the user says it didn't happen: try again".

`UserDecisions.resolve` then wakes the task with signal-with-start, as an approval does.

**Reading back before a retry.** An action approved again after an UNKNOWN goes through `start`, so the claim
re-checks the binding hash. Because `first_sent_at` is set, `start` reads back before sending. If the read-back finds
it, the action is DONE ("retry asked for, but read back: it happened") and nothing is resent, whatever the user
remembered. Only a read-back that doesn't find it (absent, or unavailable) lets the resend go ahead on the user's
word.

### Following up actions no call waits on

An action can outlive the tool call that proposed it:
- the user wrote while the task waited on an UNKNOWN (the call got its result, the action stays UNKNOWN), then
  answers "it didn't happen" later;
- the executor's retries ran out while EXECUTING, and the user wrote.

[`TaskWorkflowImpl.followUp`](../../src/main/java/com/agenticsystemdesign/personalassistant/task/TaskWorkflowImpl.java)
drives them. It reads the task's APPROVED and EXECUTING actions (`BrokerSession.runnable`), skips those a waiting call
already drives, and sends each to the executor. A settled or UNKNOWN result goes to `lateResult`: an event for the
user (the result, or "I couldn't confirm ...") and a harness note in the task's history, "[Harness note] An earlier
action is now DONE: \<summary\>". The note carries the broker's status and summary only, never the provider's text,
because the history is stored under the user's role and a site's page doesn't belong there.

`followUp` runs at the start of every run pass and after every batch of new messages (`takeMessages`). A decision
alone starts a pass: `run` loops while there is a new message *or* a decision (`!decided.isEmpty()`), and skips the
model call when nothing settled and nothing was said.

```mermaid
sequenceDiagram
  participant U as Jordan
  participant API as POST resolve
  participant DB as actions
  participant T as Task workflow
  participant EX as Executor
  participant S as Site
  Note over DB: booking B is UNKNOWN (reply lost, my bookings down)
  U->>API: happened = false
  API->>DB: UNKNOWN to APPROVED (actor user)
  API->>T: signal-with-start actionDecided(B)
  T->>T: run pass, decided is not empty
  T->>DB: followUp: runnable actions, B is APPROVED
  T->>EX: execute(B)
  EX->>DB: claim APPROVED to EXECUTING (hash re-checked)
  EX->>S: first_sent_at is set, so read my bookings first
  alt the booking is listed
    S-->>EX: found
    EX->>DB: DONE, "retry asked for, but read back: it happened"
  else not listed, or the page is still down
    EX->>S: POST the form again
    EX->>DB: DONE, FAILED or (lost again) recovery
  end
  EX-->>T: settled
  T->>U: late result event, harness note for the model
```

### Temporal's activity retries on queue `broker`

The executor is the only activity on the `broker` queue
([`Workers`](../../src/main/java/com/agenticsystemdesign/personalassistant/temporal/Workers.java)), and the only code
that sends with the vault's credentials. The task's stub:

| Option | Value | Why |
|---|---|---|
| Start-to-close | 1 minute | Above `PROVIDER_CALL_LIMIT` (30 s): a timed-out attempt is stale by the time it is retried |
| Maximum attempts | 6 | Retries at about 1, 2, 4, 8 and 10 s |
| Backoff | 1 s initial, x2, at most 10 s | |
| Non-retryable | `NoSuchAction`, `BindingMismatch` | Retrying can't change them |

When the retries run out, the workflow doesn't drop the action: `settle` re-reads it, waits for a decision, a message
or the approval-wait timer (10 minutes), and tries again; `followUp` leaves it for the next message or decision.

### What the demo shows

- **email** (`demo.sh`): `POST /demo/faults {"loseResponse":"SEND_MAIL","count":1}`, then Maya approves the card. The
  first attempt sends and loses the reply; the retry reads the sent folder by Message-ID and settles DONE. The step
  prints the number of sent messages (one) and the transitions above.
- **unknown**: `{"loseResponse":"BOOK","count":1,"bookingsPageDown":true}`, and Jordan books Ember & Oak. The retry
  can't read "my bookings": UNKNOWN, and the task asks. Jordan answers `{"happened": true}`; one booking.

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| Every attempt of an action uses the same key | `idempotency_key` saved with the proposal, `not null unique` |
| Nothing runs that differs from what was approved | `claim` recomputes the binding hash, on every start including a retry after UNKNOWN |
| A lost reply is never resent blind | The retry finds EXECUTING and follows `RecoveryPlan` |
| A key is trusted only inside the provider's window | `keyStillHeld` from `first_sent_at`, set before the first call |
| "Absent" leads to a resend only from a strong read-back | `afterReadBack`; eventual or unavailable is UNKNOWN |
| One recoverer at a time, none while an attempt may be sending | `claimRecovery`'s `attempts = :seen` and `attempt_started_at < now - 30 s`; `endAttempt` only by the token holder |
| DONE only when sent or found | `settle(DONE)` after a success or a FOUND read-back; the user's "it happened" |
| A retry the user asked for looks first | `start` reads back when `first_sent_at` is set |
| An action isn't left behind when the conversation moves on | `followUp` on every pass and every new message; signal-with-start on a decision |
| Provider text stays out of the model's history | `lateResult` writes the broker's status and summary only |

## Races and failure cases

| Scenario | What happens | Why it's safe |
|---|---|---|
| Calendar event, reply lost | Resent with the same key, the first event returned | Key held 24 h |
| Calendar event, reply lost, key expired | Read back by title and start: DONE or resend | Strong read-back |
| Email, reply lost | Sent folder by Message-ID: DONE | Read-back by the saved key |
| Email, reply lost, sent folder lagging | UNKNOWN, the user is asked | Eventual absent is not evidence |
| Booking, reply lost | My bookings: DONE if listed, else resent | Strong read-back |
| Booking, reply lost, my bookings down | UNKNOWN, the user is asked | Unavailable is not evidence |
| Worker died mid-call | Retried after the 1-minute timeout; the attempt is stale, so recovered | `PROVIDER_CALL_LIMIT` under start-to-close |
| A retry while the first attempt is still in its call | `AttemptInProgress`, retried later; nothing sent twice | `attempt_started_at` within 30 s |
| Two retries race | One recovers, the other gets `AttemptInProgress` | `attempts = :seen` |
| The user says "it happened" | DONE, no send | `resolve` |
| The user says "it didn't happen", and it had | Read back first: DONE, nothing resent | `start` with `first_sent_at` set |
| The executor's retries run out | The action stays EXECUTING; the workflow tries again after a wait, or on the next message | `settle`'s `executorGaveUp`; `followUp` |
| A resolve on an action that isn't UNKNOWN | 409 | Conditional UPDATE from UNKNOWN |

## Tests that prove it

| Test | Shows |
|---|---|
| C8 [`anActionWhoseResultWasLostIsNeverDoneTwice`](../../src/test/java/com/agenticsystemdesign/personalassistant/broker/ActionRecoveryTest.java) | (a) a calendar event approved by policy, reply lost: resent with the key, one event; (b) an email, reply lost: read back, DONE with `recovered`, one email; (c) a booking with my bookings down: UNKNOWN with the reason, listed as an open card, resolved "happened" on `/resolve`, one booking |
| [`RecoveryPlanTest`](../../src/hardeningTest/java/com/agenticsystemdesign/personalassistant/broker/RecoveryPlanTest.java) | `aKeyIsTrustedOnlyWhileTheProviderStillHoldsIt`, `anAbsentReadBackMeansResendOnlyWhenTheReadBackIsStrong` |
| [`aRetryNeverSendsWhileAnEarlierAttemptMayStillBeSending`](../../src/hardeningTest/java/com/agenticsystemdesign/personalassistant/broker/ApproveVoidRaceTest.java) | An attempt holds the claim; two concurrent retries both fail, nothing is sent, the action stays EXECUTING |
| [`anUnknownActionTheUserSaysDidNotHappenIsRetriedWithNoRunWaiting`](../../src/hardeningTest/java/com/agenticsystemdesign/personalassistant/task/FollowUpHardeningTest.java) | A booking ends UNKNOWN; the user wrongly says it didn't happen; signal-with-start runs the follow-up, the read-back finds it, DONE, one booking, and the model gets the harness note |
| C5 [`anEmailIsSentOnlyExactlyAsTheUserApprovedIt`](../../src/test/java/com/agenticsystemdesign/personalassistant/broker/PermissionBrokerTest.java) | Executing a DONE action again sends nothing more |

## Measured

From the module README's [What we measured](../../README.md#what-we-measured): `demo.sh`, five full runs on
2026-12-14, Apple M1 Pro (32 GB), Ollama 0.40.22, `qwen3.5:4b`, thinking off, `num_ctx` 8192. The structural
guarantees held in every run.

- A lost email reply was read back from the sent folder, giving exactly one email. The transitions read
  `attempt -> recovery -> read back, it happened`.
- A booking with "my bookings" down became UNKNOWN and the task asked; Jordan settled it; one booking.

Recovery is the harness's work, not the model's: the numbers that matter are the counts in the world (one email, one
booking), not latency or tokens.

## Known limits and the production gap

- **Read-backs can't tell twins apart.** The calendar matches title and start, the booking page party, day and time.
  An identical event or booking made earlier reads back as "it happened", and the new one is never made. A provider
  that echoes the client's key on the record (as mail does with the Message-ID) closes this.
- **The attempt token trusts a 30-second provider-call limit.** An attempt stalled past it in a way the activity
  timeout doesn't interrupt could still settle after a recoverer started. Production sets each provider client's
  timeout below the limit.
- **"It didn't happen" can resend on the user's word.** The retry reads back first, but when the read-back is
  eventual and empty, or unavailable, the resend goes ahead. That is the user's call to make, but the README's phrase
  "never resent on anyone's word alone" holds only when the read-back can answer.
- **An eventual read-back never waits.** Mail found absent is UNKNOWN at once; a production executor would re-read
  after the provider's known lag before asking a person.
- **UNKNOWN has no deadline.** It stays an open card until the user answers; there is no reconciliation job.
- **Laptop stand-in:** the providers are in-process, with faults on demand. A real key-retention window and read-back
  lag have to be measured per provider.

Built in more depth in [support-agent](../../../support-agent/docs/deep-dives/refund-lifecycle.md) (idempotent refunds,
a legacy endpoint that can only go to REVIEW) and [agents-and-harnesses](../../../../core-concepts/agents-and-harnesses/)
(exactly-once publish by key and compare-and-set); engineering-with-spring-boot's
[multi-step-processes](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/multi-step-processes)
(idempotency, retries). Further reading: Temporal,
[Activity retries and timeouts](https://docs.temporal.io/encyclopedia/retry-policies).
