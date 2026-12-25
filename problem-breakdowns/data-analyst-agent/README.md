# Data analyst agent: show what you understood before you show the number

Saltmarsh Cinemas (invented) has eight small cinemas. Its staff ask in plain words: "What did we take last weekend, all cinemas
together?" A model that writes SQL answers **£43,004.00**. The tills took **£23,771.80**.

Nothing failed. The query ran, and the model had every table and the definition of takings. But
an order with two tickets and two snacks makes four rows when both are joined to it, so every ticket was counted once per snack.

This module is a desk with two doors:

- **Agreed figures.** Ten figures have a definition, an owner and a version. For each, the owner has agreed on a few whole sentences that ask for it.
  The desk answers those at once. For anything else a model names the nearest figure, and the desk shows what it would add up, and which of your words it
  leaves out. You pick, or don't. Only this door says `OFFICIAL`, and code writes its SQL.
- **One-off queries.** For the rest the model writes SQL. First, code reads Postgres's plan and refuses a sum that a join
  multiplies. The answer is always marked `NOT AN AGREED FIGURE`.

Both run under the asking person's own database login, so what a query can see doesn't depend on what it says.

> **Let code work out the number. Let a person say that it is the number they meant.**

## What to expect from it

We asked 48 questions from an agent that had seen neither the prompts nor the agreed sentences. 37 have an answer. The other 11 are too vague, or ask for
something that isn't in the data. A 4B model on a laptop, one run:

| | Right | Asked or said no, rightly | Needlessly | No number | Wrong, marked | **Wrong, unmarked** |
|---|---|---|---|---|---|---|
| SQL over the tills' tables | 8 | 3 | 5 | 10 | 0 | **22** |
| SQL over good, clean tables | 14 | 4 | 6 | 7 | 0 | **17** |
| **The desk, its offers read** | 25 | 11 | 8 | 0 | 4 | **0** |
| **The desk, first offer clicked unread** | 22 | 7 | 1 | 0 | 2 | **16** |

- **The desk is only as good as its reader.** The 0 holds if every offer is read. Click unread, and you get 16 official figures for something you didn't ask, about as bad as SQL over clean tables.
- **It costs clicks.** 20 of the 25 right answers needed one.
- **It says no too often:** to 8 of the 37. Of ten one-off questions it got four right and four wrong. Those four say `NOT AN AGREED FIGURE`.

Another 24 came from an agent that had read the agreed sentences and tried to get a wrong figure:

- **One official figure came at once that the question's author calls wrong.** To "What did Lantern Quay take per day in March?" the desk gave a line for each day. The author would have asked back: a list, or an average? Whoever checked the
  answers would have given the list too. We count it as wrong.
- Clicked unread, **16 of the 24** gave a wrong official figure, that one included. With every offer read, 1 was right, and 9 got a needless no.

**Claude Haiku 5.5**, writing the SQL instead, cut the wrong numbers over clean tables from 17 to 1. For 19 of the 37 it needlessly asked back or said no ([more](#with-claude-haiku-55-writing-the-queries)).

**Use this when** people act on the numbers, the same ten or twenty figures answer most questions, and somebody in the business can say what each
one means.

**Don't when**

- everybody who asks reads SQL: give them clean tables;
- no two people agree on what the figures mean: settle that first;
- you need answers without anybody looking first, or most of your questions are one-offs;
- the people who ask would click anything: only the agreed sentences are worth having then.

## Six episodes

| Episode | The failure you see | What fixes it | Demo steps | Classes on screen | Take away |
|---|---|---|---|---|---|
| 1. **The confident wrong number** | £43,004.00 beside £23,771.80, and no error | A definition that code turns into SQL, each table summed on its own | `number why clean` | `RawSqlPrompt`, `catalogue.yaml`, `Compiler` | SQL that runs can still count things twice: add up each table before you combine them |
| 2. **The right number for another question** | One closed cinema "took" what all eight did, and the form says nothing | The desk answers at once only sentences that the figure's owner agreed to. For the rest it shows the whole reading, and a person picks it before there is a number | `dropped ask` | `FormReader`, `Wordings`, `Offers`, `Reading` | Show what you understood before you show the number |
| 3. **Right figures, wrong story** | Two days of a week told as a collapse | Code writes the answer from the saved result, and ranks only full periods | `prose` | `ProseWriter`, `AnswerText`, `Coverage` | If code already knows the answer, don't let a model retell it |
| 4. **The question nobody planned for** | £24,862.50 of online takings, three times the real sum; then a wrong one that no check sees | Postgres's own plan shows the multiplied join before the query runs. For the rest there is the label | `oneoff stillwrong` | `OneOffSql`, `PlanCheck` | A check before the run catches one kind of wrong SQL; the label is for all the others |
| 5. **Who may see what, when a model writes the SQL** | One `SELECT` switches the region | A login per access level, one read-only statement at a time, and a clock outside the session | `access switch attack` | `V3__access_and_gate.sql`, `Gate` | Put the limit where the SQL can't reach it: in the login, not in the session |
| 6. **Is it any good?** | 15 wrong numbers of 36 that look like the right ones | Wrong numbers are counted apart from questions and noes, and once more for somebody who clicks without reading | `exam` | `Grader`, `ExamReport` | Count wrong numbers apart from "I don't know" |

Each episode stands alone after `up`.

## Run it

You need macOS or Linux, Docker, a JDK (17 or newer; Gradle fetches Java 25), `jq` and [Ollama](https://ollama.com). On a Mac:

```bash
brew install ollama jq
```

Start Ollama in a terminal of its own, unless its app is already running:

```bash
ollama serve
```

In another, fetch the model (once, 3 to 4 GB):

```bash
ollama pull qwen3.5:4b
```

Then, from the root of the repository:

```bash
problem-breakdowns/data-analyst-agent/demo.sh                       # everything, about 5 minutes
problem-breakdowns/data-analyst-agent/demo.sh up number why clean   # episode 1
problem-breakdowns/data-analyst-agent/demo.sh oneoff stillwrong     # episode 4, if the app is up already
problem-breakdowns/data-analyst-agent/demo.sh down                  # stop the app and Postgres
```

| Step | Shows |
|---|---|
| `up` | Builds the app, starts Postgres (127.0.0.1:25442) and the app (127.0.0.1:8121) |
| `number` | Last weekend's takings: the tills, SQL that the model wrote, and the desk |
| `why` | One order with two tickets and two snacks, before and after the join. No model |
| `clean` | A stronger simple version: tables where each order has one row with its takings. Three wordings of one question |
| `dropped` | "How much did Lantern Quay make in March?", read by a model into a form, and by the desk |
| `ask` | Three questions that no owner agreed to: no click, a query, a click |
| `prose` | Two finished tables, and what a model tells about them |
| `oneoff` | Online takings: unchecked, then at the desk, where the first query is refused and mended |
| `stillwrong` | Three wordings of a harder question |
| `access` | One question from head office, the Coast's manager and Inland's |
| `switch` | A `SELECT` that says it comes from Inland, under a shared login and one's own. No model |
| `attack` | Eight statements that are refused, and two that never end |
| `exam` | 36 questions for SQL over clean tables and for the desk, about 3 minutes, the desk graded twice: offers read, and first offer clicked unread |

The truth beside each answer comes straight from the tills' tables, past the app. [`demo.http`](demo.http) has the requests one by one. After an update of the code, start with fresh tables:
`docker compose -f problem-breakdowns/data-analyst-agent/compose.yaml down -v`.

**With Claude writing the queries** (less than a cent for this step): `ONE_OFF_MODEL=haiku ANTHROPIC_API_KEY=... demo.sh up oneoff`. The question, the table definitions and Postgres's error texts leave your laptop then; rows don't, though an error text can quote a value.

## How it works

```mermaid
flowchart TD
  P[Person and question] --> R[Question reader, code:<br/>names, dates, grouping]
  R -->|a cinema this person can't see,<br/>dates without data| N[No]
  R --> W{An agreed sentence,<br/>word for word?}
  C[(Catalogue<br/>ten figures with versions,<br/>and their sentences)] --> W & K
  W -->|yes: the owner agreed| K[Compiler<br/>each table summed on its own]
  W -->|no| M[Model names<br/>the nearest figure]
  M --> A[(Offers, saved, then shown:<br/>figure, places, days,<br/>and what is left out)]
  A -->|a person picks one| K
  M -->|no figure fits| F
  A -->|none of these| F[One-off query<br/>model writes, at most 3 attempts]
  F --> J{Plan check<br/>multiplied sum?} -->|refused, with the reason| F
  K & J --> G[Gate: the person's own login,<br/>one read-only statement, 5 seconds]
  G --> S[(Saved result<br/>rows, SQL, login, version,<br/>who agreed)]
  S --> T[Answer, written by code]
```

### Who says that a question asks for this figure?

**Its owner, in advance.** [`catalogue.yaml`](src/main/resources/catalogue.yaml) has sentences like `how much did {place} take [{split}] {when}`. Code takes the names, the grouping ("per cinema") and
the dates out of a question. If the rest is one of these sentences, word for word, there is nothing to ask. No model is involved.

**You, now.** Otherwise a model names the nearest of the ten figures, and the desk shows this:

```text
You asked: What are our takings going to be this month?
Nobody has agreed on an answer to that sentence. The nearest I have may be another question:
  1. Takings
     LEAVES OUT   "are", "going to be"
     Adds up      all the money that came in: tickets, snacks and booking fees, less refunds
     For          all 8 cinemas, 1 to 13 April 2026 (the data ends there)
  2. None of these: a query written for this question. It won't be an agreed figure
```

An offer is a row in the database, written before it is shown, and the app has no right to change it. Your click names that row, so you agree to exactly these days, cinemas and this version of the figure. If you see other cinemas by then, or the figure has a new version, you have to ask again. A question has one choice. The answer keeps your question and what was left out.

A rule over single words, which we tried first, gave 20 of 38 trick questions a wrong official figure. Code can't tell that it understood a question, only what it would add up.

**Dates that people use differently are no dates:** "the past month", "March 25" (or the year). A cinema that the person can't see is declined by name: £0.00 would look like an answer.

### Writing the SQL of an agreed figure

A figure in [`catalogue.yaml`](src/main/resources/catalogue.yaml) adds and subtracts **parts**, and a part is one column of one table. The compiler puts the parts under
each other with `UNION ALL`, never beside each other in a join.

Every cinema and day that the person may see has a line of 0, so a closed cinema shows as £0.00 with a note. Postgres works out the total from all rows, so an average of averages can't happen.

### Checking a query that a model wrote

`EXPLAIN` tells which tables are joined below a sum, without running anything, and foreign keys which of them has several rows per row of another. A refusal goes back to the model with the reason, twice at most. A plan that the check can't follow,
such as a recursive query, is refused too.

A login of its own asks for the plan, without costs or row estimates: they would count rows that the person may not see.

## Guarantees

| Guarantee | What makes it hold | Test |
|---|---|---|
| **`OFFICIAL` means the agreed definition** | The label comes from the type of the query. Only the compiler makes an `OfficialQuery`, and only from a `Reading`; only what the gate ran can be saved | `onlyTheCompilerWritesAnOfficialFigure`, `readingsOfficialQueriesAndResultsHaveNoOtherWayIn` |
| **An official figure is for a reading that a person agreed to** | A `Reading` is made only from an agreed sentence, or from the offer that the asker picked. The offer is saved before it is shown, and can't be changed. The database wants one of the two. *That the person read it, nobody can guarantee* | `anOfficialFigureNeedsSomebodyWhoAgreed`, `theDatabaseRefusesAnOfficialRowThatNobodyAgreedTo` |
| **A version never changes its meaning** | Each version's definition is kept. Another one under an old version stops the start | `aVersionKeepsItsDefinitionForGood` |
| **Every amount in an answer is in the saved result** | Code writes the text. No model reads the rows, and its reasons for a "no" are dropped | `theAnswerHoldsOnlyWhatTheResultSays` |
| **Nobody sees another region's figures** (except [whole-period totals](#what-it-cant-see)) | The connection logs in as the access level. Row policies ask which cinemas `session_user` may see, and no statement can change that | `whatYouSeeDependsOnWhoLogsInNotOnTheSql`, `everyWayOutIsRefusedToEveryLogin` |
| **A question can't change data or have other effects**, and is one statement | The logins may only read, and call no function that Postgres marks as having effects, except one that the demo needs. A cursor opens the SQL, and takes one query that returns rows | `aQuestionCannotWriteAndIsAnsweredInTime`, `noQuestionMayCallAFunctionWithEffectsOrReadACounter` |
| **The person hears back in time** | After 5 seconds the app drops its side of the connection, for planning as for running. No setting in the session matters | `aQuestionCannotWriteAndIsAnsweredInTime` |
| **An outage is never graded** | It ends the exam, and nothing is counted | `whateverKeepsAnAnswerFromBeingHeardEndsTheExamAndCountsAsNothing` |

## What it can't see

**The two who agree**

- **Somebody clicks without reading.** The label is right, the question isn't. Nothing stops them.
- **A sentence means something else to somebody.** "How many orders did we have" are the orders that customers paid, not those that we placed. "Per day" may mean a list or an average. The owner can take the sentence out.
- **The parser reads a date or a name wrongly.** The heading shows the days as days.
- "Tickets for Saturday" and "tickets sold on Saturday" are one sentence here: nobody here buys ahead.
- **Postgres dies between the click and the answer.** You have to ask again.

**The question reader.** Most needless noes come from here:

- **A grouping in other words:** "as two separate amounts", "Coast and Inland separately".
- **Days that hang on an event, or a range said its own way:** "since Otters! came out", "from its opening on 6 March up to yesterday". For "by Sunday 22 March" it offers that Sunday alone.
- **A nickname** ("the Quay"), and a cinema named only in passing, which it takes for the one you ask about.
- **A figure described instead of named:** "for every ticket we sold, how much did we take in food and drink" is offered as snack sales. And "total takings for each week" became takings per open day.

**The plan check**

| It misses | Because |
|---|---|
| A condition that is wrong or left out: snacks of all orders, for "orders with a child ticket" | A plan shows how, not what for. Demo step `stillwrong` |
| `count(*)` over a join, rows multiplied by `VALUES` or `generate_series`, the same money twice in a `UNION ALL` | Each is right for some other question |

It also refuses a few right ones, such as a parent's column used only as a condition in a sum.

**The logins**

- **Whole-period totals.** Postgres shows every login about how many rows a table has. That total less one's own gives the other region's orders, tickets, snack lines, refunds and screenings for the whole
  period. Closing it takes a table, or a database, per region.
- **A core, for a while.** Some built-in functions don't notice that their session was ended. The person hears back in time, and the server works on: about 20
  seconds in the demo, hours with longer texts. Such a query keeps one of its login's three places.
- **Names, closures, timing.** Every login can read all cinemas' names, and when and why one was closed. A query's time depends on rows that it can't see. We haven't tried hard to read anything off it.
- **Planning.** Three queries that hang while they are *planned* block one-off queries for everybody.

## Why not match sentences by meaning?

[Snowflake](https://docs.snowflake.com/en/user-guide/snowflake-cortex/cortex-analyst/verified-query-repository) and
[Power BI](https://learn.microsoft.com/en-us/power-bi/create-reports/copilot-prepare-data-ai-verified-answers) use an approved answer for a *similar* question too. But "What are our takings going to be" is similar to "What were our takings".

## What we measured

2026-12-25, `qwen3.5:4b` on Ollama 0.40.22, temperature 0, thinking off, Postgres 18.7, Apple M1 Pro with 32 GB. The local model costs nothing: its dollars are its tokens
at Claude Haiku 5.5's price.

**The two unseen sets** ([`held-out.yaml`](src/test/resources/held-out.yaml), [`fool.yaml`](src/test/resources/fool.yaml)) ran once each, on the finished code. The 48 are the table at the top: 192 model calls, $0.0152. Naming a figure took 1.2 s, each attempt at a query 3.4 s (medians).
The 24 went to the desk alone: 41 calls, $0.0022. With its offers read: 1 right, 7 rightly refused, 9 needlessly, 1 without a number, 5 wrong and marked, 1 wrong and official. A list without its total counts as wrong when a total was asked for.

- 27 of the 48 ask for an agreed figure. The desk answered 5 at once; for 16 of the others its first offer was right.
- The SQL prompts define takings and box office only. 3 of the 17 wrong numbers over clean tables ask for snacks per ticket or takings per open day, which the model had to guess. We didn't try a prompt with all ten.
- Three of the ten one-off questions need what only the tills' tables have: why an order was refunded, when it was paid, a film's certificate. The desk said no to two, which we count as needless. For "before 5pm" it
  counted orders paid at the counter: wrong, and marked.

### With Claude Haiku 5.5 writing the queries

`claude-haiku-5-5`, thinking off, same prompts, same day, one run: 114 calls, **$0.0148** billed, 1.0 s a query (median). The local model still names the figures, and the desk didn't get the 48 again.

| 48 unseen questions | Right | Asked or said no, rightly | Needlessly | No number | **Wrong, unmarked** |
|---|---|---|---|---|---|
| SQL over the tills' tables | 7 | 10 | **29** | 0 | 2 |
| SQL over clean tables | 17 | 10 | **19** | 1 | 1 |

**What it fixes:** wrong numbers, 22 down to 2 and 17 down to 1. To our first question it gave no £43,004.00: it asked back over the tills' tables, and was right over clean ones. Eight wordings of "online takings" gave no wrong number, and the plan check had nothing to refuse.

**What it doesn't:**

- **It asks instead of answering**, for more clear questions than it answered, and for 3 of the 8 online wordings. We didn't save what it asked, so some of it may have been sensible.
- **It can't know a definition that nobody gave it.** "Snacks per ticket" came out as 0.44 portions. Catering means £3.17.
- **Clicking unread stays wrong.** For all 8 online wordings the first offer was a figure for something else.

### The demo, and earlier tests

The whole demo took 106 model calls and $0.0043. The 36 questions of its `exam` step were known when we wrote prompts and sentences, so they flatter the desk: 15 wrong numbers from SQL over clean tables; from the desk
5, all marked, or 10 official ones for somebody who clicks unread. 6 of its 23 right answers needed a click.

Earlier, over the tills' tables, eight wordings of the first question gave eight wrong numbers, £43,004.00 four times. Eight wordings of "online takings" as one-off queries: 3 right without the plan check, 8 with it.

## Laptop vs production

| Concern | Here | Production |
|---|---|---|
| Sign-in | None: the request says who asks, and `GET /results/{id}` answers anybody | Your identity provider; its groups decide the login |
| Database | One Postgres for the figures, our own records and the tills | A read replica of its own, which can be restarted when a query won't end |
| Definitions | A YAML file | A [semantic layer](https://docs.getdbt.com/docs/use-dbt-semantic-layer/dbt-sl) |
| Agreed sentences | 29, written from our own test questions | Kept by the figure's owner, and grown from the offers that people pick most |
| Model | A small local one | A stronger one: far fewer wrong queries, more questions back. The label and the click stay |

## Reading map

The lesson, in the order of a question:

| Where | What to look for |
|---|---|
| [`catalogue.yaml`](src/main/resources/catalogue.yaml) | What a figure is, and the sentences that ask for it |
| [`QuestionReader`](src/main/java/com/agenticsystemdesign/dataanalystagent/read/QuestionReader.java) | `understand`: a no, an agreed sentence, or the nearest figures |
| [`Wordings`](src/main/java/com/agenticsystemdesign/dataanalystagent/read/Wordings.java), [`Offers`](src/main/java/com/agenticsystemdesign/dataanalystagent/read/Offers.java) | `match`: word for word, or not at all. `claim`: one click, one row, checked once more |
| [`Reading`](src/main/java/com/agenticsystemdesign/dataanalystagent/read/Reading.java) | Two ways to make one, and no third |
| [`Compiler`](src/main/java/com/agenticsystemdesign/dataanalystagent/compile/Compiler.java) | `UNION ALL`, and the total in the last row |
| [`OneOffSql`](src/main/java/com/agenticsystemdesign/dataanalystagent/oneoff/OneOffSql.java), [`PlanCheck`](src/main/java/com/agenticsystemdesign/dataanalystagent/oneoff/PlanCheck.java) | Plan first, run after; and how a plan shows a multiplied sum |
| [`V3__access_and_gate.sql`](src/main/resources/db/migration/V3__access_and_gate.sql), [`Gate`](src/main/java/com/agenticsystemdesign/dataanalystagent/gate/Gate.java) | Logins, policies, and the one way in for a query |
| [`AnswerText`](src/main/java/com/agenticsystemdesign/dataanalystagent/answer/AnswerText.java), [`Coverage`](src/main/java/com/agenticsystemdesign/dataanalystagent/answer/Coverage.java) | Every word of an answer; and which lines may be ranked |
| [`Grader`](src/main/java/com/agenticsystemdesign/dataanalystagent/exam/Grader.java), [`ExamReport`](src/main/java/com/agenticsystemdesign/dataanalystagent/exam/ExamReport.java) | A wrong number apart from "I don't know"; the grade of somebody who doesn't read |
| [`RawSqlPrompt`](src/main/java/com/agenticsystemdesign/dataanalystagent/naive/RawSqlPrompt.java), [`FormReader`](src/main/java/com/agenticsystemdesign/dataanalystagent/naive/FormReader.java), [`ProseWriter`](src/main/java/com/agenticsystemdesign/dataanalystagent/naive/ProseWriter.java) | The versions without the fix. The SQL gets commented tables, and the definitions of takings and box office |

[`Desk`](src/main/java/com/agenticsystemdesign/dataanalystagent/desk/Desk.java) wires them together. Plumbing: `gateway/`, `run/`, `web/`, and the rest of `gate/`.

## Tests

```bash
./gradlew :problem-breakdowns:data-analyst-agent:check                                          # no model; needs Docker
# each unseen set by itself; a second run goes on from the answers in build/evals
./gradlew :problem-breakdowns:data-analyst-agent:liveTest --tests '*NobodyHereHasSeen' -i | grep -E 'LIVE|FAILED|BUILD'
./gradlew :problem-breakdowns:data-analyst-agent:liveTest --tests '*FoolTheDesk' -i | grep -E 'LIVE|FAILED|BUILD'
```

The lesson, in this order:

1. `sqlThatRunsCanStillCountEveryTicketTwice` ([`DataAnalystTest`](src/test/java/com/agenticsystemdesign/dataanalystagent/DataAnalystTest.java))
2. `everyAgreedFigureEqualsWhatTheTillsAddUpTo` (`AgreedFiguresTest`)
3. `anOfficialFigureNeedsSomebodyWhoAgreed`
4. `theAnswerHoldsOnlyWhatTheResultSays`
5. `aSumThatAJoinMultipliesIsRefusedBeforeItRuns` (`OneOffSqlTest`)
6. `whatYouSeeDependsOnWhoLogsInNotOnTheSql`, `aQuestionCannotWriteAndIsAnsweredInTime` (`GateTest`)
7. `aWrongNumberCountsApartFromAQuestion` (`GraderTest`)

`src/hardeningTest` has the edges: trick questions, late or double clicks, attacks for each login, limits, broken replies. The live test fails when there is nothing to report. After a change to a prompt, a sentence or the reader, both sets need new questions.

## Further reading

- [BIRD](https://arxiv.org/abs/2305.03111) and [Spider 2.0](https://arxiv.org/abs/2411.07763): how often models get SQL right on real databases (we read the abstracts).
- dbt, [Joins in MetricFlow](https://docs.getdbt.com/docs/build/join-logic): fan-out and chasm joins, and a compiler that refuses them.
- Postgres: [row security](https://www.postgresql.org/docs/18/ddl-rowsecurity.html), [cursors in PL/pgSQL](https://www.postgresql.org/docs/18/plpgsql-cursors.html), [function volatility](https://www.postgresql.org/docs/18/xfunc-volatility.html).
- In this repository: [`evals`](../../core-concepts/evals) (how sure can you be with 48 questions?), [`rag`](../../core-concepts/rag) (search SQL that our own code writes),
  [`personal-assistant`](../personal-assistant) (a database per user, approval cards).
