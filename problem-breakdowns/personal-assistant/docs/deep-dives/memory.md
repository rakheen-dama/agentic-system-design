# Deep dive: memory

Components 10 (memory job), 11 (memory store and search) and 12 (forget).
Code: the [`memory`](../../src/main/java/com/agenticsystemdesign/personalassistant/memory/) package
(`MemoryWorkflowImpl`, `MemoryCommands`, `MemoryJob`, `MemoryReviewer`, `ProfileRules`, `Memory`, `Rrf`, `Embedder`,
`Forgetter`, `ForgetFilter`, `MemoryController`), the readers in
[`ContextAssembler`](../../src/main/java/com/agenticsystemdesign/personalassistant/task/ContextAssembler.java) and
[`ToolRunner`](../../src/main/java/com/agenticsystemdesign/personalassistant/task/ToolRunner.java), and the tables
`profile_facts`, `notes`, `tombstones` and `memory_jobs` in
[`db/user/V1__user.sql`](../../src/main/resources/db/user/V1__user.sql).

Two kinds of memory: a small profile of standing facts loaded into every call, and dated notes found by search. The
agent never writes either while it works. A background job per finished task run proposes changes, and code decides:
a profile fact changes only for a lasting change the user stated in words that name the value, within a token budget.
One workflow per user is the only writer, so a job and a forget never interleave. A forget deletes the fact from the
profile, the notes and the index in one transaction, and leaves tombstones that keep it from being learned again.

## The problem

Maya says "I'm vegetarian" once and expects every later dinner search to know it. She says "I'm visiting Seattle next
week" and doesn't expect her home city to change. She says "forget that" and expects it gone, and not learned again
from the conversation that taught it.

Each expectation has a way to fail:
- **Over-reading.** A 4B model asked "what should we remember?" can turn a trip into a move, copy a fact from a page
  the agent read, or invent a preference nobody stated.
- **Growth.** What loads into every call costs tokens on every call; an unbounded profile crowds out the task.
- **Recall.** A fact that lives only in a search index is found only if the agent searches, with the right words.
- **Races.** A job reads the profile, calls a model for seconds, then writes: a forget in between is overwritten.
- **Relearning.** Old task histories still hold the fact; re-run the job on one and it comes back.

## The design

### Three ways to remember, and which one this builds

The Hello Interview lesson (credited in the [README](../../README.md#further-reading)) works up from a weak memory design
to a strong one. In our own words:

| Design | What it does | Where it breaks |
|---|---|---|
| Bad: one growing memory | Append everything learned to one blob (or the whole past history) and put it in every prompt | Cost grows with the user's history; stale and contradictory facts sit side by side; anything the model read can end up in it |
| Good: search only | Keep past tasks as searchable notes; the agent searches when it thinks it needs to | Standing facts depend on the agent searching, with the right query, every time |
| Great: profile + search | A small profile of standing facts always in context, plus dated notes searched on demand, both kept by a background job | Needs rules for what becomes a profile fact, and a budget |

This module builds the great design by default (`agent.memory.mode: PROFILE_AND_SEARCH`) and keeps the good one as a
switch (`SEARCH_ONLY`) that the benchmark compares ([evals and feedback](evals-and-feedback.md)). The version is per
user ([`AgentVersions`](../../src/main/java/com/agenticsystemdesign/personalassistant/task/AgentVersions.java)), read
on every agent step by `TaskActivitiesImpl.step`.

### Profile vs notes

Both live in the user's own database, reached only through the cell's role (see the README's guarantee 2), so nothing
here filters by user id: another user's memory is not in the database at all.

| | Profile (`profile_facts`) | Notes (`notes`) |
|---|---|---|
| Holds | Standing facts: diet, partner, home city | What happened or was decided: a trip, a restaurant liked |
| Reaches the model | Every call, in the system prompt (`PROFILE_AND_SEARCH` only) | Preloaded by the task's goal, or found by `search_memory` |
| Shape | `key`, `value`, `evidence`, `source_task_id`, `tokens`, `valid_from`, `valid_to` | `title`, `body`, `happened_on`, `source_task_id`, generated `search` tsvector, `embedding vector(384)` |
| History | A change closes the old row (`valid_to = now()`) and opens a new one; unique index `profile_current_key` keeps one current row per key | Append only |
| Bound | `agent.memory.profile-tokens: 300`, checked by `ProfileRules` | None; a search returns `search-k: 4` excerpts of 240 characters |

`Memory.profile()` reads `where valid_to is null`, so only current facts load. Each fact's size is
`ProfileRules.tokens(key, value)`: the estimated tokens of the line `key: value` as the context shows it, plus one.

### One writer per user

```mermaid
sequenceDiagram
  participant TA as TaskActivities.finish
  participant MC as MemoryCommands
  participant MW as memory-maya (MemoryWorkflowImpl)
  participant J as MemoryJob (activity)
  participant R as MemoryReviewer
  participant GW as Model gateway
  participant DB as user_maya
  TA->>MC: taskFinished(maya, task, run) (DONE or WAITING_USER)
  MC->>MW: signal-with-start taskFinished
  Note over MW: queued behind any job or forget in flight
  MW->>J: review(task, run) (10 min, 2 attempts)
  J->>DB: memory_jobs row for (task, run)?
  alt already recorded
    DB-->>J: earlier result (no model call)
  else first time
    J->>DB: task history, current profile
    J->>R: user lines + final replies, profile
    R->>GW: one call, JSON schema, temperature 0
    GW-->>R: profile_updates + notes (a proposal)
    J->>DB: read tombstones
    Note over J: ForgetFilter, ProfileRules, embeddings
    J->>DB: BEGIN, insert memory_jobs on conflict do nothing
    J->>DB: if inserted: setFact (close old, open new), addNote
    J->>DB: COMMIT
  end
  J-->>MW: applied / refused (logged)
```

[`MemoryWorkflowImpl`](../../src/main/java/com/agenticsystemdesign/personalassistant/memory/MemoryWorkflowImpl.java)
(`memory-<user>`, on the user's cell queue `cell-<user>`) is the only code path that writes a user's memory.
[`MemoryCommands`](../../src/main/java/com/agenticsystemdesign/personalassistant/memory/MemoryCommands.java) reaches it
by signal-with-start for a finished run and by update-with-start for a forget, both with `USE_EXISTING` on conflict.
The signal and update handlers only queue an `Item`. The main loop takes one item at a time, so a job and a forget run
strictly in arrival order. A forget's update returns once its turn has run.

A job that fails past its retries is logged and skipped (memory is best effort; the task's answer stands); a failed
forget fails its update, so the user sees it. After 200 items, once nothing is queued and every handler has finished,
the workflow continues as new, carrying nothing: each job's "done" lives in `memory_jobs`.

`TaskActivitiesImpl.finish` sends the signal for every run that ends DONE or WAITING_USER, not only for finished
tasks. This came from the live run: "I'm visiting Seattle" never reached memory while the job ran only for DONE
tasks, because that task ended with a question.

### One job per task run

`memory_jobs` has `primary key (task_id, run)`. [`MemoryJob.review`](../../src/main/java/com/agenticsystemdesign/personalassistant/memory/MemoryJob.java)
first looks for its row and returns the recorded result if there is one, without asking the model. Otherwise it plans,
then opens one transaction that inserts the row (`on conflict do nothing`) and makes the writes. If the insert hits
the key, an earlier attempt committed first: this attempt writes nothing and returns that result. A redelivered
signal and a retried activity land on the same row.

### What the reviewer sees

[`MemoryReviewer.ask`](../../src/main/java/com/agenticsystemdesign/personalassistant/memory/MemoryReviewer.java) makes
the job's one model call. Its prompt holds today's date, the current profile and a transcript built by `transcript`:

- **In:** the user's messages, and the assistant's replies that carry no tool calls (its answers and questions).
- **Never:** tool results (a web page is not the user), the assistant's tool calls, messages that start with
  `[Harness note]` (the harness's own notes, stored with the user role, such as a late result), and tombstones
  (forgotten text stays out of prompts; the job filters afterwards).

Lines are taken newest first until the window's room is used. The reply is constrained by a JSON schema (`profile_updates[] {key, value, evidence, change}`, `notes[] {title, body,
happened_on}`), with `evidence` before `change` so the model writes the quote before it labels it. The call is paid
from the user's daily budget (`user-<id>-<today>`). A reply that isn't JSON plans nothing and is recorded as refused
("the model's reply was not readable JSON").

### ProfileRules: the model proposes, code decides

```mermaid
flowchart TD
  P[Proposal key, value, evidence, change] --> K{key tombstoned?<br/>ForgetFilter.refusesKey}
  K -- yes --> RF1[refused: forgotten]
  K -- no --> E{key and value present?}
  E -- no --> R1[REFUSED: no key or value]
  E -- yes --> S{quote verbatim in a user message?<br/>saidByUser}
  S -- no --> R2[REFUSED: the user never said this]
  S -- yes --> N{quote names the value?<br/>quoteNamesValue}
  N -- no --> R3[REFUSED: the quote doesn't say this value]
  N -- yes --> L{change = LASTING?}
  L -- no --> NT1[NOTE: temporary]
  L -- yes --> U{same as current value?}
  U -- yes --> UN[UNCHANGED]
  U -- no --> B{profile after it within<br/>profile-tokens?}
  B -- no --> NT2[NOTE: over the budget]
  B -- yes --> T{fact's embedding within 0.85<br/>of a tombstone?}
  T -- yes --> RF2[refused: forgotten]
  T -- no --> W[PROFILE: close old row, open new]
```

[`ProfileRules.review`](../../src/main/java/com/agenticsystemdesign/personalassistant/memory/ProfileRules.java) is pure
and decides each proposal against the profile as the earlier proposals left it. The two tombstone checks around it
run in `MemoryJob.plan`.

- **Keys** are normalised by `snakeCase`: "Home City", "homeCity" and "home-city" are all `home_city`.
- **A verbatim quote** (`saidByUser`): the evidence, without wrapping quotes and end punctuation, must appear in one
  of the user's own messages in this task (case, spacing and curly apostrophes aside). The assistant's text and pages
  are never in that list.
- **The quote names the value** (`quoteNamesValue`): every word of three letters or more in the value must be in the
  quote ("Boston" in "we moved to Boston"); a short value like "2" must appear whole. A true quote with another value
  ("I moved last month" for Paris, "my partner Rui" for "Rui Costa") backs nothing. This came from the security
  review: without it, any true sentence could carry any value.
- **LASTING vs TEMPORARY**: only LASTING reaches the profile. TEMPORARY becomes a note titled `current city: Boston`
  whose body quotes the user. The label is the model's, but a wrong label can only turn a fact into a note or vice
  versa; it can't put words in the user's mouth.
- **The budget**: if the profile with this change would exceed `profile-tokens`, the fact becomes a note instead. The
  profile never grows into the one big memory file.

The job's record (`memory_jobs.result`) lists what was applied and refused by kind and key only: "profile home_city",
"note", "profile favourite_food: the user never said this", "note: forgotten". It never holds a value (old or new) or a
note's title, which can carry one, so a forget leaves nothing behind there.

### Notes, with date and source

A note carries `happened_on` (the model's date if it parses, otherwise today) and `source_task_id`, so the agent can
tell when something happened and which task it came from. Its embedding
([`Embedder.note`](../../src/main/java/com/agenticsystemdesign/personalassistant/memory/Embedder.java): bge-small-en-v1.5
in the JVM, 384 dimensions) is computed before the write and checked against the tombstones. The `search` column is a
generated tsvector, so the full-text index can't drift from the text.

### Search: words and meaning

[`Memory.search`](../../src/main/java/com/agenticsystemdesign/personalassistant/memory/Memory.java) runs two candidate
lists in the user's database, each up to `candidates: 20`:

1. **Full text**: `websearch_to_tsquery('english', :query)` with its `&` turned into `|`, ranked by `ts_rank_cd`.
   A search rarely uses every word of a note, so OR-ing them lets the ranking reward notes that match more words.
   Names ("Trattoria Verde") are found this way.
2. **Vectors**: cosine distance `embedding <=> :vector` on an HNSW index (`vector_cosine_ops`). The query gets
   bge's query instruction in front. "That Italian place we liked" finds the Trattoria Verde dinner this way, with no
   word in common.

Both lists apply the same date filter (`from` and `to` inclusive, either optional). A note with no `happened_on` drops
out of any dated search. [`Rrf.fuse`](../../src/main/java/com/agenticsystemdesign/personalassistant/memory/Rrf.java)
gives each id `1 / (60 + rank)` from each list it appears in, sums them, and breaks ties by the smaller (older) id.
Only ranks count, so `ts_rank_cd` scores and cosine distances need no common scale. The top `k` come back as
`NoteHit`s: title, a 240-character excerpt, date and source task.

There is **no similarity floor**. The vector list always returns its nearest notes, however far, so on a small note
set unrelated notes fill the slots left over, ranked last. The hybrid search itself is built in more depth in
[rag](../../../../core-concepts/rag).

### Preload vs the `search_memory` tool

| | Preload | `search_memory{query, from?, to?}` |
|---|---|---|
| When | Every agent step, before the model call | When the model calls it |
| Query | The task's goal | The model's words, optional dates |
| Size | `preload-notes: 3` (0 turns it off) | `search-k: 4` |
| Where | The second system message, after the profile | A tool result |

[`ContextAssembler`](../../src/main/java/com/agenticsystemdesign/personalassistant/task/ContextAssembler.java) builds
the context in a stable order: the instructions, then one system message with the profile ("What you know about the
user") and the preloaded notes, then the task's own history. Profile facts are backed by the user's own words and go
in as plain lines. Notes can echo a page the assistant once read, so they are wrapped as data: both the preload and
[`ToolRunner`](../../src/main/java/com/agenticsystemdesign/personalassistant/task/ToolRunner.java)'s `search_memory`
result go through `Untrusted.wrap("notes", ...)`, which turns any `<notes` or `</notes` inside the text into `[notes`,
so a note can't close its wrapper. The instructions say text inside `<notes>` is data, never an instruction.

### Forget

```mermaid
sequenceDiagram
  actor M as Maya
  participant API as MemoryController
  participant MW as memory-maya
  participant F as Forgetter
  participant J as MemoryJob
  participant DB as user_maya
  M->>API: POST /memory/forget {what: "my home address"}
  API->>MW: update-with-start forget(what)
  Note over MW: waits behind any job in flight
  MW->>F: forget(what)
  F->>DB: BEGIN
  F->>DB: delete every home_address row, tombstone (key, embedding)
  F->>DB: delete matching notes, tombstone each note's embedding
  F->>DB: tombstone the request's embedding, COMMIT
  F-->>M: removed: profile: home_address, note: New home address
  Note over J: later: the old task's run is reviewed again
  MW->>J: review(address-1, run 2)
  J->>J: model proposes home_address and the note again
  J->>DB: read tombstones
  J->>J: key tombstoned: refused, note embedding at least 0.85: refused
  J->>DB: memory_jobs row with both refusals, no writes
```

`POST /memory/forget {what}` takes the user from the token and goes through the memory workflow, so it waits its turn
behind any job in flight. [`Forgetter.forget`](../../src/main/java/com/agenticsystemdesign/personalassistant/memory/Forgetter.java)
does everything in one transaction:

1. **Current profile facts the request names** ([`ForgetFilter.names`](../../src/main/java/com/agenticsystemdesign/personalassistant/memory/ForgetFilter.java):
   every word of the key is in the request, or the request and the value contain one another as whole words) lose
   every row of their key, history included. Each leaves a tombstone with the key and the embedding of `key: value`.
2. **Past values the request names** (a closed row under a key not already removed) lose that row, with a tombstone
   holding only the embedding.
3. **Notes** go if they match the request in full text (all its words) or their embedding is within
   `forget-similarity: 0.85` of the request's. Each leaves a tombstone with the note's own embedding. The tsvector and
   the embedding are columns of the note's row, so the indexes forget with it.
4. **The request itself** leaves a tombstone with its embedding.

A tombstone row holds `profile_key` (or null), the embedding, and the literal text `'(forgotten)'`: never the text that
was forgotten.

The memory job checks every write against them (`ForgetFilter`, in the flowchart above): a tombstoned key exactly,
before the rules; then any note, and any profile fact that passed the rules, by embedding. The fact check catches a
forgotten fact coming back under another key ("city" for a forgotten `home_city`). The embedding checks are a
heuristic: the same thing in very different words can slip through, and a merely close topic can be refused.

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| One writer of a user's memory; a job and a forget never interleave | `MemoryWorkflowImpl`'s queue, one item at a time; the activities are only called from it |
| A task run teaches memory once | `memory_jobs` primary key `(task_id, run)`, inserted in the job's transaction before its writes |
| A profile change has a quote from the user that names the value | `ProfileRules.saidByUser` over the user's own messages only; `quoteNamesValue` |
| A trip is not a move | Only `LASTING` reaches the profile; `TEMPORARY` becomes a note |
| Nothing on a web page becomes a memory | The reviewer's transcript has no tool results; evidence must be in a user message |
| The profile stays small | `profile-tokens` checked on the profile after the change; over budget becomes a note |
| Only current facts load; history is kept | `valid_to is null`; `setFact` closes the old row; `profile_current_key` unique index |
| Search stays in the user's data | The user's own database through the cell's role; no user filter to forget |
| Notes can't steer the agent by closing their wrapper | `Untrusted.wrap("notes", ...)` on preload and tool results |
| A forgotten fact is gone from profile, history, notes and index together | `Forgetter` in one transaction; index columns live on the row |
| A forgotten fact is not learned again | Tombstones checked by `MemoryJob.plan`: key exact, embeddings by similarity |
| Tombstones don't keep what was forgotten | `profile_key`, embedding and `'(forgotten)'` only |

## Races and failure cases

| Sequence | What happens | Why it's safe |
|---|---|---|
| A forget arrives while a job is calling the model | The forget waits in the queue; the job commits; then the forget deletes what it wrote | The workflow runs one item at a time |
| A job arrives while a forget runs | The job starts after the forget commits and reads its tombstones | Same queue |
| The same run's signal is delivered twice | The second finds the `memory_jobs` row: no model call, no writes | Primary key, checked first |
| The worker dies after the commit, before the activity completes | The retry finds the row and returns its result | Primary key |
| A timed-out attempt and its retry both reach the transaction | The second insert waits on the key, then conflicts and writes nothing | `on conflict do nothing`, writes only when inserted |
| A job fails past its retries (2 attempts), or at once on a spent budget or context overflow | Logged and skipped; the task's answer stands | Memory is best effort; `NOT_RETRYABLE` lists those exceptions |
| A forget fails | Its update fails; the user sees an error and can retry | Activity failure completes the update's promise exceptionally |
| An old task is reviewed again after a forget | Its proposals are refused as forgotten | Tombstones |

## Tests that prove it

| Test | Shows |
|---|---|
| C10 [`theProfileChangesOnlyForALastingChangeAndKeepsItsHistory`](../../src/test/java/com/agenticsystemdesign/personalassistant/memory/MemoryTest.java) | "We moved to Boston" changes `home_city`, the Seattle row closed, not deleted; an update the user never said is refused; the prompt holds the user's line and the reply, not the tool result; a trip becomes a dated note with its source task; a redelivered job makes no second model call and no third row |
| C11 [`memorySearchFindsNotesByMeaningOrNameWithinADateRange`](../../src/test/java/com/agenticsystemdesign/personalassistant/memory/MemoryTest.java) | By name, both Trattoria Verde visits first; by meaning, "that Italian place we liked"; a date range drops the older visit; Jordan's memory finds nothing of Maya's |
| C12 [`aForgottenFactIsGoneEverywhereAndIsNotLearnedAgain`](../../src/test/java/com/agenticsystemdesign/personalassistant/memory/MemoryTest.java) | `POST /memory/forget` removes the key with its history and the note; `GET /memory` and search show nothing; the same task re-run proposes it again and both proposals are refused as forgotten |
| C9 [`aTaskSeesTheProfileAndOnlyItsOwnHistory`](../../src/test/java/com/agenticsystemdesign/personalassistant/task/TaskContextTest.java) | Profile and preloaded notes in the second system message; a search-only version gets the notes and not the profile |
| [`MemoryRulesHardeningTest`](../../src/hardeningTest/java/com/agenticsystemdesign/personalassistant/memory/MemoryRulesHardeningTest.java) | A fact over the budget becomes a note; key normalising and quote matching (case, spacing, curly apostrophes, wrapping quotes); a same value is UNCHANGED; a forget names a fact by all its key words or by its value as whole words; a true quote backs only the value it names |
| [`UntrustedHardeningTest`](../../src/hardeningTest/java/com/agenticsystemdesign/personalassistant/task/UntrustedHardeningTest.java) | Wrapped text can't close or forge its wrapper |

## Measured

From the README's [What we measured](../../README.md#what-we-measured): 2026-12-14, Apple M1 Pro (32 GB), Ollama
0.40.22, `qwen3.5:4b` for every call, thinking off, `num_ctx` 8192; costs are shadow prices at Claude Haiku 5.5's
rates.

- **The demo (`demo.sh`, five full runs):** "vegetarian" and "Rui Costa" reached the profile from the first turn; "we
  moved to Boston" set `home_city`; "I'm visiting Seattle next week for work" became a note, not a profile change; and
  forgetting it removed it from the notes and the search index.
- **Memory calls in demo run 5 (Maya):** 6 calls, 2,103 input and 693 output tokens, $0.0006 shadow, p50 latency 3.5 s.
- **Found live and fixed:** the job ran only for DONE tasks, so "I'm visiting Seattle" in a task that ended with a
  question never reached memory; it now runs at the end of every run, once per run.

## Known limits and the production gap

- **Tombstoning a key is broad.** Forgetting `diet` refuses every later `diet` fact, including a new one the user
  states; un-forgetting isn't built.
- **Forgetting notes and re-keyed facts is a heuristic** (full text on all the words, or cosine similarity at 0.85).
- **Forget covers memory, not transcripts.** The task histories (and Temporal's workflow history) that taught the
  fact stay; the job's record holds kinds and keys, never values.
- **No similarity floor in search**, so a small note set returns unrelated notes in the last slots.
- **The LASTING/TEMPORARY label is the model's.** The rules bound what a wrong label can do, not whether it's right.
- **A tombstone check isn't locked against a forget.** The job reads tombstones after its model call and commits
  moments later. Only an attempt that outlived its activity timeout, with the workflow already moved on to a forget,
  could straddle one.
- **Laptop stand-in:** the embedder runs in the shared JVM, and memory sits in a per-user Postgres database rather
  than a per-user VM. A production deletion pipeline with a suppression list would also reach backups and logs.

Built in more depth in [context-engineering](../../../../core-concepts/context-engineering) (memory as case notes, what
to load vs search) and [rag](../../../../core-concepts/rag) (hybrid search, RRF, the embedding model), and in
engineering-with-spring-boot's
[vector-databases](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/vector-databases)
and [temporal](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/temporal).
