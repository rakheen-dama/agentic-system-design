# Data analyst agent: show what you understood before you show the number

Saltmarsh Cinemas (invented) has eight small cinemas. Its staff ask in plain words: "What did we take last weekend, all cinemas
together?" A model that writes SQL answers **£43,004.00**. The tills took **£23,771.80**.

Nothing failed. The query ran, the model had every table and the definition of takings, and £43,004.00 looks like any other number. But
an order with two tickets and two snacks makes four rows when both are joined to it, so every ticket was counted once per snack.

This module is a desk with two doors:

- **Agreed figures.** Ten figures have a definition, an owner and a version. For each, the owner has agreed on a few whole sentences that ask for it.
  The desk answers those at once. For anything else a model names the nearest figure, and the desk shows what it would add up, and which of your words it
  leaves out. You pick, or you don't. Only this door can say `OFFICIAL`, and code writes its SQL.
- **One-off queries.** For the rest the model writes SQL. Before it runs, code reads Postgres's own plan and refuses a sum that a join
  multiplies. The answer is always marked `NOT AN AGREED FIGURE`.

Both run under the asking person's own database login, so what a query can see doesn't depend on what it says.

> **Let code work out the number. Let a person say that it is the number they meant.**

## What to expect from it

The label vouches for the number. A person vouches for the question: the figure's owner in advance, or you, now.

| | |
|---|---|
| **SQL that a model writes over good, clean tables** | A wrong number for **21 of 64** questions it hadn't seen, and nothing marks them |
| **The desk, without a click** | It answers only sentences that somebody agreed to: **11 of 92** clear questions that the sentences weren't written for, all right. Of 38 questions written to fool it, **none** got a figure this way (we knew those 38 when we wrote the sentences) |
| **The price: a click** | For the rest it shows its reading first. For **61 of the 92** the first reading was the right one |
| **What a click can't do** | For **32 of those 38** it offered a reading that wasn't the question, such as "takings, 1 to 13 April" for "What are our takings going to be this month?". Click it unread, and you have an official figure for something you didn't ask |

What it leaves out stands right under the figure's name, before the click, and again in the answer. Nothing makes you read it.

- One-off answers need their mark: on harder questions this small model is wrong more often than right.
- A manager sees no figure of the other region, with one exception: how many orders, tickets and snack lines it had in the whole period can be
  worked out from table sizes that every login can read.

These counts are from tests during the build ([below](#what-we-measured)). **Still to come: the finished desk on 48 questions from somebody who has seen neither
prompts nor sentences, and on 24 from somebody who has read the sentences and tries to fool them.**

**Use this when** people act on the numbers, the same ten or twenty figures answer most questions, and somebody in the business can say what each
one means.

**Don't when**

- everybody who asks can read SQL: give them clean tables and let them check the query;
- no two people agree on what the figures mean: settle that first, since no agent can;
- you need an answer without anybody looking at it first: most questions need a click here;
- the people who ask would click anything: then only the agreed sentences are worth having.

## Six episodes

| Episode | The failure you see | What fixes it | Demo steps | Classes on screen | Take away |
|---|---|---|---|---|---|
| 1. **The confident wrong number** | £43,004.00 beside £23,771.80, and no error | A definition that code turns into SQL, each table summed on its own | `number why clean` | `RawSqlPrompt`, `catalogue.yaml`, `Compiler` | SQL that runs can still count things twice: add up each table before you combine them |
| 2. **The right number for another question** | One closed cinema "took" what all eight did, and the form says nothing | The desk answers at once only sentences that the figure's owner agreed to. For the rest it shows the whole reading, and a person picks it before there is a number | `dropped ask` | `FormReader`, `Wordings`, `Offers`, `Reading` | Show what you understood before you show the number |
| 3. **Right figures, wrong story** | Two days of a week told as a collapse | Code writes the answer from the saved result, and ranks only full periods | `prose` | `ProseWriter`, `AnswerText`, `Coverage` | If code already knows the answer, don't let a model retell it |
| 4. **The question nobody planned for** | £24,862.50 of online takings, three times the real sum; then a wrong one that no check sees | Postgres's own plan shows the multiplied join before the query runs. For the rest there is the label | `oneoff stillwrong` | `OneOffSql`, `PlanCheck` | A check before the run catches one kind of wrong SQL; the label is for all the others |
| 5. **Who may see what, when a model writes the SQL** | One `SELECT` switches the region | A login per access level, one read-only statement at a time, and a clock outside the session | `access switch attack` | `V3__access_and_gate.sql`, `Gate` | Put the limit where the SQL can't reach it: in the login, not in the session |
| 6. **Is it any good?** | 14 wrong numbers of 36 that look like the right ones | Wrong numbers are counted apart from questions and noes, and once more for somebody who clicks without reading | `exam` | `Grader`, `ExamReport` | Count wrong numbers apart from "I don't know" |

Each episode stands alone after `up`.

## Run it

You need macOS or Linux, Docker, a JDK (17 or newer; Gradle fetches Java 25 itself), `jq` and [Ollama](https://ollama.com). On a Mac:

```bash
brew install ollama jq
```

Start Ollama, and leave it running in a terminal of its own (skip this if the Ollama app is already running):

```bash
ollama serve
```

In another terminal, fetch the model (once, 3 to 4 GB):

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
| `up` | Builds the app, starts Postgres (127.0.0.1:25442) and the app (127.0.0.1:8121). The first start fills the tables |
| `number` | Last weekend's takings: the tills added up one table at a time, SQL that the model wrote, and the desk |
| `why` | One order with two tickets and two snacks, before and after the join. No model |
| `clean` | The strongest simple version: tables where each order has one row with its takings. Three wordings of one question |
| `dropped` | "How much did Lantern Quay make in March?", read by a model into a form, and by the desk |
| `ask` | Three questions that no owner agreed to: one where nobody should click, one for a query, one that a click settles |
| `prose` | Two finished tables, and what a model tells about them |
| `oneoff` | Online takings: unchecked, then at the desk, where the first query is refused and mended |
| `stillwrong` | Three wordings of a harder question. The truth stands beside each answer |
| `access` | One question from head office, the Coast's manager and Inland's |
| `switch` | A `SELECT` that says it comes from Inland, under a shared login and under a login of one's own. No model |
| `attack` | Eight statements that are refused, and two that never end. No model |
| `exam` | 36 questions for SQL over clean tables and for the desk, about 4 minutes. The desk is graded twice: its offers read perfectly, and the first one clicked unread |

The small model isn't deterministic, so every step prints what came out and, where there is one right number, the verdict. The truth comes
straight from the tills' tables, past the app. [`demo.http`](demo.http) has the requests one by one. After an update of the code, start with fresh tables:
`docker compose -f problem-breakdowns/data-analyst-agent/compose.yaml down -v`.

**With Claude writing the queries** (real money, a few cents): `ONE_OFF_MODEL=haiku ANTHROPIC_API_KEY=... demo.sh up oneoff`. It changes who writes one-off
SQL, for the desk and for its rivals. The question, the table definitions and Postgres's error texts leave your laptop then; rows don't.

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

**Its owner, in advance.** [`catalogue.yaml`](src/main/resources/catalogue.yaml) has 29 sentences like `how much did {place} take [{split}] {when}`. Code takes the names, the grouping ("per cinema") and
the dates out of a question. If the rest is one of these sentences, word for word, there is nothing to ask. No model is involved. "What are our takings going to be" is *similar* to "What were our takings", and
means something else, so similar isn't enough.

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

An offer is a row in the database, written before it is shown, and the app has no right to change it. Your click names that row. So you agree to exactly these days, cinemas and this version of the figure: neither
tomorrow's "yesterday" nor a changed parser moves it. If you see other cinemas by then, or the figure has a new version, you are asked to ask again. A question has one choice.

The answer keeps your question and what was left out, for whoever gets it from you:

```text
OFFICIAL   Tickets sold, all 8 cinemas, 1 to 31 March 2026
             20,019
Asked      "How many student tickets did we sell in March?"
Picked     by Edda, who saw that this leaves out "student" and "sell"
```

We tried a rule first: every word had to be on a list, or the desk asked. It read four times as many questions at once, and gave 20 of 38 trick questions a wrong official figure, because "going", "to" and "be" are harmless one by
one. Code can't tell that a question was understood. It can only tell what it would add up.

**Dates that people use differently are no dates:** "the past month", "the week of 18 March" (a Wednesday). Their words stay, and somebody has to look. A cinema that the person can't see is declined by name, before either door: £0.00 would look like an answer.

### Writing the SQL of an agreed figure

A figure in [`catalogue.yaml`](src/main/resources/catalogue.yaml) adds and subtracts **parts**, and a part is one column of one table. The compiler puts the parts under
each other with `UNION ALL`, never beside each other in a join. That is the whole fix for episode 1.

Every cinema and day that the person may see has a line of 0, so a closed cinema shows as £0.00 with a note, instead of missing. The total is worked out by
Postgres from all rows, so an average of averages can't happen.

### Checking a query that a model wrote

`EXPLAIN` tells which tables are joined below a sum, without running anything. Foreign keys tell which of them has several rows per row of another. So
the check knows whose columns may be added up. A refusal goes back to the model in words it can act on, twice at most. A plan with a step that the check can't follow,
such as a recursive query, is refused too.

The plan is asked for without costs or row estimates, by a login of its own. They would count rows that the person may not see.

## Guarantees

| Guarantee | What makes it hold | Test |
|---|---|---|
| **`OFFICIAL` means the agreed definition** | The label comes from the type of the query. Only the compiler makes an `OfficialQuery`, and only from a `Reading`; only the gate makes a `Ran`, which holds query, login and rows together; only a `Ran` can be saved | `onlyTheCompilerWritesAnOfficialFigure`, `readingsOfficialQueriesAndResultsHaveNoOtherWayIn` |
| **An official figure is for a reading that a person agreed to** | A `Reading` is made only from an agreed sentence, or from the offer that the asker picked. The offer is saved before it is shown, and can't be changed. In the database an official row refers to one of the two. *That the person read it, nobody can guarantee* | `anOfficialFigureNeedsSomebodyWhoAgreed`, `theDatabaseRefusesAnOfficialRowThatNobodyAgreedTo` |
| **A version never changes its meaning** | Each version's definition is kept. Another one under an old version stops the start | `aVersionKeepsItsDefinitionForGood` |
| **Every amount in an answer is in the saved result** | Code writes the text. No model reads the rows, and its reasons for a "no" are dropped | `theAnswerHoldsOnlyWhatTheResultSays` |
| **Nobody sees another region's figures** (but for the exception above) | The connection logs in as the access level. Row policies ask which cinemas `session_user` may see, and no statement can change that | `whatYouSeeDependsOnWhoLogsInNotOnTheSql`, `everyWayOutIsRefusedToEveryLogin` |
| **A question can't change data or have other effects** | The logins may read and nothing else, and may call no function that Postgres marks as having effects, except one that the demo needs | `aQuestionCannotWriteAndIsAnsweredInTime`, `noQuestionMayCallAFunctionWithEffectsOrReadACounter` |
| **One statement per call** | The SQL travels as a value, and a cursor opens it. A cursor takes one query that returns rows | the same |
| **The person hears back in time** | After 5 seconds the app drops its side of the connection, for planning as for running. No setting in the session matters | the same |
| **An outage is never graded** | No model, no database, a limit or a mistake of ours ends the exam, and nothing is counted | `whateverKeepsAnAnswerFromBeingHeardEndsTheExamAndCountsAsNothing` |

Why a login, and not a setting that tells Postgres who is asking? The step `switch` shows one `SELECT` that changes the setting and reads on. We leave that function callable on purpose: under one's own login it changes nothing.

## What it can't see

**The two who agree**

- **Somebody clicks without reading.** The label is right, the question isn't. The reading stood above the click and heads the answer. Nothing stops them.
- **A sentence means something else to somebody.** "How many orders did we have" are the orders that customers paid, not those that we placed. The answer says who agreed to it; the owner can take the sentence out.
- **The parser reads a date or a name wrongly** in an agreed sentence. The heading shows the days as days.
- "Tickets for Saturday" and "tickets sold on Saturday" are one sentence here, because nobody in this data buys ahead.

**The plan check**

| It misses | Because |
|---|---|
| A condition that is wrong or left out: snacks of all orders, for "orders with a child ticket" | A plan shows how, not what for. Demo step `stillwrong` |
| `count(*)` over a join, rows multiplied by `VALUES` or `generate_series`, the same money twice in a `UNION ALL` | Each is right for some other question |
| It also refuses a few right ones, such as a parent's column used only as a condition in a sum | It reads which columns are in a sum, not what they do there |

**The logins**

- **Whole-period totals.** Postgres shows every login about how many rows a table has. With two regions, that total less one's own is the other region's. Closing
  it takes a table, or a database, per region.
- **A core, for a while.** Some built-in functions don't notice that their session was ended. The person has the answer in time, and the server works on: about 20
  seconds in the demo, and longer texts would take hours. Such a query keeps one of its login's three places.
- **Planning.** Three queries that hang while they are *planned* block one-off queries for every region. Agreed figures go on.
- **Names.** Every login can read table definitions and the names of the other cinemas.

## Questions

- **Is the model still needed, when only sentences count?** Yes. For 61 of 92 clear questions its first offer was the right one, and it knows when no figure fits. The one-off door is all model.
- **Why not match sentences by meaning, as products do?** [Snowflake](https://docs.snowflake.com/en/user-guide/snowflake-cortex/cortex-analyst/verified-query-repository) and
  [Power BI](https://learn.microsoft.com/en-us/power-bi/create-reports/copilot-prepare-data-ai-verified-answers) use an approved answer for a *similar* question too. Similarity is a guess with a check mark on it.
- **Doesn't everybody click the first offer?** Some will. The exam counts them: its last row is somebody who never reads.
- **Why not let it fill in the whole form?** It dropped the cinema in 5 of 6 questions that named one. Step `dropped`.
- **Why not have it write the answer with placeholders for the numbers?** It wrote digits of its own in 9 of 10 tries. Given the numbers, it copied them well and then
  explained them wrongly in 6 of 8.

## What we measured

2026-12-25, `qwen3.5:4b` on Ollama 0.40.22, temperature 0, thinking off, Postgres 18.7, Apple M1 Pro with 32 GB. The local model costs nothing; dollars are what the tokens
would cost at Claude Haiku 5.5's price.

**The finished desk on unseen questions:** *still to come: 48 questions for SQL over the tills' tables, SQL over clean tables and the desk, and 24 written to fool the desk; how often it answered at once, which offer was
right, calls, times and cost.*

**With Claude Haiku 5.5 writing the queries:** *still to come.*

**Tests during the build**

| Question | Result |
|---|---|
| Eight wordings of the headline, SQL over the tills' tables | 8 of 8 wrong, £43,004.00 four times |
| The same, over clean tables | 7 right, 1 wrong |
| Ferry Road's Saturday over clean tables, 6 wordings | 4 wrong, £6,325.60 each |
| 64 unseen questions, 40 of them clear: SQL over the tills' tables | 26 wrong numbers |
| ... SQL over clean tables | 21 wrong numbers |
| 92 clear questions at the desk | 11 answered at once, 61 with the first offer right; 11 with a wrong reading offered, 9 without an agreed offer |
| 72 others (one-off, unclear, not in the data) | None answered at once; 38 were offered a reading that isn't the answer |
| 38 questions written to fool the desk | None answered at once; a wrong reading offered for 32 |
| One word more at every place of 12 agreed questions, 46,777 questions | Still answered at once only with a name, a day or a grouping more, which the heading shows, or with a word that changes nothing ("please", "at") |
| Online takings, 8 wordings, one-off queries | 3 right without the plan check, 8 with it |
| Ten harder questions, one-off queries with the check | 3 right, 5 wrong, 2 given up |

The reader's counts are from a script that runs the module's own code on the model's saved answers. A list of the right numbers without their total counts as wrong when a total was asked for.

**The 36 questions of the `exam` step**, which prompts and sentences were written with, so they flatter the desk:

| | Right | Asked or said no, rightly | Needlessly | No number | **Wrong, marked** | **Wrong, unmarked** |
|---|---|---|---|---|---|---|
| SQL over the clean tables | 15 | 2 | 2 | 3 | 0 | **14** |
| The desk, its offers read perfectly | 23 | 6 | 0 | 3 | **4** | 0 |
| The desk, the first offer clicked unread | 17 | 5 | 0 | 2 | 2 | **10** |

Of the desk's 23 right ones, 6 needed a click. Real people are between its two rows. The whole demo took 109 model calls and $0.0047. Naming a figure took 0.9 s, each attempt at a query 2.4 s (medians).

## Laptop vs production

| Concern | Here | Production |
|---|---|---|
| Sign-in | None: the request says who asks, and `GET /results/{id}` answers anybody | Your identity provider; its groups decide the login |
| Database | One Postgres for the figures, our own records and the tills | A read replica with nothing else on it, which can be restarted when a query won't end |
| Definitions | A YAML file with ten figures | A semantic layer ([dbt's](https://docs.getdbt.com/docs/use-dbt-semantic-layer/dbt-sl), for example) in version control, with reviews |
| Agreed sentences | 29, written from our own test questions | Owned by whoever owns the figure, and grown from the offers that people pick most, which is one query over `desk.offers` |
| Clean tables | Built once by a migration | Built after every load, with tests |
| Runs and traces | In memory, the last 200 | Stored, with an alert on refused queries |
| Model | A small local one | A stronger one names the right figure more often and writes better SQL. The label and the click stay |

## Reading map

The lesson, in the order of a question:

| Where | What to look for |
|---|---|
| [`catalogue.yaml`](src/main/resources/catalogue.yaml) | What a figure is: parts, owner, version, and the sentences that ask for it |
| [`QuestionReader`](src/main/java/com/agenticsystemdesign/dataanalystagent/read/QuestionReader.java) | `understand`: a no, an agreed sentence, or the nearest figures |
| [`Wordings`](src/main/java/com/agenticsystemdesign/dataanalystagent/read/Wordings.java), [`Offers`](src/main/java/com/agenticsystemdesign/dataanalystagent/read/Offers.java) | `match`: word for word, or not at all. `claim`: one click, one row, checked once more |
| [`Reading`](src/main/java/com/agenticsystemdesign/dataanalystagent/read/Reading.java) | Two ways to make one, and no third |
| [`Compiler`](src/main/java/com/agenticsystemdesign/dataanalystagent/compile/Compiler.java) | `UNION ALL`, and the total in the last row |
| [`OneOffSql`](src/main/java/com/agenticsystemdesign/dataanalystagent/oneoff/OneOffSql.java), [`PlanCheck`](src/main/java/com/agenticsystemdesign/dataanalystagent/oneoff/PlanCheck.java) | Plan first, run after; and how a plan shows a multiplied sum |
| [`V3__access_and_gate.sql`](src/main/resources/db/migration/V3__access_and_gate.sql), [`Gate`](src/main/java/com/agenticsystemdesign/dataanalystagent/gate/Gate.java) | Logins, policies, the function that opens one query; and the way through it |
| [`AnswerText`](src/main/java/com/agenticsystemdesign/dataanalystagent/answer/AnswerText.java), [`Coverage`](src/main/java/com/agenticsystemdesign/dataanalystagent/answer/Coverage.java) | Every word of an answer; and which lines may be ranked |
| [`Grader`](src/main/java/com/agenticsystemdesign/dataanalystagent/exam/Grader.java), [`ExamReport`](src/main/java/com/agenticsystemdesign/dataanalystagent/exam/ExamReport.java) | A wrong number apart from "I don't know", and the grade of somebody who doesn't read |
| [`RawSqlPrompt`](src/main/java/com/agenticsystemdesign/dataanalystagent/naive/RawSqlPrompt.java), [`FormReader`](src/main/java/com/agenticsystemdesign/dataanalystagent/naive/FormReader.java), [`ProseWriter`](src/main/java/com/agenticsystemdesign/dataanalystagent/naive/ProseWriter.java) | The versions without the fix, as strong as we could make them |

[`Desk`](src/main/java/com/agenticsystemdesign/dataanalystagent/desk/Desk.java) wires them together. Plumbing: `gateway/` and `run/` (model calls and their limits), `web/`, and the rest of `gate/` (logins, clock, size limit).

## Tests

```bash
./gradlew :problem-breakdowns:data-analyst-agent:check                                          # no model; needs Docker
./gradlew :problem-breakdowns:data-analyst-agent:liveTest -i | grep -E 'LIVE|FAILED|BUILD'      # needs Ollama and Docker
```

The lesson, in this order:

1. `sqlThatRunsCanStillCountEveryTicketTwice` ([`DataAnalystTest`](src/test/java/com/agenticsystemdesign/dataanalystagent/DataAnalystTest.java))
2. `everyAgreedFigureEqualsWhatTheTillsAddUpTo` (`AgreedFiguresTest`), `onlyTheCompilerWritesAnOfficialFigure`
3. `anOfficialFigureNeedsSomebodyWhoAgreed`
4. `theAnswerHoldsOnlyWhatTheResultSays`
5. `aSumThatAJoinMultipliesIsRefusedBeforeItRuns` (`OneOffSqlTest`), `aOneOffQueryIsRefusedMendedAndMarked`
6. `whatYouSeeDependsOnWhoLogsInNotOnTheSql` (`GateTest`), `aManagerSeesTheirOwnCinemasAndIsToldWhichTheyAre`
7. `aQuestionCannotWriteAndIsAnsweredInTime` (`GateTest`)
8. `aWrongNumberCountsApartFromAQuestion` (`GraderTest`)

`src/hardeningTest` has the edges: every agreed sentence, some 60 questions that must never be answered at once, clicks that come twice or too late, the list of attacks for each login, limits, broken replies, who may call. The live test fails when there is nothing to report.

## Further reading

- [BIRD](https://arxiv.org/abs/2305.03111) and [Spider 2.0](https://arxiv.org/abs/2411.07763): how often models get SQL right on real databases (we read the abstracts).
- dbt, [Joins in MetricFlow](https://docs.getdbt.com/docs/build/join-logic): fan-out and chasm joins, and a compiler that refuses them.
- Postgres: [row security](https://www.postgresql.org/docs/18/ddl-rowsecurity.html), [`SET ROLE`](https://www.postgresql.org/docs/18/sql-set-role.html) (which anybody can reset), [cursors in PL/pgSQL](https://www.postgresql.org/docs/18/plpgsql-cursors.html), [function volatility](https://www.postgresql.org/docs/18/xfunc-volatility.html).
- In this repository: [`evals`](../../core-concepts/evals) (how sure can you be with 48 questions?), [`rag`](../../core-concepts/rag) (search SQL that our own code writes),
  [`personal-assistant`](../personal-assistant) (a database per user, approval cards), [`guardrails`](../../agentic-patterns/guardrails),
  [`support-agent`](../support-agent).
