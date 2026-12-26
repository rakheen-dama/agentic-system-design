# Data analyst agent: show what you understood before you show the number

Saltmarsh Cinemas (invented) has eight small cinemas. Its staff ask in plain words: "What did we take last weekend, all cinemas
together?" A model that writes SQL answers **£43,004.00**. The tills took **£23,771.80**.

Nothing failed. The query ran, and the model had every table and the definition of takings. But
an order with two tickets and two snacks makes four rows when both are joined to it, so every ticket was counted once per snack.

This module is a desk with two doors:

- **Agreed figures.** Ten figures have a definition, an owner and a version. For each, the owner has agreed on a few whole sentences that ask for it.
  The desk answers those at once. For anything else a model names the nearest figure, and the desk shows what it would work out, and which of your words it
  leaves out. You pick, or don't. Only this door says `OFFICIAL`, and code writes its SQL.
- **One-off queries.** For the rest the model writes SQL. First, code reads Postgres's plan and refuses a sum that a join
  multiplies. The answer is always marked `NOT AN AGREED FIGURE`.

Both run under the asking person's own database login, so what a query can see doesn't depend on what it says.

> **Let code work out the number. Let a person say that it is the number they meant.**

## What to expect from it

**On 48 questions, a small model's own SQL gave 17 wrong numbers with nothing to tell. The desk gave none if every offer is read
perfectly, and 16 if the first one is clicked unread.**

Another AI model, which knew nothing of how the desk works, wrote 48 questions. 37 have an answer; the other 11 are too vague, or ask for something that isn't in the data.
We compared the desk with a model that simply writes SQL, over clean tables and with the meaning of all ten figures in its prompt:

| 48 questions | Right | Asked or said no, rightly | Asked or said no, needlessly | No number | Wrong, and says "not agreed" | **Wrong, and nothing says so** |
|---|---|---|---|---|---|---|
| A small model's SQL | 16 | 4 | 4 | 7 | 0 | **17** |
| **The desk, offers read perfectly** | 25 | 11 | 8 | 0 | 4 | **0** |
| **The desk, first offer clicked unread** | 22 | 7 | 1 | 0 | 2 | **16** |
| A stronger model's SQL (Claude Haiku 5.5) | 13 | 10 | 24 | 1 | 0 | **0** |

One run each, and a second run won't be the same: even at temperature 0, one question can get an offer now and a query next time.

- **Nobody read those offers.** A program with the answer key played the perfect reader. We haven't tried this on people: they fall somewhere between 0 and 16.
- **It costs clicks.** 20 of the desk's 25 right answers needed one.
- **It says no too often:** to 8 of the 37, though two of those ask for what the clean tables don't have. Of ten one-off questions it got four right and four wrong.
- **It can be fooled.** Of 24 questions written to trick it, one got an official figure at once that its author calls wrong, and 16 did for somebody who clicks unread.

**Which one to use**

- **This desk:** people act on the numbers, ten or twenty figures answer most questions, and the answer must say who agreed to its definition.
- **A stronger model's SQL, with the definitions in its prompt:** the people who ask will answer a question back, and nobody needs an owner's name on the number. In our one run it asked back or said no to 34 of the 48.
- **Neither:** a dashboard with filters already answers it, or nobody agrees on what the figures mean.

## Six episodes

| Episode | The failure you see | What fixes it | Demo steps | Take away |
|---|---|---|---|---|
| 1. **The confident wrong number** | £43,004.00 beside £23,771.80, and no error | A definition that code turns into SQL, each table summed on its own | `number why clean` | A join can count things twice: add up each table before you combine them |
| 2. **The right number for another question** | One cinema is credited with what all eight took, and nothing says so | The desk answers only agreed sentences at once. For the rest it shows its whole reading, and a person picks it before there is a number | `dropped ask` | Show what you understood before you show the number |
| 3. **Right figures, wrong story** | Two days of a week told as a collapse | Code writes the answer from the saved result, and ranks only full periods | `prose` | If code already knows the answer, don't let a model retell it |
| 4. **The question nobody planned for** | £24,862.50 of online takings, three times the real sum | Postgres's own plan shows the multiplied join, before the query runs. `stillwrong` is the limit: a missing condition doesn't show, so the answer keeps its label | `oneoff stillwrong` | Read a query's plan before you run it: it shows what would be counted twice |
| 5. **Who may see what, when a model writes the SQL** | One `SELECT` switches the region | A login per access level, one read-only statement at a time, and a clock outside the session | `access switch attack` | Put the limit in the login, where the SQL can't reach it |
| 6. **Is it any good?** | The desk with 0 unmarked wrong numbers, and the same desk with 10 of 36 | The exam grades two people: one who always picks right, and one who clicks unread | `exam` | Grade the careless user too |

Each stands alone after `up`. Their classes are in the [reading map](#reading-map).

## Run it

You need macOS or Linux, Docker, a JDK (17 or newer; Gradle fetches Java 25), `jq` and [Ollama](https://ollama.com). On a Mac:

```bash
brew install ollama jq
ollama serve                 # in its own terminal, unless it's running
ollama pull qwen3.5:4b       # 3 to 4 GB
```

Then, from the root of the repository:

```bash
problem-breakdowns/data-analyst-agent/demo.sh                       # everything, about 5 minutes
problem-breakdowns/data-analyst-agent/demo.sh up number why clean   # episode 1
problem-breakdowns/data-analyst-agent/demo.sh oneoff stillwrong     # episode 4, if the app is up already
problem-breakdowns/data-analyst-agent/demo.sh down                  # stop the app and Postgres
```

`up` starts Postgres on 127.0.0.1:25442 and the app on 127.0.0.1:8121. The truth beside each answer comes straight from the tills' tables, past the app. Ask your own question:

```bash
curl -s 127.0.0.1:8121/questions -H 'content-type: application/json' \
  -d '{"person": "Edda", "question": "Which cinema did best last month?"}' | jq -r .text
```

[`demo.http`](demo.http) has the click, and every other request. If an update of the code changed the tables, start with fresh ones:
`docker compose -f problem-breakdowns/data-analyst-agent/compose.yaml down -v`, then `up`.

**With Claude writing the queries** (less than a cent for this step): `ONE_OFF_MODEL=haiku ANTHROPIC_API_KEY=... problem-breakdowns/data-analyst-agent/demo.sh up oneoff`. The question, the table definitions and Postgres's error texts leave your laptop then; rows don't, though an error text can quote a value.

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

**Who says that a question asks for this figure? Its owner, in advance.** [`catalogue.yaml`](src/main/resources/catalogue.yaml) has sentences like `how much did {place} take [{split}] {when}`. Code takes the names, the grouping ("per cinema") and
the dates out of a question. If the rest is one of these sentences, word for word, there is nothing to ask, and no model is involved.

**Or you, now.** Otherwise the desk shows this:

```text
You asked: What are our takings going to be this month?
Nobody has agreed on an answer to that sentence. The nearest I have may be another question:
  1. Takings
     LEAVES OUT   "are", "going to be"
     Adds up      all the money that came in: tickets, snacks and booking fees, less refunds
     For          all 8 cinemas, 1 to 13 April 2026 (the data ends there)
  2. None of these: a query written for this question. It won't be an agreed figure
```

An offer is saved before it is shown, and the app can't change it. Your click names it, so you agree to exactly these days, cinemas and this version of the figure.

**Why not accept a *similar* sentence,** as [Snowflake](https://docs.snowflake.com/en/user-guide/snowflake-cortex/cortex-analyst/verified-query-repository) and
[Power BI](https://learn.microsoft.com/en-us/power-bi/create-reports/copilot-prepare-data-ai-verified-answers) do? "What are our takings going to be" is similar to "What were our takings". Our own first rule, over single words, gave 20 of 38 trick questions a wrong official figure.

**The SQL of an agreed figure.** A figure adds and subtracts columns, each of one table. The compiler puts them under each other with `UNION ALL`, never beside each other in a join. Unless the question is about films, every cinema and day has a line of 0, so a closed cinema shows as £0.00 with a note.

**The check of a model's query.** `EXPLAIN` tells which tables are joined below a sum, without running anything, and foreign keys which of them has several rows per row of another. A refusal goes back to the model with the reason, twice at most: Postgres's error or the check says what is wrong with the query. ([Prompt chaining](../../agentic-patterns/prompt-chaining) sends a refusal back only once, because there a second reason can lead to a plausible guess.) A plan that the check can't follow is refused too.

## Guarantees

| Guarantee | What makes it hold | Test |
|---|---|---|
| **`OFFICIAL` means the agreed definition** | Only the compiler makes an `OfficialQuery`, and only what the gate ran can be saved | `onlyTheCompilerWritesAnOfficialFigure` |
| **An official figure is for a reading that a person agreed to** | A `Reading` is made only from an agreed sentence, or from the offer that the asker picked. The database wants one of the two. *That the person read it, nobody can guarantee* | `anOfficialFigureNeedsSomebodyWhoAgreed` |
| **A version never changes its meaning** | Each version's definition is kept. Another one under an old version stops the start | `aVersionKeepsItsDefinitionForGood` |
| **Every amount in an answer is in the saved result** | Code writes the text. No model reads the rows | `theAnswerHoldsOnlyWhatTheResultSays` |
| **Nobody sees another region's figures** (except [whole-period totals](#what-it-cant-see)) | The connection logs in as the access level. Row policies ask which cinemas `session_user` may see, and no statement can change that | `whatYouSeeDependsOnWhoLogsInNotOnTheSql` |
| **A question can't change data or have other effects**, and is one statement | The logins may only read, and call no function that Postgres marks as having effects, except one that the demo needs. A cursor opens the SQL, and takes one query that returns rows | `aQuestionCannotWriteAndIsAnsweredInTime` |
| **No statement keeps the person waiting** longer than 5 seconds (a model call may take longer) | After 5 seconds the app drops its side of the connection. No setting in the session matters | the same |
| **An outage is never graded** | It ends the exam, and nothing is counted | `whateverKeepsAnAnswerFromBeingHeardEndsTheExamAndCountsAsNothing` |

## What it can't see

- **Somebody clicks without reading.** Nothing stops them. The answer keeps what they were shown.
- **An agreed sentence means something else to somebody.** "How many orders did we have" are the orders that customers paid, not those that we placed. "Per day" was a list to some and an average to others, so its owner's sentences no longer take it.
- **Questions put another way.** It doesn't read groupings like "Coast and Inland separately", days like "since Otters! came out", or a nickname like "the Quay". For "by Sunday 22 March" it offers that Sunday alone. Most needless noes come from here.
- **A figure that is nearly right.** "Total takings for each week" was offered as takings per open day, an average.
- **A condition that is wrong or left out** in a model's query, a `count(*)` over a join, or the same money twice in a `UNION ALL`. The plan check sees multiplied sums only, and also refuses a few right queries.

**The logins have limits too:**

- **Whole-period totals.** Postgres shows every login about how many rows a table has. That total less one's own gives the other region's orders, tickets, snack lines, refunds and screenings for the whole
  period. Closing it takes a table, or a database, per region.
- **A core, for a while.** Some built-in functions don't notice that their session was ended, and work on: about 20
  seconds in the demo, hours with longer texts. Such a query keeps one of its login's three places, and three that hang while being *planned* block one-off queries for everybody.
- **Names, closures, timing.** Every login can read all cinemas' names, and when and why one was closed. A query's time depends on rows that it can't see.

## What we measured

2026-12-25, `qwen3.5:4b` on Ollama 0.40.22 and `claude-haiku-5-5`, thinking off, Postgres 18.7, Apple M1 Pro with 32 GB. The questions are in [`held-out.yaml`](src/test/resources/held-out.yaml) and [`fool.yaml`](src/test/resources/fool.yaml). On the laptop, finding the nearest figure took 1.2 s,
and each attempt at a query 3.4 s (medians). Claude took 1.0 s, and cost $0.0212 for 162 queries.

**SQL without the desk**, the same 48 questions. The prompts with two definitions explain takings and box office only. We added all ten after seeing those results.

| Tables, definitions, model | Right | Asked or said no, rightly | Needlessly | No number | **Wrong** |
|---|---|---|---|---|---|
| The tills' own, two, `qwen3.5:4b` | 8 | 3 | 5 | 10 | **22** |
| Clean, two, `qwen3.5:4b` | 14 | 4 | 6 | 7 | **17** |
| Clean, all ten, `qwen3.5:4b` | 16 | 4 | 4 | 7 | **17** |
| The tills' own, two, Haiku | 7 | 10 | 29 | 0 | **2** |
| Clean, two, Haiku | 17 | 10 | 19 | 1 | **1** |
| Clean, all ten, Haiku | 13 | 10 | 24 | 1 | **0** |

- **What Haiku asked:** 19 of its 24 needless questions wanted a yes to what was already said, or a choice between two ways to one number: "do you want both dates included (...), and should the year be 2026?" The other 5 were fair. Nobody answered them, so we don't know how it does after a second turn.
- **What the small model got wrong:** it took the Coast for a cinema, misread dates and answered vague questions. More definitions didn't help it in this run.
- **The plan check:** eight wordings of "online takings" gave 3 right answers without it, and 8 with it.
- **The 24 trick questions, offers read perfectly:** 1 right, 7 rightly refused, 9 needlessly, 1 without a number, 5 wrong and marked, and the one official figure above: "What did Lantern Quay take per day in March?" gave a line for each day. Its author would have asked back, a list or an average; whoever checked the answers would
  have given the list too.
- **The demo's exam** has 36 questions that we knew while building, so they flatter the desk. In five runs SQL over clean tables gave 13 to 15 wrong numbers. The desk gave 4 or 5, all marked, or 10 or 11 official ones if clicked unread.

## Laptop vs production

| Concern | Here | Production |
|---|---|---|
| Sign-in | None: the request says who asks | Your identity provider; its groups decide the login |
| Database | One Postgres for the figures, our own records and the tills | A read replica of its own, which can be restarted when a query won't end |
| Definitions | A YAML file | A [semantic layer](https://docs.getdbt.com/docs/use-dbt-semantic-layer/dbt-sl) |
| Agreed sentences | 29, written from our own test questions | Kept by the figure's owner, and grown from the offers that people pick most |

## Reading map

| Episode | Where | What to look for |
|---|---|---|
| 1 | [`RawSqlPrompt`](src/main/java/com/agenticsystemdesign/dataanalystagent/naive/RawSqlPrompt.java) | The version without the fix: commented tables, and what takings means |
| | [`catalogue.yaml`](src/main/resources/catalogue.yaml), [`Compiler`](src/main/java/com/agenticsystemdesign/dataanalystagent/compile/Compiler.java) | What a figure is; `UNION ALL`, and the total in the last row |
| 2 | [`FormReader`](src/main/java/com/agenticsystemdesign/dataanalystagent/naive/FormReader.java) | A model fills in a form, and loses the cinema |
| | [`QuestionReader`](src/main/java/com/agenticsystemdesign/dataanalystagent/read/QuestionReader.java), [`Wordings`](src/main/java/com/agenticsystemdesign/dataanalystagent/read/Wordings.java) | `understand`: a no, an agreed sentence, or the nearest figures. `match`: word for word, or not at all |
| | [`Offers`](src/main/java/com/agenticsystemdesign/dataanalystagent/read/Offers.java), [`Reading`](src/main/java/com/agenticsystemdesign/dataanalystagent/read/Reading.java) | `claim`: one click, one row. Two ways to make a reading, and no third |
| 3 | [`ProseWriter`](src/main/java/com/agenticsystemdesign/dataanalystagent/naive/ProseWriter.java), [`AnswerText`](src/main/java/com/agenticsystemdesign/dataanalystagent/answer/AnswerText.java), [`Coverage`](src/main/java/com/agenticsystemdesign/dataanalystagent/answer/Coverage.java) | A model's story; every word of the desk's answer; which lines may be ranked |
| 4 | [`OneOffSql`](src/main/java/com/agenticsystemdesign/dataanalystagent/oneoff/OneOffSql.java), [`PlanCheck`](src/main/java/com/agenticsystemdesign/dataanalystagent/oneoff/PlanCheck.java), [`Joins`](src/main/java/com/agenticsystemdesign/dataanalystagent/oneoff/Joins.java) | Plan first, run after; and how a plan shows a multiplied sum |
| 5 | [`V3__access_and_gate.sql`](src/main/resources/db/migration/V3__access_and_gate.sql), [`Gate`](src/main/java/com/agenticsystemdesign/dataanalystagent/gate/Gate.java), [`Watchdog`](src/main/java/com/agenticsystemdesign/dataanalystagent/gate/Watchdog.java) | Logins and policies; the one way in for a query; the clock outside the session |
| 6 | [`Exam`](src/main/java/com/agenticsystemdesign/dataanalystagent/exam/Exam.java), [`Grader`](src/main/java/com/agenticsystemdesign/dataanalystagent/exam/Grader.java) | `askDesk`: the perfect reader. `unread`: the careless one. A wrong number apart from "I don't know" |

[`Desk`](src/main/java/com/agenticsystemdesign/dataanalystagent/desk/Desk.java) wires them together. Plumbing: `gateway/`, `run/`, `web/`, and the rest of `gate/`.

## Tests

```bash
./gradlew :problem-breakdowns:data-analyst-agent:check                                          # no model; needs Docker
./gradlew :problem-breakdowns:data-analyst-agent:liveTest --tests '*NobodyHereHasSeen' -i | grep -E 'LIVE|FAILED|BUILD'   # the 48 questions; needs Ollama
```

[`DataAnalystTest`](src/test/java/com/agenticsystemdesign/dataanalystagent/DataAnalystTest.java) is the lesson, top to bottom.

## Further reading

- [BIRD](https://arxiv.org/abs/2305.03111): how often models get SQL right on real databases (we read the abstract).
- dbt, [Joins in MetricFlow](https://docs.getdbt.com/docs/build/join-logic): a compiler that refuses joins which multiply rows.
- Postgres, [row security](https://www.postgresql.org/docs/18/ddl-rowsecurity.html).
