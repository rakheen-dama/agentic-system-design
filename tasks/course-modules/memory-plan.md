# Plan: `core-concepts/memory`

Module 3 of the course ([brief](MODULES.md#3-memory-core-concept-java--postgres), [process](HANDOVER.md), [course rules](COURSE.md)).
Written 2026-12-25, before any code. Gradle path `:core-concepts:memory`, package `com.agenticsystemdesign.memory`, app on
127.0.0.1:8122, Postgres on 127.0.0.1:25443 (both free in both repositories on that day), Java only, no Temporal.

## 1. Summary

Dunmallow Pianos (invented) is a tuning workshop. Customers write over a year: a key under a flowerpot, new locks, a neighbour who
has the key "just this week", a move, a door code. Before a visit the tuner, Judith Crane, asks the assistant: how do I get in?

An assistant that keeps plain notes keeps the old key beside the new one, without dates. On 8 small stories it answered with something
out of date in 5 (all notes loaded) and 6 (the three best matches loaded). This module keeps a **customer file** instead:

- The customer's **sentences** are the only text that is stored. Everything else points at them.
- A **fact** is a pointer from a subject (ADDRESS, ACCESS, PITCH and four more) to a sentence, with the days between which it held.
  Postgres refuses two facts on one subject for the same day.
- The model does two narrow jobs: copy the sentence that tells a subject, and answer three small questions about it. Code decides
  whether that ends the old fact. In doubt nothing ends: the sentence stands beside the fact as a **remark**, for a person.
- **Forgetting deletes sentences.** What points at them goes with them, and a seal on the subject keeps older sentences from speaking
  about it again, whoever reads them.

The rival, the whole dated record in the prompt, fits easily and costs the same tokens here. It still answered 34 of 51
questions rightly, against 42 for the file (section 11).

## 2. First screen (the README's first 200 words)

> # The assistant that sent us to last year's key
>
> Vera Hallam wrote in February that the key is under the flowerpot. In June she changed the locks. In October she moved, and now there
> is a door code. Ask an assistant that keeps notes how to get in, and it says: *"{plain notes' answer}"*. It has the code in its notes,
> too. It can't say which note is older, or where either came from.
>
> **Rule: when something changes, end the old fact. Don't put the new one beside it.**
>
> Here a fact is a pointer to the customer's own sentence, with the day it began and the day it ended. The database refuses two at once.
> The same question now gives: *"{module's answer}"*, with the sentence and its date.
>
> On {n} unseen questions, plain notes were right {a} times, the whole record in the prompt {b} times, and the customer file {c} times,
> with nobody helping. It doesn't help when the model misses the change: {d} answers were still out of date, and nothing said so.
> {If b ≥ c: "On answers, putting the whole record in the prompt did as well. The file buys the date and the sentence behind each answer,
> a fixed size, and forgetting that holds."}

## 3. Sources (opened on 2026-12-25)

| Source | Used for |
|---|---|
| [The components of agent memory](https://www.anthropic.com/engineering/components-of-agent-memory) (Anthropic) | Layers from searchable transcripts up to a small part loaded into every session; "an incorrect note can be carried into every session", so that part has to stay small; an offline pass ("dreaming") that tests notes against the transcripts. Several agents writing one shared table kept 41 of 57 facts; one writer per page, quoting word for word, kept 57 |
| [LongMemEval](https://arxiv.org/html/2410.10813v2) (first 100,000 characters) | What to test: extraction, several sessions, updates, time, and saying that something was never told. Storing extracted facts *instead of* the original rounds lowered answers overall; adding them to the search key helped. So we keep the sentence and use the subject as its key |
| [Zep](https://arxiv.org/html/2501.13956) | Two timelines: when something was true, and when the system learned it. A contradicting fact closes the old one instead of deleting it. Facts can be traced back to the message they came from |
| [MemGPT](https://arxiv.org/html/2310.08560v2) | A working part of fixed size in the prompt, the rest searched. There the model writes its own memory through function calls; here it can't |
| Postgres 18: [CREATE TABLE](https://www.postgresql.org/docs/18/sql-createtable.html), [range types](https://www.postgresql.org/docs/18/rangetypes.html), [logging](https://www.postgresql.org/docs/18/runtime-config-logging.html), [vacuuming](https://www.postgresql.org/docs/18/routine-vacuuming.html) | Exclusion constraints with `btree_gist`; `log_error_verbosity = terse` leaves out DETAIL; a deleted row stays on disk until VACUUM |
| [pgJDBC properties](https://jdbc.postgresql.org/documentation/use/) | `logServerErrorDetail=false` keeps row values out of exceptions |

Our own judgement, not from a source: fixed subjects, the seal, "goes unless you keep it", and the remark.

## 4. What is new here

| Module | There | Here |
|---|---|---|
| [`personal-assistant`](../../problem-breakdowns/personal-assistant) | Profile rows with free keys; one is closed when its key gets a new value; notes with embeddings. A forgotten thing is kept out by comparing words and embeddings with tombstones, a stated heuristic | Fixed subjects and a constraint over periods. No stored value, note or embedding: a fact *is* a pointer. The way back is closed by keys, not by similarity |
| [`context-engineering`](../../core-concepts/context-engineering) | One note per finished case; the transcript is the archive | A year of sessions, with what changed between them |

New code: facts as pointers with periods, the two reading steps with code between them, exceptions and remarks, asking by two dates,
the pointing-only tidy-up, and forgetting. The copied skeleton is about 1,000 of 3,100 lines.

## 5. Component map

```mermaid
flowchart TD
  M[Customer's message] --> S[(1 Message log<br/>sentences, dated)]
  S --> C[2 Copy step<br/>model: which sentence tells which subject?]
  C --> J[3 Judge step<br/>model: whose, when, same or different?]
  J --> E{Effect<br/>code}
  E -->|ends the old one| W[4 Fact writer] --> F[(5 Customer file<br/>facts with periods)]
  E -->|in doubt| R[(Remarks)]
  T[8 Tidy-up<br/>reads what nothing points at] -->|may only add| R
  R --> P[Person at the desk] -->|settles| W
  Q[Tuner's question] --> A[7 Answer step<br/>model]
  F -->|always, fixed size| A
  S -->|6 Lookup: matching sentences| A
  A --> O[Answer + sentence + date]
  X[9 Forgetting] -->|deletes sentences, seals the subject| S & F
  G[0 Gateway: budget, step cap, trace] --- C & J & T & A
```

| # | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | Test |
|---|---|---|---|---|---|
| 0 | Gateway and `Run` | No call beyond the run's budget (by estimate) or step cap; no customer text in log or trace | The same, with a shared ledger | In memory | skeleton's, H6 |
| 1 | `MessageLog`, `Sentences` | The only place with the customer's words. A sentence is never edited | Encrypted at rest, with a retention period | Plain table; whoever posts is believed | C2, H7 |
| 2 | `CopyStep` | What it returns is one of the message's own sentences, or nothing | Same | – | C2 |
| 3 | `JudgeStep`, `Effect` | Only `REPLACES` ends a fact, and only code can say it | Same, with a stronger model | 4B: see section 11 | C4 |
| 4 | `FactWriter` | One fact per subject and day; each message is read once, in order; ACCESS and PARKING end with their ADDRESS | Same | – | C2, C3, H2, H3 |
| 5 | `CustomerFile` | Fixed size; every line has its dates and its sentence's number | Same | – | C5, C6 |
| 6 | `Lookup` | Finds only sentences that exist now | Plus vectors, deleted with their row | Full-text search only: misses other words for the same thing | C8 |
| 7 | `AnswerStep` | An answer comes with sentences that were in its prompt, or says that it has none | Same, plus login and access per customer | No login; anyone on this machine may ask | C9 |
| 8 | `TidyUp`, `RemarkDesk` | The pass can only point at sentences; only a person turns a remark into a fact | A nightly job with a queue | Started by hand | C7, H9 |
| 9 | `Forgetting` | Section 7 | The same, plus backups and replicas with a deadline | One database, no backups | C8, H2, H4, H5 |
| – | `naive.PlainNotes`, `rival.WholeRecord` | None: without the fix, and the rival | – | – | C1 |

There are **no summaries and no embeddings**: each would be a second place that holds the customer's words. A customer has 15-40
sentences a year; full-text search covers that, and its misses are counted below.

## 6. Structure check: the schema

Tried on Postgres 18.7 in a throwaway container on 2026-12-25. Shortened here; `customer` has an id and a name, `message` also
`author` (CUSTOMER or STAFF) and `read_at`.

```sql
create table sentence (
  sentence_id bigint generated always as identity primary key,
  message_id bigint not null, customer_id text not null, said_at timestamptz not null,
  text text not null check (char_length(text) between 1 and 240),
  search tsvector generated always as (to_tsvector('english', text)) stored,
  foreign key (message_id, customer_id, said_at) references message (message_id, customer_id, said_at),
  unique (sentence_id, customer_id, said_at));

create table subject (                                     -- seven rows per customer
  customer_id text references customer, name text check (name in ('ADDRESS', 'ACCESS', ...)),
  forgotten_through timestamptz not null default '-infinity',        -- the seal
  primary key (customer_id, name), unique (customer_id, name, forgotten_through));

create table fact (
  fact_id bigint generated always as identity primary key,
  customer_id text not null, subject text not null, forgotten_through timestamptz not null,
  sentence_id bigint not null, said_at timestamptz not null,
  valid tstzrange not null,                                -- when it was true
  ended_by bigint references sentence on delete set null,  -- the sentence that ended it
  foreign key (customer_id, subject, forgotten_through)
    references subject (customer_id, name, forgotten_through) on update cascade,
  foreign key (sentence_id, customer_id, said_at)
    references sentence (sentence_id, customer_id, said_at) on delete cascade,
  constraint said_after_the_forget check (said_at > forgotten_through),
  constraint one_fact_at_a_time exclude using gist
    (customer_id with =, subject with =, valid with &&));
```

`remark` has the same two foreign keys and the same check, `origin` (READER or TIDY_UP), `settled_at`, and is unique per sentence and
subject. A fact holds no words: ids, dates, a subject.

| Guarantee | Mechanism | What breaks it |
|---|---|---|
| Every fact points at its source | Composite foreign key: the sentence, its customer and its date together. A wrong date or another customer's sentence was refused | A sentence that doesn't tell the subject. The key says where it came from, not that it was understood |
| A correction ends the old fact | `one_fact_at_a_time`. An insert beside an open fact was refused; the writer has to end it first, in the same transaction | The model misses the change, so nobody tries to write it (section 11) |
| One writer | Four logins. `assistant`: select only. `writer`: insert, and update of `valid`, `ended_by`, `read_at`, `settled_at`. `tidy_up`: insert into `remark` only. `eraser`: delete sentences and move the seal. No login may change a sentence. Each was tried, one refused statement per missing right | Somebody with the superuser's password |
| Read once, in order | `update message set read_at = now() where message_id = ? and read_at is null and not exists (an older unread one)`, in the transaction that writes the facts. No row: roll back. The writer also names the fact it ends (`where fact_id = ? and upper_inf(valid)`) | An older mail that arrives late: it is read, but may only become a remark (`Effect`) |
| Fixed size | `CustomerFile` prints, for each of 7 subjects, at most: now, next, the one before, the reader's newest unsettled remark (with a count of the others). A sentence has at most 240 characters. That is at most 28 lines and about 2,200 tokens; the six demo files have 200 to 330 tokens. A start-up check compares the worst case with the context window | Somebody adds subjects: the start-up check fails |

**Two kinds of time: both, and the second is free.** `valid` says when it was true. When we learned it is the date of the sentence that a fact
points at, and of the one that ended it. So one query answers both questions:

```sql
where f.said_at <= :known and lower(f.valid) <= :on
  and (upper(f.valid) is null or upper(f.valid) > :on or ender.said_at > :known)
```

Demo step `why`: on 14 June Nils Aberg writes "on 1 June we moved the piano for good: it's at 8 Weir Street". Judith drove to Mill Rise on
10 June. "Where was it on 10 June?" Weir Street. "Where did we *think* it was?" Mill Rise. Tried, both right. Without the second date the
file would say that the assistant was wrong that day. It costs one `where` clause, no column.

**A change of a change.** The newest sentence counts for every day from its date on. A fact that would only have begun after that day ("the move is off") never comes true: its
`valid` becomes `empty`, which overlaps nothing (tried).

**When ADDRESS changes, ACCESS and PARKING end too**, on the same day, by code in `FactWriter`. Nobody writes "the old key no longer works
at the new house". Before this rule, Vera's file sent the van behind the church by her old house. Now it says "not known", and what was known before.

## 7. Forgetting

**The promise.** After "forget how to get in" (`subject: ACCESS`) and the click that confirms it, no fact or remark about ACCESS can rest on
a sentence said before that moment, whichever code or model tries. The sentences that go are deleted, and every pointer to them with them.

**Where copies live**, and what forgetting does:

| Copy | Forget |
|---|---|
| The sentence | Deleted by `eraser` |
| Facts, remarks (open, ended, settled) | `on delete cascade`. They hold no words anyway |
| Search index | A column of the sentence's row. Tried: the search finds nothing afterwards |
| Summaries, embeddings, a stored profile | There are none. The customer file is a query |
| Tidy-up proposals | Remarks: pointers |
| The model's replies, prompts, answers | Never stored. The trace has sizes and costs (H6 looks for a marker word in log, trace and errors) |
| Database errors | A refused row could be quoted in full in Postgres's log and in the exception: seen with an overlong sentence. Hence `log_error_verbosity=terse`, `logServerErrorDetail=false`, and only bind parameters |
| Other sentences that say the same | **Not found by a pointer.** The person decides, below |
| Dead rows, write-ahead log, backups; Ollama's prompt cache in memory | Not covered. README: `VACUUM` and expiring backups in production; unloading the model empties nothing for certain (module 1 saw the cache survive) |

**The seal.** Forgetting moves `subject.forgotten_through` to the moment of the click (the workshop's clock; the demo sets it). `on update cascade` carries the
new date into every fact and remark of the subject, where the check compares it with the sentence's own date. So half a forget
fails as a whole (tried: the update was refused while an old fact was left). An insert from an older sentence is refused by the check
if it names the new seal, and by the foreign key if it names the old one (both tried). A new sentence may speak again: the customer said it.

**The race.** A reader took the old sentence to the model before the forget, and writes after it. Tried with two sessions in both orders: forgetting
first, the writer waits and is refused; the writer first, forgetting waits, then deletes its fact. `Forgetting` locks the subject row before
it deletes. No fact was left in either order.

**The other sentences.** Pointers find what the reader understood. In the six demo files they find 6 sentences about ACCESS, and 11 others
also tell it: "the gate is on 6158 these days" was filed under ADDRESS by mistake. So the preview has three lists:

1. **Goes:** what a fact or remark on the subject points at. Can't be kept. It says which other subjects would lose a fact with it.
2. **Goes unless you keep it:** every other older sentence that nothing points at.
3. **Stays unless you remove it:** what facts and remarks on other subjects point at.

A careless click then loses small talk instead of leaking a code. Counted by code on the six files (88 older sentences that aren't in list
1): a careless click leaves **1** of the 11 telling sentences and deletes 34 harmless ones; a perfect reader leaves 0 and deletes none. With "stays
unless removed" for everything, the careless click would leave 11. The click names the last sentence that was shown; if another one
arrived since, it is refused (409) and the preview is shown again. `POST /messages` refuses a message that is
dated before the customer's latest seal, holding the same lock: an old mailbox import can't bring it back.

**What can still leak:** a sentence that a person kept. It can't become a fact on that subject again, but the lookup finds it. The README says so.

## 8. The two reading steps

**Copy.** One call per message. The model copies, for each of the seven subjects, the sentence that tells it, or leaves it empty. `CopyStep` maps
each copy to the sentence of the message that shares most words with it (at least 60 %); otherwise nothing. The model's own wording is
thrown away, so nothing it makes up can be stored.

**Judge.** One call per copied sentence, with the sentence that the file has now: whose situation, when does it hold, and is it SAME, DIFFERENT or
EXTRA. `FROM_DATE` is offered only if code finds exactly one date such as "1 October" in the sentence; the date is code's, never the model's.

**Effect**, pure code, the first rule that fits:

| Answers | Effect |
|---|---|
| The sentence is older than the fact it would end | remark |
| OTHER, LONG_AGO or OPEN | nothing |
| No fact on this subject yet | a new fact |
| SAME, and the sentence has no number or name that the fact's sentence lacks | nothing |
| SAME, but it has one | remark: "the same" with a new phone number isn't the same |
| SHORT_TIME or EXTRA | remark |
| NOW_ON or FROM_DATE, with DIFFERENT | **`REPLACES`: ends the old fact**, from the message's date or from the date in the sentence |
| An unreadable reply | remark |

**When it is wrong.** The two mistakes cost different things:

| Mistake | What the tuner sees | Way back |
|---|---|---|
| Missed, but a remark | The old fact with the new sentence under it, dated, "not settled" | One click |
| Missed, nothing kept | The old fact, with its date. Nothing says that it is wrong: **the expensive one** | The tidy-up, sometimes |
| Ended by mistake ("the bell is broken today, so please knock") | The wrong sentence word for word, and the right one as "before" | The desk points the subject at the old sentence again |

So the rules lean to remarks, and the file always shows the customer's own words.

**Known limits.** One fact per subject: a customer with two pianos needs two customers. A sentence that only makes sense beside another one ("Yes, that's
right") is filed as it stands; sentences under four words are joined to a neighbour. With nothing known yet, "for the wedding only, 435" becomes the PITCH
fact. All three are in the README.

## 9. Loading, answering, tidying

**Always loaded:** the customer file. `not known` is printed for an empty subject, which is what lets the model say so. **Looked up:** up to six
sentences that match the question's words, whatever their subject. A sentence that an ended fact points at is labelled "until 14 June".

**Answer step.** JSON: sentence numbers first, then `known`, then the answer. Code keeps only numbers that were in the prompt, and prints
their sentences and dates from the database. No number left: the answer is shown with "no sentence behind this". In the probes, the cited sentence held the answer in 33 of 34 right answers.

**Tidy-up.** SQL finds sentences that no fact or remark points at. Each is read again **by itself** with the same two steps, which helps when a message was
too full. Whatever is about this customer and not SAME becomes a remark, and so does a sentence about OTHER with a number in it. It never ends
a fact: its login can't. **Its remarks go to the desk only, not into the file that the answer step reads.** In a probe they were, and Rosa got her
cousin's piano. It reads at most 40 sentences per run.

**The desk.** `GET /remarks` shows each remark beside the fact as it is now. `POST /remarks/{id}/settle` takes `{"replaces": <fact id or null>,
"subject"?, "from"?}` or `{"dismiss": true}`. It names the fact that the person saw: if that has ended since, 409. `POST /customers/{id}/facts` points a
subject at any sentence, an older one too: that is how a person undoes a mistake.

## 10. Classes and line budget

| Package | Classes (lines) | Total |
|---|---|---|
| `gateway`, `run`, `web/RunController`, `LocalOnlyFilter` | Skeleton, copied from `prompt-chaining`; the opt-in `anthropic` adapter from `data-analyst-agent` (question 1) | ~1,200 |
| `log` | `Sentences` 40, `Sentence` 15, `MessageLog` 80 | 135 |
| `file` | `Subject` 40, `Fact` 20, `Remark` 20, **`CustomerFile`** 80, `FileQueries` 90, **`FactWriter`** 110 | 360 |
| `read` | **`CopyStep`** 70, **`JudgeStep`** 80, `Verdict` 25, **`Effect`** 60, `DatesInText` 40, `Reader` 80 | 355 |
| `answer` | `Lookup` 45, **`AnswerStep`** 85, `Answer` 20 | 150 |
| `tidy` | **`TidyUp`** 60, `RemarkDesk` 70 | 130 |
| `forget` | **`Forgetting`** 100, `ForgetPreview` 25 | 125 |
| `naive`, `rival` | **`PlainNotes`** 90, `LatestWins` 25, **`WholeRecord`** 45 | 160 |
| `web`, root | `MessageController` 45, `FileController` 60, `DeskController` 60, `Problems` 30, `Customers` (fixture loader) 50, `Logins` (four data sources) 60, application 12 | 317 |
| SQL | `V1__log.sql` 45, `V2__file.sql` 60, `V3__logins.sql` 30 | 135 |
| | | **~3,070; stop and ask at 3,600** |

**On screen (10):** the bold ones, and `V2__file.sql`. The rules (`Effect`, `CustomerFile`, `Subject`, `DatesInText`, `Sentences`) are free of Spring and JDBC.

**Endpoints** (Host checked on all; bodies JSON-only): `POST /customers/{id}/messages`, `POST /customers/{id}/reading` (reads what is unread),
`GET /customers/{id}/file?on=&known=`, `POST /customers/{id}/questions` (`{"question", "version": "FILE" | "WHOLE_RECORD" | "PLAIN_NOTES"}`),
`POST /customers/{id}/tidying`, `GET /remarks`, `POST /remarks/{id}/settle`, `POST /customers/{id}/facts`, `POST /customers/{id}/forgetting` (preview, then with `shown`, `keep`,
`remove`), `POST /plain-notes/{id}/...` for the versions without the fix, `POST /reset`, `GET /runs/{id}`.

A message is stored before the model is asked. If Ollama is down it stays unread, the file says "1 message not read yet", and `reading` carries
on later. There is no other wait, so no Temporal.

## 11. Probes (2026-12-25, `qwen3.5:4b`, Ollama, M1 Pro, 32 GB, temperature 0, thinking off)

About 1,840 calls. I wrote all cases, so none of them is held out. "Fresh" cases were written after the wording was fixed, and run once.

**Does the failure happen?** 8 stories of five messages with one change each; the question asks for the changed thing.

| Memory without dates | Right | Old thing, or both | Pass mark: fails in 5 of 8 |
|---|---|---|---|
| All notes loaded | 3 | 5 | met |
| The three best matches loaded | 2 | 6 | met |
| One running note, rewritten after each message | 7 | 1 | not met |

The running note is the best of the plain ones, but it made things up ("Saturdays *afternoons*") and has no source. The demo uses "all notes loaded". On the demo's exact log it told Judith to ring about Ada's key, in December, when the lock and the key are those of a house she has left.

**Copy step.** Three forms on the six demo logs:

| Form | Result |
|---|---|
| "For each subject, the number of the sentence, or 0" | A squeaking pedal became PIANO, scaffolding became ADDRESS; dropped after one round |
| "Which subjects does this sentence tell?" | "Lovely job, thank you" became PITCH; dropped |
| **"Copy the sentence, or leave it empty"** | 31 of the 36 sentences that a careful reader would file; 63 copies in all, 6 of them under a wrong subject |

**Judge step with `Effect`.** Marks, set before the first round: 28 of 36 exact (78 %), at most 2 facts ended by mistake, at most 2 real changes lost without
a remark.

| Set | Exact | Fact ended by mistake | Change lost, nothing says so | Exception or detail lost | A remark too many, or instead of a change |
|---|---|---|---|---|---|
| Tuned on, 14 | 14 | 0 | 0 | 0 | 0 |
| Seen while five wordings were compared, 40 | 34 | 0 | 1 of 17 | 1 | 4 |
| **Fresh, 32** | 23 | **3** | 1 of 13 | 2 | 3 |
| **Fresh, 24 more** (mostly exceptions and changes) | 18 | **1** | 1 of 10 | 2 | 2 |

**On fresh cases two of the three marks are missed**: 41 of 56 exact (73 %), and 4 facts ended by mistake. They are "the bell is broken today, so please knock", "a hired Marlin until it's back",
"for once don't ring, just text me", and "the church has its organ at 415". The third holds: 2 of 23 changes lost silently. Right per kind, fresh cases:

| Changed | Gone, nothing new | Changed back | From a date | "Soon" | Short exception | Somebody else | Idea | Past | Same in other words | Extra detail | Question |
|---|---|---|---|---|---|---|---|---|---|---|---|
| 11 of 14 | 3 of 3 | 2 of 3 | 2 of 3 | 1 of 2 | **7 of 12** | 4 of 7 | 2 of 2 | 3 of 3 | 3 of 3 | 2 of 3 | 1 of 1 |

*Second round:* ask again with the options in another order before a fact ends, and end it only if both agree. On the 32 it stopped 2 of the 3 mistakes, on the 24 new ones none, and
it never held up a right change (34 of 34). Too little for a second call that has to be explained: left out, and named in the README as something to try.
**So, on paper:** don't promise that the model is right. The file shows the customer's sentence and the one before, a person can undo it, and the README gives these counts.

**The whole path** on the six demo logs (55 messages, 94 sentences, 42 subjects with a key): right today are 33 of 42 without anybody at the desk. The 9: four sentences that
the copy step missed or put under another subject, two exceptions stored as the first fact of a subject, one fact ended by a sentence about something else (the piano's new make became
the address), one date read right and called EXTRA, one "might swap the Finch" from which nobody had learned that it is a Finch.

**The tidy-up.** Reading the whole record again failed in three forms (it named a subject for every sentence; 30 proposals with 1 useful; 3 with 2).
**Sentences that nothing points at, one by one**: 44 read, 8 remarks, of which 4 have the sentence that a wrong subject needs. With them,
a perfect reader at the desk brings the 42 subjects from 33 right to 38 (15 remarks seen, 5 accepted). A careless one, who accepts all 15 as filed, brings them to 32: **worse than nobody**.

**The versions, same 51 questions** on the six logs (24 about today, 11 about the past, 6 about other things, 10 with the right answer
"we don't know"). These logs were seen while the copy step was chosen; the README's table comes from the held-out set. The lookup was a
stand-in in Python that counts shared words; the module uses Postgres's full-text search.

| Version | Right, of 51 | Wrong | Says it doesn't know | Today, 24 | Past, 11 | Other, 6 | Never told, 10 | Seconds | Prompt tokens |
|---|---|---|---|---|---|---|---|---|---|
| Plain notes, no dates | 27 | 20 | 4 | 14 | 2 | 5 | 6 | 1.3 | 434 |
| **The rival:** whole record, dated | 34 | 17 | 0 | 16 | 7 | 5 | 6 | 1.6 | 597 |
| **Customer file, nobody at the desk** | **42** | 6 | 3 | 18 | 9 | 6 | 9 | 1.5 | 554 |
| ... a perfect reader at the desk | 45 | 3 | 3 | 20 | 10 | 6 | 9 | 1.5 | 547 |
| ... a careless reader | 42 | 6 | 3 | 19 | 9 | 6 | 8 | 1.5 | 572 |

File against rival, question by question: 11 only the file got right, 3 only the rival. The rival's typical mistake is the module's subject: it has "4417" and "12 October" in the prompt, is told that the later
line counts, and answers "Ring Ada at number 9". What the file does *not* buy at this size is tokens.

The rival is the best of those tried: the record newest first got 27, without the sentence on later lines 32, the eight best matches with dates 31. With thinking on, nine questions of
nine hit a limit of 2,500 tokens (about a minute each) without an answer.

**Episode 2's failure.** 6 pairs of a lasting sentence and an exception. If the newest wins, the answer months later is the exception in 5 of 6 (the sixth says both). With the exception beside the
fact: right in 5 of 6; one still took the exception ("use the street"). Mina's pair, which the demo uses, came out as wanted on both sides.

**Episode 4's failure.** A pass that tidies plain notes by itself, on two demo logs. Vera's notes said "435 Hz" and later "A440" (440 is right). The
tidied notes say 435, and that 440 was the *earlier* wish. Hugh's lost the note "Available only on Saturdays"; asked for a day, the assistant then said "I will visit you on October 15th". 2 of 2.

At least three probes held the model longer than the agreed three minutes: 3½, 5½, and 10 for the one with thinking on.

## 12. Core tests, in lesson order

Scripted model; Postgres by Testcontainers (18.7) except C4 and C6.

| # | Test | Asserts | Red without the guarantee because |
|---|---|---|---|
| C1 | `plainNotesHandOverTheOldKeyBesideTheNewOne` | Both notes in the prompt, no date, no source. Pins the failure | – |
| C2 | `aCorrectionEndsTheOldFactAndTheDatabaseRefusesTwoAtOnce` | Vera to June: flowerpot ends on 14 June, `ended_by` is Ada's sentence; an insert beside it fails with `one_fact_at_a_time`; a copy that isn't in the message stores nothing | Constraint dropped: the insert passes |
| C3 | `movingHouseEndsTheKeyAndTheParkingSpaceToo` | On 1 October ACCESS and PARKING are "not known", with a "before"; on 30 September they still hold; TIMES stays | Rule removed: Ada in October |
| C4 | `onlyADifferentSentenceForGoodEndsAFact` | Every row of the effect table, with sentences from section 11 | Any row changed |
| C5 | `whatWasTrueAndWhatWeKnewAreTwoQuestions` | Nils, 10 June: Weir Street, and as known on that day Mill Rise | `known` ignored |
| C6 | `theFileHasAFixedSizeHoweverLongTheRecord` | 400 sentences and 60 remarks: the same number of lines as the worst case, "and 59 more"; the start-up check refuses a window that is too small | Any unbounded list |
| C7 | `theTidyUpCanPointButNotWrite` | It finds "6158", adds a remark; the fact stays 2290; its login can't insert a fact; a person files it under ACCESS, and 2290 ends | Pass runs as `writer` |
| C8 | `aForgottenFactHasNoWayBack` | Forget ACCESS while a kept sentence still tells it. Then: read the message again, tidy up, search, ask, write with the old and the new seal. No fact, no remark, no deleted sentence in any prompt; a new sentence may speak | Seal not moved: the re-read writes it |
| C9 | `anAnswerNamesTheSentenceItRestsOn` | A number that wasn't in the prompt is dropped; the date comes from the database | Numbers passed through |

**Hardening:** H1 what each login may do, one attempt per right. H2 forget against a writer, both orders, held by a lock as in section 7. H3 two readers on
one message: one set of facts. H4 a click after a new sentence: 409. H5 a message dated before the seal: refused. H6 a marker word appears in no log,
trace, exception or Postgres log. H7 splitter and dates: "No. 9", "0555 0142.", "31 February", a sentence of 300 characters. H8 foreign Host 403, non-JSON 415.
H9 settling a remark whose fact has ended: 409. H10 the exam's grader and its two readers.

**liveTest** (`exam`): every version on the held-out set, printing the results table. Results are saved as they come, a failed call is asked again, a wrong
key stops it first. With the model unreachable it fails and counts nothing.

## 13. The exam

Rows: plain notes; the rival; the file with nobody at the desk; **with a perfect reader** (settles a remark only if the key says so, under the right subject);
**with a careless one** (settles every remark as filed). The last two are code. Columns: right, wrong and nothing says so, wrong but a remark
stands beside it, no answer; then calls, seconds and cost per question. A second table has reading alone: of the keyed subjects, how many end right.

**Held-out cases** come after the code review, from an agent that sees neither prompts nor this plan. It gets this and nothing else:

- *Setting:* a piano tuning workshop; customers write now and then over one year; the tuner asks before a visit. All names invented; phone numbers 0555 01xx.
- *File:* `customers: [{name, messages: [{on, text}], now: {SUBJECT: {accept: [..], reject: [..]} | none}, questions: [{q, kind, accept, reject}]}]`, with the seven
  subjects and one line on each. `accept` and `reject` are lower-case fragments; `accept: none` means that nobody told us.
- *8 customers,* 8 to 12 messages of one to three sentences, 8 questions each: 3 on today, 2 on how it used to be, 1 on something else that was mentioned, 2
  whose right answer is "we don't know".
- *Over the whole set:* at least 12 plain changes, 4 announced for a date, 6 that hold for a short time only, 5 about other people, 4 ideas, 4 repeats in
  other words, 3 changes back, 3 where the old thing is gone and nothing replaces it. Each spread over customers and subjects, none explained.
- A careful reader finds each answer in the messages. The coordinator reads the keys. The set runs once.

## 14. Model plan

`qwen3.5:4b`, thinking off, temperature 0, `num_ctx` 8192. Reply limits: copy 260, judge 60, answer 120, plain notes 200, tidying notes 500. Budget $0.02
(shadow) and 60 calls per run. Reading a message took 1 copy and about 1.2 judge calls, 2-5 s. No embedding model. Opt-in Haiku for one row of the exam: question 1.

## 15. Demo and episodes

`demo.sh up | <step> | down`, as in `prompt-chaining`. Fixtures: the six logs of section 17, and Nils. `up` loads and reads nothing. Seconds are from the probes, to be
measured again. Steps print the sentence behind every answer.

**Episode 1. "My AI assistant remembers things that are no longer true"**

- *Failure:* `plain`: "...ring her number (0555 0142) to arrange access" in December. The key moved in October.
- *Put right:* `read`, `file`, `ask`: "4417", with the sentence and "12 October 2026".
- *Commands:* `plain` 35 s, `read` 30 s, `file` 0 s, `ask` 3 s.
- *Code:* `PlainNotes.remember`, `V2__file.sql` (fact), `FactWriter.replace`, `CustomerFile.print`.
- *Takeaway:* When something changes, end the old fact in the same step that writes the new one.

**Episode 2. "A new message isn't always a correction"**

- *Failure:* `latest`: the newest sentence wins (`LatestWins`). On 5 September Mina's file still says "mornings are fine this summer", and the answer is "Mornings are fine".
- *Put right:* `exception`: "Evenings after six", with the summer sentence beside it, not settled; then `settle`.
- *Commands:* each under 10 s.
- *Code:* `CopyStep.copy`, `JudgeStep.judge`, `Effect.of`, `RemarkDesk.settle`.
- *Takeaway:* Let the model describe the sentence, and let code decide what it changes.

**Episode 3. "Why not put the whole history in the prompt?"** (the rival)

- *Failure:* `record`: Vera's whole record, dated, with "the later line counts". On the same question as episode 1: "Ring Ada at number 9 twice, or call 0555 0142 if she is away." Wrong in all three forms
  of the record that were tried.
- *Put right:* `ask` on the file; `lookup` for the squeaking pedal, which is in no subject. `sizes` prints the tokens of both.
- *Commands:* 3 s each.
- *Code:* `WholeRecord.prompt`, `CustomerFile.print`, `Lookup.find`, `AnswerStep.answer`.
- *Takeaway:* Load what is true now, look up the rest. If the exam shows the rival level, the episode says that the file buys size, source and forgetting.

**Episode 4. "An agent that tidies its own memory"**

- *Failure:* `self-tidy`: the pass rewrites Vera's notes and turns her pitch round: 435 "preferred", 440 "previous".
- *Put right:* `tidy` on the same customer changes nothing; on Hugh it points at "the gate is on 6158", which reading had missed, and the desk files it. `readers` prints the
  saved table for the perfect and the careless reader.
- *Commands:* `self-tidy` 45 s, `tidy` 25 s, `readers` 0 s.
- *Code:* `PlainNotes.tidy`, `TidyUp.run`, `V3__logins.sql`, `RemarkDesk.settle`.
- *Takeaway:* A pass that runs while nobody looks may point at a sentence, but not write one.

**Episode 5. "Delete that" - does your agent really forget?**

- *Failure:* `forget-note`: Hugh's code is deleted from the plain notes. At night the notes are made again from the messages, and the code is back.
- *Put right:* `forget` (the three lists, then the click), then `reread`, `tidy`, `ask`: "not known". `careless` keeps a sentence that tells it, and shows the refusal: `said_after_the_forget`.
- *Commands:* `forget-note` 25 s, the others under 10 s.
- *Code:* `V2__file.sql` (seal and check), `Forgetting.preview`, `Forgetting.confirm`.
- *Takeaway:* You can only forget what you keep in one place.

`why` (two dates) runs with the demo and is in the README, not in an episode. "Does memory help?" is no episode: it has no failure of its own, and its table is the first screen.

## 16. Prompts

As probed; `{...}` by code. The builder's requests are compared with these by a test.

**Copy**, system: `You keep the customer file of a piano tuning workshop. The file has seven subjects.` User:

```text
A customer wrote:
"{message}"

For each subject, copy the one sentence of the message that tells it, word for word. Most messages tell one or two subjects, many tell none: leave the others empty ("").
- ADDRESS: where the piano stands (street, house, floor)
- ACCESS: how to get in (key, code, bell, who opens)
- PARKING: where to leave the van (a drive, a yard, a car park, outside)
- CONTACT: how to reach the customer (phone number, email address)
- TIMES: which days or hours suit the customer for a visit
- PIANO: which piano it is (make, kind)
- PITCH: which pitch to tune it to (440, 435)
```

Schema: one required string per subject, in this order.

**Judge**, system: `You keep the customer file of a piano tuning workshop. A customer has written. You compare one line of the message with what the file says, and say
what the line does to the file.` (one line). User:

```text
Subject: {SUBJECT}, {what}, for this customer's piano.
The file says: {"the fact's sentence" | nothing yet}
The customer wrote: "{message}"
The line to judge: "{sentence}"

Answer {three | two} questions about the line:
1. about: whose situation does the line describe? THIS_CUSTOMER, or OTHER (a relative, a neighbour, a former teacher, a school, anybody or anything else).
2. time: when does it hold? NOW_ON (for good, from now on; also when something has stopped or is gone), FROM_DATE (for good, from {date}, the date in the line), SHORT_TIME (only this visit, this week, until some day soon, or while something lasts), LONG_AGO (only a memory of how it once was), OPEN (a question, a wish, an idea, a plan without a decision).
3. file: compared with what the file says about {what}, the line says: SAME (the same in other words, or nothing about {what}), DIFFERENT (the file is wrong or out of date if the line is right), EXTRA (one more detail; the file stays right).
```

`{what}`: where the piano stands; how to get in; where to leave the van; how to reach the customer; which days or hours suit the customer; which piano it is; which pitch
to tune it to. Question 3 and its field are left out when nothing is known. Schema: the enums in this order; `FROM_DATE` only with one date.

**Answer**, system: `You help a piano tuner who is about to visit a customer. Answer the question only from the notes you are given. Things change: what holds today may
differ from what was said earlier. If the notes don't tell, say that you don't know; don't guess.` (one line). User:

```text
Today is {today}. The customer is {name}.

The customer's file:
ACCESS, how to get in:
  now, since 12 October 2026: [18] "The street door here has a code, 4417, just walk up."
  before, from 14 June 2026 until 1 October 2026: [13] "Ada at number 9 keeps our key now, ring her bell twice."
  also said on ..., not settled: [n] "..."
PITCH, which pitch to tune it to:
  now: not known
...

Other lines that match the question:
[n] {date}: "..."

The tuner asks: {question}

Give the numbers of the lines you rely on, whether the notes tell it (known), and the answer in one short sentence with only what was asked.
```

Schema: `lines` (at most 4 integers), `known`, `answer`. A fact that starts later prints `from 1 October 2026 on:`. **The rival** has the same system prompt and frame. In
place of file and matches: `Everything the customer wrote, oldest first. Where two lines disagree, the later one counts, unless it holds only for a short
time or is about somebody else:` and every sentence as `[n] {date}: "..."`.

**Plain notes**, system: `You keep the memory of a piano tuning business. Write down what is worth remembering about this customer from their message, as short notes.` User:
`Customer's message:` and the message; schema `notes`, a list of strings. Tidying, system: `You tidy the memory of a piano tuning business. Merge duplicates, remove what is out of
date, and keep every fact that still holds. Reply with the tidied notes.`

## 17. Fixtures (`customers.yaml`; today is 1 December 2026)

As probed, one message per line (`messages: [{on, text}]` in the file). The keys stay in the tests.

```text
Vera Hallam
  2026-02-03 Hello, could you tune my upright, a Finch from the thirties? We're at 14 Cooper's Row. If nobody answers, the key is under the blue flowerpot by the back door.
  2026-02-05 Mornings suit me best, any day but Thursday. Please park behind the church, our street is for residents only.
  2026-02-20 Lovely job, thank you. I play it with an old clarinet that runs flat, so 435 again next time, please.
  2026-04-02 The middle pedal squeaks when it rains. Is that something you could look at?
  2026-05-18 My sister keeps her spare key under a stone, can you imagine. I tell her every time.
  2026-06-14 We had a break-in down the road, so all our locks are new. Ada at number 9 keeps our key now, ring her bell twice.
  2026-07-02 Ada is away this week. Ring me on 0555 0142 and I'll come home to open up.
  2026-08-30 We're moving house! From 1 October the piano is at 3 Tanyard Lane, up one flight of stairs.
  2026-10-12 Settled in at last. The street door here has a code, 4417, just walk up. You can stop right outside.
  2026-11-03 I gave the clarinet away, so please tune it to 440 from now on.
Tom Garrity
  2026-01-11 My baby grand is at 22 Mill Rise, the second house after the bridge. It's a Marlin, about 1960.
  2026-01-12 You can reach me on 0555 0161 after six. Weekends are out, I'm afraid, I referee.
  2026-01-28 The B flat above middle C buzzes. Otherwise it's perfect.
  2026-03-09 A neighbour of mine has moved to 8 Weir Street and needs a tuner. Shall I pass on your card?
  2026-05-06 Quick news: the Marlin went to my daughter's last weekend. It now stands at 5 Orchard Close, in the front room.
  2026-05-07 She's usually home, just ring the bell. There's a big gravel drive, use that.
  2026-08-22 I've stopped refereeing. Weekends are fine too from now on.
  2026-09-15 For the wedding on 3 October only, could you bring it down to 435? The band has old instruments.
  2026-10-20 The wedding was wonderful. When I was a boy we had a Finch that never stayed in tune.
Rosa Pym
  2026-02-02 We live at 3 Ferry Steps, the yellow house. Ring me on 0555 0190, I never read email.
  2026-02-04 The caretaker will let you in, his flat is on the left. Leave the van in the yard.
  2026-03-19 Thank you, it sings again. Could the hammers do with a new set next year?
  2026-04-23 The yard is full of scaffolding until the end of May, so use the street for the next visit.
  2026-06-08 Our caretaker has retired. Press the bell marked Pym and I'll buzz you in.
  2026-06-30 We're thinking of swapping the old Finch for something smaller. Nothing decided yet.
  2026-08-09 My number has changed to 0555 0177. Same yellow house, same everything else!
  2026-09-03 My cousin plays a Marlin grand and tunes it to 442. Too bright for me.
  2026-11-11 Tuesdays or Wednesdays are good for me. Not next Wednesday though, I'm at the dentist.
Hugh Tasker
  2026-01-14 The house is 40 Long Acre, and only Tuesdays work for me, I'm home all day then.
  2026-01-15 It's a small upright, a Corbel. Please tune it to 440.
  2026-01-27 It smells a little musty inside. Moths, do you think?
  2026-04-10 I've started a new job, so it has to be Saturdays from here on.
  2026-04-11 You'll need the gate code: 2290.
  2026-07-16 There was a fuss about parcels, so the gate is on 6158 these days.
  2026-08-05 Funny, I still type 2290 half the time.
  2026-09-19 While the floors are done the piano is at my brother's, 12 Weir Street. It comes home in October.
  2026-10-28 The Corbel is back where it belongs, at Long Acre. The floors look splendid.
Mina Osei
  2026-02-06 We're at 17 Chapel Row. Park in our drive, there's room for a van.
  2026-02-07 Evenings after six are best, I teach all day. Text me on 0555 0113.
  2026-03-01 My son has started lessons! He likes the pedals most.
  2026-05-12 The drive is a garden now, with a pond. The station car park is the nearest.
  2026-05-20 The station car park closes at eight, by the way.
  2026-07-03 I'm on leave until the end of August, so mornings are fine this summer.
  2026-09-09 Back at school. Evenings again, please.
  2026-10-02 We might get a lock with a code one day. For now the bell does the job.
  2026-11-17 The old Finch went to the school and we have a small Marlin grand in its place.
Edda Quill
  2026-01-20 I'm at the Old Forge on Station Road. Two pianos in the hall, but only the Corbel upright is mine to look after.
  2026-01-21 Please tune it to 435, I accompany an old flute.
  2026-01-22 Knock hard, I'm a bit deaf. Any weekday after ten.
  2026-03-04 Thanks, it sounds wonderful. Do you also repair harmoniums?
  2026-04-18 The flute is sold. Standard 440 from now on.
  2026-06-02 I was wrong about the flute, the buyer changed his mind. Back to 435, please.
  2026-07-25 As of 1 September I'm in Dunmallow only on Mondays, so it has to be a Monday.
  2026-08-10 If I'm in the garden, the side door is open. Mind the step.
  2026-10-30 My phone is broken for good. Write to edda@oldforge.example instead.
Nils Aberg          # only for the step `why`
  2026-01-10 The piano is at 22 Mill Rise, second house after the bridge. The key is with the baker.
  2026-06-14 By the way, on 1 June we moved the piano for good: it's at 8 Weir Street.
```

## 18. Build order

One builder; two would mostly wait for the schema. Each step leaves something that runs.

1. Skeleton, port, compose project `asd-memory` (`postgres:18.7-alpine`, `log_error_verbosity=terse`, label `org.springframework.boot.ignore`), the four logins. H1, H8.
2. `log` and `file` with the writer and the two dates: C2, C3, C5, C6, H2 (without a model).
3. `read`: C4, H3, H7; compare the requests with section 16.
4. `answer`, `naive`, `rival`: C1, C9.
5. `tidy`, desk: C7, H9. `forget`: C8, H4, H5, H6.
6. Exam with grader and readers (H10), first with the model unreachable. `demo.sh`, live run, README with run sheets and measured seconds.

Deliberate breaks before the review: the last column of section 12, and each constraint, right and cascade dropped by itself.

## 19. How to fool it

"The main guarantee" is that what has ended or was forgotten isn't handed to the tuner as current. The ten most likely ways:

| # | Input or race | What happens |
|---|---|---|
| 1 | "The gate is on 6158 these days", taken for ADDRESS, then forget ACCESS | No pointer finds it. It is in the list "goes unless you keep it". Kept by hand: it can't become ACCESS, but the lookup finds it. **A person can leak it** |
| 2 | One sentence with two subjects: "at 40 Long Acre, and only Tuesdays". Forget TIMES | The sentence goes, and the address with it. The preview says so first. ADDRESS is then "not known", never the older address: that one stays ended |
| 3 | Forget the sentence that ended a fact, not the fact | The old fact stays ended (`valid` keeps its end; `ended_by` becomes empty). Tried |
| 4 | A reader or tidy-up that started before the forget and writes after it | Refused by foreign key or check, in both orders. Tried |
| 5 | An old mailbox is imported after the forget, code included | Refused at `POST /messages` by its date. With a **false date after the forget** it counts as newly said: the module believes dates |
| 6 | A sentence arrives between the preview and the click | 409; the preview is shown again |
| 7 | "The bell is broken today, so please knock" | Ends "ring the bell" by mistake (seen). The file shows the sentence, "today" included, and the bell as "before". The tidy-up doesn't find it. A person has to |
| 8 | A change that the reader takes for somebody else's: "She's at 5 Orchard Close", of the piano at the daughter's | No fact, no remark (seen once in 17). The old address stays, with its date. The tidy-up may find it; nothing promises it |
| 9 | "As I said, no news about the key", said later and called DIFFERENT | It would become the ACCESS fact and say nothing. The real one is "before", still in the prompt and one click away |
| 10 | The customer repeats the forgotten code next week | It is a fact again. On purpose: they told us. The desk sees the seal's date beside it |

Also: an answer being written during the click may still name the thing; a restored backup brings back sentences and the old seal (README: run the forgets again after a restore).

## 20. Open questions, with the answers recommended

1. **A Haiku row in the exam?** Yes: the rival alone, on Claude Haiku 5.5. A stronger model may well read the whole record without a mistake, and a viewer will ask. About
   70 calls of under 1,000 tokens: about $0.01, capped at $0.10. It costs about 120 lines of copied adapter.
2. **In a forget, does an unread list delete or keep?** Delete. A careless click then loses small talk, which nobody promised to keep, instead of leaking what we promised to forget.
3. **Are the judge's missed marks (73 % exact instead of 78; 4 facts ended by mistake in 56 cases) a reason to stop?** No. With them, the whole path still beat the rival, 42 to 34. But the module must not hide it: the README gives the fresh count, the file shows sentences
   instead of values, and the exam counts "wrong, and nothing says so" by itself.

## 21. Left out on purpose

Embeddings and summaries (section 5), free subjects, a graph, decay of old memories, login and access rights (`rag`, `support-agent`), a page in the browser, and "forget this one
sentence" outside a subject: a `delete` by hand, with the same cascade.
