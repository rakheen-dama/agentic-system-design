# Deep dive: the event log and streaming

Component 3. Code: [`JdbcCaseEventLog`](../../src/main/java/com/agenticsystemdesign/supportagent/cases/JdbcCaseEventLog.java),
[`CaseEventLog`](../../src/main/java/com/agenticsystemdesign/supportagent/cases/CaseEventLog.java),
[`EventType`](../../src/main/java/com/agenticsystemdesign/supportagent/cases/EventType.java),
[`SseCaseStreams`](../../src/main/java/com/agenticsystemdesign/supportagent/cases/SseCaseStreams.java),
[`InProcessLiveStream`](../../src/main/java/com/agenticsystemdesign/supportagent/cases/InProcessLiveStream.java),
[`LiveStream`](../../src/main/java/com/agenticsystemdesign/supportagent/cases/LiveStream.java),
[`CaseEventWriter`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/CaseEventWriter.java),
the endpoints in [`CustomerCases`](../../src/main/java/com/agenticsystemdesign/supportagent/web/CustomerCases.java) and
[`RepConsole`](../../src/main/java/com/agenticsystemdesign/supportagent/web/RepConsole.java).

## The problem

A case's history has three readers: the customer's browser, which should see replies as they are written and pick
up where it left off after a dropped connection; the rep console, which sees everything including tool calls; and
the model, whose context is rebuilt from the history at every step. All three must agree on what happened and in
what order.

The hard part is the reconnect. A client that received event 6 asks for "everything after 6". That is only correct
if no event numbered below 6 can still appear later. With a database sequence that guarantee doesn't hold: a sequence
hands out numbers in the order transactions *ask*, and they commit in any order. Transaction A takes 6, transaction B
takes 7 and commits first; a reader sees 7, moves its cursor past 6, and never sees 6 when A commits. The writers here
are concurrent: within one case's workflow, an AI turn's activities, an Update handler's activities and the refund
execution thread can all append at once.

## The design

### Seq allocation under the case row lock

[`JdbcCaseEventLog.append`](../../src/main/java/com/agenticsystemdesign/supportagent/cases/JdbcCaseEventLog.java),
in one transaction:

1. Look the dedupe key up: if this event was appended before, return that event.
2. `update cases set last_seq = last_seq + 1 where case_id = :c returning last_seq`. The UPDATE takes the case row's
   lock and holds it until the transaction ends.
3. Insert the event with that seq.
4. Register an after-commit hook that wakes the case's live streams (`live.committed(case, seq)`).

The next writer of the same case blocks at step 2 until the first commits, so seq order is commit order. A reader
that has seen seq n has seen every event before it, and "everything after n" is complete. Writers of different cases
don't contend: the lock is per case row.

```mermaid
sequenceDiagram
  participant A as Writer A (agent step)
  participant DB as Postgres
  participant B as Writer B (refund thread)
  A->>DB: UPDATE cases SET last_seq+1 (row lock), seq 6
  B->>DB: UPDATE cases SET last_seq+1
  Note over B,DB: blocked on the row lock
  A->>DB: INSERT seq 6, COMMIT
  DB-->>B: lock granted, seq 7
  B->>DB: INSERT seq 7, COMMIT
  Note over DB: 6 is visible before 7 exists
```

The same lock serves ownership: `appendUnlessRepOwns` reads `cases.owner` with `for update` before appending an agent
step's output, and a rep's assignment writes `cases.owner` under that lock (see
[case workflow](case-workflow.md#ownership-and-the-rep-claim)).

### Dedupe keys

Every event has a dedupe key, unique per case (`unique (case_id, dedupe_key)`). A retried activity appends the same
key and gets the first event back, so retries never duplicate history. The keys also let an activity find the work it
already did.

| Event | Dedupe key | Appended by |
|---|---|---|
| `customer.message` | `msg/<client_message_id>` | `postCustomerMessage` |
| `rep.message` | `rep/<client_message_id>` | `repReply` |
| `evidence.filed` | `evidence/<evidence_id>` | `fileEvidence` |
| `tool.request` | `t<turn>/s<step>/call/<call_id>` | `agentStep` |
| `tool.result` | `t<turn>/s<step>/call/<call_id>/result` | `runTool`, or the loop for refused calls |
| `agent.message` | `t<turn>/s<step>/reply` | `agentStep` |
| `context.compacted` | `t<turn>/compact` | `compact` |
| `turn.ended` | `t<turn>/ended` | the workflow |
| `owner.changed`, `system.notice` (handoff) | `<call key>/owner`, `<call key>/notice` | the `handoff` tool |
| `owner.changed`, `system.notice` (assign, release) | `owner/<run id>/<activity id>`, `.../notice` | `assignRep`, `releaseRep` |
| `action.updated` (card) | `action/<action_id>/AWAITING_CONFIRMATION` | `issue_refund` |
| `action.updated` (later) | `action/<action_id>/<status>/<updated_at millis>` | confirm, decline, hold, approval, submission, review |

The `updated_at` in the last key makes it one event per transition: an action that reaches the same status twice
(SUBMITTING, held for a rep, SUBMITTING again on approval) gets two events, while a retried activity after the same
transition finds the same key. Turn numbers are carried across continue-as-new because they are part of so many
keys.

Two appends of the same new key at the same moment: the second blocks on the row lock, then its insert violates the
unique key and the transaction fails; the activity's retry finds the first event.

### Visibility

Each event type has a visibility ([`EventType`](../../src/main/java/com/agenticsystemdesign/supportagent/cases/EventType.java)):
CUSTOMER (messages, notices, evidence, action cards, owner changes) or INTERNAL (tool requests and results,
compaction, turn ends). `after(case, seq, includeInternal)` filters in SQL. Customers' reads and streams pass
`false`; reps' pass `true`; the model's context reads everything and decides what to render. Seqs are shared, so a
customer's stream has gaps (it skips internal seqs), and that is fine: the cursor only needs to be monotonic.

### The live hub

[`LiveStream`](../../src/main/java/com/agenticsystemdesign/supportagent/cases/LiveStream.java) carries two kinds of
message, both ephemeral:

- `committed(case, seq)`: "the log has something new", sent after commit. A stream reacts by reading the log after
  its cursor. The hub never carries the event itself, so the log stays the only source of truth.
- `delta(case, turn, text)` and `deltaReset(case, turn)`: pieces of the agent's reply as the model writes them, and
  "discard what was streamed for this turn".

[`InProcessLiveStream`](../../src/main/java/com/agenticsystemdesign/supportagent/cases/InProcessLiveStream.java) keeps
listeners per case in memory. A listener that throws is dropped.

### A stream: subscribe, replay, forward

[`SseCaseStreams.open`](../../src/main/java/com/agenticsystemdesign/supportagent/cases/SseCaseStreams.java):

```mermaid
sequenceDiagram
  participant C as Client
  participant S as SseCaseStreams
  participant H as Live hub
  participant L as Event log
  C->>S: GET events, Last-Event-ID 4
  S->>H: 1. subscribe (signals queue up)
  S->>C: retry 1000 (headers flushed)
  S->>L: 2. after(case, 4)
  L-->>S: 6, 7
  S->>C: id 6, id 7 (cursor = 7)
  H-->>S: committed(7) queued during replay
  Note over S: 7 is not above the cursor, ignored
  H-->>S: committed(8)
  S->>L: after(case, 7)
  S->>C: id 8
  H-->>S: delta(turn 4, "Done")
  S->>C: event delta (no id)
```

1. **Subscribe first.** The stream registers with the hub before it reads anything. An event committed between the
   subscription and the replay is either in the replay or produces a wake-up afterwards; it can't fall in a gap.
2. **Replay.** Read every event after the client's `Last-Event-ID` (or `?after=`, or 0) and send each with
   `id: <seq>`, `event: <type>`, advancing the cursor.
3. **Forward.** Wait on the stream's signal queue. A `Committed(seq)` above the cursor means read the log again after
   the cursor; at or below it, it was already sent. Because a wake-up only means "read after your cursor", an event
   is never sent twice and never skipped, however wake-ups and replays interleave.

One virtual thread per stream does all the sending and owns the cursor. Whoever wakes it (the writer's thread, on
commit) only puts a signal in its queue.

### Deltas vs committed events

While the model writes a reply, the gateway passes visible text to the step's sink, which calls `live.delta`
([`ModelStep`](../../src/main/java/com/agenticsystemdesign/supportagent/conversation/ModelStep.java)). Streams send it
as `event: delta` with no id. When the reply is complete, `agent.message` is committed with its seq.

Deltas are a preview, not part of the log:

- They have no id, so they don't move the client's `Last-Event-ID`.
- On reconnect they are not replayed; the client gets the committed `agent.message` instead.
- `delta.reset` voids the text streamed in a turn: when the gateway retries a call, when a step turns out to call
  tools (text written beside tool calls isn't the reply), and when a rep took the case and the reply was dropped.
- Reasoning ("thinking") never reaches the sink. Calls with a response schema (router, judge, compaction) don't
  stream at all.

### Stream lifetime

A stream ends at the earlier of its token's expiry and 30 minutes (`MAX_LIFETIME`), via the emitter's timeout; Spring
MVC's async request timeout (31 minutes) is a backstop. A credential that expires or is revoked stops reading within
that bound, and the client reconnects with a fresh token and its `Last-Event-ID`. A comment line (`: keep-alive`) is
sent after 15 seconds without a signal, which also detects a client that went away. On application shutdown every
stream ends at once (`endAll`) so a deploy isn't held up; clients resume elsewhere.

### Slow clients

A stream's signal queue holds 1,024 signals. If a client can't keep up and the queue is full, the stream is marked
closed and the enqueue throws, so the hub drops that listener; the writer is never slowed by a reader. The client
reconnects and resumes from its last id. If reading the log fails (the database blinked), the stream completes
rather than going silent, with the same effect.

### Single instance vs production fan-out

The hub is in-process: the after-commit wake-up reaches only streams on the instance that wrote the event. With one
instance (the laptop) that is every stream. With several, a stream on instance 2 would never be woken by a commit on
instance 1. Production replaces the hub with a cross-instance channel (Postgres `LISTEN/NOTIFY` on commit, or Redis
pub/sub) carrying the same tiny message, `committed(case, seq)`; nothing else changes, because the stream already
treats a wake-up as "read the log after your cursor".

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| Seq order is commit order, per case | Seq taken with `UPDATE ... RETURNING` on the case row, lock held to commit |
| A reader at seq n has seen every event before n | The above, and `after()` reads committed rows in seq order |
| A retried append doesn't duplicate an event | `unique (case_id, dedupe_key)`; lookup before insert |
| A reconnect with `Last-Event-ID` misses nothing and repeats nothing | SSE id = seq; subscribe before replay; cursor-based catch-up |
| A customer never sees internal events | Visibility filtered in the SQL of `after()` |
| Streams are woken only for visible data | Wake-up registered as an after-commit hook |
| Deltas never corrupt the resume point | No id on deltas; the committed message replaces them |
| A slow client never slows a case | Bounded queue; overflow ends that stream only |
| Access ends with the credential | Stream lifetime bounded by token expiry |

## Races and failure cases

| Scenario | What happens | What guarantees it |
|---|---|---|
| Two activities of one case append at once | The second waits for the first's commit and gets the next seq | Case row lock |
| An event commits between subscribe and replay | It is in the replay, or a wake-up reads it after; the cursor prevents a duplicate | Subscribe first; `Committed(seq) <= cursor` ignored |
| A wake-up arrives while the replay is running | Queued; handled after the replay; nothing sent twice | One thread per stream owns the cursor |
| A transaction rolls back after taking a seq | No event, no wake-up; the seq is skipped (gaps are harmless) | Wake-up only after commit |
| A retried activity appends the same event | The first event is returned | Dedupe key |
| Two appends race on the same new dedupe key | One wins; the other fails and its retry returns the winner | Unique key; activity retry |
| The client drops mid-reply | Deltas meanwhile are lost; on reconnect it gets the committed `agent.message` | Deltas have no id |
| The gateway retries a call mid-stream | `delta.reset`, then the new text | `DeltaSink.reset` |
| The client is too slow | Its stream ends; it reconnects and resumes | Bounded queue |
| The database blinks during a read | The stream ends; the client resumes | `catch (RuntimeException)` completes the emitter |
| The token expires | The stream ends at expiry | Emitter timeout from the token's `exp` |
| A second app instance | Its streams aren't woken by the first's commits (laptop gap) | Production: cross-instance pub/sub |

## Tests that prove it

| Test | Shows |
|---|---|
| C3 [`aClientThatReconnectsWithLastEventIdMissesNothing`](../../src/test/java/com/agenticsystemdesign/supportagent/cases/CaseStreamTest.java) | Over real HTTP: the customer's replay has only CUSTOMER events with seq ids; deltas have no id; after a drop, resume from id 4 gets exactly 6 and 7, then live 8; deltas sent while away never arrive; the rep's stream carries 1 to 8 once each, internal events included |
| C2 [`eachMessageGetsOneTurnAndTheReplyIsSavedForTheNextCall`](../../src/test/java/com/agenticsystemdesign/supportagent/conversation/CaseWorkflowTest.java) | The streamed deltas add up to the saved reply; a retried message is one event |
| C1 [`aCustomerCanOnlyOpenAndReadTheirOwnCase`](../../src/test/java/com/agenticsystemdesign/supportagent/identity/CaseAccessTest.java) | Another customer's stream is a 404 |

## Known limits and the production gap

- **One instance.** The live hub is in-process; see above.
- **No server-side replay limit.** A reconnect with `Last-Event-ID: 0` replays the whole case; long cases would want
  paging or a snapshot.
- **The browser's `EventSource` can't send an `Authorization` header**, so the demo page reads the stream with
  `fetch` and handles `Last-Event-ID` itself. A production client would do the same, or use a short-lived stream
  ticket.
- **Token revocation** is bounded only by expiry (at most 30 minutes per stream here).

Built in more depth in engineering-with-spring-boot's
[real-time-updates](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/real-time-updates)
(the same resumable SSE pattern, and cross-instance fan-out). MDN:
[Using server-sent events](https://developer.mozilla.org/en-US/docs/Web/API/Server-sent_events/Using_server-sent_events).
