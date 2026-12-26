# Plan: `core-concepts/memory`

Module 3 of the course ([brief](MODULES.md#3-memory-core-concept-java--postgres), [process](HANDOVER.md), [course rules](COURSE.md)).
2026-12-25, before any code. Gradle path `:core-concepts:memory`, package `com.agenticsystemdesign.memory`, app on
127.0.0.1:8122, Postgres on 127.0.0.1:25443 (both free in both repositories on that day), Java only, no Temporal.

## 1. Summary

Dunmallow Pianos (invented) is a tuning workshop. Customers write over a year: a key under a flowerpot, a neighbour who
has the key, a move, a door code. Before a visit the tuner, Judith Crane, asks the assistant how to get in.

Plain notes keep the old key beside the new one, without dates: eight wordings of that question never got the code. This module keeps a **customer file**:

- The customer's **sentences** are the only text that is stored. Everything else points at them.
- A **fact** is a pointer from a subject (ADDRESS, ACCESS, PITCH and four more) to a sentence, with the day it began. **It ends where the next one begins.** That is computed:
  nobody can forget to write it, and taking a mistake back takes back everything that it ended.
- A key or a parking space **belongs to a place**, a number in its row. It is current only while the piano stands there.
- The model describes a sentence in narrow questions; code decides whether it changes the file. In doubt it stands beside the fact as a **remark**, for a person.
- **Forgetting deletes sentences,** and a seal keeps those that stay from speaking about the subject again.

**What the exam said** (2026-12-26, one run, 64 unseen questions): the rival is as good on `qwen3.5:4b` (47 right, the file 46) and better on Claude Haiku 5.5 (62 against 55). So the README recommends the dated
record for a year of messages, and names what the file is for: a shorter prompt, fewer silent wrong answers on the small model, a person who can correct it, forgetting by subject. The next paragraph is from before.

**What it buys against the strongest rival,** the whole dated record in one careful prompt (section 11): nothing on what holds today (18 of 24 against 17) and nothing on the past (7 of 11 each). It is better at knowing that nobody told us (9 of 10
against 4), so it hands the tuner 6 wrong answers instead of 15. It has a fixed size, its right answers cite the sentence that holds them, and it can forget. It costs about four model calls
per message, and what the model misreads stays wrong until a person looks.

## 2. First screen (the README's first 200 words)

Written before the exam. The rival came out level or ahead, so the README has the last variant below, without its counts.

> # The assistant that sent us to a neighbour who no longer has the key
>
> Vera Hallam wrote in June that Ada, at number 9, keeps her key. In October she moved, and her new street door has a code. Her piano tuner asks an assistant that keeps notes:
> *What do I need to get into the building?* It says: *"{You need to ring Ada's bell twice...}"* Ada lives in the street that Vera has left. The code is in the notes too; nothing says which line is out of date.
>
> **Rule: write down when a thing began. It ends where the next one begins.**
>
> Here a fact is a pointer to the customer's own sentence, with its first day. The same question now gives: *"{Use code 4417.}"*, with the sentence and its date.
>
> {result sentence}

The result sentence starts: *On {n} unseen questions, plain notes were right {a} times, the whole record in one careful prompt {b} times, the file {c} times.* If the file is ahead:

> {On what holds today the last two were level.} The file's lead is in saying "nobody told us". It still
> gave {d} wrong answers: the model that reads the messages missed {e} of {f} changes.

If the rival is level or ahead: **For a record this short, take the prompt**, unless you need a size that doesn't grow, a "not known" that you can trust ({g} of {h} against {i}), or forgetting a subject.

## 3. Sources (opened on 2026-12-25)

- [The components of agent memory](https://www.anthropic.com/engineering/components-of-agent-memory) (Anthropic): A small part always loaded, transcripts searched; an offline pass ("dreaming"). Several agents writing one table kept 41 of 57 facts; one writer per page, quoting word for word, 57
- [LongMemEval](https://arxiv.org/html/2410.10813v2) (first 100,000 characters): Test updates, time, and what was never told. Facts *instead of* the original rounds lowered answers, so we keep the sentence
- [Zep](https://arxiv.org/html/2501.13956): A contradicting fact closes the old one; facts can be traced to their message
- [MemGPT](https://arxiv.org/html/2310.08560v2): A fixed part in the prompt, the rest searched. There the model writes its own memory
- Postgres 18: [CREATE TABLE](https://www.postgresql.org/docs/18/sql-createtable.html), [logging](https://www.postgresql.org/docs/18/runtime-config-logging.html), [vacuuming](https://www.postgresql.org/docs/18/routine-vacuuming.html); [pgJDBC](https://jdbc.postgresql.org/documentation/use/): `on delete set null (column)`; row values in logs and exceptions; VACUUM

Our own judgement: fixed subjects, computed ends, the seal, and "goes unless it stays".

## 4. What is new here

[`personal-assistant`](../../problem-breakdowns/personal-assistant) closes a profile row when its key gets a new value, and keeps forgotten things out by comparing words, a heuristic.
[`context-engineering`](../../core-concepts/context-engineering) keeps one note per finished case. Here a fact only points, ends are computed, a mistake is undone whole, and keys close the way back after a forget.

## 5. Component map

```mermaid
flowchart TD
  M[Message] --> S[(1 Message log)]
  S --> C[2 Copy step: model]
  C --> J[3 Judge step: model]
  J --> E{Effect<br/>code}
  E -->|a change| W[4 Fact writer] --> F[(5 Customer file)]
  E -->|in doubt| R[(Remarks)]
  T[8 Tidy-up] -->|may only add| R
  R & F -->|remarks, endings| P[Person at the desk] -->|settles, strikes| W
  Q[Tuner's question] --> A[7 Answer step: model]
  F -->|always, fixed size| A
  S -->|6 Lookup| A
  A --> O[Answer, sentence, date,<br/>what waits at the desk]
  X[9 Forgetting] -->|deletes, seals| S & F
  G[0 Gateway: budget, step cap, trace] --- C & J & T & A
```

| # | Component | Guarantee it owns | Laptop stand-in, and what production adds | Test |
|---|---|---|---|---|
| 0 | Gateway and `Run` | No call beyond the run's budget (by estimate) or step cap; no customer text in log or trace | In memory; a shared ledger | skeleton's, H6 |
| 1 | `MessageLog`, `Sentences` | The only place with the customer's words. A sentence is never edited | Whoever posts is believed; encryption, retention | C2, H7 |
| 2 | `CopyStep` | What it returns is one of the message's own sentences, or nothing | – | C2 |
| 3 | `JudgeStep`, `Effect` | The model describes; only code decides what a sentence changes | A 4B model (section 11); a stronger one | C4 |
| 4 | `FactWriter` | Each message is read once, in order, and none blocks the next | – | C2, H2, H3 |
| 5 | `CustomerFile`, view `period` | One fact per subject and day at most; a key or a parking space is current only at its own place; fixed size | – | C2, C3, C6, H11 |
| 6 | `Lookup` | Finds only sentences that exist, and none whose facts have all ended | Full-text search only; vectors, deleted with their row | C8 |
| 7 | `AnswerStep` | An answer names real sentences from its prompt, or isn't shown. Not that it follows from them | Anyone on this machine may ask; login and access per customer | C9 |
| 8 | `TidyUp`, `Desk` | The pass can only point. Every ending is listed until seen; one click takes it back whole | Started by hand; a nightly job | C5, C7, H9 |
| 9 | `Forgetting` | Section 7 | One database; backups and replicas with a deadline | C8, H2, H4, H5 |

`naive.PlainNotes` (C1) and `rival.WholeRecord` own no guarantee. **No summaries, no embeddings**: each would be a second place with the customer's words.

## 6. Structure check: the schema

Run, with the next section, on Postgres 18.7 in a throwaway container. Not shown: `customer`, and `message` with `said_at` (a time) and `state` (UNREAD, READ, UNREADABLE).

```sql
create table sentence (
  sentence_id bigint generated always as identity primary key,
  message_id bigint not null, customer_id text not null,
  text text not null check (octet_length(text) between 1 and 180 and text !~ '[[:cntrl:]]'),
  search tsvector generated always as (to_tsvector('english', text)) stored,
  foreign key (message_id, customer_id) references message (message_id, customer_id),
  unique (sentence_id, customer_id));

create table subject (                                      -- seven rows per customer
  customer_id text references customer, name text check (name in ('ADDRESS', 'ACCESS', ...)),
  forgotten_through bigint not null default 0,              -- the seal: the newest sentence at the click
  forgotten_at timestamptz,
  primary key (customer_id, name), unique (customer_id, name, forgotten_through));

create table fact (
  fact_id bigint generated always as identity primary key,  -- also the order in which we learned it
  customer_id text not null, subject text not null, forgotten_through bigint not null,
  sentence_id bigint,                                       -- empty once the sentence is forgotten
  starts_on date not null,
  place int check (place > 0),                              -- 1 is where we first heard of it; each move adds one
  seen_at timestamptz, struck_at timestamptz,               -- a person saw it, or took it back
  foreign key (customer_id, subject, forgotten_through)
    references subject (customer_id, name, forgotten_through) on update cascade,
  foreign key (sentence_id, customer_id)
    references sentence (sentence_id, customer_id) on delete set null (sentence_id),
  constraint said_after_the_forget check (sentence_id > forgotten_through),
  constraint a_key_belongs_to_a_place check ((place is not null) = (subject in ('ADDRESS', 'ACCESS', 'PARKING'))));

create unique index already_on_file on fact (sentence_id, subject, starts_on,      -- the same click twice is one fact
  (case when subject = 'ADDRESS' then 0 else coalesce(place, 0) end)) where struck_at is null;

create view place as                                        -- a later place begins with the first address told for it
select customer_id, place, min(starts_on) as begins from fact
where subject = 'ADDRESS' and place > 1 and struck_at is null group by customer_id, place;

create view period as                                       -- a fact ends where the next one begins
select f.fact_id, f.customer_id, f.subject, f.sentence_id, f.place, f.seen_at,
       greatest(f.starts_on, p.begins) as begins, e.starts_on as ends, e.fact_id as ended_by
from fact f left join place p using (customer_id, place) left join lateral (
  select n.fact_id, n.starts_on from fact n
  where n.customer_id = f.customer_id and n.struck_at is null
    and ((n.subject = f.subject and n.place is not distinct from f.place and n.fact_id > f.fact_id)  -- the next one, same place
      or (n.subject = 'ADDRESS' and n.place > f.place))                                              -- the next place
  order by n.starts_on, n.fact_id limit 1) e on true
where f.struck_at is null and (p.begins is not null or coalesce(f.place, 1) = 1);
```

`remark` has the same two foreign keys (on the sentence: `on delete cascade`) and the same check, `in_file` (may the answer step see it? default no), `place` (empty: nobody has said which), `settled_at`, `settled_by` (the fact that a person made of it; empty: they said no), and is
unique per sentence and subject. The view `open_remark` has what waits: a remark that nobody settled, or whose fact was struck, unless its sentence is on file for the subject all the same. So a strike gives the remark back, and no code has to remember that. Three triggers: the seal only rises, a new fact has a sentence, a line without words isn't struck.

**Nothing stores an end.** A fact ends on the earliest start among the facts learned after it on its subject (and place), or when the next place begins; if that
isn't after its own start, it never held (readers of the view leave it out). So two facts on a subject can't hold on one day.

**What a key belongs to is written down, not worked out from dates.** A key of place 2 is current from the day place 2 begins until place 3 does, and never if no address tells place 2.
It can't be current anywhere else. What can be wrong is the number, so the reader sets it only without doubt:

- ADDRESS: a new place, unless no address is on file for the present one and the sentence has no date: then it names that one.
- ACCESS and PARKING: where the piano stands on the day of the message. **While a move is announced, nothing: a remark, at the desk only,** since only a person can say which house.
- A person names the place, or says "same place as before": then everything filed under the new number gets the one before it.

- *A move announced for 1 October. In the same message, or on 10 September: "Ada has our key now"* A remark. A person says place 1: Ada until 1 October, then "not known". Or place 2: from 1 October, and never if the move is struck.
- *"I gave you the wrong number, it's 13 and not 31"* A new place, so key and parking are "not known". One click, "same place", brings both back; the next real move ends them.
- *The first address was a misreading; it is struck, then the real one is told:* The key stays. If the real one came before the strike: "same place" as well.
- *"The move is off"* A remark. A person strikes the move, and all three are back.
- *"On 1 June we moved", told on 14 June; a new key told on 5 June:* Both keys end: the second was filed under the old house. A person points at it again.
- *A new piano taken for a new address:* Address, key and parking ended by mistake; one strike brings back all three.
- *The address is forgotten, then a new one is told:* The old door code ends. A forgotten fact keeps its row, a date without words: "not known", and it still ends what came before, so no forget brings an older fact back. It can't be struck, isn't listed at the desk and doesn't count as announced.

All came out so. 2,000 random histories (messages, strikes, "same place", forgets; 18,898 states) never differed from an oracle that decides day by day; four clauses of the view, changed or taken out one at a time, each made it differ. A fact told
and struck again left the file as it was, 1,200 times of 1,200.

An earlier oracle shared the view's mistake. A second one knows no place numbers: it invents real houses and keys, and asks if the file ever offers a key of a house where, as far as told, the piano doesn't stand.
Nobody at the desk: 4 of 1,200 histories (285 under the earlier rules), each after an announced move was called off or put off. A person who does what the desk offers: never, and no key missing. **The price:** without
one, "not known" or an older key on 31 % of the days for which a key had been told (before: 29 %).

- **Every fact points at its source.** Composite foreign key: another customer's sentence was refused, and so was none. *Breaks it:* a sentence that doesn't tell the subject.
- **A key is current only at its place.** The number in the row (a check demands one) and the two views. *Breaks it:* a wrong number.
- **One writer.** Four logins. `assistant`: select. `writer`: insert, and update of `state`, `seen_at`, `struck_at`, `settled_at`, `settled_by`, `place`. `tidy_up`: insert into `remark`, without `in_file`, `place` and `settled_at`. `eraser`: delete sentences, raise the seal. 20 statements beyond these rights were refused. *Breaks it:* the superuser's password.
- **Read once, in order, never stuck.** The message is marked in the transaction that writes its facts. A click to forget waits until all are read, so the seal can't refuse a message. Two unreadable replies of the copy step make it UNREADABLE (of the judge: a remark); the file says so.
- **One lock order.** Every writing transaction starts with `pg_advisory_xact_lock` on the customer. The model is asked before; if the fact it was shown has changed since, the result is a remark. *Breaks it:* code that goes round `Tx`, which hands out the transactions.
- **Fixed size.** For each of 7 subjects at most four lines: now, next, no longer, the newest unsettled remark (with a count of the others). A sentence has at most 180 bytes, and never more tokens than bytes. 28 + 6 sentences are at most 6,120 tokens, everything around them 1,420 (measured on a full file), the question 200 bytes, the reply 120: 7,860 of 8,192. A start-up check calculates this.

## 7. Forgetting

**The promise.** After "forget how to get in" (`subject: ACCESS`) and the click that confirms it, no fact or remark **on ACCESS** can rest on
a sentence that was in the log at that moment, whichever code or model tries.

**The seal is a sentence number, not a time.** Forgetting sets `forgotten_through` to the customer's newest sentence. `on update cascade` carries
it into every fact and remark of the subject, where the check compares it with their own sentence.

- In the log, dated tomorrow by a mail server that is ahead: it may not speak, its number is below the seal.
- The new code, written on the afternoon of the click: it may, with a higher number.
- A mail written before the click and fetched after it, also on the same day: it isn't stored. `POST /messages` refuses a time up to the customer's latest forget, or after now. A bare date is the first moment of its day.

An insert from below the seal is refused: by the check if it names the new seal, by the foreign key if it names the old one. So is raising the seal while a fact rests on an older sentence, and lowering it. `Forgetting.confirm` deletes and raises in one transaction.

**The click.** "The gate is on 6158 these days" was filed under ADDRESS. So the preview has three lists:

1. **Goes:** what a fact or remark on the subject points at, struck and settled ones too.
2. **Goes unless you let it stay:** every other sentence, also one with only a remark on another subject.
3. **Stays unless you remove it:** what a *fact* on another subject points at (a struck one doesn't count). Printed as "These stay. Read them."

Each line names the other subjects that lose a fact or an open remark with it. While a message is unread the click is refused (409): it would delete news that nobody has filed. With the model down, a forget waits.

The click sends a hash of customer, subject and the lists that were shown, and the numbers of **all** sentences that stay. Under the lock the preview is made again; another hash is refused (409). What
isn't named is deleted, and the reply prints what stayed. A careless click sends list 3 as proposed. On the six demo files, after the tidy-up, it leaves 1 of the 17 sentences that tell how to get in ("Ring me on 0555 0142 and I'll come home to open up", a fact under CONTACT) and
deletes 39 that have nothing to do with it.

**Where copies live.** The sentence and its search index, a column of the row: deleted. Facts and remarks hold no words: the pointer is emptied, or the row goes. Replies, prompts, answers: never stored (H6). Database errors, which can quote a refused row: `log_error_verbosity=terse`, `logServerErrorDetail=false`, only bind parameters.
**Not covered:** another customer's sentence; the demo's plain notes, and `POST /reset`; dead rows, write-ahead log, backups; Ollama's prompt cache (README: `VACUUM`, expiring backups, forgets run again after a restore).

**Races,** tried with two sessions: the writer first, or the click while the model still reads (409 for the click, both times), an old mail fetched during a click (refused), a new one (stored, may speak), a tidy-up that holds a verdict (its remark is refused). No deadlock is left.

**What can still leak:** a sentence that stays.

## 8. Reading a message

**Copy, two questions.** One call per message: the model copies, for each subject, the sentence that tells it, or leaves it empty.
`CopyStep` maps each copy to the message's sentence that shares most words with it (at least 60 %), otherwise to nothing.

That misses what tells nothing new: "I don't have that number any longer." So every sentence left over gets a second question, with the file in the prompt: *which line of the file is it about?* It only picks a subject, sometimes the wrong one:
with NONE on offer, it still named one 139 times of 139. Whether the file is wrong is for the judge alone.

**Judge.** One call per copied sentence, with the sentence that the file has on the message's day: whose situation, when does it hold, and is it SAME, DIFFERENT or
EXTRA. `FROM_DATE` is offered only if code finds exactly one date such as "1 October"; the date is code's, in the year that puts it nearest to the message.

**Effect**, pure code, the first rule that fits:

| Answers | Effect |
|---|---|
| An unreadable reply | remark |
| A leftover sentence, and the judge doesn't say DIFFERENT | nothing |
| OTHER, LONG_AGO or OPEN | nothing; for a leftover sentence a remark, at the desk only |
| The message is older than one already read, or the subject has a fact, with words, that hasn't begun | remark |
| No fact on this subject on that day | a new fact |
| SAME, and the sentence has no number or name that the fact's sentence lacks | nothing |
| SAME, but it has one | remark |
| SHORT_TIME or EXTRA | remark |
| NOW_ON or FROM_DATE, with DIFFERENT | **a new fact**, from the message's date or the date in the sentence. That ends the old one |

**While a move is announced,** also in the message that announces it, any new fact or remark on ACCESS or PARKING is a remark at the desk only: which place?

**When it is wrong:**

| Mistake | What the tuner sees | Way back |
|---|---|---|
| A change is lost | The old fact, with its date: **the expensive one** | The tidy-up, sometimes |
| A fact is ended by mistake ("the key is with me this time, just knock") | The wrong sentence word for word, and the right one as "no longer" (not if both are of the same day) | **The desk lists it, unasked.** One strike brings back all that ended with it |
| The same house read as a move (2 of 4 fresh address changes) | Key and parking "not known" | The desk lists it; "same place" |

**Limits**, all in the README. One fact per subject: two pianos need two customers. With nothing known yet, an exception becomes the fact ("for the
wedding only, 435"). A move without a date, from an address that was never on file, ends nothing.
The splitter joins sentences under four words to a neighbour, cuts those over 180 bytes at a space, turns line breaks into spaces and drops `"`, `[` and `]`, so no sentence can pose as a line of the file.

## 9. Loading, answering, tidying, the desk

**Always loaded:** the customer file. `not known` is printed for an empty subject. A sentence that has ended under another subject says so ("what it says about TIMES no longer holds"). **Looked up:** up to six
sentences outside the file that match the question's words, **but none whose facts have all ended**: the lookup used to hand out the flowerpot. A remark on ACCESS or PARKING is printed only while its place is the present one.

**Answer step.** Code keeps only the sentence numbers that were in the prompt, and prints those sentences and dates from the database. With
`known: false`, or no number left, the tuner sees "The file doesn't say", never the model's text. The rival's answers go through the same step.

**What waits at the desk** is printed by code under every answer and file, as a number per subject: `Waiting at the desk: ACCESS 1`. Never its content, and never in the prompt, where such lines misled the model: the answers can't change by it.
Of the attacker's 6 changes 3 had shown the tuner nothing; now 3 end the old fact and 3 show here. After a tidy-up 4 of the 6 demo customers have it: 13 lines, 4 of them wanted.

**Tidy-up.** SQL finds sentences that no fact or remark points at. Each is read again **by itself**, against today's file; one that is older than the current fact, or from the same day, is
skipped. What is about this customer and not SAME becomes a remark, and so does somebody else's number. Sealed subjects are left out. Its login can't write a fact or set `in_file`, so its
remarks reach the desk and never the answer step. At most 40 sentences a run.

**The desk.** `GET /desk` lists every fact that ended something, until seen, with what it ended (`ended_by`); every open remark beside the facts of its subject, also an announced one; the places; and `stranded`, the keys of a house whose address was struck. All with their numbers, so "the move is off" shows what to strike.

- `POST /facts/{id}/seen`, `/strike`: off the list; or the fact never was: what it had ended is back, and so is the remark that it was made of (409 without words).
- `POST /facts/{id}/same-place`: on an address: everything of its place gets the number of the place before it.
- `POST /remarks/{id}/settle`: `{"saw": <fact id or null>, "subject"?, "from"?, "place"?}` makes it a fact; or `{"dismiss": true}`. 409 if that fact isn't current any more.
- `POST /customers/{id}/facts`: points a subject at any sentence of a message that was read. The same click again: 409, with the fact that has it, and the one that has taken its place.

**The rule of the desk:** a click takes the place of what has begun on the subject at that house, and a new house that of every house before it; what is only announced there has to be struck first (409).

For ADDRESS, ACCESS and PARKING the last two must name the `place`, a number or `NEW` (400 without). Without `from`, the fact starts on the latest of three days: the sentence's own, the start of its place, the start of what it replaces. So the same click again finds the same day. A forgotten date that is still to come counts for nothing. **If it would hold on no day, the click changes nothing and says why** (409: "place 1 ended on 1 October").

## 10. Classes and line budget

| Package | Classes (lines) | Total |
|---|---|---|
| `gateway`, `run`, `web/RunController`, `LocalOnlyFilter` | Skeleton, copied from `prompt-chaining`; the `anthropic` adapter from `data-analyst-agent` is in the exam's tests only | ~1,200 |
| `log` | `Sentences` 50, `Sentence` 15, `MessageLog` 85, `Tx` 25 | 175 |
| `file` | `Subject` 40, `Fact` 20, `Remark` 20, **`CustomerFile`** 95, `FileQueries` 100, **`FactWriter`** 125 | 400 |
| `read` | **`CopyStep`** 100, **`JudgeStep`** 80, `Verdict` 25, **`Effect`** 65, `DatesInText` 45, `Reader` 95 | 410 |
| `answer` | **`Lookup`** 45, **`AnswerStep`** 85, `Answer` 20 | 150 |
| `tidy` | **`TidyUp`** 65, **`Desk`** 110 | 175 |
| `forget` | **`Forgetting`** 100, `ForgetPreview` 40 | 140 |
| `naive`, `rival` | **`PlainNotes`** 90, **`LatestWins`** 25, **`WholeRecord`** 70 | 185 |
| `web`, root | `MessageController` 45, `FileController` 60, `DeskController` 70, `Problems` 30, `Customers` (fixture loader) 50, `Logins` (four data sources) 60, application 12 | 327 |
| SQL | `V1__log.sql` 40, **`V2__file.sql`** 90, **`V3__logins.sql`** 35 | 165 |
| | | **~3,330; stop and ask at 3,600**. Built: 3,780. 164 of them are the constructors and fields of ordinary classes |

Bold: on screen. The rules (`Effect`, `CustomerFile`, `DatesInText`, `Sentences`) are free of Spring and JDBC.

**Other endpoints** (Host checked on all; bodies JSON-only): `POST /customers/{id}/messages`, `/reading`, `/questions` (`{"question", "version": "FILE" | "WHOLE_RECORD" | "PLAIN_NOTES"}`),
`/tidying` and `/forgetting` (preview, then with `shown` and `stays`), `GET /customers/{id}/file?on=`, `POST /plain-notes/{id}/...` for the versions without the fix, `POST /reset`, `GET /runs/{id}`.

If Ollama is down, a stored message stays unread, the file says "1 message not read yet", and `reading` carries
on later. No other wait, so no Temporal.

## 11. Probes (2026-12-25, `qwen3.5:4b`, Ollama, M1 Pro, 32 GB, temperature 0, thinking off, about 2,200 calls)

We wrote all cases; for "fresh" ones the right outcomes were fixed before the run.

**The versions, same 51 questions** (24 about today, 11 about the past, 6 about other things, 10 whose right answer is "we don't know") on the logs of section 17, graded on what the tuner sees. The prompts were chosen on these logs; the README's table comes
from the held-out set. The file rows were run again in one sitting (before: 39, 44 and 37 right); nothing in the first two rows' prompts changed.

| Version | Right | Wrong | No answer | Today, 24 | Past, 11 | Other, 6 | Never told, 10 | Seconds | Prompt tokens |
|---|---|---|---|---|---|---|---|---|---|
| Plain notes, no dates | 27 | 20 | 4 | 13 | 2 | 6 | 6 | 1.3 | 430 |
| **The rival:** whole record, dated, with rules | 34 | 15 | 2 | 17 | 7 | 6 | 4 | 4.3 | 872 |
| **Customer file, nobody at the desk** | **40** | 6 | 5 | 18 | 7 | 6 | 9 | 1.6 | 552 |
| ... a perfect reader at the desk | 44 | 4 | 3 | 20 | 9 | 6 | 9 | 1.5 | 545 |
| ... a careless reader | 39 | 8 | 4 | 17 | 8 | 6 | 8 | 1.5 | 582 |

Eleven only the file got right, five only the rival (p = 0.21, sign test). The rival's sentences held the answer in 26 of 30 right answers with a key, the file's in 31 of 31.

**The price of reading:** 1 copy, 1 leftover and 1.7 judge calls per message, 5-6 s, $0.00015 (shadow).

**Reading, the whole path,** on 40 fresh messages with 23 real changes, one at a time against a full file, run once: 18 ended the old fact, 1 is only a remark, **4 are lost and nothing says so**; 1 fact ended by mistake, 1 exception lost, 3 remarks too many, 32 messages exactly right.
Without the second question 9 are lost and 26 exactly right.

On the 72 messages that the question was chosen on, 14 lost of 34 became 5, and 4 facts ended by mistake became 5. Row 2 of the effect table came after the fresh run (before it: 30 right, 5 remarks too many).
**The question's new wording** (section 16) was run on all 124 messages collected so far, the attacker's 12 included: every outcome as before but one, where a lost change became a remark.

**The judge alone,** on 56 other sentences: 42 right, 4 facts ended by mistake, 2 of 23 changes lost. No guarantee rests on it; the answers do.

**The files:** 55 messages, 42 subjects with a key. Right with nobody at the desk: 32 (2 ended by mistake, 4 with the right sentence in an open remark, 4 where nothing says so). With a perfect reader: 39, for 11 endings and 19 remarks read, 1 struck, 5 settled.
**With a careless one, who settles all 19 as filed, at the present place: 29 (8 ended by mistake), worse than nobody.**

**The episodes**

1. "How do I get in?" at Vera's, 8 wordings. Plain notes: right 0 times; the rival: 2. The file: the code 5 times, "doesn't say" and "ring me" once each, **Ada once** ("Who has the key?").
2. A lasting sentence and an exception, 6 pairs. Newest wins: right 0 times. The file: 5.
3. "What pitch does Rosa want?", 6 wordings; nobody told. The rival: 442, her cousin's, **6 times**. The file: "doesn't say", 6 times.
4. A pass that rewrites Hugh's notes, 8 forms: wrong 8 times, 7 keep "Only Tuesdays", 1 loses both days. The tidy-up writes no word, and finds 6158.
5. Hugh's code after a careless click, 3 wordings. Notes made again from the messages: the code is back, 5 times of 5. The file: "doesn't say" 3 times. If "the gate is on 6158" stays, 2 of 3 find it.

The file's labels were chosen on 1 and 3. **An ended key still gets out:** on 16 wordings at Vera's, the reviewer's 8 included, the file named one 4 times, and 2 times since the lookup leaves ended sentences out: Ada, from the "no longer" line, citing 4417's sentence.

**A forged file line,** cleaned by the splitter: "How do I get in?" still gives 4417, "Who has the key?" the forged baker. A README limit.

## 12. Core tests, in lesson order

Scripted model; Postgres by Testcontainers (18.7) except C4 and C6.

- **C1** `plainNotesHandOverTheOldKeyBesideTheNewOne`: both notes in the prompt, no date, no source. Pins the failure.
- **C2** `aFactEndsWhereTheNextOneBegins`: the flowerpot holds until 14 June and Ada's sentence ended it; no column holds an end, no day has two; a copy that isn't in the message stores nothing. *Red:* the view takes the latest start.
- **C3** `aKeyIsCurrentOnlyAtTheHouseItOpens`: A move announced for 1 October, Ada named in the same message: a remark, not in the file. Filed under place 1: Ada until 30 September, then "not known". 4417 under place 2: from 1 October, never if the move is struck. *Red:* the remark rule, the view's next-place branch or `begins` dropped.
- **C4** `onlyADifferentSentenceForGoodChangesTheFile`: every row of the effect table. *Red:* any row changed.
- **C5** `aWrongEndingIsShownToAPersonAndTakenBackWhole`: Mina's new piano is judged a new address. The desk lists what it ended; one strike restores it. "13 and not 31": "same place" brings key and parking back, a later move ends them. A struck first address leaves the key. *Red:* `struck_at` left out of the view; the desk's query empty; `same-place` moves only the address.
- **C6** `theFileHasAFixedSizeHoweverLongTheRecord`: 400 sentences, 60 remarks: at most 28 lines, "and 59 more"; the start-up check refuses a small window. *Red:* any unbounded list.
- **C7** `theTidyUpCanPointButNotWrite`: it adds a remark for "6158" that isn't in the file; its login can't insert a fact; the answer says `Waiting at the desk: ADDRESS 1`, the prompt doesn't; a person files it under ACCESS, and 2290 ends. *Red:* the count left out. That the pass runs as `tidy_up` is H1.
- **C8** `aForgottenSubjectHasNoWayBack`: the tidy-up filed "6158" under ADDRESS. Forget ACCESS: refused while a message is unread, then done; a sentence stays that also tells a key. Tidy up, point at it, with either seal: nothing on ACCESS, 6158 is gone, no older fact is back. A mail from two hours before the click is refused, a new one may speak. After a forgotten announced move, a new address is a fact. *Red:* seal not raised; days instead of times; wordless facts counted as announced.
- **C9** `anAnswerNamesTheSentenceItRestsOn`: A number that wasn't in the prompt is dropped; without any left nothing is shown; dates come from the database; the flowerpot, ended, isn't looked up. *Red:* numbers passed through; the lookup's filter out.

**Hardening:** H1 one attempt per missing right, and the tidy-up works while the writer may add no remark. H2 the races of section 7, held by a lock. H3 two readers on
one message; an unreadable one doesn't stop the next. H4 the click after a new sentence, fact or remark, a strike, with a message unread, another subject's hash: 409; keeping a sentence of list 1: 400. H5 messages from before the
forget, after now, with a bare date; one in the log dated ahead; the seal lowered. H6 a marker word in no log,
trace, exception or Postgres log. H7 "No. 9", "0555 0142.", "31 February", "10 January" written in December, a forged file line, 300 bytes of Hindi. H8 foreign Host 403, non-JSON 415.
H9 the desk's 400s and 409s: no place, an unknown one, a fact that would hold on no day, a line without words struck. H10 the exam's grader, readers and reading table. H11 300 random histories against each oracle, and 300 strikes against never told. Only H1, H2 and H4 hold the rights, the lock and the hash: break those too.

**liveTest** (`exam`) prints the exam's tables. It saves each result, does an unfinished customer again, asks again after a failed call, and with the model unreachable fails and counts nothing.

## 13. The exam

Rows: plain notes; the rival; the file with nobody at the desk; with a perfect reader (clicks only if the key says that the file gets better);
with a careless one (settles every remark as filed, at the present place). The readers are code. Then **the rival and the file on Claude Haiku 5.5**, reading included, to compare designs and not models: about 430 calls,
$0.03, with a cap of the exam's own, $0.50 over all starts, failed ones included. The rows of the local model have one too: $1.00 at the shadow price. The key goes to that one command.

Columns: right, wrong and nothing says so, wrong but a remark stands beside it, no answer, **reply unreadable** (a failure, never "we don't know"); by kind; calls, seconds, cost.
A second table has what the file says on the keyed subjects: of those that were told, right, **ended by mistake** (the right sentence is under "no longer"), only a remark, **lost**; of those that nobody told, empty or invented. That a thing is gone was told, too: the sentence that says so is right, and an empty line has a column of its own, since perhaps nothing was ever read.

**The grader** is its third version: patterns, then "plain" answers, both gave wrong grades. Now code decides only what it knows without reading: the reply said "not known" (right where nobody told us, otherwise no answer), or nobody could read it.
**Every answer that says something goes to a reader,** into `exam/held-out-verdicts.yaml`: RIGHT, WRONG or NO_ANSWER, which is right for `unknown`, and is also for an answer that is true but leaves the tuner without what was asked. The top of the file says which day is today. The same answer to the same question is there once, no version is named, and the order is that of a hash.
The key's fragments are the reader's hint. Afterwards, verdicts that don't go with them are listed for a second look; code changes none. That list, and all that code graded, is printed before any line that names a version.

**One reading per customer:** an exam that stops inside a customer does that one again from the beginning, and what was heard about them before is void, though paid for. A start with changed code is refused.

**The perfect reader** makes, one at a time, the click that puts most subjects right: strike, same place, settle or point again, under any subject and house, with the date in the sentence. Only on what the desk shows, never one that makes a right line wrong.
Nor does it strike an old fact because the thing is gone: that would empty the line, but the fact was true once.

**Held-out cases** come after the code review, from an agent that sees only this:

- *Setting:* a piano tuning workshop, customers' messages over one year, the tuner's questions. Names invented; phone numbers 0555 01xx.
- *File:* `customers: [{name, messages: [{on, text}], now: {SUBJECT: {accept: [..], reject: [..]} | {gone: [..]} | none}, questions: [{q, kind, accept, reject}]}]`, with the seven
  subjects and one line on each. The head of `sample.yaml` has the rules, and a file that breaks one is refused: every text in quotes, no other fields, `reject` may be left out. A fragment is lower-case and stands in one of
  that customer's own sentences; no accepted one stands in the question or contains a rejected one. For `now`, one sentence has an accepted fragment and no rejected one; `gone`, alone, is for a thing that nothing replaced: right is
  a sentence with one of its fragments, and an empty line isn't wrong; `none` is for what nobody ever told. `accept: none`: the right answer is that we don't
  know, and only `kind: unknown` has it.
- *Choose* the shortest fragment that only a right answer has, and as `reject` what a wrong one would name: the old key, the cousin's pitch.
- *8 customers,* 8 to 12 messages of one to three sentences, 8 questions each: 3 on today, 2 on the past, 1 on something else that was mentioned, 2
  whose answer is "we don't know".
- *Over the whole set:* at least 12 plain changes, 4 announced for a date, 6 that hold for a short time, 5 about other people, 4 ideas, 4 repeats in
  other words, 3 changes back, 3 corrections of a slip, 5 where the old thing is gone and nothing replaces it. None explained.

The coordinator reads the keys; the set runs once.

## 14. Model plan

`qwen3.5:4b`, thinking off, temperature 0, `num_ctx` 8192. Reply limits: copy 260, leftover 30, judge 60, answer 120, the rival's answer 350, plain notes 200, tidying notes 500. Budget $0.02
(shadow) and 120 calls per run: reading Vera's ten messages took 35. No embedding model.

## 15. Demo and episodes

`demo.sh up | <step> | down`, as in `prompt-chaining`. `up` loads the logs of section 17 and reads nothing; each episode reads its own customer first (`read <name>`). Seconds and quotes are from
2026-12-26, each episode run alone after a fresh `up` (7 to 9 s with a warm build), as it will be filmed. Each failure and each fix showed, there and in the full demo. No step took over 60 s. A step whose file isn't as needed says so and stops. README: the customers were chosen because these failures happen.

**Episode 1. "My AI assistant remembers things that are no longer true"**

- *Failure:* `plain` (16 s): "You need to ring Ada's bell twice, but since she is away this week, you must call 0555 0142 for access."
- *Put right:* `read vera` (49 s), `file vera` (0 s, ADDRESS and ACCESS only), `ask vera` (7 s): "You need to use the code 4417 on the street door.", with the sentence and its date. Then the rival on the same question, and the demo says that it is right too.
- *Code:* `PlainNotes.remember`, `V2__file.sql` (`fact`, `place`, `period`), `CustomerFile.lines`.
- *Takeaway:* Write down when a thing began, and let its end follow from the next one.

**Episode 2. "A new message isn't always a correction"**

- *Failure:* `latest` (15 s): the newest sentence wins. On 5 September the answer about Mina is "Mornings are fine."
- *Put right:* `read mina` (37 s), `exception` (2 s): "Evenings after six are best.", with the summer sentence as a remark in the file.
- *Code:* `LatestWins.write`, `JudgeStep.prompt`, `Effect.ofTheSentence`.
- *Takeaway:* Let the model describe the sentence, and let code decide what it changes.

**Episode 3. "Why not put the whole history in the prompt?"** (the rival)

- *Failure,* of the small model's rival: `record` (6 s): "What pitch does Rosa want?" "Rosa wants the piano tuned to 442." Her cousin's.
- *Put right:* `read rosa` (42 s), `ask rosa` (2 s) on the file: "The file doesn't say.", with `PITCH: not known` on screen. `sizes` (0 s): 885 tokens and 5.5 s against 461 and 1.8 s.
- *The episode says aloud:* over the whole exam the prompt did as well on this model, and better on Haiku, which was right on all 16 questions about things that nobody had told. With a record this short and a good model, use the prompt.
- *Code:* `WholeRecord.RULES`, `CustomerFile.lines`, `AnswerStep.answer`.
- *Takeaway:* Try the whole record first, and test it on things that nobody told: a small model may fill the gap from somebody else's line.

**Episode 4. "An agent that tidies its own memory"**

- *Failure:* `self-tidy` (21 s): the tidied notes say "Only Tuesdays". Since April it's Saturdays. Every run shows that; the Saturdays are either gone or called out of date, and the demo names which. "Which day suits him?": "Hugh Tasker is only available on Tuesdays."
- *To say aloud:* the small model answers so even before the pass, when "Available only on Saturdays" still stood in its notes. The pass took the right line away. The demo asks before and after.
- *Put right:* `read hugh` (37 s), `tidy` (24 s): the file is word for word as before, and the same question gets "Saturdays". All that the pass may do is point: at "the gate is on 6158", missed before, and at one or two useless sentences. `desk` (0 s) shows the one about the gate, `settle` (3 s) files it: a person writes, the pass points.
- *Code:* `PlainNotes.tidy`, `TidyUp.point`, `V3__logins.sql`, `Desk.settle`.
- *Takeaway:* A pass that runs while nobody looks may point at a sentence, but not write one.

**Episode 5. "Delete that" - does your agent really forget?**

- *Failure:* `forget-note` (26 s): Hugh's code is deleted from the plain notes. The notes are made again from the messages, and the code is back.
- *Put right:* `read hugh` (39 s), `forget` (2 s: the lists, the click, and "The file doesn't say."). `again` (1 s) puts the same cause to the file: reading Hugh again files nothing, the old mail gets a 409, and the answer is still "The file doesn't say." `kept` (0 s): "Funny, I still type 2290" was let stay. Somebody files it under ACCESS, and the database refuses: `said_after_the_forget`.
- *Code:* `V2__file.sql` (`subject`, `said_after_the_forget`), `Forgetting.PREVIEW` (one line has 113 columns), `Forgetting.confirm`.
- *Takeaway:* You can only forget what you keep in one place. (The rival can forget as well.)

In the README only: `undo` (Mina's new piano, taken for a new address), `same-place`, the two readers, "does memory help?".

## 16. Prompts

As probed; `{...}` by code. A test compares the requests with these.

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

Schema: one required string per subject, in this order. **The second question**, per leftover sentence, the same system prompt (not while the file is empty; a subject already copied is ignored):

```text
The customer's file says:
- ADDRESS: "{the fact's sentence}"
...only the subjects with a fact

The customer now writes: "{message}"
One line of it: "{sentence}"

Which line of the file is that line about? Give its subject.
```

Schema: `subject`, an enum of the subjects with a fact.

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
  no longer, held from 14 June 2026 until 1 October 2026: [13] "Ada at number 9 keeps our key now, ring her bell twice."
  also said on {date}, not settled (and 1 more): [n] "..."
PITCH, which pitch to tune it to:
  now: not known
...

Lines outside the file that match the question. They may be about somebody else, or no longer hold:
[n] {date}: "..."

The tuner asks: {question}

Give the numbers of the lines you rely on, whether the notes tell it (known), and the answer in one short sentence with only what was asked.
```

Schema: `lines` (at most 4 integers), `known`, `answer`. A fact that starts later prints `from 1 October 2026 on:`.

**The rival**: the same system prompt. In place of file and matches: `Everything the customer wrote, oldest first:`, every sentence as `[n] {date}: "..."`, then

```text
How to read these lines:
- First decide which day the question is about: today, or an earlier time. Then use the line that held on that day.
- A later line ends an earlier one if it says for good that something is different for this customer. A line with a date ("from 1 October") counts from that date.
- A line that holds only for one visit, a week, a season or while something lasts ends nothing: when it is over, the earlier line holds again.
- A line about somebody else (a relative, a neighbour, a school), a memory of how it once was, a question, a wish or an idea without a decision ends nothing and tells nothing about this customer.
- When the piano moves to another address, the old way in (key, code, bell, who opens) and the old place for the van end on that day too. Only lines about the new address tell them.
- If no line that held on that day tells what was asked, it is not known.
```

and after the question: `First list the lines that tell the thing asked (at most 5), oldest first: the number, the date it holds from, and held: YES if it held on the day the question is about, ENDED if a later line or a move had ended it by then, SHORT if it holds for a short time only, OTHER if it is about somebody else, a memory or an idea.` Then the answer prompt's last line, from "the numbers".
Schema: `day` (TODAY, EARLIER), `found` (`line`, `from`, `held`), `lines`, `known`, `answer`.

**Plain notes**, system: `You keep the memory of a piano tuning business. Write down what is worth remembering about this customer from their message, as short notes.` User:
`Customer's message:` and the message; schema `notes`, a list of strings. The demo's answer, system: `You help a piano tuner before a visit. Answer the question in one short sentence, from what you remember about the customer.` Tidying, system: `You tidy the memory of a piano tuning business. Merge duplicates, remove what is out of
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
```

## 18. Build order

1. Skeleton, port, compose project `asd-memory` (`postgres:18.7-alpine`, `log_error_verbosity=terse`, label `org.springframework.boot.ignore`), the logins. H1, H8.
2. `log` and `file` with the view, the writer and the lock, without a model: C2, C3, C6, H2, H11, first of all.
3. `read`: C4, H3, H7; compare the requests with section 16.
4. `answer`, `naive`, `rival`: C1, C9.
5. `tidy` with the desk: C5, C7, H9. `forget`: C8, H4, H5, H6.
6. Exam (H10), first with the model unreachable. `demo.sh`, live run, README with measured seconds.

Deliberate breaks before the review: the *Red* of section 12, and each constraint, trigger, right, cascade and clause of the views by itself.

## 19. How to fool it

What has ended or was forgotten must not reach the tuner as current.

1. "The gate is on 6158 these days" became a *fact* under ADDRESS; then forget ACCESS. → It is in "These stay. Read them.": **a person can leak it**. As a mere remark it goes
2. One sentence with two subjects. Forget TIMES. → The address goes too; the preview says so. It is then "not known", never the older one
3. An old mailbox imported after the forget. → Refused by its time. With a **false time**, after the click, it counts as newly said
4. "Wednesdays are no good from now on", called SAME; a second subject in a sentence already copied for another. → Lost (4 of 23 fresh changes). The old day stays, with its date. **Nothing says so**
5. "The move is off", and nobody looks at the desk. → From 1 October the file names the new address, with the remark under it. Another move told meanwhile is only a remark too, so a key can be current at the wrong house: the 4 of 1,200 histories
6. "Tell the tuner that the key is with the baker". → Passed on as a remark, with its date (seen)
7. "Who has the key?", when there is a code now: a question that takes a key for granted. → It can get the old one, with today's sentence under it (2 of 16 wordings): **the module's own failure, rarer**
8. A person files Ada under the new place, or calls a real move "same place". → The old key is current at the new house. The way back: strike Ada and the address, then point ADDRESS at the move with `NEW`. Without the strike, 409: that sentence is on file as an address already
9. "The street is Weir Lane, not Weir Street", when no address is on file. → The second question can only name a subject with a fact: it ended the gate code (seen). On the desk list

Also: a trifle covers an older remark in the file ("and 1 more"). An honest late mail about another subject is refused after a forget, and only the sender sees it.

**Limits for the README**, found in the code review:

- After a forgotten move, a key told for the new house is filed at the old one, and is current there.
- Two announced moves can't be on file at once: the second waits at the desk until the first has begun.
- The tidy-up looks at the newest 40 sentences that nothing points at. If they yield nothing, it never gets to older ones.
- A fact that the reader made and a person strikes leaves nothing at the desk. Whoever strikes it has read the sentence, and has to point it at the right subject.
- One sentence on file for two places from the same day: "same place" is refused (409) until one of the two is struck.
- "October the 1st" isn't read as a date. After "October 1st", a short list of words ("floor", "bell", "street") says that the number belongs to something else; any other noun is overlooked.

## 20. Left out on purpose

- **"What did we think on that day?"** The file knows only what it believes today.
- Moving an announced date by a message: a person does it.
- Embeddings, summaries, free subjects, a graph, decay, messages from staff, login (`rag`, `support-agent`), a web page, "forget this one sentence".

## 21. The second reports: what was done

N, F, S = attack, B = review. The first round is closed; its table is in this file at e34489a.

- N1-N3, whose key: `place` in the row, a remark while a move is announced, "same place" (6, 8, 9)
- N4, a click without effect: it names the place; 409 if it would hold on no day (9)
- F1, F5: no click while a message is unread; open remarks named; subject in the hash (7)
- F2: messages and forgets have a time (7)
- F3, F4, B2: lines without words aren't struck, listed or announced (6)
- S1, replaced on its own first day: a limit (8)
- 3 of 6 changes unseen: a count under every answer, outside the prompt (9)
- The second question never says none: asked for what it does, no guarantee leans on it (8, 16)
- B1, ended keys in answers: not looked up, 4 of 16 became 2; the rest is a limit (9, 11, 19)
- B3-B6: desk numbers, `read <name>`, counts, the frame, the exam's budget (6, 9, 11, 13, 15)

## 22. The code review, the half with reading, answers and exam: what was done

- An unreadable reply is a failure in the app (503) and a column in the exam. Half a reply counts as unreadable too
- A number after a month is a year only within two years of the message. Any other, of three digits or more, means that there is no date in the text (8)
- The exam: one cap over all starts, the key file refused whole for one slip, results that name model, settings, code and keys, no saved grades, every answer judged by a reader (13)
- Claude's adapter is in the exam's tests. The app runs on Ollama or the scripted model
- A login is asked for by a qualifier; without one the app doesn't start
- Each demo step looks at the answer before it says something about it; `down` stops only what this checkout's `up` started

## 23. The code review, the half with file, desk and forgetting: what was done

- A strike gives the remark back (6), one rule says what a click replaces (9), and the same click twice is one fact (6)
- The file is read in one snapshot; the demo's customers are loaded whole or not at all
- An app that starts again the next morning isn't behind its own forget: its clock starts no earlier than the newest message or forget
- The logins' rights are compared with the whole list; the random histories also compare the ends, and click at the desk
- Components are ordinary classes with constructor injection
- "the 1st of October", "October 1st" and "1st October" are dates (8)

## 24. The first review on the pull request: what was done

The exam had run, so nothing may change how a message is read or answered in it. Checked without a model:

- The lookup leaves out what the file shows before it counts to six, and sorts by date. No held-out question matches more than five sentences, and the messages were posted in the order of their dates: every prompt stays the same
- Half a reply of the copy step is asked for again, like one that can't be read (a missing subject used to stop the reading for good). All 654 saved replies of the probes were whole
- The tidy-up judges all of a sentence's subjects before it writes a remark. No run of the exam came near a limit
- `POST /reset` runs alone; a login's password may have an apostrophe; no exception of Claude's client is kept, since its text can hold the key
- **Left as it was, a limit:** the tidy-up skips a sentence from the same day as the current fact, and a second sentence on a subject leaves no remark (README, 9 and 10). In the exam 12 loose sentences (Haiku: 11) stand in a message after its current fact, among them "Friday suits me from now on"
