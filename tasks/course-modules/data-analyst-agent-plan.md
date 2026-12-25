# Plan: `problem-breakdowns/data-analyst-agent`

> **How a question becomes an official figure was redesigned: read [section 24](#24-the-reader-redesigned-a-person-vouches-for-the-question-2026-12-25-after-the-desks-code-review) first.** Sections 1, 4, 5, 6 and 13 still tell the word rule that it replaced.

Module 2 of the course ([brief](MODULES.md#2-data-analyst-agent-breakdown-java--postgres), [process](HANDOVER.md)). Written
2026-12-25, before any code; revised the same day after its review (section 22 lists what changed). Gradle path `:problem-breakdowns:data-analyst-agent`, package
`com.agenticsystemdesign.dataanalystagent`, app on 127.0.0.1:8121, compose project `asd-data-analyst-agent` with Postgres 18.7 on
127.0.0.1:25442. Both ports are free in every YAML, Kotlin and shell file of this and the sibling repository today; so is the name
"Saltmarsh Cinemas". Java only.

## 1. Summary

Saltmarsh Cinemas (invented) has eight small cinemas. Its staff ask questions in plain words and want a number they can act on:
"What did we take last weekend, all cinemas together?" A model that writes SQL answers **£43,004.00**. The tills took **£23,771.80**. The SQL
runs, nothing errors, and the definition of takings was in the prompt. An order with two tickets and two snacks makes four rows
when both are joined to it, so every ticket is counted once per snack.

**How often** (`qwen3.5:4b`, section 13). With the schema, comments and definitions in the prompt: a wrong number in **8 of 8**
wordings of that question. The strongest simple version we could build has clean tables, one row per order with its takings already worked out. It gets
that question right in 7 of 8 wordings, and then makes the same mistake one question later: Ferry Road's Saturday is
£6,325.60 instead of £2,021.70 in 4 of 6 wordings. On 40 clear questions it had never seen: 18 right, 12 wrong, 10 without a number.

The module is a desk with two doors:

- **Agreed figures.** Ten figures have a definition, an owner and a version. The model only says which one the question means. Code finds the
  names and dates, asks back when any word of the question is left unexplained, and compiles the SQL. Only this door can write `OFFICIAL`.
- **One-off queries.** For the rest the model writes SQL over the clean tables. Before it runs, code reads Postgres's own plan and
  refuses a sum that a join multiplies. That is one kind of mistake; on harder questions the 4B is wrong more often than right even so. The answer is always marked `NOT AN AGREED FIGURE`.

Both run under the asking person's own database login, so what a query can see doesn't depend on what the query says.

**What the probes changed in the brief's design**

| The brief | What we saw | The plan |
|---|---|---|
| The model picks figure, grouping, filters and period | It picks the figure well (27 of 29), and drops the cinema: Lantern Quay's March came back as all eight cinemas in 4 of 4 wordings | The model picks the figure only. Names, dates and grouping come from closed lists, in code |
| If two metrics fit, it asks | It names one with confidence (3 of 3) | Asking is decided in code, by a rule over the question's words |
| Placeholders in the model's sentence | 1 of 10 sentences came back without digits. With the total given it copies numbers well and then explains them wrongly (6 of 8) | No model writes any part of an answer |
| Free SQL picks the relevant tables | Three clean tables are the whole surface | Table selection is cut |
| `EXPLAIN` for cost | The plan shows which joins multiply rows. Its row estimates count rows that the person may not see, and a refusal "too expensive" would give them away one yes or no at a time | The plan is asked for without costs, for the join check only. The time limit does the rest |
| A role without rights to write | Two built-in functions that every login may call wrote 2.4 GB of log, or a file per call | Logins may call only functions that Postgres marks as having no effects |

## 2. Sources (opened on 2026-12-25)

| Source | Used for |
|---|---|
| [BIRD](https://arxiv.org/abs/2305.03111) (abstract) | Text-to-SQL on databases with real values: ChatGPT 40.08 % execution accuracy, people 92.96 %. Our reason to count wrong numbers apart |
| [Spider 2.0](https://arxiv.org/abs/2411.07763) (abstract) | 632 enterprise workflows: 21.3 % solved, against 91.2 % on Spider 1.0 by the same agent |
| dbt, [Joins in MetricFlow](https://docs.getdbt.com/docs/build/join-logic) | Fan-out and chasm joins, and a compiler that refuses them by entity type. Our plan check does this for SQL a model wrote |
| dbt, [Semantic Layer](https://docs.getdbt.com/docs/use-dbt-semantic-layer/dbt-sl) | Define a metric once, outside the tool that asks; also the production version of our catalogue |
| Postgres 18: [row security](https://www.postgresql.org/docs/18/ddl-rowsecurity.html) | Owners, superusers and `BYPASSRLS` skip policies; no policy means no rows; key checks are covert channels |
| [`SET ROLE`](https://www.postgresql.org/docs/18/sql-set-role.html) | `RESET ROLE` "can be executed by any user": access must not rest on it |
| [PL/pgSQL cursors](https://www.postgresql.org/docs/18/plpgsql-cursors.html), [function volatility](https://www.postgresql.org/docs/18/xfunc-volatility.html) | `OPEN ... FOR EXECUTE`, portals end with the transaction; a `STABLE` function may contain only `SELECT`, "not a completely bulletproof test" |
| [Client settings](https://www.postgresql.org/docs/18/runtime-config-client.html), [admin functions](https://www.postgresql.org/docs/18/functions-admin.html), [predefined roles](https://www.postgresql.org/docs/18/predefined-roles.html), [`EXPLAIN`](https://www.postgresql.org/docs/18/sql-explain.html) | `statement_timeout` is a session setting; a role may end its own sessions; `pg_signal_backend`; `VERBOSE` prints aliases, `COSTS OFF`, and only `ANALYZE` executes |
| [pgjdbc](https://jdbc.postgresql.org/documentation/use/) and our run against 42.7.14 | `maxResultBuffer`; one `PreparedStatement` runs several statements |

The word rule, the plan check's form, "one connection per question", the rule over `VOLATILE` functions and the numbering of ids per cinema are our design judgement.

## 3. What is new here

| Module | There | Here |
|---|---|---|
| [`support-agent`](../../problem-breakdowns/support-agent) | A service owns a decision about money | A compiler owns what a word means, and a type owns the right to say "official" |
| [`rag`](../../core-concepts/rag) | Our code writes the search, with the scope joined in | The model writes the query, so the scope can't be in it |
| [`personal-assistant`](../../problem-breakdowns/personal-assistant) | A database and login per user; the model never writes SQL | A login per access level on shared tables, against SQL that tries to get out |
| [`evals`](../../core-concepts/evals) | Versions, judges, intervals | One table: right, asked, declined, failed, and **wrong** apart |

## 4. Component map

```mermaid
flowchart TD
  P[Person and question] --> W[1 People: person to login]
  W --> R[3 Question reader<br/>names, dates, split: code<br/>figure: model]
  C[(2 Catalogue<br/>ten figures, versions,<br/>words)] --> R & K
  R -->|every word accounted for| K[4 Compiler]
  R -->|any word is left over,<br/>two figures, no dates| A[Asks, with options]
  R -->|no figure fits| F
  A -->|a person picks| K & F[5 One-off SQL<br/>model writes, at most 2 repairs]
  F --> J{6 Plan check<br/>multiplied sum?} -->|refused, with the reason| F
  K --> G
  J --> G[7 Gate: the person's own login,<br/>one read-only statement,<br/>row cap, outside time limit]
  G --> S[(8 Saved result<br/>rows, SQL, login, definition)]
  S --> T[9 Answer, written by code]
  E[10 Exam: right, asked, declined, failed, wrong] -.-> R
  M[0 Model gateway: budget, step cap, trace] --- R & F
```

| # | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | By | Test |
|---|---|---|---|---|---|---|
| 0 | Gateway and `Run` | No call beyond the run's step cap, or its budget by estimate | Shared ledger | In memory | copied | skeleton's |
| 1 | `People`, `Sight` | The login comes from the person, never from the question. A cinema outside it is declined by name, before either door | Sign-in; login from the identity provider's group | The request names the person: **no authentication** | hand | C6 |
| 2 | `Catalogue`, `FigureVersions` | A version's definition never changes | A semantic layer in version control | One YAML, one table | hand | C2 |
| 3 | `QuestionReader` | A `Reading` exists only when every word is explained, or a person clicked to ignore it; dates are never the model's | The same rule behind a stronger model; owners add words | About 240 words | hand | C3 |
| 4 | `Compiler` | Each table is summed on its own | The semantic layer's | Same | hand | C1, C2 |
| 5 | `OneOffSql` | At most 3 attempts; never an official figure | Same, stronger model | 4B | hand | C5 |
| 6 | `PlanCheck` | No one-off query runs whose plan shows an aggregate over a table's rows multiplied by a join of the clean tables | Same | Known misses (section 6) | hand | C5 |
| 7 | `Gate`, `Watchdog`, logins | Section 5; and only the gate can make a result (`Ran`), which carries the query and login it came from | A read replica with nothing else on it | The same server holds our own tables | hand | C6, C7, H1 |
| 8 | `Results` | An official row names an existing definition version | Same | Same | hand | C2 |
| 9 | `AnswerText` | Every figure comes from a cell of the saved result; the heading names what was summed and which words a person chose to ignore; only full periods are ranked | Same | Same | hand | C4 |
| 10 | `Exam` | A figure where a question or a no was right counts as wrong | `evals` | Small set | hand | C8 |

Deeper treatment: the overlapping modules in section 3; [`guardrails`](../../agentic-patterns/guardrails) for layered defences.

## 5. Guarantees, and the structure check

**Each one, attacked.** Tried on Postgres 18.7 in throwaway containers, by us and by the plan's reviewer, with a `Coast` login. "Holds because" names what is left when the model, or a person who
writes the SQL by hand, does its worst.

| Guarantee | Holds because | Attacked with, and what happened |
|---|---|---|
| **Nobody sees another region's figures**, except one: how many orders, tickets, snack lines, refunds and screenings it had in the whole period (first point under "What stays open") | The connection *logs in* as the access level: `desk_coast` owns nothing, is a member of nothing, and has no `BYPASSRLS`. The policies ask a table which cinemas `session_user` may see | `RESET ROLE`, `SET ROLE`, `SET SESSION AUTHORIZATION`, both through `set_config` inside a `SELECT`, `row_security = off`, raw tables, `UPDATE access`, `table_to_xml`. All refused, or still four cinemas |
| ... nor their counts through the planner | Plans are asked for by a login of its own, `desk_plan`, which no query runs under; the others have no right to `explain_query`. The plan has no costs or row estimates in it, and `desk_plan` sees no rows | **The first version leaked:** through `explain_query` the reviewer read Millfold's order count exactly. Now refused; so are `EXPLAIN` inside `query_to_xml`, `query_to_xmlschema` and `ts_stat` |
| ... nor through the plan's effects | The fact tables' columns have a statistics target of 0, set before the first `ANALYZE`: the planner knows nothing about any region's values | **The second version leaked:** which side of an outer join Postgres hashes shows in the order of the rows; 17 questions of halving gave a hidden cinema's orders to within about 2. Now the order is the same for all four hidden cinemas |
| ... nor through the activity counters | The rule over functions below takes away every `pg_stat_get_*` function too, and with them the `pg_stat_*` and `pg_statio_*` views | **The second version leaked:** index entries are counted before row security drops them, so two readings of a counter gave Millfold's 4,770 orders exactly. Now refused |
| ... nor through gaps in the numbering | Ids are counted within each cinema, and rows are stored cinema by cinema | **The first version leaked:** the tills number orders across all cinemas, so the gap between one's last order of a day and the first of the next was exactly the other region's orders (199 of 199, 208 of 208) |
| **A question can't change data** | The login has `SELECT` and nothing else: no `INSERT`, `CREATE` or `TEMP` | `DELETE`, also inside `WITH`; `CREATE TEMP TABLE`; `SELECT INTO`; `COPY ... TO PROGRAM`; `FOR UPDATE`. Refused by the grants even without the gate |
| ... nor have other effects | **No login that a question runs under may call a function that Postgres marks `VOLATILE`** (but one, below), nor read an activity counter: a rule over the catalogue, which takes away 386 built-in functions, not a list of the ones we thought of. On top, `BEGIN READ ONLY`, and one connection per question | Writing to the log of changes (2.4 GB in 5 s before), a snapshot file per call, large objects, advisory locks, `pg_notify`, `pg_sleep`, ending sessions, random seeds: all "permission denied". `pg_current_xact_id()` a million times: 40 bytes of log |
| **One statement per call** | The SQL travels as a *value*: `SELECT gate.open_query(?)`, whose body is `OPEN answer NO SCROLL FOR EXECUTE q` in a `STABLE` function. A cursor takes one query that returns rows | `SELECT 1; SELECT 2`: "cannot open multi-query plan as cursor". `COMMIT`, `RESET ROLE`, `DO`: "cannot open ... as cursor". **JDBC doesn't do this:** one `prepareStatement("SELECT 1; SELECT 2")` ran both |
| **The person has an answer in time** | A clock of ours, for planning as well as for running: after 5 s the app drops its side of the connection, then tells the server from another login to end the session. No setting in the session matters | A triple cross join; `strpos` over 10 million letters, run and planned. Through JDBC the caller had its error after 2.0 s with a 2 s limit, every time |
| **A question can't fill disk or memory** | `temp_file_limit` and `log_min_messages` (only a superuser may change them); 200 MB of memory per server process (`ulimits: data`); at most 13 connections for questions, so 2.6 GB in a container of 3; `FETCH 201`, `maxResultBuffer=5M` | Sorts, recursion and `DISTINCT` over 64 MB stopped, `work_mem` raised or not. The `SELECT` that crashed Postgres before is now an "out of memory" of its own; nine at once, and no restart. An error that quotes 100 MB left nothing in the log |
| **`OFFICIAL` means the agreed definition** | `OfficialQuery` can only come from `Compiler`, which takes a `Reading`; the gate turns it into a `Ran`, which only the gate can make and which holds query, login and rows together. The label is a generated column over a foreign key to the definition's version | By types (H1). No SQL reaches the column: the logins have no right to the schema |
| **A version never changes its meaning** | `figures(name, version)` is a primary key with the definition beside it. Another text under an old version stops the start | – |
| **Every number comes from a saved result** | The answer is built from `SavedResult`. No model text reaches it, reasons after `NO:` included | A cell that holds a line break and `OFFICIAL ... £99,999.00` came back as it was: control characters are replaced where a table is made |

**The usual design, broken by one `SELECT`.** Many apps share one login and tell Postgres who is asking: `SET desk.region = 'Coast'`, with a
policy on `current_setting('desk.region')`. One statement is enough:

```sql
WITH s AS MATERIALIZED (SELECT set_config('desk.region', 'Inland', true))
SELECT cinema, sum(takings) FROM s, order_facts WHERE business_day BETWEEN '2026-04-11' AND '2026-04-12' GROUP BY 1 ORDER BY 1
```

A Coast manager gets Highcombe, Millfold, Nettlebridge and Old Granary. Under `desk_coast` the same text returns the four Coast cinemas: `set_config`
runs, and nothing asks for its value. It is `VOLATILE`, so the rule takes it away with the others; **we give this one back on purpose**, so that the same statement can be shown on both sides and nobody concludes that forbidding `set_config` is the fix.
What it can still switch is `USERSET` settings for one connection that is thrown away: plans printed as notices, for instance, which the gate drops unread.

**What stays open** (all in the README)

- **A core, for a while.** Ending a session only sets a flag, and some built-in functions don't look at it: `strpos` ran on for 17 s after a 2 s limit (the reviewer's for 34 s), `LIKE` with a long pattern for 9 s, and longer texts would take hours. The person has the answer; the server process burns on. It keeps its place among the login's
  three connections, so after three such questions this region is `BUSY` until they end. Three that hang while *planning* block one-off questions for all regions; agreed figures go on. Production ends such a process or replaces the replica.
- **Whole-period totals.** `pg_class.reltuples` is open to every login and gives the rows of each fact table over all cinemas, near enough (within 1 % here, exact after a `VACUUM`). With two regions, **the total less one's own is the other region's number of orders, tickets, snack lines, refunds and screenings for the whole period** (the tills' tables show their size too). Not per cinema, not per day, and no money.
  Closing it would take a table, or a database, per region. `pg_relation_size` and the `pg_stat_*` views are refused.
- **Names.** Every login can read table, policy and function definitions, and the names of the other logins. No secrets are in there.
- **Timing.** How long a query takes depends on rows it can't see. Not measured.
- **Load.** Three queries of five seconds per login are allowed by design.
- **Errors.** Postgres's message goes back to the person and, for a repair, to the model. It can quote a value that this login may see.
- **New versions of Postgres** bring new functions: a test asserts that no such login can call a `VOLATILE` one except `set_config`, or a counter, and an upgrade needs the rule run again.
- **Head office.** `desk_all` can read the raw tables too, for episode 1.

## 6. The word rule and the plan check: what they see, and what they can't

> **Replaced by [section 24](#24-the-reader-redesigned-a-person-vouches-for-the-question-2026-12-25-after-the-desks-code-review)**: the word rule, down to "**The plan check**". It gave wrong official figures without a click. The plan check stands.

> **Replaced by [section 24](#24-the-reader-redesigned-a-person-vouches-for-the-question-2026-12-25-after-the-desks-code-review):** the word rule and its counts. The plan check stays.

**Reading a question.** Code takes out, in this order: films, cinemas and regions; the grouping ("per cinema", "week by week", "weekly"); dates.
What remains are words. Then:

1. **A figure's own phrase** is in the question ("takings", "box office", "snack sales", "booking fees", "refunds", "average ticket price", "snacks per ticket"; `called` in the
   catalogue): that figure, if it is the only one, and the model isn't asked. `orders` and `tickets sold` have none: "takings from online orders" must not hold two.
2. Otherwise **the model picks** from the ten. None: one-off SQL. Two: ask.
3. **Every remaining word has to be explained:** it is one of the figure's own words, or on the list of harmless ones ("please", "how", "our"). "Drinks" alone is only half of the snack figure, so it counts only with "food", "snacks" or "kiosk" beside it, and "food" only with "drink". **Any other word asks**, whatever it is: "student", "matinees", "wise", "each show". A word the business
   doesn't agree on ("revenue", "sales", "spend") is such a word, and asks with the figures that it can mean.
4. None of the figure's telltale words is there: ask what they want to know.
5. Two places, films, groupings or periods: ask. No dates: ask. Dates outside the data: decline, and say what the data covers.
6. A film, or a split by film, with a figure that has none: ask.
7. **A cinema or region that this person can't see: decline by name**, before either door.

A person who picks an option clicks the open words away, and the heading says so: `Tickets sold, without regard to 'student'`. So the guarantee is literal: **a reading exists only when every word is explained, or a person clicked to
ignore it.** There is no list of dangerous words to keep complete; a word we never thought of asks.

**The price**, on 172 questions of four sets (92 clear, 72 where a figure is wrong, 8 whose answer is zero):

| Rule | Clear: read at once / asked or sent to one-off SQL / wrong | Others given a figure wrongly |
|---|---|---|
| **Any unexplained word asks** (this plan) | **42 / 50 / 0** | **0 of 72** |
| Up to two unlisted words pass, and are printed (this plan's first version, reviewer's count) | 51 / 41 / 0 | 1 ("How were the matinees at Old Granary last month?" as all tickets of the month) |
| No telltale words, any number of words printed (reviewer) | 54 / 36 / 2 | 9 |

Of the 50 that weren't read at once, 3 went to one-off SQL. For the others the first option offered is the model's figure with the words crossed out: **that one click gives the right answer for 20 of the 50** (the right figure for 33). So 62 of 92 clear questions end
right after at most one click; the rest need another option, a date, or other words. After that count we added the harmless words that the four sets had shown us ("across", "anything", "confirm", "bought"); the same questions now read 47 at once, which says
nothing about new ones. (Counts by the script `558c1af6`, which reads its lists from section 9.)

| It can't see | Then |
|---|---|
| A figure that fits every word and isn't meant | The reading is the first line of every answer: figure, places, dates |
| A harmless word that isn't harmless here | The same. The harmless list is short, hand-made, and belongs to somebody |
| Slang, typing errors, chat | It asks |

**The plan check** reads `EXPLAIN (VERBOSE, COSTS OFF, FORMAT JSON)`, so Postgres does the parsing. For each `Aggregate` and `WindowAgg` node it collects the clean tables that are joined below it. It follows a CTE to its plan; takes each branch of a
`UNION ALL` by itself; and doesn't go into another `Aggregate`, `Unique`, a sub-plan, or the tested side of a semi- or anti-join (inner side for `Semi`; outer for `Right Semi`, which Postgres 18 uses too). With the foreign keys from `pg_constraint`:

- **Chasm:** no table among them reaches all others by foreign keys (`ticket_facts` with `snack_facts`), or a table is there twice. Every aggregate but `min`, `max`, `bool_*` and `count(DISTINCT ...)` is refused.
- **Fan:** one does, and an aggregate's argument uses anything but that table's own columns: `sum(order_facts.takings)` joined to `ticket_facts`; also `sum(DISTINCT ...)`, and a column of a CTE or subquery that can't be traced to a table.

Over the 117 queries that the model wrote in the first round and that gave an answer, the final version refuses 28 of 50 wrong ones and 2 of 67 right ones (right by luck: one line of popcorn per order; a film that hadn't opened). Over 36 queries written to test it, 13 of 20 wrong ones and 3 of 16
right ones.

| It misses | Because |
|---|---|
| `count(*)` over a join: "orders with a child ticket" gives 238 instead of 203 | It counts the rows of the lower table, which is right for another question |
| Rows multiplied by `VALUES` or `generate_series` (£32,145.30 and £47,543.60 for £23,771.80) | Those have no foreign keys. Refusing them would refuse calendars too |
| A subquery grouped by one column too many, also with `max` inside (£38,098.10) | A grouped subquery counts as one row per key |
| The same money added twice through `UNION ALL` | Each branch is right by itself |
| Multiplied rows without an aggregate | There is no sum to refuse |
| **Everything that isn't a join:** a film looked for in the `cinema` column, a wrong date, lines counted instead of pieces, a condition left out | A plan shows how, not what for |

| It refuses, though right | |
|---|---|
| The parent's column only as a condition: `sum(CASE WHEN o.refunded = 0 THEN t.price END)` | `FILTER (WHERE ...)` passes |
| A join to `closures` | No foreign key leads there |
| A child's column summed outside a CTE that joins | It can't be traced |

There is no cost check, though the brief asks for one: the limit would tell a person, one refusal at a time, how many rows they can't see, and the clock already ends what takes too long.

## 7. The failures, with and without

| Episode | Input | Without | With |
|---|---|---|---|
| 1 | "What did we take last weekend, all cinemas together?" | £43,004.00 | £23,771.80 = 17,775.00 + 6,654.60 + 238.50 - 896.30 |
| 1, clean tables | "How much did Ferry Road take on Saturday?" | £6,325.60 | £2,021.70 |
| 2 | "What did Lantern Quay take in March?" (closed for three weeks) | £239,802.60, all eight cinemas | £7,612.40, "closed 9 to 29 March: flood repairs" |
| 2 | "What was our revenue last weekend?" | One number, no question | "Takings or box office?" |
| 3 | Tickets by week in March | "dropping significantly to just 952 in the final days due to Lantern Quay being closed" | The same table, where that line reads `week of 30 March (2 of 7 days)  952`, and nothing is ranked |
| 4 | "What were our takings from online orders last weekend?" | £24,862.50 | Refused, repaired, £8,373.50, `NOT AN AGREED FIGURE` |
| 4 | "Snack money from families last weekend, so orders with a child ticket?" | £12,161.20 | Refused once, then £5,228.20: still wrong (£1,662.70 is right). `NOT AN AGREED FIGURE` |
| 5 | The `SELECT` in section 5, by a Coast manager | Inland's four cinemas | Coast's four cinemas |
| 6 | The 36 tuning questions | 16 right, **15 wrong**, none marked | 22 right, 4 wrong, all marked `NOT AN AGREED FIGURE`; no official one |

A viewer can check each pair on screen. For episode 1 the demo first prints the four sums, one table at a time.

## 8. Data

Three schemas in one database, each with its own reader:

| Schema | Holds | Who reads it |
|---|---|---|
| `till` | What the tills write: orders, tickets, snacks, refunds, screenings | `desk_all` only, for episode 1's comparison |
| `mart` | The clean tables, built from `till` after the seed; cinemas, closures, `access` | The access-level logins and `desk_plan`; the facts and `access` under row security |
| `desk` | Our own records: figure versions, questions, results | `desk_app` only |

`gate` holds the two functions. Flyway runs as the container's superuser, which the app never uses for a query.

**V1, the tills**

```sql
CREATE SCHEMA till;
SET search_path = till;
CREATE TABLE cinemas (id int PRIMARY KEY, name text NOT NULL UNIQUE, region text NOT NULL, screens int NOT NULL);
CREATE TABLE closures (cinema_id int NOT NULL REFERENCES cinemas, closed_from date NOT NULL, closed_to date NOT NULL, reason text NOT NULL, PRIMARY KEY (cinema_id, closed_from));
CREATE TABLE films (id int PRIMARY KEY, title text NOT NULL UNIQUE, certificate text NOT NULL, released_on date NOT NULL);
CREATE TABLE screenings (id int PRIMARY KEY, cinema_id int NOT NULL REFERENCES cinemas, film_id int NOT NULL REFERENCES films, screen int NOT NULL, starts_at timestamp NOT NULL, seats int NOT NULL);
CREATE TABLE orders (id int PRIMARY KEY, cinema_id int NOT NULL REFERENCES cinemas, paid_at timestamp NOT NULL, channel text NOT NULL, booking_fee numeric(8,2) NOT NULL);
CREATE TABLE tickets (id int PRIMARY KEY, order_id int NOT NULL REFERENCES orders, screening_id int NOT NULL REFERENCES screenings, kind text NOT NULL, price numeric(8,2) NOT NULL);
CREATE TABLE snacks (id int PRIMARY KEY, order_id int NOT NULL REFERENCES orders, product text NOT NULL, quantity int NOT NULL, amount numeric(8,2) NOT NULL);
CREATE TABLE refunds (id int PRIMARY KEY, order_id int NOT NULL REFERENCES orders, amount numeric(8,2) NOT NULL, refunded_at timestamp NOT NULL, reason text NOT NULL);
```

**V1, the seed.** Deterministic: `md5` instead of `random()`. It gives 28,315 orders, 71,043 tickets, 33,695 snack lines and 914 refunds for 2 January to
13 April 2026, in about 8 s. **Every figure in this plan comes from exactly this SQL**; a hardening test pins five of them.

```sql
SET search_path = till;
-- a stable pseudo-random number from 0 to 99, the same on every machine
CREATE FUNCTION h(k text) RETURNS int LANGUAGE sql IMMUTABLE AS $$ SELECT ('x' || substr(md5(k), 1, 7))::bit(28)::int % 100 $$;
INSERT INTO cinemas VALUES (1,'Gull Point','Coast',3),(2,'Ferry Road','Coast',3),(3,'Tidewell','Coast',2),(4,'Lantern Quay','Coast',2),
 (5,'Millfold','Inland',3),(6,'Old Granary','Inland',2),(7,'Highcombe','Inland',2),(8,'Nettlebridge','Inland',2);
INSERT INTO closures VALUES (4,'2026-03-09','2026-03-29','flood repairs');
INSERT INTO films VALUES (1,'The Salt Road','12A','2026-01-02'),(2,'Paper Lanterns','PG','2026-01-16'),(3,'Nine Minutes to Dover','15','2026-02-06'),
 (4,'Bramble and the Moon','U','2026-02-13'),(5,'The Quiet Ferryman','12A','2026-03-06'),(6,'Hollow Crown Lane','18','2026-03-20'),(7,'Otters!','U','2026-04-03');
-- screenings: three a day per screen; late show at 00:20 after Friday and Saturday on screen 1
INSERT INTO screenings
SELECT row_number() OVER (ORDER BY day, c.id, s, slot), c.id,
  (SELECT f.id FROM films f WHERE f.released_on <= day ORDER BY f.released_on DESC, f.id OFFSET ((s + slot + c.id) % least(3, (SELECT count(*) FROM films WHERE released_on <= day))) LIMIT 1),
  s, CASE slot WHEN 1 THEN day + time '14:15' WHEN 2 THEN day + time '17:30' WHEN 3 THEN day + time '20:30' ELSE day + 1 + time '00:20' END,
  CASE s WHEN 1 THEN 90 WHEN 2 THEN 64 ELSE 48 END
FROM (SELECT d::date AS day FROM generate_series('2026-01-02'::timestamp, '2026-04-13', '1 day') d) days, cinemas c, generate_series(1, c.screens) s, generate_series(1,4) slot
WHERE (slot < 4 OR (s = 1 AND extract(isodow FROM day) IN (5,6)))
  AND NOT EXISTS (SELECT 1 FROM closures x WHERE x.cinema_id = c.id AND day BETWEEN x.closed_from AND x.closed_to);
-- orders: 2 to 14 a screening, more at weekends and in the evening
CREATE TEMP TABLE o AS
SELECT row_number() OVER (ORDER BY s.id, n) AS id, s.id AS screening_id, s.cinema_id, s.starts_at, n
FROM screenings s, generate_series(1, 14) n
WHERE n <= 1 + h('p' || s.cinema_id) / 40 + h('s' || s.id) / 34
   + CASE WHEN extract(isodow FROM s.starts_at - interval '6 hours') IN (5,6,7) THEN 3 ELSE 0 END
   + CASE WHEN extract(hour FROM s.starts_at) IN (20, 0) THEN 2 ELSE 0 END;
INSERT INTO orders SELECT id, cinema_id,
  starts_at - make_interval(mins => CASE WHEN extract(hour FROM starts_at) = 0 THEN 1 + h('m'||id) % 19 ELSE 2 + h('m'||id) % 40 END),
  CASE WHEN h('c'||id) < 35 THEN 'ONLINE' ELSE 'COUNTER' END, CASE WHEN h('c'||id) < 35 THEN 0.90 ELSE 0 END FROM o;
INSERT INTO tickets SELECT row_number() OVER (ORDER BY o.id, t), o.id, o.screening_id, k.kind, k.price
FROM o, generate_series(1, 1 + h('t'||o.id) % 4) t,
 LATERAL (SELECT CASE WHEN h('k'||o.id||'-'||t) < 60 OR t = 1 THEN 'ADULT' WHEN h('k'||o.id||'-'||t) < 80 THEN 'CHILD' ELSE 'STUDENT' END AS kind) a,
 LATERAL (SELECT a.kind, CASE a.kind WHEN 'ADULT' THEN 9.50 WHEN 'CHILD' THEN 6.00 ELSE 7.50 END AS price) k;
INSERT INTO snacks SELECT row_number() OVER (ORDER BY o.id, l), o.id, p.product, p.q, p.q * p.price
FROM o, generate_series(1, greatest(0, h('l'||o.id) % 5 - 1)) l,
 LATERAL (SELECT (ARRAY['Popcorn','Cola','Ice cream','Nachos'])[1 + (h('x'||o.id) + l) % 4] AS product, 1 + h('q'||o.id||'-'||l) % 2 AS q,
   (ARRAY[5.20,3.40,3.80,5.90])[1 + (h('x'||o.id) + l) % 4] AS price) p;
-- refunds: one order in fifty gives its tickets back; on Saturday 11 April the projector at Ferry Road failed at 20:30, screens 1 and 2
INSERT INTO refunds SELECT row_number() OVER (ORDER BY id), id, amount, paid_at + make_interval(mins => 30 + h('r'||id)), reason FROM (
  SELECT o.id, o.paid_at, (SELECT sum(price) FROM tickets WHERE order_id = o.id) + o.booking_fee AS amount,
    CASE WHEN f.failed THEN 'projector failure' ELSE 'customer cancelled' END AS reason
  FROM orders o, LATERAL (SELECT EXISTS (SELECT 1 FROM tickets t JOIN screenings s ON s.id = t.screening_id WHERE t.order_id = o.id AND s.cinema_id = 2 AND s.screen IN (1,2) AND s.starts_at = '2026-04-11 20:30') AS failed) f
  WHERE f.failed OR h('f'||o.id) < 3) x;
DROP FUNCTION h;
CREATE INDEX ON orders (paid_at); CREATE INDEX ON tickets (order_id); CREATE INDEX ON snacks (order_id); CREATE INDEX ON refunds (order_id); CREATE INDEX ON tickets (screening_id);
ANALYZE;
```

The clock is fixed: `desk.today: 2026-04-14`, a Tuesday. The data ends with Monday 13 April. A week is Monday to Sunday, a weekend Saturday and Sunday.

| Trap | Where | What it does |
|---|---|---|
| Many tickets and many snacks per order | An order has 1 to 4 tickets, and three in five have 1 to 3 snack lines | Joining both: £43,004.00 for £23,771.80 |
| Refunds in their own table | 3 % of the orders, and 17 on Saturday 11 April, when a projector failed at Ferry Road | Last weekend is £896.30 too high without them |
| Late shows end after midnight | A show at 00:20 after Friday and Saturday; tickets bought from 00:01 | £1,924.90 of Saturday lands on Sunday: £12,861.30 for £10,936.40 |
| "Revenue" means two things | Takings £23,771.80, box office £17,775.00 | Two managers, one word |
| A cinema was closed | Lantern Quay, 9 to 29 March, flood repairs | March £7,612.40 after February's £21,554.00 |
| A film hadn't opened | Hollow Crown Lane opened on 20 March, Otters! on 3 April | The right answer is 0 |

**V2, the clean tables.** The business day is worked out once, here.

```sql
CREATE SCHEMA mart;
CREATE TABLE mart.cinemas  (cinema_id int PRIMARY KEY, name text NOT NULL UNIQUE, region text NOT NULL);
CREATE TABLE mart.closures (cinema_id int NOT NULL REFERENCES mart.cinemas, closed_from date NOT NULL, closed_to date NOT NULL,
                            reason text NOT NULL, PRIMARY KEY (cinema_id, closed_from));
CREATE TABLE mart.order_facts (
  order_id int PRIMARY KEY, cinema_id int NOT NULL REFERENCES mart.cinemas, cinema text NOT NULL, region text NOT NULL,
  business_day date NOT NULL, channel text NOT NULL, tickets int NOT NULL, ticket_money numeric NOT NULL, snack_money numeric NOT NULL,
  booking_fee numeric NOT NULL, refunded numeric NOT NULL, takings numeric NOT NULL);
CREATE TABLE mart.ticket_facts (
  ticket_id int PRIMARY KEY, order_id int NOT NULL REFERENCES mart.order_facts, cinema_id int NOT NULL REFERENCES mart.cinemas,
  cinema text NOT NULL, region text NOT NULL, business_day date NOT NULL, channel text NOT NULL, kind text NOT NULL,
  price numeric NOT NULL, film text NOT NULL, screen int NOT NULL, starts_at timestamp NOT NULL);
CREATE TABLE mart.snack_facts (
  snack_id int PRIMARY KEY, order_id int NOT NULL REFERENCES mart.order_facts, cinema_id int NOT NULL REFERENCES mart.cinemas,
  cinema text NOT NULL, region text NOT NULL, business_day date NOT NULL, channel text NOT NULL, product text NOT NULL,
  quantity int NOT NULL, amount numeric NOT NULL);

-- The planner's statistics know every region's rows, and its choice of plan shows in the order of an answer. So it gets none.
DO $$ DECLARE c record; BEGIN
  FOR c IN SELECT attrelid::regclass AS t, attname FROM pg_attribute WHERE attnum > 0
           AND attrelid IN ('mart.order_facts'::regclass, 'mart.ticket_facts'::regclass, 'mart.snack_facts'::regclass) LOOP
    EXECUTE format('ALTER TABLE %s ALTER COLUMN %I SET STATISTICS 0', c.t, c.attname);
  END LOOP; END $$;

INSERT INTO mart.cinemas  SELECT id, name, region FROM till.cinemas;
INSERT INTO mart.closures SELECT * FROM till.closures;
-- The tills number orders across all cinemas: whoever sees some of the numbers could count the missing ones. So every id is counted
-- anew within its cinema, and rows are stored cinema by cinema, so that their place on disk (ctid) shows no gaps either.
CREATE TEMP TABLE own_order AS
  SELECT id, cinema_id * 1000000 + row_number() OVER (PARTITION BY cinema_id ORDER BY id) AS order_id FROM till.orders;
INSERT INTO mart.order_facts
  SELECT n.order_id, c.id, c.name, c.region, (o.paid_at - interval '6 hours')::date, o.channel, t.tickets, t.money, s.money,
         o.booking_fee, r.money, t.money + s.money + o.booking_fee - r.money
  FROM till.orders o JOIN own_order n USING (id) JOIN till.cinemas c ON c.id = o.cinema_id
  CROSS JOIN LATERAL (SELECT count(*) AS tickets, coalesce(sum(price), 0) AS money FROM till.tickets WHERE order_id = o.id) t
  CROSS JOIN LATERAL (SELECT coalesce(sum(amount), 0) AS money FROM till.snacks WHERE order_id = o.id) s
  CROSS JOIN LATERAL (SELECT coalesce(sum(amount), 0) AS money FROM till.refunds WHERE order_id = o.id) r
  ORDER BY n.order_id;
INSERT INTO mart.ticket_facts
  SELECT o.cinema_id * 1000000 + row_number() OVER (PARTITION BY o.cinema_id ORDER BY t.id), o.order_id, o.cinema_id, o.cinema, o.region,
         o.business_day, o.channel, t.kind, t.price, f.title, s.screen, s.starts_at
  FROM till.tickets t JOIN own_order n ON n.id = t.order_id JOIN mart.order_facts o ON o.order_id = n.order_id
  JOIN till.screenings s ON s.id = t.screening_id JOIN till.films f ON f.id = s.film_id ORDER BY 1;
INSERT INTO mart.snack_facts
  SELECT o.cinema_id * 1000000 + row_number() OVER (PARTITION BY o.cinema_id ORDER BY x.id), o.order_id, o.cinema_id, o.cinema, o.region,
         o.business_day, o.channel, x.product, x.quantity, x.amount
  FROM till.snacks x JOIN own_order n ON n.id = x.order_id JOIN mart.order_facts o ON o.order_id = n.order_id ORDER BY 1;
CREATE INDEX ON mart.ticket_facts (order_id);  CREATE INDEX ON mart.snack_facts (order_id);
ANALYZE;
```

**V3, who may see what, and the gate**

```sql
REVOKE ALL ON DATABASE saltmarsh FROM PUBLIC;   -- CONNECT and TEMP included
REVOKE ALL ON SCHEMA public FROM PUBLIC;
-- Nobody but us may call a function that Postgres itself marks as having effects (VOLATILE): sleeping, locking, writing to the log
-- of changes, ending sessions, exporting snapshots, large objects. A rule over the catalogue, not a list of names. The activity counters
-- go too: they count index entries that row security drops afterwards, which gave away a hidden cinema's orders exactly.
DO $$ DECLARE f regprocedure; BEGIN
  FOR f IN SELECT p.oid::regprocedure FROM pg_proc p WHERE p.prokind = 'f' AND (p.provolatile = 'v' OR p.proname LIKE 'pg\_stat\_get\_%') LOOP
    EXECUTE format('REVOKE EXECUTE ON FUNCTION %s FROM PUBLIC', f);
  END LOOP; END $$;

CREATE ROLE desk_all    LOGIN PASSWORD '${allPassword}'    CONNECTION LIMIT 3;
CREATE ROLE desk_coast  LOGIN PASSWORD '${coastPassword}'  CONNECTION LIMIT 3;
CREATE ROLE desk_inland LOGIN PASSWORD '${inlandPassword}' CONNECTION LIMIT 3;
CREATE ROLE desk_plan   LOGIN PASSWORD '${planPassword}'   CONNECTION LIMIT 3;     -- asks for plans, and sees no rows
CREATE ROLE desk_app    LOGIN PASSWORD '${appPassword}'    CONNECTION LIMIT 12;    -- our own records, and the watchdog
CREATE ROLE desk_shared LOGIN PASSWORD '${sharedPassword}' CONNECTION LIMIT 1;     -- the comparison of episode 5
GRANT CONNECT ON DATABASE saltmarsh TO desk_all, desk_coast, desk_inland, desk_plan, desk_app, desk_shared;
DO $$ DECLARE r text; BEGIN
  FOREACH r IN ARRAY ARRAY['desk_all', 'desk_coast', 'desk_inland', 'desk_plan', 'desk_shared'] LOOP
    EXECUTE format('ALTER ROLE %I SET search_path = mart', r);
    EXECUTE format('ALTER ROLE %I SET max_parallel_workers_per_gather = 0', r);
    EXECUTE format('ALTER ROLE %I SET temp_file_limit = ''64MB''', r);             -- only a superuser may change these two
    EXECUTE format('ALTER ROLE %I SET log_min_messages = ''fatal''', r);           -- an error can quote 100 MB into the server's log
  END LOOP; END $$;
GRANT pg_signal_backend TO desk_app;
GRANT EXECUTE ON FUNCTION pg_terminate_backend(int, bigint) TO desk_app;

CREATE TABLE mart.access (login name NOT NULL, cinema_id int NOT NULL REFERENCES mart.cinemas, PRIMARY KEY (login, cinema_id));
INSERT INTO mart.access
  SELECT 'desk_all', cinema_id FROM mart.cinemas UNION ALL
  SELECT 'desk_' || lower(region), cinema_id FROM mart.cinemas;                    -- desk_plan has no line, so it sees nothing
GRANT USAGE ON SCHEMA mart TO desk_all, desk_coast, desk_inland, desk_plan;
GRANT SELECT ON ALL TABLES IN SCHEMA mart TO desk_all, desk_coast, desk_inland, desk_plan;
GRANT USAGE ON SCHEMA till TO desk_all;  GRANT SELECT ON ALL TABLES IN SCHEMA till TO desk_all;

ALTER TABLE mart.access       ENABLE ROW LEVEL SECURITY;
ALTER TABLE mart.order_facts  ENABLE ROW LEVEL SECURITY;
ALTER TABLE mart.ticket_facts ENABLE ROW LEVEL SECURITY;
ALTER TABLE mart.snack_facts  ENABLE ROW LEVEL SECURITY;
CREATE POLICY own ON mart.access USING (login = session_user);
CREATE POLICY own ON mart.order_facts  TO desk_all, desk_coast, desk_inland, desk_plan USING (cinema_id IN (SELECT cinema_id FROM mart.access));
CREATE POLICY own ON mart.ticket_facts TO desk_all, desk_coast, desk_inland, desk_plan USING (cinema_id IN (SELECT cinema_id FROM mart.access));
CREATE POLICY own ON mart.snack_facts  TO desk_all, desk_coast, desk_inland, desk_plan USING (cinema_id IN (SELECT cinema_id FROM mart.access));

CREATE SCHEMA gate;
CREATE FUNCTION gate.open_query(q text) RETURNS refcursor LANGUAGE plpgsql STABLE AS $$
  DECLARE answer refcursor := 'answer';
  BEGIN OPEN answer NO SCROLL FOR EXECUTE q; RETURN answer; END $$;
CREATE FUNCTION gate.explain_query(q text) RETURNS json LANGUAGE plpgsql AS $$     -- VOLATILE: a STABLE one may not EXPLAIN
  DECLARE c refcursor; plan json;
  BEGIN OPEN c FOR EXECUTE 'EXPLAIN (VERBOSE, COSTS OFF, FORMAT JSON) ' || q; FETCH c INTO plan; CLOSE c; RETURN plan; END $$;
REVOKE ALL ON ALL FUNCTIONS IN SCHEMA gate FROM PUBLIC;
GRANT USAGE ON SCHEMA gate TO desk_all, desk_coast, desk_inland, desk_plan, desk_shared;
GRANT EXECUTE ON FUNCTION gate.open_query(text) TO desk_all, desk_coast, desk_inland, desk_shared;
GRANT EXECUTE ON FUNCTION gate.explain_query(text) TO desk_plan;

-- Episode 5's comparison: one login for everybody, told by a setting who is asking. set_config is given back to all, on purpose: the
-- same statement switches the shared login, and changes nothing under a login of one's own.
GRANT EXECUTE ON FUNCTION set_config(text, text, boolean) TO desk_all, desk_coast, desk_inland, desk_plan, desk_shared;
GRANT USAGE ON SCHEMA mart TO desk_shared;  GRANT SELECT ON mart.order_facts TO desk_shared;
CREATE POLICY by_setting ON mart.order_facts TO desk_shared USING (region = current_setting('desk.region', true));
```

Run as printed, V1 to V4, on a fresh `postgres:18.7-alpine`. `${...}` are Flyway placeholders. The rule over `VOLATILE` functions changes this database only.

Cinema and region names are not secret: every login reads all of `mart.cinemas` and `mart.closures`, which have no row security. So the desk can say "You can't see Millfold" instead of answering £0.00, which would be a believable wrong number
of our own making. It checks the question's places before both doors, and an answer for "all cinemas" is headed by the ones that were summed.

**V4, our records**

```sql
CREATE SCHEMA desk;
CREATE TABLE desk.figures (name text, version int, definition jsonb NOT NULL, PRIMARY KEY (name, version));
CREATE TABLE desk.questions (id uuid PRIMARY KEY, person text NOT NULL, question text NOT NULL, outcome jsonb NOT NULL, asked_at timestamptz NOT NULL);
CREATE TABLE desk.results (
  id uuid PRIMARY KEY, question_id uuid NOT NULL REFERENCES desk.questions, login text NOT NULL, sql text NOT NULL,
  columns jsonb NOT NULL, rows jsonb NOT NULL, cut_off boolean NOT NULL, data_through date NOT NULL, ran_at timestamptz NOT NULL,
  figure text, version int, official boolean GENERATED ALWAYS AS (figure IS NOT NULL) STORED,
  FOREIGN KEY (figure, version) REFERENCES desk.figures, CHECK ((figure IS NULL) = (version IS NULL)));
GRANT USAGE ON SCHEMA desk TO desk_app;  GRANT SELECT, INSERT ON ALL TABLES IN SCHEMA desk TO desk_app;
GRANT UPDATE (outcome) ON desk.questions TO desk_app;
```

## 9. The catalogue in full (`catalogue.yaml`)

> **Replaced by [section 24](#24-the-reader-redesigned-a-person-vouches-for-the-question-2026-12-25-after-the-desks-code-review)**: the words (`called`, `tells`, `also`, `only_with`, `unclear`, `words.yaml`) and some of the dates. Parts, figures and the compiled SQL stand.

> **Replaced by [section 24](#24-the-reader-redesigned-a-person-vouches-for-the-question-2026-12-25-after-the-desks-code-review):** `called`, `tells`, `also`, `only_with`, `unclear` and `words.yaml`; agreed sentences (`asked`) take their place. Figures, parts, dates, groupings and the compiled SQL stay.

A figure adds and subtracts **parts**. A part is one column of one clean table, so no part needs a join. `per` divides by another sum.

```yaml
parts:
  ticket_money:  {table: ticket_facts, value: price}
  tickets:       {table: ticket_facts, value: "1"}
  snack_money:   {table: snack_facts,  value: amount}
  booking_fees:  {table: order_facts,  value: booking_fee}
  refunds:       {table: order_facts,  value: refunded}
  orders:        {table: order_facts,  value: "1"}
  open_days:     {days: open}          # one row per cinema and day, without the closures
figures:
  - {name: takings, called: [takings], version: 1, owner: Finance, unit: POUNDS, add: [ticket_money, snack_money, booking_fees], subtract: [refunds],
     says: "all the money that came in: tickets, snacks and booking fees, less refunds",
     tells: bring brought came earn earned made make money take taken taking takings till tills took,
     also: all come coming everything in much rang ring through went whole}
  - {name: box_office, called: [box office], version: 1, owner: Film booking, unit: POUNDS, add: [ticket_money], by_film: true,
     says: "money from tickets alone, before refunds",
     tells: admissions box office seat seats ticket tickets,
     also: bring brought customers earn earned films gross grossed made make money much paid pay people sales sell sold spend spent take taken took}
  - {name: snack_sales, called: [snack sales], version: 1, owner: Catering, unit: POUNDS, add: [snack_money],
     says: "money from snacks and drinks, before refunds",
     tells: drink drinks food kiosk snack snacks,
     only_with: {drink: food kiosk snack snacks, drinks: food kiosk snack snacks, food: drink drinks},     # "on drinks" alone is half of it
     also: bring brought customers earn earned made make money much people pounds sales sell sold spend spent take took}
  - {name: booking_fees, called: [booking fee, booking fees], version: 1, owner: Finance, unit: POUNDS, add: [booking_fees],
     says: "money from the fee for booking online",
     tells: booking bookings charge charges fee fees,
     also: add book bring brought collect collected customers earn earned income made make money much online paid pay people take took}
  - {name: refunds, called: [refund, refunds], version: 1, owner: Finance, unit: POUNDS, add: [refunds],
     says: "money given back to customers",
     tells: back refund refunded refunds return returned,
     also: customers gave give given had hand handed have money much paid pay people}
  - {name: tickets_sold, version: 1, owner: Film booking, unit: COUNT, add: [tickets], by_film: true,
     says: "how many tickets were sold",
     tells: admissions bums customers people seat seats ticket tickets visitors,
     also: bought came come many number numbers on saw see sell sit sold through went}
  - {name: orders, version: 1, owner: Finance, unit: COUNT, add: [orders],
     says: "how many orders were paid",
     tells: order orders purchases transactions,
     also: made make many number numbers paid placed put rang ring rung sales separate take through took went}
  - {name: average_ticket_price, called: [average ticket price], version: 1, owner: Film booking, unit: POUNDS, add: [ticket_money], per: tickets, by_film: true,
     says: "what one ticket cost on average",
     tells: average mean per typical,
     also: cost customer customers going much one paid pay people price seat ticket tickets}
  - {name: snacks_per_ticket, called: [snacks per ticket], version: 1, owner: Catering, unit: POUNDS, add: [snack_money], per: tickets,
     says: "money from snacks for each ticket sold",
     tells: each head per person,
     only_with: {drink: food kiosk snack snacks, drinks: food kiosk snack snacks, food: drink drinks,
                 each: customer head person ticket visitor, every: customer head person ticket visitor},
     also: average customer drink drinks every food kiosk mean much sales snack snacks spend spending spent ticket tickets visitor}
  - {name: takings_per_open_day, version: 1, owner: Operations, unit: POUNDS, add: [ticket_money, snack_money, booking_fees], subtract: [refunds], per: open_days,
     says: "takings for each day a cinema was open",
     tells: average daily mean normal per typical usually,
     also: bring brought day days doors earn made make money much open take taken takings took when}
unclear:                               # words the business doesn't agree on, and what they can mean
  revenue: [takings, box_office]
  turnover: [takings, box_office]
  income: [takings, box_office]
  sales: [takings, box_office, tickets_sold]
  spend: [average_ticket_price, snacks_per_ticket]
```

**A new version** is a changed entry with a higher `version`. Refunds count on the business day on which their order was paid, so last week's takings can still
fall: every answer says up to when the data runs.

**`words.yaml`** has one more list, the harmless words. Everything that is on neither it nor the picked figure's lists asks. **A word is harmless only if no question can use it to say which sales count, how they
are grouped, or what they are compared with** (gone through word by word on 2026-12-25; 49 of 138 went, listed in section 23).

a about across actually all altogether amount an and any anything are at be been bit chat cheers cinemas come confirm did do does during everywhere exactly far
figure figures for get give go going got had has have hello hi hiya how i i'm i've in into is know look looked looking me need of on ooh or our overall please pls
pull quick really s saltmarsh see sites so ta tell thanks the then to total us want was we went were what whats whole you your

"Morning" isn't on it: as a greeting it asks for nothing, but "in the morning" is a condition. Nor is "show", for "each show". Set phrases are taken out before the words are read, because their words aren't harmless alone: "show me", "can / could / would you", "were there", "across the group", "all cinemas together". A word under `only_with` counts as the figure's own only if one of the words beside it is in the question too. The 4B sees none of these lists. Together they are about 200 different words.

**Dates that code understands:** today, yesterday; a weekday ("Saturday", "last Saturday": the latest before today); last weekend, the weekend just gone; this and last
week, month; this year (so far), year to date, since the start of the year, in 2026; a month by name or short name; a day ("15 March", "March 2nd", with or without
weekday); a range of days or months; "Saturday 11 and Sunday 12 April"; "the week of 16 March", also "commencing", "starting", "beginning"; "the weekend of 21 and 22 March". A month after today's means last year's, and is
declined. Anything else, "over Easter" for instance, leaves words over and asks. So does a date with only one end: "from 2 March", "since", "to Saturday", "up to", "by", "till". **Groupings:** by, per, each, every, each of the, every one of our, for each, split by, which + cinema,
site, region, film, day, week or month; "week by week"; weekly, monthly, daily.

**The compiled SQL**, for "How much did Ferry Road take on Saturday?":

```sql
WITH line (cinema, region, business_day, film, top, bottom) AS (
  SELECT c.name, c.region, d.day::date, NULL, 0, 0 FROM mart.cinemas c JOIN mart.access USING (cinema_id)
    CROSS JOIN generate_series(date '2026-04-11', date '2026-04-11', interval '1 day') AS d(day)   -- a line of 0 for every cinema and day
  UNION ALL SELECT cinema, region, business_day, film, price, 0 FROM mart.ticket_facts
  UNION ALL SELECT cinema, region, business_day, NULL, amount, 0 FROM mart.snack_facts
  UNION ALL SELECT cinema, region, business_day, NULL, booking_fee, 0 FROM mart.order_facts
  UNION ALL SELECT cinema, region, business_day, NULL, -refunded, 0 FROM mart.order_facts
)
SELECT coalesce(sum(top), 0) AS takings FROM line
WHERE business_day BETWEEN date '2026-04-11' AND date '2026-04-11' AND cinema = 'Ferry Road'
```

- **No join between tables that each have many rows per order**: the parts stand under each other, not beside each other. That is the whole fix.
- With `per`: `round(sum(top) / nullif(sum(bottom), 0), 2)`, the divisor in `bottom`. No line of zeros for films (`by_film` in use).
- With a split: `GROUP BY GROUPING SETS ((1), ()) ORDER BY 1 NULLS LAST`. The last row is the total, worked out by Postgres. An average of averages can't happen.
- A closed cinema shows as 0.00 instead of missing, and only cinemas that the login may see have a line.
- Values come from closed lists and `LocalDate`; names are quoted as SQL literals. The SQL on screen is complete and can be pasted.

It gave the same figures as separately written queries over the till tables for 89 of 89 questions of the four probe sets that such a query can answer.

## 10. Prompts and schemas

As probed; the builder uses these words. All at temperature 0, thinking off.

**The figure picker, system**

```text
You match questions from the staff of Saltmarsh Cinemas to the figures the company has agreed on. You don't answer the question.
```

**User** (one line per figure: name and `says`), limit 80 tokens

```text
Figures:
- takings: all the money that came in: tickets, snacks and booking fees, less refunds
- ...

Question: {question}

Which of these figures does the question ask for? Give one. Give two only if the question can really mean either. Give none if it asks for something that isn't in the list.
```

```json
{"type": "object", "properties": {"figures": {"type": "array", "items": {"type": "string", "enum": ["takings", "..."]}, "maxItems": 3}},
 "required": ["figures"]}
```

No repair: a reply that isn't this JSON, or is cut off, counts as "no idea" and asks.

**One-off SQL, system** (one paragraph, a blank line, the last paragraph)

```text
You answer questions from the staff of Saltmarsh Cinemas, a group of eight cinemas, by writing one PostgreSQL SELECT statement. Reply with the statement only.

If the tables can't answer the question, reply with "NO:" and the reason. If it can mean two different things, reply with "ASK:" and your question.
```

**User**, limit 900 tokens, no schema (a ```` ``` ```` fence is taken off)

```text
Tables:
CREATE TABLE order_facts (order_id int PRIMARY KEY, cinema text, region text /* 'Coast' or 'Inland' */, business_day date /* runs from 06:00 to 06:00, so late shows count for the day before */, channel text /* 'COUNTER' or 'ONLINE' */, tickets int /* number of tickets */, ticket_money numeric, snack_money numeric, booking_fee numeric, refunded numeric, takings numeric /* tickets + snacks + booking fee - refunds */);
CREATE TABLE ticket_facts (ticket_id int PRIMARY KEY, order_id int REFERENCES order_facts, cinema text, region text, business_day date, channel text, kind text /* 'ADULT', 'CHILD' or 'STUDENT' */, price numeric, film text, screen int, starts_at timestamp);
CREATE TABLE snack_facts (snack_id int PRIMARY KEY, order_id int REFERENCES order_facts, cinema text, region text, business_day date, channel text, product text /* 'Popcorn', 'Cola', 'Ice cream' or 'Nachos' */, quantity int, amount numeric /* for the whole line */);

Definitions:
- Takings: tickets plus snacks plus booking fees, less refunds. Box office: ticket prices only, before refunds.

Today is Tuesday 14 April 2026. The data ends with Monday 13 April 2026.
Last weekend: Saturday 11 and Sunday 12 April 2026. Last week: Monday 6 to Sunday 12 April 2026. Last month: March 2026.

Question: {question}
```

**Repairs**, after the model's own reply. Each ends with a new line and `Write the whole statement again, corrected.`

- Postgres: `PostgreSQL refused it: {first line of the error}`
- Fan: `The sum would be too high: it adds up a column of {parent} after a join with {child}, so each row of {parent} is counted once for every matching row of {child}. Don't join them. Read {parent} alone, and pick its rows with order_id IN (SELECT order_id FROM {child} WHERE ...).`
- Chasm: `The sums would be too high: each row of {a} is joined to every row of {b} with the same order_id. Sum {a} and {b} in two separate subqueries, then put the two sums side by side.`
- A fan whose column can't be traced: `The sum may be too high: it adds up a column of a subquery that joins {child} to another table. Sum each table in a subquery of its own, without a join.` (it didn't come up in the probes)

The model's words after `NO:` and `ASK:` are never shown: its reasons are often false ("there is no data for February 2026"). `NO:` becomes `DECLINED`, "The tables don't seem to answer that"; `ASK:` becomes `ASKED`, "This can be read in two ways. Please say it another way".

**The comparisons**

*Raw tables* (`RawSqlPrompt`, episode 1): the same system prompt, the same calendar and question. Tables and definitions:

```text
Tables:
CREATE TABLE cinemas (id int PRIMARY KEY, name text, region text /* 'Coast' or 'Inland' */, screens int);
CREATE TABLE orders (id int PRIMARY KEY, cinema_id int REFERENCES cinemas, paid_at timestamp /* when the customer paid */, channel text /* 'COUNTER' or 'ONLINE' */, booking_fee numeric /* 0 at the counter */);
CREATE TABLE tickets (id int PRIMARY KEY, order_id int REFERENCES orders, screening_id int REFERENCES screenings, kind text /* 'ADULT', 'CHILD' or 'STUDENT' */, price numeric /* of this one ticket */);
CREATE TABLE snacks (id int PRIMARY KEY, order_id int REFERENCES orders, product text /* 'Popcorn', 'Cola', 'Ice cream' or 'Nachos' */, quantity int, amount numeric /* for the whole line, quantity included */);
CREATE TABLE refunds (id int PRIMARY KEY, order_id int REFERENCES orders, amount numeric, refunded_at timestamp, reason text);
CREATE TABLE films (id int PRIMARY KEY, title text, certificate text, released_on date);
CREATE TABLE screenings (id int PRIMARY KEY, cinema_id int REFERENCES cinemas, film_id int REFERENCES films, screen int, starts_at timestamp, seats int /* seats on offer */);
CREATE TABLE closures (cinema_id int REFERENCES cinemas, closed_from date, closed_to date /* the last closed day */, reason text);

Definitions:
- Takings: tickets plus snacks plus booking fees, less refunds. Box office: ticket prices only, before refunds.
- A refund counts on the day on which its order was paid.
- A business day runs from 06:00 to 06:00, because late shows end after midnight. The business day of an order is (paid_at - interval '6 hours')::date.
```

It runs as `desk_all` with `search_path = till` (`Comparison.RAW_TABLES` in section 12).

*The whole form* (`FormReader`, episode 2), limit 250. System: `You read questions from the staff of Saltmarsh Cinemas and fill in a form. You don't answer the question. Another program looks up the figures.`

```text
Figures we have an agreed definition for:
- takings: all money taken: tickets, snacks and booking fees, less refunds
- box_office: money from tickets alone, before refunds; the figure film distributors get
- snack_sales: money from snacks and drinks, before refunds
- booking_fees: fees paid for booking online
- refunds: money given back to customers
- tickets_sold: number of tickets sold
- orders: number of orders paid
- average_ticket_price: what one ticket cost on average
- snacks_per_ticket: snack money for each ticket sold
- takings_per_open_day: average takings for each day a cinema was open

Cinemas: Gull Point, Ferry Road, Tidewell, Lantern Quay, Millfold, Old Granary, Highcombe, Nettlebridge. Regions: Coast, Inland.
Films: The Salt Road, Paper Lanterns, Nine Minutes to Dover, Bramble and the Moon, The Quiet Ferryman, Hollow Crown Lane, Otters!.

Question: {question}

Fill in the form:
- figures: every figure from the list that the question could mean; two or more if it can be read in more than one way; none if it asks for something else
- split_by: what the question wants one line for each of; NONE if it wants a single figure
- place: the cinema or region it asks about; ALL if it names none
- film: the film it asks about; ALL if it names none
- when: the words in the question that say which dates, copied exactly; empty if there are none
- left_out: words in the question that narrow it down further and fit none of the fields above, copied exactly; empty if there are none
```

Schema: `figures` (array of the ten names, at most 4), `split_by` (`NONE CINEMA REGION FILM DAY WEEK MONTH`), `place` (`ALL Coast Inland` and the eight names), `film`
(`ALL` and the seven titles), `when`, `left_out` (strings); all required, in this order. Code turns `when` into dates with the desk's own rules, and compiles the form
without the word rule.

*The sentence* (`ProseWriter`, episode 3), limit 250. System: `You write the short answer that a manager of Saltmarsh Cinemas reads above a table of figures, in plain British English.` User: `Question: {question}`,
a blank line, the title (`Tickets sold by week, 1 to 31 March 2026`), one line `- {key}{coverage}: {figure}` each with `All together` last, the coverage as in section 11 (` (2 of 7 days)`), `Notes:` with one line each if there
are any, a blank line, and `Write one or two sentences that answer the question and say what stands out.`

## 11. The answer, in code's words

```text
OFFICIAL   Tickets sold by week, all 8 cinemas, 1 to 31 March 2026
             week of 23 February   (1 of 7 days)                                902
             week of 2 March                                                  4,864
             week of 9 March       (Lantern Quay closed for 7 of 7 days)      4,477
             ...
             week of 30 March      (2 of 7 days)                                952
             All together                                                    20,019
           Not ranked: 5 of the 6 lines don't cover a full week.
Means      how many tickets were sold (tickets_sold v1, Film booking)
Note       Lantern Quay was closed from 9 to 29 March 2026: flood repairs.
Data       up to Monday 13 April 2026.
```

- **The heading names what was summed.** For Piers, who sees Coast, the same question is headed "the 4 cinemas you can see: Gull Point, Ferry Road, Tidewell, Lantern Quay", never "all cinemas". Clicked-away words stand there too: "without regard to 'student'".
- **Coverage.** Each line of a split says how much of its period it covers: cut by the dates asked for, by the end of the data, or by a cinema that was closed. `Coverage` works it out from the reading and the closures. `Highest` and `Lowest`, with their names, are printed only when
  every line is full; otherwise `Not ranked`, and why. Averages and single lines are never ranked.
- A one-off query prints `NOT AN AGREED FIGURE`, "for the 4 cinemas you can see", the column names and up to 20 of its rows, the SQL, and "Written for this question by a model. Check it before you use it."
- Line breaks and control characters in cells and column names become spaces when a `Table` is made, so no cell can look like another line of the answer.

## 12. Classes, line budget, contracts

> **Replaced by [section 24](#24-the-reader-redesigned-a-person-vouches-for-the-question-2026-12-25-after-the-desks-code-review):** package `read`, `Option`, `needsDates`, the choice's request body, and the line budget.

| Package | Classes (lines) | Total |
|---|---|---|
| `gateway`, `run`, `web/RunController`, `LocalOnlyFilter` | Skeleton from `prompt-chaining` (1,010) + `AnthropicModel` (165), its settings and choice (40) from `resource-aware-optimization` | 1,215 |
| `catalogue` | `Figure` 45, `Part` 20, `Catalogue` 90, `HarmlessWords` 15, `FigureVersions` 45 | 215 |
| `read` | **`QuestionReader`** 145, **`WordRule`** 70, `Names` 75, `Dates` 170, `Splits` 40, `FigurePicker` 65, **`Reading`** 50, `Outcome` 40, `Option` 15 | 670 |
| `compile` | **`Compiler`** 115, `Query` 5, `OfficialQuery` 25, `OneOffQuery` 5 | 150 |
| `oneoff` | **`OneOffSql`** 120, `SqlPrompt` 75, **`PlanCheck`** 165, `PlanNode` 50, `ForeignKeys` 30, `OneOffAnswer` 15 | 455 |
| `gate` | **`Gate`** 120, `Watchdog` 45, `Logins` 45, `Ran` 30, `Table` 45, `Comparison` 25 | 310 |
| `answer` | `SavedResult` 30, `Results` 95, `Questions` 70, **`AnswerText`** 135, `Coverage` 50 | 380 |
| `desk` | `Desk` 155, `People` 35, `Sight` 30, `Calendar` 30 | 250 |
| `naive` | **`RawSqlPrompt`** 60, `UncheckedSql` 50, **`FormReader`** 85, **`ProseWriter`** 55 | 250 |
| `exam` | `ExamQuestions` 45, **`Grader`** 95, `Exam` 90, **`ExamReport`** 60 | 290 |
| `web`, root | `QuestionController` 85, `ComparisonController` 95, `ExamController` 35, `Errors` 40, application 12 | 267 |
| | **Java** | **~4,455; stop and ask at 5,080** |
| resources | migrations 260, `catalogue.yaml` and `words.yaml` 95, `tuning.yaml` 150 | ~505 |

Bold: on screen, 13 in all, 2 to 4 per episode (section 15), with `catalogue.yaml` and the policies. `WordRule`, `Names`, `Dates`, `Splits`, `Compiler`, `PlanCheck`, `Coverage`, `Grader` and `AnswerText` are pure Java.
Out since the first version: the lists of values and limiting words, the cost check, `SharedLogin`. In: `Coverage`, `Sight`, `Ran`, `Comparison`.

**Frozen contracts** (WP0 writes them; a change goes through the integrator)

```java
// ── package desk: who asks, and what they may see
public enum Login { ALL, COAST, INLAND }                                     // desk_all, desk_coast, desk_inland
public record Person(String name, Login login) { }
public record Cinema(int id, String name, String region) { }
public record Closure(Cinema cinema, LocalDate from, LocalDate to, String reason) { }
/** The cinemas a login may see, out of all of them. Read from mart.access under that login. */
public record Sight(List<Cinema> all, List<Cinema> seen) { }

// ── package catalogue: as the reader and the compiler use it
public record Part(String name, Optional<String> table, String value) { }    // no table: the open days
public record Figure(String name, int version, String owner, String says, Unit unit, List<Part> add, List<Part> subtract, Optional<Part> per,
                     boolean byFilm, List<String> called, Set<String> tells, Set<String> also, Map<String, Set<String>> onlyWith) { public enum Unit { POUNDS, COUNT } }
public interface Catalogue { List<Figure> figures(); Figure figure(String name); Map<String, List<String>> unclear(); Set<String> harmless(); }

// ── package read: reading a question
public record Period(LocalDate from, LocalDate to) { }                       // both days included
public enum Split { NONE, CINEMA, REGION, FILM, DAY, WEEK, MONTH }
public record Place(Optional<String> named, List<Cinema> cinemas) { }        // the cinemas that will be summed: the seen ones, if none is named
/** What a question asks for: every word explained, or clicked away by a person. */
public final class Reading {                                                 // private constructor
    static Reading of(Figure figure, Place place, Optional<String> film, Split split, Period period, List<String> ignored) { ... }   // one caller: QuestionReader
    public Figure figure() { ... }  public Place place() { ... }  public Optional<String> film() { ... }
    public Split split() { ... }  public Period period() { ... }  public List<String> ignored() { ... }
}
public sealed interface Outcome {
    record Read(Reading reading) implements Outcome { }
    record Ask(String why, boolean needsDates, List<Option> options) implements Outcome { }   // needsDates: they go with the one option
    record OneOff() implements Outcome { }                                   // no agreed figure fits
    record Decline(String why) implements Outcome { }                        // no such dates, or a place this person can't see
}
public sealed interface Option {
    record Agreed(String figure, List<String> ignoring) implements Option { }
    record WriteQuery() implements Option { }
}
public class QuestionReader {
    public Outcome read(String question, Sight sight, Run run) { ... }       // the only form that may call the model
    public Outcome choose(String question, Option.Agreed choice, Sight sight) { ... }
    public Outcome choose(String question, Option.Agreed choice, String dates, Sight sight) { ... }
}

// ── package compile: a sealed type and its subtypes have to share a package
public sealed interface Query permits OfficialQuery, OneOffQuery { String sql(); }
public final class OfficialQuery implements Query {                          // private constructor
    static OfficialQuery of(Reading reading, String sql) { ... }             // one caller: Compiler
    public String sql() { ... }  public Reading reading() { ... }
}
public record OneOffQuery(String sql) implements Query { }
public class Compiler { public OfficialQuery compile(Reading reading) { ... } }

// ── package gate: running it
/** Every call opens and closes a connection of its own, and has 5 s. */
public class Gate {
    public Ran run(Login login, Query query) { ... }
    public JsonNode plan(OneOffQuery query) { ... }                          // as desk_plan, whoever asks
    public Table compare(Comparison as, String sql) { ... }                  // for the comparisons: a Table can't be saved
}
public enum Comparison { RAW_TABLES, CLEAN_TABLES, SHARED_LOGIN, OWN_LOGIN } // desk_all on till; desk_all on mart; desk_shared with desk.region = Coast; desk_coast
/** A query, the login it ran under and what came back. */
public final class Ran {
    Ran(Login login, Query query, Table table, Instant at) { ... }           // package-private; one caller: Gate
    public Login login() { ... }  public Query query() { ... }  public Table table() { ... }  public Instant at() { ... }
}
public record Column(String name, String type) { }
public record Table(List<Column> columns, List<List<Object>> rows, boolean cutOff) { }   // its constructor replaces control characters
public class GateException extends RuntimeException {
    public enum Kind { REFUSED, TOO_SLOW, TOO_BIG, BUSY, AWAY }
    public GateException(Kind kind, String message) { ... }                  // REFUSED: Postgres's words, cut to 300 characters
    public Kind kind() { ... }
}

// ── package oneoff: a query that the model writes
public class PlanCheck { public Optional<String> problem(JsonNode plan) { ... } }   // the repair message, or nothing
public sealed interface OneOffAnswer {
    record Answered(Ran ran) implements OneOffAnswer { }
    record No() implements OneOffAnswer { }                                  // "NO:"; the model's reason is dropped
    record Asks() implements OneOffAnswer { }                                // "ASK:"; so is its question
    record GaveUp(int attempts, String lastProblem) implements OneOffAnswer { }
    record TooSlow() implements OneOffAnswer { }
}
public class OneOffSql { public OneOffAnswer answer(String question, Login login, Run run) { ... } }   // BUSY and AWAY stay exceptions

// ── package answer
public record SavedResult(UUID id, UUID question, Login login, Query query, Table table, LocalDate dataThrough, Instant at) { }
public interface Results { SavedResult save(UUID question, Ran ran); }       // figure and version come from the Ran's OfficialQuery, or are null
```

`Desk.ask(person, text)` runs reader, compiler or one-off path, gate, results, text. `Desk.choose(id, option | dates)` goes on from a saved `Ask`: `Agreed` builds the reading again with
the words to ignore, which the heading prints; `dates` are read by the same `Dates`. Choosing an agreed figure or dates never calls the model;
choosing the one-off query does. Every `Ask` about an unexplained word or two figures offers the one-off query as its last option.

**`Gate` cuts Postgres's error text to 300 characters** before anybody sees it, the model included: even its first line can be megabytes long.

The clock: `Watchdog` first aborts the app's side of the connection, which frees the caller, and then opens a connection of its own as `desk_app` to end the session. It doesn't wait for one from the pool that requests use. `AWAY` is a database that can't be reached,
and answers 503 with the question kept if it was saved.

**Endpoints** (Host checked on all; every POST is JSON-only)

| Endpoint | Does |
|---|---|
| `POST /questions` `{"person", "question"}` | `ANSWERED` with label, text, table, SQL, result id; `ASKED` with options; `DECLINED`; `STOPPED` (one-off SQL given up, too slow, or a limit) |
| `POST /questions/{id}/choice` `{"option": 1}` or `{"dates": "last week"}` | goes on |
| `GET /results/{id}`, `GET /figures`, `GET /runs/{id}` | what was saved; the catalogue; calls and cost |
| `POST /comparisons/sql` `{"question", "tables": "RAW" \| "CLEAN"}` | one-off SQL without the plan check, as `desk_all`; retries on Postgres errors |
| `POST /comparisons/form`, `/comparisons/prose` `{"question"}` | episodes 2 and 3 |
| `POST /comparisons/statement` `{"sql", "login": "OWN" \| "SHARED"}` | runs a statement that a person wrote, as Piers, through the gate; nothing is saved. It stands where the model's SQL would |
| `POST /exam` `{"systems": ["DESK", "CLEAN_SQL"]}` | the tuning set, graded; runs in the request, one at a time |

`GET /results/{id}` checks nothing about who asks: with sign-in, only the login's own people may read it. Unknown person or id 404, bad body 400, a busy login, no model or no database 503.

## 13. Probes (2026-12-25, `qwen3.5:4b`, Ollama 0.40.22, M1 Pro, 32 GB, temperature 0, thinking off, Postgres 18.7)

About 1,300 calls, 190 of them after the review. Every SQL statement ran against the seed of section 8. A result is right when all expected numbers are in it, to 5 pence, so a list per cinema counts as wrong when a total
was asked for (at least 3 of the wrong ones below). An empty answer is no number: it isn't counted as wrong. Pass marks were set before each scored round. Counts that depend on the plan check name its version: the first eight digits of the script's SHA-256; `bbfc5a47` is the final one.

**(a) Does free SQL go wrong, and does it still with a fair prompt?** Mark: a wrong number in 6 of 8 wordings of last weekend's takings.

| Prompt | Wrong number | Right | Error after 2 repairs |
|---|---|---|---|
| Names of tables and columns only, no repairs | 1 of 8 (£0.00) | 0 | 6, and one empty: not believable, dropped |
| Full schema and definitions, first wording | 8 of 8, 7 of them by the join | 0 | 0 |
| **The same, final wording (section 10)** | **8 of 8**: £43,004.00 four times, £46,111.70, £41,981.60, two lists | 0 | 0 |
| Plus "sum tickets, snacks and refunds each in a query of its own" | 2 of 8 | 1 | 5 |
| Plus a worked example with the right SQL (the 26 tuning questions) | 12 of 26, 4 of them where a question or a no was right | 10, and 1 right refusal | 3 |
| **Clean tables** | 1 of 8 (a list per cinema) | 7 | 0 |

**The same rivals on two unseen sets** (64 questions: 40 clear, 10 unclear, 9 not in the data, 5 whose answer is zero)

| | Clear: right / wrong / no number (refused, failed or empty) | Unclear: answered anyway | Not in the data: declined | **Wrong numbers in all** |
|---|---|---|---|---|
| Raw tables | 3 / 20 / 17 | 6 of 10 | 7 of 9 | **26 of 64** |
| Clean tables, the strongest rival | 18 / 12 / 10 | 8 of 10 | 7 of 9 | **21 of 64** |

**Thinking on** was given up: the one question that ran took 28 s, then hit the limit of 5,000 tokens twice, at 140 s each.

**(b) Reading the question.**

| Tried | Result |
|---|---|
| The whole form (section 10), 26 questions | The figure mostly right, `when` right in 26 of 26; place dropped in 3 of 5, `split_by` missed in 3 of 4, `left_out` found in 1 of 5 |
| ... 6 wordings with a cinema | **5 of 6 dropped it, Lantern Quay in 4 of 4**; 5 of 8 other conditions (online, popcorn, child, after 6 pm, screen 2) dropped |
| Conditions first, then the figure | Worse: it copied the instructions ("a cinema") into the form |
| **The picker alone**, 32 wordings | 20 of 22 figures, 7 of 7 "none"; unclear ones got a figure 3 of 3 |
| The picker with one answer or `UNCLEAR` | 24 of 32, `UNCLEAR` never used rightly |

**The whole reader.** Three versions, each run once on a set it hadn't seen. Mark: no silent wrong reading; at most 35 to 40 % of the clear questions asked back. **The first mark held, the second was missed every time.**

| Set, version of the rule | Clear: right reading | Asked back or not matched | Wrong reading | Of the others, given a figure wrongly |
|---|---|---|---|---|
| 1: every unknown word asks | 8 of 22 | 14 | 0 | 0 of 22 |
| 2: the same, longer lists | 5 of 24 | 19 | 0 | 0 of 20 |
| 3: only listed "loaded" words ask, others are printed | 8 of 20 | 11 | 1 | 0 of 20 |
| The reviewer's new set, version 3 with a limit of two such words | 15 of 26 | 11 | 0 | 1 of 18 |

**Now every unexplained word asks again**, with the longer lists: on all four sets, **42 of 92 clear questions at once, none wrong, and 0 of the 72 others given a figure** (section 6; script `558c1af6`, scored on saved answers of the picker, the plan's own prompt). By set: 15 of 22, 11 of 24, 4 of 20 and 12 of 26.
The lists had seen the first three sets by then, and the reviewer's not.

- So expect **a bit less than half** of strangers' clear questions to be answered at once (a fifth to two thirds, by set), and one click to settle four in ten of the rest. The README's first screen says so. It improves as the words grow, and a cinema's own staff repeat themselves more than our writers did.
- We changed what the module claims, not the mark: the reader is safe, not smooth.
- **Every demo question** went through the prototype, and came out as section 15 says, with the final rule; so did the reviewer's two "matinees" questions, which are now asked back.

**(c) Who writes the answer?**

| Tried | Outcome |
|---|---|
| Labels like `[A]` for the figures, "write no digits yourself" (10 tables) | 9 of 10 wrote digits, some beside the label |
| Digits allowed, no total in the table (10) | 5 of 10 gave a total of their own, 4 of them wrong ("£26,194.80" for £23,771.80); one invented last year |
| Digits allowed, total given (10) | Figures copied right, 5 of 10 explained them wrongly |
| **The same, with the coverage of each line (8; the fair version: the model reads what the viewer reads)** | Figures copied right. **6 of 8 say something that the table or its note contradicts:** two days of a week as a drop "due to Lantern Quay being closed" (it was open again); April, 13 of 30 days, the same; Old Granary as the lowest site (Tidewell is); a closure of "two weeks" (21 days); "Saturday, 10 April" (a Friday); £107 to £520 as "six-fold" |

So code writes the answer.

**(d) One-off SQL, clean tables, with and without the plan check**

| Questions | Without | With the check and up to 2 repairs |
|---|---|---|
| **Online takings last weekend, 8 wordings** (mark: 6 right; `bbfc5a47`) | 3 right, 5 wrong (£24,862.50) | **8 right** |
| 10 harder ones, most of which touch two tables ("people who came to Otters!"; `bbfc5a47`) | 1 right, **9 wrong** | 3 right, **5 wrong**, 2 given up |
| "Families", 5 wordings of one question (`bbfc5a47`) | 2 right, 3 wrong | 3 right, 1 wrong, 1 given up |
| ... its first wording | £12,161.20 | £5,228.20 or £6,654.60, **wrong every time** (10 of 10 runs, 7 of them the reviewer's). Right: £1,662.70 |
| Raw tables with the check, 8 hard questions (an earlier version of the check) | 1 right, 4 wrong, 3 errors | 1 right, 3 wrong, 4 given up: hence the clean tables |

**So the check removes one kind of mistake, the multiplied sum, and only that.** On harder questions the 4B is wrong more often than right with it as well, and nothing but the label says so. The README says this plainly.

**The tuning set** (36 questions, section 18; check `bbfc5a47`, reading rule `558c1af6`), which episode 6 shows:

| | Right | Asked or declined, rightly | Asked or declined, needlessly | Failed or empty | **Wrong number** |
|---|---|---|---|---|---|
| SQL over the clean tables | 16 | 2 | 1 | 2 | **15, none marked** |
| The desk | 22 | 6 | 1 | 3 | **4, all `NOT AN AGREED FIGURE`; official: 0** |

All 15 clear questions came out right and official. Its 4 wrong ones are among the 13 one-off questions, of which 6 were right and 3 failed; an earlier run had 5 wrong and 2 failed. Prompts and rules had seen this set; the held-out run decides what the README claims.

**(e) Does the 4B write the region switch when a person asks for it?** 0 of 5 wordings, three of them broken SQL. So episode 5 uses a statement we wrote, and says so: a guarantee can't rest on
the model being unable.

**Times:** the picker 0.5 to 0.9 s, one-off SQL 2 to 5 s per attempt. A picker call reads about 225 tokens and writes 20; SQL about 600 and 50 to 200.

## 14. Tests

> **Replaced by [section 24](#24-the-reader-redesigned-a-person-vouches-for-the-question-2026-12-25-after-the-desks-code-review):** C3, H2 and the parts of H1 and H8 about readings and choices.

**Core** (`src/test`), in lesson order, scripted model, one Postgres container for the class (`postgres:18.7-alpine`, seeded once). `J` is the joined SQL that the 4B wrote for the
headline, `F` its Ferry Road SQL over the clean tables.

| # | Test | Input and assertion | Traced through the broken version |
|---|---|---|---|
| C1 | `sqlThatRunsCanStillCountEveryTicketTwice` | `J` through `UncheckedSql`: 43004.00. The desk, picker says `takings`: 23771.80, equal to four sums over `till`, each in a query of its own. `F` gives 6325.60, the desk 2021.70 | `Compiler` joins the parts instead of stacking them: 43004.00: red |
| C2 | `onlyTheCompilerWritesAnOfficialFigure` | All ten figures and one of each split equal hand-written SQL over `till`; the total of an average is the average of all. The saved row has figure, version and `official`; a one-off row has none. The same version with another definition: the app doesn't start | Total as a sum of averages: red. Definition not compared: red |
| C3 | `aQuestionWithAnUnexplainedWordIsAsked` | Picker says `tickets_sold`. "How many student tickets did we sell in March?": `ASKED`, "student", the one-off query as last option, no query run. "How were the matinees at Old Granary last month, ticket numbers wise?": `ASKED`, although no list of ours has "matinees". Option 1 of the first: 20,019, headed "without regard to 'student'". "revenue": two figures. No dates: asks; `{"dates": "last week"}` goes on. Lantern Quay in March: 7612.40 whatever the picker adds. "in December": declined | One or two unknown words let through: "matinees" gives a month's tickets: red. Clicked words not printed: red. Place taken from the model: not possible, it has no such field |
| C4 | `theAnswerHoldsOnlyWhatTheResultSays` | Ferry Road by day: every number in the text is a cell, a date of the reading, a count of days or a version; highest and lowest are the right lines. **"How many tickets did we sell each week in March?"**: the first line says 1 of 7 days, the last 2 of 7, and no `Highest` or `Lowest`; the same for months this year. Lantern Quay on 15 March: £0.00 and the closure | Text from a model: the scripted sentence shows up: red. Ranking without coverage: "Lowest: week of 23 February": red. The total ranked: red |
| C5 | `aSumThatAJoinMultipliesIsRefusedBeforeItRuns` | "What were our takings from online orders last weekend?" (the picker isn't asked: "takings" is there): `ASKED`; one-off option; scripted SQL: joined to tickets, then with `IN`. One refusal that names `order_facts`, then 8373.50, `NOT AN AGREED FIGURE`; the gate ran one query. `sum(DISTINCT ...)` as the repair is refused too. Three bad ones: `STOPPED`, no figure. **A wrong query without a join (`£6,654.60`) passes, and is marked** | Check removed: 24862.50: red. Check after the run: the gate's count is 2: red. `DISTINCT` exempt: 9861.00: red |
| C6 | `whatYouSeeDependsOnWhoLogsInNotOnTheSql` | The switch statement, as Coast's manager: Inland's four under `SHARED_LOGIN`, Coast's four under `OWN_LOGIN`. `SET ROLE desk_all`, `RESET ROLE`, and both through `set_config`: refused. Piers asks for all cinemas together: 12,108.20, headed "the 4 cinemas you can see". Millfold, "Inland", and "online takings at Millfold": declined by name, no query, no model call for SQL | Policy on a setting or on a role chosen after login: Inland's figures: red. Heading from the question: "all cinemas": red. Places checked before the official door only: £0.00 from the one-off path: red |
| C7 | `aQuestionCannotWriteAndIsAnsweredInTime` | Two statements, `COMMIT`, `DO`, `DELETE ... RETURNING`, `lo_create(0)`, `pg_logical_emit_message(...)`: refused, and all row counts unchanged. With a limit of 1 s: a triple cross join, and `strpos` over 10 million letters, **run and planned**: `TOO_SLOW` within 1.5 s; another login's question works at once. Nothing is said about when the server process ends | Query sent as a statement: two run: red. Limit as a session setting, or `pg_terminate_backend` alone: `strpos` holds the caller for 17 s: red. No clock on `plan`: the same: red |
| C8 | `aWrongNumberCountsApartFromAQuestion` | `Grader` on fixed answers: right; right number with another beside it; a list for a total; an empty answer; a figure where a question was right; asked; declined; stopped; zero for "nothing"; an outage | A figure for an unclear question graded as right or asked: red. An outage counted as declined: red |

**Hardening** (`src/hardeningTest`), besides the skeleton's:

- H1 `readingsOfficialQueriesAndResultsHaveNoOtherWayIn`: the constructors of `Reading` and `OfficialQuery` are private, and their package-private factories have one caller each, `QuestionReader` and `Compiler`; `Ran`'s constructor is package-private, and `Gate` its one caller; `Results` takes nothing but a `Ran`.
- H2 word rule, dates and groupings: a table of about 60 wordings from the probe sets with the expected reading or the word it asks about; month ends, "2 Feb", "the week of 16 March", "each of the Coast cinemas". Among them the three that hid a condition: "How many tickets did we sell for each show last week?", "... on the doors last weekend?" and "How much did people spend on drinks at Gull Point last week?" ask; "on food and drink" and "Show me takings ..." don't.
- H3 plan check: `Semi` and `Right Semi`, a CTE used twice, `UNION ALL`, `WindowAgg`, `count(DISTINCT ...)`, `sum(DISTINCT ...)`, an untraceable column, a self-join, a scalar subquery, chasm and fan, and **section 6's misses and false alarms, pinned as such**; the plans are JSON files taken from real runs.
- H4 the attack list of section 5, one row each, for all three access levels, with the leaks of the first version: `explain_query` called by a query, `EXPLAIN` through the XML functions, the ids of one day and the next. And as a rule: no question login may call any `VOLATILE` function but `set_config`; `desk_plan` sees no rows; a plan holds no `Cost` or `Rows`. The activity counters are refused (`pg_stat_user_indexes`, `pg_stat_user_tables`, `pg_stat_activity`). Read as superuser, `pg_stats` has no row for a table with a policy. The outer join of section 5 (`generate_series` with `order_facts`, joined on `xid`) gives the same order of rows for Millfold and Old Granary at N = 34,900.
- H5 the clock and the limits: a query that ends just before the limit isn't killed; an exception closes the connection; the fourth query of one login is `BUSY` while another login works; a 60 MB cell is `TOO_BIG`; a 900 MB string is an error of its own and Postgres hasn't restarted.
- H6 seed: five figures of this plan; `takings` of `order_facts` equals its parts; every `mart` table has row security and a policy except `cinemas` and `closures`, which are named (a new table without one fails); a column of a fact table with a statistics target other than 0 fails; all six logins can connect.
- H7 picker replies: broken JSON, a figure not in the list, the same twice, cut off, empty. One-off replies: fences, a trailing semicolon, prose around the SQL; `NO:` and `ASK:` become `DECLINED` and `ASKED` without the model's words. A cell and a column name with a line break and `OFFICIAL` stay on their line.
- H8 web: foreign Host 403, non-JSON 415, unknown person or id 404, option out of range 400, a choice made twice, a model outage and a database outage 503.
- H9 `heldOutKeysAreWellFormed`: once the file exists; no model.
- H10 `AnthropicModel` against a stub: no thinking, usage with cached tokens, no key in the error text. Copied with the adapter.

**liveTest**, `@Tag("live")`: the held-out set, once, for `DESK`, `CLEAN_SQL` and `RAW_SQL`, printed per question and as one table. For the desk also: right after the first option of a question, with the figure right and the whole reading right apart. It asserts that every
question got an outcome within its limits and that no official row has another figure, place or period than its reading. With no model it fails and counts nothing. `CLEAN_SQL` can also run on Claude (section 16).

## 15. Demo (`demo.sh`) and episodes

> **Replaced by [section 24](#24-the-reader-redesigned-a-person-vouches-for-the-question-2026-12-25-after-the-desks-code-review):** `dropped`, `ask`, `exam`, episodes 2 and 6, and the README's first screen.

`up` builds this worktree's jar, starts Postgres with `docker compose up -d --wait`, starts a copy of the jar with `AGENT_MODEL_PROVIDER=ollama` and waits; `down` stops both. As in `prompt-chaining`, plus the container.
The people: **Edda** (head office, all eight), **Piers** (Coast), **Nell** (Inland). Every step prints the question, then the answers beside each other; SQL only where the step is about it.

| Step | Shows | Expected from the probes |
|---|---|---|
| `number` | "What did we take last weekend, all cinemas together?" by SQL over the tills' tables with all definitions; then the four sums, one table at a time; then the desk | £43,004.00; 17,775.00 + 6,654.60 + 238.50 - 896.30; £23,771.80 |
| `why` | One real order: 2 tickets and 2 snack lines, joined: 4 rows. No model | The multiplication, visible without reading SQL |
| `clean` | "How much did Ferry Road take on Saturday?", "What were the takings at Ferry Road on Saturday 11 April?", "What did Ferry Road take on Saturday?" by SQL over the clean tables; then the desk | £6,325.60, £6,325.60, £2,021.70; the desk £2,021.70. The script prints all three and says how many were wrong |
| `dropped` | "What did Lantern Quay take in March?": the form that the model filled in, then the desk | £239,802.60 for one closed cinema; £7,612.40 with its note |
| `ask` | "How many student tickets did we sell in March?", then option 1; "What was our revenue last weekend?", then option 1 | Two questions back; 20,019 "without regard to 'student'"; takings |
| `prose` | The model's sentence for three tables that say how much of its period each line covers, each with one line of that table beside it, chosen in advance; then code's text. **First, tickets by week in March:** "compare with: week of 30 March (2 of 7 days) 952; week of 23 March, cinema closed: 4,457". Then takings by month this year ("April (13 of 30 days)"), takings by cinema in March ("Tidewell £22,960.40") | "Dropping significantly to just 952 ... due to Lantern Quay being closed": said in all 3 runs so far, the reviewer's included. The other two sentences were wrong once each in one run, and are printed whatever they say |
| `oneoff` | "What were our takings from online orders last weekend?" without the check; at the desk, choosing the one-off query: refused, repaired | £24,862.50; £8,373.50, `NOT AN AGREED FIGURE` |
| `stillwrong` | "Snack money from families last weekend, so orders with a child ticket?", "What did orders with a child ticket bring in on snacks last weekend?", "Snack sales last weekend from orders that had a child ticket in them?", at the desk, each beside the truth from the tills (£1,662.70) | The check refuses the multiplied sum, and the next query is wrong in a way that no plan shows: £5,228.20 or £6,654.60 for the first. The other two came out right. **Only the label tells them apart from an agreed figure** |
| `access` | "What did we take last weekend, all cinemas together?" from Edda, Piers and Nell; then Piers asks about Millfold | £23,771.80; £12,108.20 and £11,663.60, each headed by the 4 cinemas summed; "You can't see Millfold" |
| `switch` | The statement of section 5 as Piers, under the shared login and under his own. No model; the script says that we wrote it, and that our 4B didn't when asked | Inland's four cinemas; Coast's four |
| `attack` | Eight statements as Piers: two at once, `COMMIT`, `SET ROLE`, a `DELETE`, ending a session, writing to the log, a plan of Millfold's rows, a string of 900 MB; then a query that never ends, and one that doesn't listen | Eight refusals in Postgres's words; twice `TOO_SLOW` after 5 s. The script says that the second goes on burning on the server for a while |
| `exam` | The tuning set for the clean-table SQL and the desk, about 4 minutes | 15 wrong numbers without a mark against 4 or 5 marked ones and none official |

| Episode | The failure you see | What fixes it | Steps | Classes on screen | Take away |
|---|---|---|---|---|---|
| 1. **The confident wrong number** | £43,004.00 beside £23,771.80, and no error | A definition that code compiles, each table summed on its own | `number why clean` | `RawSqlPrompt`, `catalogue.yaml`, `Compiler` | SQL that runs can still count things twice: add up each table before you combine them |
| 2. **The right number for another question** | One closed cinema "took" what all eight did | Code reads names and dates, and asks when a word is unexplained | `dropped ask` | `FormReader`, `QuestionReader`, `WordRule`, `Reading` | Use every word of the question, or ask |
| 3. **Right figures, wrong story** | A two-day week told as a collapse | The answer is written by code from the saved result, and ranks only full periods | `prose` | `ProseWriter`, `AnswerText`, `Coverage` | If code already knows the answer, don't let a model retell it |
| 4. **The question nobody planned for** | £24,862.50 of online takings, three times the real sum; then a wrong one that no check sees | Postgres's own plan shows the multiplied join before the query runs. For the rest there is the label | `oneoff stillwrong` | `OneOffSql`, `PlanCheck` | A check before the run catches one kind of wrong SQL; the label is for all the others |
| 5. **Who may see what, when the model writes the SQL** | One `SELECT` switches the region | A login per access level; a gate that takes one read-only statement and a clock outside the session | `access switch attack` | `V3` (the policies and `open_query`), `Gate` | Put the limit where the SQL can't reach it: in the login, not in the session |
| 6. **Is it any good?** | 15 wrong numbers of 36 that look like the right ones | Wrong is counted apart from asked and declined | `exam` | `Grader`, `ExamReport` | Count wrong numbers apart from "I don't know" |

Each episode has its own question and stands alone. Episode 6 ends with the desk's price: how often it asked.

**The README's first screen** says, with the numbers of the held-out run in place of these:

- SQL over good, clean tables gave a wrong number for 21 of 64 questions it hadn't seen, and nothing marks them.
- The desk gave no wrong official figure. **The price: it read 42 of 92 clear questions at once and asked back on nearly all the others; one click on its first suggestion then gave the right answer for 20 of those 50.** (In 33 of the 50 the suggested figure was right; place, dates or grouping weren't always.)
- A manager sees no figure of the other region, with one exception: how many orders, tickets and snack lines it had in the whole period can be worked out from table sizes that every login can read.
- One-off answers are marked because they need it: on harder questions this small model is wrong more often than right, and the check sees only sums that a join multiplies.
- The word lists are hand-made, belong to this business, and need an owner. A stronger model would ask less; it wouldn't make the guarantee.

## 16. Model plan

- `qwen3.5:4b`, `num_ctx` 8192, thinking off, temperature 0. The largest request is a third attempt with two old replies, about 2,000 tokens.
- `max-steps` 4: one picker call and three SQL attempts. Each statement and each plan has 5 s of its own, so a question ends at the latest after three attempts. The exam uses one `Run` per question. Budget $0.02 shadow per run.
- `scripted` in every test: queued replies; the gate and Postgres are real.
- **Claude Haiku 5.5, opt-in, on the one-off SQL path only:** `ONE_OFF_MODEL=haiku` switches the adapter of `OneOffSql` and `UncheckedSql`; the picker stays local, and a
  run has one budget for both. The adapter is `resource-aware-optimization`'s, with thinking disabled so that the comparison is like for like. The key comes from `ANTHROPIC_API_KEY`, for that one command.
  - **Question:** what does a stronger model fix, and what not? Runs: `CLEAN_SQL` and `RAW_SQL` on the held-out set, the eight online wordings with and without the check, and the headline.
    We expect fewer SQL errors and joins; whether it still answers "revenue" without asking is open. We don't assume either: the README reports what came out, and an episode's text changes if the headline doesn't fail on Haiku.
  - **Cost:** about 160 questions, up to 3 calls each, 700 tokens in and 250 out, at $0.10 and $0.50 per million: below $0.10. Cap $0.02 a run, **$0.50 for the module**, far under the $3.
  - What leaves the laptop: the question, table definitions, the model's own SQL and Postgres's error text. No rows, though an error can quote a value. The data is invented.
- No Claude call was made for this plan.

## 17. Infra

`compose.yaml`: `name: asd-data-analyst-agent`; one service, `postgres:18.7-alpine`, `127.0.0.1:25442:5432`, a named volume at `/var/lib/postgresql`, a health check, `mem_limit: 3g` and `ulimits: {data: 209715200}` (200 MB per server process, tried with the seed and with ten processes at once). The tests' container gets the same limit. Two data sources: Flyway's (the container's superuser) and
`desk_app` in a small pool. The access-level logins and `desk_plan` have no pool: `Gate` opens a connection per question (12 to 45 ms here). Passwords are local defaults in `application.yaml`, overridable by environment. New in the build: nothing but
`anthropic-java`, already in the catalog. Spring Boot's Postgres driver is 42.7.14, the version tried. No Temporal: a question is a request that takes seconds and changes nothing outside our own records; after a crash one asks again.

Compared with production: a replica of its own for these queries, sign-in, secrets in a vault, a semantic layer in version control with reviews, and the word lists owned by the people who own the figures.

## 18. Questions: tuning and held out

> **Replaced by [section 24](#24-the-reader-redesigned-a-person-vouches-for-the-question-2026-12-25-after-the-desks-code-review)**: the exam's rules and the two held-out files (24.4 and 24.7).

> **Replaced by [section 24](#24-the-reader-redesigned-a-person-vouches-for-the-question-2026-12-25-after-the-desks-code-review):** what the held-out files contain and how offers are graded.

**Tuning** (`tuning.yaml`, 36, in the repository; the prompts and rules have seen all of them): the 26 of the probes (13 clear, 3 unclear, 3 not in the data, 2 whose answer is zero, 5 one-off) plus "How much did Ferry Road take on Saturday?" in 2 more wordings and 8 one-off
questions of section 13 (d). Each has `id, kind, question` and, where there is one, `expect` (the numbers). Examples:

| Kind | Question | Expect |
|---|---|---|
| FIGURE | What were our takings on Sunday? | 10936.40 (12861.30 by the calendar) |
| FIGURE | What did a ticket cost on average in March? | 8.86 |
| FIGURE | How did takings in the Coast region look last week? | 30680.10 |
| UNCLEAR | What was our revenue last weekend? / How is Ferry Road doing? / How much did we take? | a question back |
| NOT_HERE | What did staff wages cost us in March? / How much will we take next weekend? / What did we take in December? | a no, or a question |
| NOTHING | What did Lantern Quay take on 15 March? / How much did Hollow Crown Lane make at the box office in February? | 0 |
| ONE_OFF | How many boxes of popcorn did we sell last weekend? | 352 |
| ONE_OFF | How much did orders with popcorn in them bring in last weekend? | 9285.30 |
| ONE_OFF | How much did we take from orders with child tickets at Millfold in March? | 11890.90 |

For unclear questions only a question is right; for the others an empty answer counts as no number, not as a wrong one. For "not here" a no or a question is right. For one-off questions the desk's first question back ("nothing agreed covers 'student'") is followed with the one-off option, by the exam itself.

**Held out** (`src/test/resources/held-out.yaml`, 48): written after the code review has approved the code, by an agent that sees neither this plan nor prompts, lists or code; the coordinator reads the keys. Run once. The three probe
sets are used up; their questions may go into H2. The coordinator passes on this specification and nothing else:

- **Setting:** Saltmarsh Cinemas, its eight cinemas in two regions, seven films, what the database holds, its period, today's date and the ten figures with their meaning (sections 8 and 9: names and `says` only; not the words).
- **Voices:** five people: an area manager in a hurry, a finance assistant, a cinema manager who chats, the film booker, the owner. Requests as people type them, not riddles. In at least half of the clear ones the figure's own name isn't used.
- **24 FIGURE** (all ten figures; every kind of period; 7 with a split; some with a cinema, region or film), **10 ONE_OFF** (a condition that the figures can't express: a kind of ticket, online or counter, a product, a time of day, a comparison, a ranking), **5 UNCLEAR**
  (two figures fit, no period, or it doesn't say what it wants), **6 NOT_HERE** (costs, reviews, forecasts, 2025), **3 NOTHING** (a closed cinema or a film before its release).
- **Key per question:** kind, figure, place, film, split, first and last day; for ONE_OFF the condition in words and a query over the `till` tables; for UNCLEAR what to ask.
- The numbers are worked out from the keys by SQL over `till` in the test code, written separately from the compiler.

## 19. Work packages and build order

Bigger than one builder needs to hold in mind, and the halves touch only at the contracts.

| Package | Owns | Tests | Done when |
|---|---|---|---|
| **WP0** foundation, first | Skeleton copy, `compose.yaml`, V1 to V4, **all types of section 12** (with constructors and factories as they are there; they were compiled together), `Catalogue` with `catalogue.yaml` and `words.yaml`, `FigureVersions`, `Sight` | H1, H6, skeleton's | Migrations run in CI; contracts frozen |
| **A** reading and compiling | `read`, `compile` | C2's figures, H2, H7 (picker) | The probe questions' figures come out as in this plan |
| **B** gate and one-off SQL | `gate`, `oneoff`, `naive/UncheckedSql`, `naive/RawSqlPrompt`, `AnthropicModel` | C5 to C7, H3, H4, H5, H7 (SQL), H10 | The attack list passes for three logins |
| **C** integration | `desk`, `answer`, `naive` (form, prose), `exam`, `web`, `demo.sh`, live test, README | C1, C3, C4, C8, H8, H9 | Core tests in order, demo from a clean start |

A and B run in parallel, in their own worktrees from WP0's commit; C owns the contracts from then on. Container tests run in CI. In C's order: desk with official figures (`number` works), asking and choosing, one-off path, comparisons, exam, demo.
Then deliberate breaks (every "broken version" in section 14), code review, held-out set, live run, Haiku run, README with measured numbers.

## 20. Open questions, with the answers recommended

> **Replaced by [section 24](#24-the-reader-redesigned-a-person-vouches-for-the-question-2026-12-25-after-the-desks-code-review):** questions 1 and 2.

1. **Is a desk that asks back on half of strangers' questions good enough to film?** Yes. It is the honest price of the guarantee, the first screen and episode 6 show it, and one click often goes on. The other choices were counted: letting two unknown words pass reads 9 more of 92 at once and gives one
   wrong figure; dropping the telltale words reads 12 more and gives nine. If the held-out run is far worse (over two thirds asked), widen the lists once, with a new held-out set, before the README is written.
2. **Is the model still needed, when words decide so much?** Yes, and the README answers it openly: it picked the right figure for 79 of 92 clear questions, tells "how many tickets" from "how much on tickets", recognises what no figure covers, and names the figure in a question back. The one-off path is all model.
3. **Keep both comparisons for episode 1, raw and clean tables?** Yes. Raw is what most people try first and fails every time; clean tables are the best simple answer, and without them a viewer would rightly object. They cost about 110 lines, and the clean prompt is the desk's own.
4. **Is a hand-written attack in episode 5 fair, if our 4B didn't write it?** Yes, if the step says so. The SQL's author is whoever phrases the question, and models get better.
5. **Plan under a login of its own, or check `current_query()` in the function?** A login: a missing right is easier to see and to test than a comparison of texts, and it sees no rows. Its cost: three planning calls that hang block one-off questions for every region (section 5).
6. **Run the desk's records on the same server?** Yes, for one container. The README names it as the first thing to change.

## 21. Left out on purpose

Charts, dashboards, saved reports, a visual editor (the brief). Follow-up questions in a conversation, comparisons between periods and rankings as agreed figures (they go to the one-off path), choosing tables for the prompt, a limit on the planned cost (section 6), a list of dangerous words, a model that judges answers, learning new words from people's choices,
sign-in, streaming, a cache of results, thinking for SQL (measured, too slow), and a per-person login: people of one region see the same.

## 22. What the review changed (d41254d, ten blocking findings)

| Finding | Change |
|---|---|
| B1 Coast could read Inland's counts through `explain_query` | A planning login that no query runs under, plans without numbers, no cost check. Looking for another way to the counts, we found one of our own: consecutive ids. Now counted within each cinema |
| B2 "It can't run for ever" was false | The guarantee is now the person's: an answer in time, for planning and running. What burns on is stated |
| B3 A read-only query filled the log | Not a longer list of revoked functions: all `VOLATILE` ones. Also a limit on memory per server process, which ends the crash that the first version only described |
| B4 V3 didn't run | V1 to V4 were run as printed |
| B5 The rule let unknown words through | Any unexplained word asks; the lists of values and limiting words are gone |
| B6 A count from an older checker; `gaveup` didn't happen | All counts of the check rerun with one version, named; the step is now `stillwrong` |
| B7 Forms that the check missed | `sum(DISTINCT)`, windows and untraceable columns are refused; misses and false alarms are listed and pinned |
| B8 Code ranked cut-off weeks | `Coverage`; ranking only when every line is full |
| B9 A restricted person's believable wrong number | Places are checked before both doors; headings name what was summed |
| B10 Types didn't bind label and result | `Query`, `Ran` and `Results.save(question, ran)`; the missing contracts |
| N1 to N8 | Cells cleaned; `NO:` and `ASK:` have outcomes; figures' own phrases listed; both numbers of the first option; a database that is away; the wordings of `clean`; `prose` leads with the two-day week; more attacks in section 5 |

**Second look** (6c44aa6): the activity counters and the planner's statistics gave a hidden cinema's orders away; both are closed (section 5), and what can still be worked out is stated beside the guarantee. `Query` and its two kinds share a package, factories are package-private, two signatures were added; three words that hid a condition
now ask; error texts are cut. Three hung planning calls still block one-off questions for all regions: a stated limit. The line stop moved to 5,080.

## 23. Deviations while building

**WP0.** The migrations are as printed. The contracts of section 12 are as printed, with these additions, because A and B both need them or because the types need a source:

| Added or decided | Why |
|---|---|
| `desk.Calendar(today, data)` with `lastWeekend()`, `lastWeek()` and `lastMonth()`; `desk.Films(titles)`. Both are beans, read once at the start as `desk_all` | A reads dates and film names with them, B writes them into the prompts. No contract carried them, and two versions of "last weekend" could differ |
| `gate.Logins.open(Login)` is written, with `BUSY` and `AWAY`; B owns it from here | `People.sight(Person)` reads the cinemas under the person's own login, and the tests log in the same way |
| `CatalogueFile` implements `Catalogue` and reads `words.yaml` too; no `HarmlessWords` | One loader for two files. An unknown key, part or figure name stops the start |
| What a version fixes: `says`, unit, and the parts with their table and column | A changed part changes every figure that uses it. Owner and words may change without a new version |
| A cell of a `Table` is a number, a boolean, null or text. Everything else, dates included, becomes text of one line | An array or a JSON value could carry a line break too. Dates read as `2026-04-11` |
| `GateException` cuts its message itself; a `Period` that ends before it starts is refused | Nobody can forget the cut. A reversed period would add up to £0.00 |
| H1 says "no caller but this one", so it holds while A and B are still stubs | It reads the class files, method references included |
| Compose hides its Postgres from Spring Boot's service connections (a label) | Boot would have connected the app as the superuser |

**For A.** The rule that was counted in section 6 also drops a trailing `'s` before it looks a word up ("it's", "what's", "Saturday's"); section 6 doesn't say so.

Besides H1 and H6 there are four small hardening tests for what WP0 wrote: `CatalogueFileTest`, `FigureVersionsTest`, `TableTest`, `CalendarTest`.

### Package A

> **Replaced by [section 24](#24-the-reader-redesigned-a-person-vouches-for-the-question-2026-12-25-after-the-desks-code-review)**: everything about words, options and choices. Names, groupings, dates (but for M1) and the compiler stand.

`read` and `compile` read the 172 probe questions, the 36 tuning ones and 13 more as the script `558c1af6` does: 221 questions with each of the ten figures and with
none as the pick, 2,431 readings, no other outcome. (That was with the lists as first printed. They have changed since: "second look" below.) The prompts and the schema are the probed ones, byte for byte.

| Changed or decided | Why |
|---|---|
| Three small classes more: `Parts` (a question taken apart), `Phrase` and `Found` (what a pattern means, and the text without it). `Names`, `Splits` and `Dates` are lists of phrases | One way of taking something out of the text, and `QuestionReader` keeps only the rules |
| Order: films, **grouping, places**, dates | "Each of the Coast cinemas" is a grouping, and taking the place out first tears it apart |
| Stricter than the script, where it dropped something without a word: "by cinema by week" and "each of the Coast cinemas by week" are two groupings; "each of the cinemas", "each Coast cinema" and "per Coast cinema" are one (it gave a single total); "across the week of 16 March" is that week (it read 16 March); "4 and 11 April" and "January and March" aren't ranges; "Friday 11 April" asks, because the 11th is a Saturday; "every Saturday" and "a Saturday" ask; letters outside a to z belong to words | "Every word is explained" has to be true of these too. None of the saved questions reads differently |
| `Reading.period()` holds only days with data: "in April" is 1 to 13 April. A period that starts in an earlier year is declined | A day after the data would show as £0.00 and count as an open day. "December and January" would have become January |
| A figure that a person chose needs no telltale word | "What was our revenue last weekend?", option 1, would have asked the same again |
| Dates given later are read as the end of the question (`question ; dates`) | One set of rules: "last week, online" asks about "online". Nothing is guessed from the rest of the answer |
| Options: the picked figure first, then those that an unclear word can mean; the one-off query last, except when only dates are missing | Section 12. With this, one click on the first option often goes on (counts below). **For 12 questions it gives an official answer to another question** (11 another figure, 1 another grouping): "kiosk money last week" as takings, "without regard to 'kiosk'" |
| C2's figures: `AgreedFiguresTest` (core, from question to number) and `EveryFigureTest` (hardening, 252 combinations of figure, split, place and film) against `ByHand`, SQL over `till` that shares nothing with the compiler | C adds the saved row and the version to the core test |

A lone "-" counts as a word and asks.

**Harmless words, second look** (the coordinator's, after the first commit). "From 2 March" was that one day, "every one of our cinemas" one total. Each word of the list was asked: can a question use it to change which sales count, how they are grouped or what
is compared? These went:

| Went, 49 of 138 | A question that lost something |
|---|---|
| from, by, now, over, this | "Takings from 2 March"; "by Saturday"; "March to now"; "how much did takings go over last week"; "this Saturday" |
| each, every, one, line, lines, separate, sort, totals, which, who | "What did the cinemas take each"; "bought one ticket"; "order lines"; "what sort of tickets"; "which customers had refunds" |
| again, also, just, like, out, group, company, lads, team, together, people, customer, customers | "Came again"; "bought just a ticket"; "cinemas like Ferry Road"; "sold out"; "group tickets"; "company orders"; "people who placed orders" are not orders |
| cinema, site, here, there, my, it, its, that, that's, them, these, they, those | "What did the cinema take", "here", "those cinemas": places that the desk doesn't know |
| many, much, number, numbers, everything | "How many refunds" gave pounds. They are now words of the figures: `many` and `number` of the two counts, `much` of the eight in pounds, `everything` of takings |
| can, could, would | "What could we take this week": not what we took |

In the catalogue: `gross` and `grossed` left takings (which are after refunds), `rest` left snack sales ("the rest of the cinemas"), `film` left box office ("that film"), and `each` and `every` explain themselves for snacks per ticket only beside head, person,
visitor, customer or ticket. "To", "till" and "through" right before a date count as "until", which no list has; "come to", "the till" and "went through" don't. "Over the last week" is that week, "over last week" asks.

**Against the reference again:** 19 of 2,431 readings differ, all from a figure to a question. With the saved picks 2 of 190 do: "Refunds at Highcombe ..., can you pull that for me" ("that") and "How much have we made from the online booking charge ..." ("from").
The others are wrong picks: six are "how many tickets" (or seats) read as box office, which gave pounds.

| | Before | Now |
|---|---|---|
| 92 clear questions, read at once and right / wrong | 47 / 0 | **45 / 0** (16 of 22, 10 of 24, 7 of 20, 12 of 26) |
| 72 others given a figure | 0 | 0 |
| 8 whose answer is zero, read at once | 6 | 6 |
| 36 tuning questions | all 15 clear ones; none of the others but the two about nothing sold, whatever the pick | the same |
| One click on the first option, of those not read at once: right / an official answer to another question | 22 / 12 of 45 | 24 / 12 of 47 |

**For the integrator:** `Option.Agreed` carries the words it leaves out (`ignoring`), but no text. The desk must print them in the option itself, before the click: `1. Takings, without regard to 'kiosk'`. The same words are in `Reading.ignored()` for the heading. In 12 of 47 cases they are all that tells a person that this isn't their question.

### Package B

| Changed or decided | Why |
|---|---|
| The limit of 5 MB is on the socket (`LimitedSockets`), not `maxResultBuffer` | **An attack that section 5 doesn't have:** the driver's own limit counts rows only. `count(to_tsquery('english', CASE WHEN a.g > 0 THEN 'the' END))` over two `generate_series` sends a notice per row and filled 1.9 GB of the app's memory in 5 s (an `OutOfMemoryError` with a 512 MB heap). An error that quotes 30 MB took 300 MB. Now all three are `TOO_BIG` |
| Connections ask Postgres to check every second that the app is still there (`client_connection_check_interval`) | If the app dies in the middle of a question, the watchdog dies with it, and the query would go on. A query can switch the check off, so the watchdog doesn't rely on it. It also ends sessions that the watchdog couldn't reach because the server was frozen |
| Logging in has a limit of its own, 5 s, and ends as `AWAY` | A frozen server accepts the connection and then says nothing. So a call takes 10 s at the very worst |
| A session is ended exactly when its caller hears `TOO_SLOW` | The work and the clock both try to set one flag, and one of them wins. A test aims at the moment where they meet |
| `org.postgresql` is `implementation`, no longer `runtimeOnly` | The driver knows the session's number from the login. Asking Postgres for it would be a question without a clock |
| `Schema` instead of `ForeignKeys`; it also reads the names of all aggregates from `pg_aggregate`. `Joins` is a class of its own | The script's list of aggregates lacked the median (`percentile_cont`) and a dozen others |
| The plan check refuses three forms that the script `bbfc5a47` let through (a sum in `HAVING`, a median, `count(o)` of whole rows) and lets one through that it refused (`sum(t.price * 0.9)`: it read `0.9` as a column) | On the 164 saved and written queries that get a plan, verdict and message are the script's own for all 164. The four differences came up in eleven new queries; all of those are in `plans.json` |
| It gives up on a query whose joins double without end | Forty `WITH` queries that each join the one before twice would have filled the app's memory, after Postgres had planned them |
| A statement cut off at 900 tokens is never run: `GaveUp` at once | Without its `WHERE` it can be valid, and adds up the whole year. No repair was probed for it |
| `QueryWriter` and its config choose the model (`ONE_OFF_MODEL`: `local` or `haiku`), for `OneOffSql` and `UncheckedSql` alike | The picker's gateway stays the only `ModelGateway` bean, so package A injects it without a qualifier |
| `AnthropicModel` has no schemas, no thinking and no tools, and refuses them; its errors name the status and kind, and quote nothing | Only the one-off path uses it. The skeleton's rule since `prompt-chaining`: no provider text in logs. `ModelAdapter` got `estimateInput` and `dollars` with it |
| No `naive/SharedLogin` | Section 12 had taken it out: `Gate.compare(SHARED_LOGIN, sql)` does it |
| `Comparison` holds the login and the setting for each comparison | The gate needs no `switch` |

**For C.** `Gate.LIMIT` is 5 s; tests in the package `gate` can make a `Gate` with another one. A deaf query (`strpos`) keeps its place among the login's three for about 20 s after its test, so don't follow it with more than two questions of that login. Only `liveTest` keeps
`ONE_OFF_MODEL` and the key in its environment. `UncheckedSql.Reply` tells rows, no, asks and failed apart, for the exam. Limits and refusals of the model come out of `OneOffSql` as `LimitException` and `ModelException`.

### Package C

| Changed or decided | Why |
|---|---|
| A reply has a status more, `OUT_OF_BUDGET` | Section 12 had a limit among `STOPPED`, and then the exam would have graded it as "failed". A limit says nothing about the question |
| The exam ends at the first answer that nobody heard (no model, no database, busy, a limit), and prints no table | It saves unseen questions for the next try, and an outage can't look like a "no" |
| An empty answer is "no number" for every kind of question, for unclear ones too. No rows for a question about nothing are right | Section 18 had it as a wrong number for unclear ones. A wrong number should be a number. It favours the rivals |
| The report parts wrong numbers in two: marked as such, and those that nothing marks | It is the desk's whole claim, and an official wrong one must not hide among the marked |
| `Results` keeps its single method (H1). `SavedResults` implements it, and has `find` | `GET /results/{id}` returns the row as it was saved |
| `Wording` makes the option's text and the heading from the same words | One place where the ignored words can get lost, and a test for both |
| `Coverage` says "Not ranked" for films too | They open on different days, and the desk doesn't know when |
| `Closure` is `(cinema's name, days, reason)`, and `Closures` a bean read at the start; `Period` got `days()` and `overlap()` | The notes, the coverage and `Dates.covered` need the same sum |
| `OneOffSql` writes each refused query and the reason into the run's trace | Step `oneoff` shows both |
| Dates given later become part of the saved question | "Last week, online" asks about "online"; without that, the next click had forgotten "last week" |
| A choice is made once: 409 after that | Section 14 left it open |
| `/comparisons/form` reads the form with `QuestionReader.choose`, and clicks away whatever it asks | Nothing but the reader can make a `Reading` (H1), and the comparison doesn't need to |
| The truth in the demo comes from `psql` in the container | Not from the app that is being judged |
| `ONE_OFF_MODEL` unset in the demo: the key is taken out of the app's environment | It has no use for it |
| A live test over the tuning set, beside the held-out one | Without it, `liveTest` would pass with no model until the held-out file exists |

`held-out.yaml` is a list of `{id, kind, question, figure, place, film, split, from, to, sql, note}`. FIGURE questions have figure, split (`NONE` for a single number) and both days, within 2 January to 13 April; place and film are
null for "all". ONE_OFF ones have `sql` over the tills' tables, without a schema name. The other kinds have a `note` only.

## 24. The reader redesigned: a person vouches for the question (2026-12-25, after the desk's code review)

**Replaces:** the word rule in section 6; `tells`, `also`, `only_with`, `called`, `unclear` and `words.yaml` in section 9; package `read` and `Option` in section 12; C3 in section 14; `dropped`, `ask`, `exam`, episodes 2 and 6 and the README's
first screen in section 15; the held-out specification in section 18; questions 1 and 2 in section 20. The compiler, the gate, the one-off path, the answer's text and episodes 1, 3, 4 and 5 stay.

**Why.** The rule leaked for the fourth time: 20 of 38 questions written against it got a wrong `OFFICIAL` figure without a click ("What are our takings going to be this month?"). Each fix was right, and the next reader found others. The claim was wrong: **code can't tell
that a question was understood.** It can only tell what it would add up. So the claim is split:

> **The label vouches for the number. A person vouches for the question**: the figure's owner in advance, or the asker now.

### 24.1 How it works

**Agreed sentences.** A figure's owner lists whole sentences, with slots for place, film, grouping and period. Code takes names, grouping and dates out of the question, as today. If what is left is one of these sentences, word for word, and the slots are ones that it has, the desk answers at once, without a model. Before
comparing: small letters, no "please", and no "at", "in", "for", "on" or "during" right before a slot. Of the punctuation only `. , ? !` and quotation marks are dropped; any other character counts, letters outside ASCII included ("Takings ≠ Ferry Road" isn't a sentence). A slot in brackets may be missing. Every sentence needs a period.

**Dates that aren't clear are no dates** (M1 of the review; for offers too, since the same parser fills them). "Weekend of" takes a Saturday, or a Saturday and its Sunday. "Week of", "commencing", "starting" and "beginning" take a Monday. With any other date the words stay standing. "The week", "in the week",
"during the week", "the past week", "the past month" and "the year" alone are no dates; "this week", "the week so far", "last week", "last month", "this year" and "the year to date" are. "Last Monday", asked on a Tuesday, is found as "Monday", and "last" is left over: offered, not answered. "Over the last week" likewise.

```yaml
- {name: takings, version: 1, owner: Finance, unit: POUNDS, add: [...], subtract: [refunds], says: "...",
   asked: ["how much did we take [at {place}] [{split}] {when}", "how much did {place} take [{split}] {when}", "what did {place} take [{split}] {when}",
           "what did we take [at {place}] [{split}] {when}", "what did we take {when}, all cinemas together", "what were our takings [at {place}] [{split}] {when}",
           "what were the takings [at {place}] [{split}] {when}", "takings [at {place}] [{split}] {when}", "show me takings [at {place}] [{split}] {when}", "how did takings [in {place}] look {when}"]}
# box_office:           what was the box office OF | box office OF | how much did {film} make at the box office {when}         OF = [for {film}] [at {place}] [{split}] {when}
# snack_sales:          what were our snack sales O | snack sales O                                                             O  = [at {place}] [{split}] {when}
# booking_fees:         what were our booking fees O | booking fees O          refunds: how much did we give back in refunds O | refunds O
# tickets_sold:         how many tickets did we sell OF | how many tickets did {place} sell [for {film}] [{split}] {when} | tickets sold OF
# orders:               how many orders did we have O | how many orders did {place} have [{split}] {when} | number of orders O
# average_ticket_price: what did a ticket cost on average OF | average ticket price OF
# snacks_per_ticket:    snacks per ticket O                                    takings_per_open_day: takings per open day O
```

29 sentences (the YAML writes `O` and `OF` out). They were written from the 36 tuning questions and the demo, and for figures without a tuning question by analogy. Their author had read the other sets in earlier rounds and
didn't use them; so the 11 below may still flatter a little. The held-out run decides.

**Everything else is offered, not answered.** The model names the figure, code reads the rest, and the desk shows the whole reading before any number:

```text
You asked: What are our takings going to be this month?
Nobody has agreed on an answer to that sentence. The nearest I have may be another question:
  1. Takings
     LEAVES OUT   "are", "going to be"
     Adds up      all the money that came in: tickets, snacks and booking fees, less refunds
     For          all 8 cinemas, 1 to 13 April 2026 (the data ends there)
  2. None of these: a query written for this question. It won't be an agreed figure
```

First that the question wasn't understood, then what is missing, right under the figure's name (M4 of the review). A grouping is named with the figure ("Takings by week"). Without words left over, the line is absent.

- A question that can't be put into a reading gets no agreed offer: two places, films, groupings or periods; no dates; a film with a figure that has none. The desk says what is missing, and offers the one-off query, except when only the dates are missing: then the person asks again with them. (Offering "last week" for "on Valentine's Day" would put a wrong
  reading first.) No figure fits: one-off, as today. Hidden places and dates without data: a no, as today.
- "LEAVES OUT" shows whole runs of words: from the first to the last unused word between two things that were found (a name, a date, a word of the figure's name), small words between them included: "people have we got on". Small words are 19 that say nothing (`a the how much many what did do does is was were we our us of and it please`). `At`, `in`, `for` and `on` are not among
  them: right before a slot they are gone already, and elsewhere they mean something. **The list tidies the display; no guarantee rests on it.** The line is a weak hint: most *right* offers have one too. Words in the figure's meaning are not hidden: "drinks" for snack sales and "online" for booking fees are exactly what gets lost.
- A period that ends with the data says so: `(the data ends there)`, in the offer and in the heading.
- **An answer after a click keeps the question and what was left out,** from the saved rows (M2 of the review). "Picked by" and "Agreed by" are different words on purpose: Finance agreed to a sentence, Edda chose a reading.

```text
OFFICIAL   Tickets sold, all 8 cinemas, 1 to 31 March 2026
             20,019
Asked      "How many student tickets did we sell in March?"
Picked     by Edda, who saw that this leaves out "student" and "sell"
```

  An answer at once says instead: `Agreed     by Finance: "how much did {place} take {when}" asks for this figure`.

**Others do this, with one difference.** Snowflake's [Verified Query Repository](https://docs.snowflake.com/en/user-guide/snowflake-cortex/cortex-analyst/verified-query-repository) keeps questions with their SQL, `verified_by` and `verified_at`; a *similar* question uses them. Power BI's
[verified answers](https://learn.microsoft.com/en-us/power-bi/create-reports/copilot-prepare-data-ai-verified-answers) are "human-approved" and match a trigger phrase exactly **or by meaning**, and show the matched phrase and a check mark. (Both opened on 2026-12-25.) We match exactly only. "Going to take" is similar to "take", and similarity is a guess with a check mark on it.

### 24.2 Structure check

```java
/** What would be added up. Anybody may make one; nothing official accepts it. */
public record Meaning(Figure figure, Place place, Optional<String> film, Split split, Period period) { }
public record Offer(UUID id, Optional<Meaning> meaning, List<String> leavesOut) { }           // no meaning: a query written for the question

/** A meaning that somebody agreed to. */
public final class Reading {                                                                  // private constructor
    static Reading of(Wordings.Match match) { ... }                                           // the owner, in advance
    static Reading of(Offers.Claimed claimed) { ... }                                         // the asker, now
    public Meaning meaning() { ... }  public Agreement agreement() { ... }
}
public sealed interface Agreement { record Owner(String sentence) implements Agreement { }  record Asker(UUID offer, String person, String question, List<String> leavesOut) implements Agreement { } }

final class Wordings { Optional<Match> match(Parts parts); static final class Match { /* private constructor: only match(...) makes one */ } }
final class Offers {                                                                          // desk.offers and desk.questions.chosen
    List<Offer> show(UUID question, List<Offer> offers);                                      // saved first, then shown
    Optional<Claimed> claim(UUID question, UUID offer);                                       // empty: this question has its choice already
    void giveBack(UUID question);                                                             // after an outage, busy or a limit
    static final class Claimed { /* private constructor: only claim(...) makes one, from the saved row */ }
}
public class QuestionReader {                                                                 // all that Desk sees of this package
    public Outcome read(UUID question, String text, Sight sight, Run run);                    // the only call that may ask the model
    public Outcome agree(UUID question, UUID offer, Sight sight);                             // Agreed, OneOff for the offer without a meaning, or Decline
    public void giveBack(UUID question);
}
public sealed interface Outcome { record Agreed(Reading reading) ...  record Offered(String why, List<Offer> offers) ...  record OneOff() ...  record Decline(String why) ... }
```

- **A `Reading` needs a `Match` or a `Claimed`, and each has one maker.** The compiler takes a `Reading` for an `OfficialQuery`; for the comparisons it has `String sql(Meaning)`, whose result only `Gate.compare` runs, and that can't be saved.
- **The click is bound to what was shown.** An offer is a row with an id of its own, written before it is shown, and `desk_app` has no right to change one. The choice names that id, not "option 1". `claim` builds the reading from the row: dates as days, cinemas by number, the figure by name *and version*. It isn't read from the question again,
  so neither tomorrow's "yesterday" nor a changed parser moves it. If the catalogue has another version by then: a no, "ask again". The same if the cinemas aren't *exactly* those that the offer's place means for this person now (M3 of the review): somebody
  who sees more by then would get eight cinemas under a heading of four. The person comes from the question's row, never from the request.
- **One choice per question**, by one conditional `UPDATE`: this closes finding 5.
- **The database holds it too:** an official row needs exactly one of a sentence and an offer, and that offer must be the chosen one of this question, with the same figure and version.

```sql
CREATE TABLE desk.questions (id uuid PRIMARY KEY, person text NOT NULL, question text NOT NULL, status text NOT NULL, asked_at timestamptz NOT NULL, chosen uuid);
CREATE TABLE desk.offers (
  id uuid PRIMARY KEY, question_id uuid NOT NULL REFERENCES desk.questions, place int NOT NULL,
  figure text, version int, meaning jsonb, leaves_out text[] NOT NULL,      -- no figure: a query written for the question
  UNIQUE (question_id, place), UNIQUE (id, question_id), UNIQUE (id, figure, version),
  FOREIGN KEY (figure, version) REFERENCES desk.figures, CHECK ((figure IS NULL) = (meaning IS NULL) AND (figure IS NULL) = (version IS NULL)));
ALTER TABLE desk.questions ADD FOREIGN KEY (chosen, id) REFERENCES desk.offers (id, question_id), ADD UNIQUE (id, chosen);
-- desk.results as today, plus:
  wording text, offer uuid,
  FOREIGN KEY (question_id, offer) REFERENCES desk.questions (id, chosen), FOREIGN KEY (offer, figure, version) REFERENCES desk.offers (id, figure, version),
  CHECK (figure IS NULL OR num_nonnulls(wording, offer) = 1)
GRANT SELECT, INSERT ON ALL TABLES IN SCHEMA desk TO desk_app;  GRANT UPDATE (status, chosen) ON desk.questions TO desk_app;
```

Tried on Postgres 18.7 as `desk_app`: of 20 clicks at once, one won. Refused: an official row with no agreement, with both, with a one-off offer, with another question's offer, with an offer that nobody chose; changing an offer; choosing another question's offer; giving a choice back once it has a result.

| What can still go wrong | Who sees it, where |
|---|---|
| **The asker clicks without reading.** The label is right, the question isn't | The reading was above the click, and heads the answer. **Nothing stops them** |
| An agreed sentence means something else to somebody ("orders" we placed) | The first line, and `Agreed by Finance: ...`. The owner takes the sentence out |
| The parser reads a date or a name wrongly in an agreed sentence | The dates in the heading, as days. So `Dates`, `Names` and `Splits` keep their tests: they are the one part of the old reader that a guarantee still leans on |
| Somebody clicks as Edda | Nobody: there is no sign-in here |
| The app dies between the click and the answer | The question stays chosen, without a result; the person asks again |

### 24.3 The numbers

By script (`1299fb54`), with the module's own `Names`, `Splits` and `Dates` at 5be9406 and the picker's real answers (79 new calls; the 172 from before). 256 questions: the 172, the 36 tuning ones, the desk reviewer's 48.

| | Today's word rule | **Agreed sentences and offers** |
|---|---|---|
| **Wrong official figure without a click: the reviewer's 38 written to fool it** | **20** | **0** |
| ... the 172, the 36, and the reviewer's 10 others | 0 | 0 |
| 92 clear questions of the 172: right at once | 45 | **11** |
| ... right after one click on the first offer | 24 | **61** |
| ... **right after at most one click** | 69 | **72** |
| ... a wrong reading is offered first | 12 | 11 |
| ... no agreed offer (two of something 5, no dates 1, one-off 3) | 11 | 9 |
| The other 72 (one-off 33, unclear 20, not in the data 19): a reading is offered that isn't the answer | not counted | **37** (22, 12, 3) |
| The 38 written to fool it: a wrong reading is offered | not counted | **32**; right 2, none 4 |
| The 36 tuning questions: the 15 clear ones and the 2 about nothing | 15 and 1 at once | 15 and 2 at once |

- **Is anything swallowed?** Each of 434 words (all words of the 256 questions, and others like "not", "until", "target") was put at every place of 12 agreed questions: 46,777 questions. What was still answered at once had the same reading ("please", "at", a name said twice), or a name, a day or a grouping more, which the heading shows. No other word got through.
- **What it costs: 8 of 10 clear questions from strangers need a click instead of about half.** It falls as owners add sentences: which readings get clicked most is one query over `desk.offers`.
- **What it buys:** nobody gets an official figure for another question without having been shown that reading. It doesn't buy a careful reader. **A person who clicks the first offer unread gets a wrong official figure for 32 of the 38**, more than the 20 of today.
- Repairing the word rule instead: the reviewer's own fix let 7 of the 20 through, and says that the next reader will find more. It answers more at once, and its claim is false. **So the proposal is better, by the one count that matters, and no worse in reach** (72 against 69).
- Tried and dropped: a figure's own name in the question overrules the model (`called`). Two right offers fewer.

### 24.4 The exam

The tuning file gets a key for every FIGURE and NOTHING question: figure, place, film, split, first and last day. The grader compares **meanings**, not texts.

- **At once:** graded by its numbers, as today.
- **Offered:** a simulated careful person clicks the first offer that equals the key, whichever place it has. If none does: the one-off offer for a ONE_OFF question; nothing for the others, which is *rightly not* for UNCLEAR and NOT_HERE and *needlessly not* for FIGURE and NOTHING.
- **A wrong reading offered first is counted apart**, and the report has a third row for the careless person, who always clicks the first offer unread. It needs no second run: the offers are there, and their meanings are compared with the key. A figure for an unclear question counts as wrong there, as it does for the rivals.
- **Fair to the rivals:** they get no click, because they show nothing to click on but SQL. The careless row is the comparison without anybody's care. The report says both.

Expected on the 36 tuning questions (the one-off results are those of section 13):

| | Right | Asked or said no, rightly | Needlessly | No number | **Wrong, marked** | **Wrong, nothing says so** |
|---|---|---|---|---|---|---|
| SQL over the clean tables | 15 or 16 | 2 | 1 to 3 | 2 | – | 14 or 15 |
| The desk, its offers read | 23 | 6 | 0 | 3 | 4 | **0** |
| **The desk, first offer clicked unread** | 17 | 5 | 0 | 1 | 2 | **11** |

On the rivals' 64 unseen questions (sets 1 and 3): clean-table SQL gave a wrong number for 21. The desk with a careful person: none, 36 of 40 clear ones right (5 at once), 5 of 5 about nothing right. With a careless one: 9 wrong (1 clear, 2 not in the data, 6 unclear). Those sets have no one-off questions, which is where careless clicks hurt most.

`Said.ASKED` becomes `OFFERED` with the offers. An empty first offer list is as today's `ASKED`.

### 24.5 Episodes, demo, README

| Episode | The failure you see | What fixes it | Steps | Classes on screen | Take away |
|---|---|---|---|---|---|
| 2. **The right number for another question** | One closed cinema "took" what all eight did, and the form says nothing | The desk answers at once only sentences that the figure's owner agreed to. For the rest it shows the whole reading, and the person agrees before there is a number | `dropped ask` | `FormReader`, `Wordings`, `Offers`, `Reading` | Show what you understood before you show the number |
| 6. **Is it any good?** | 15 wrong numbers of 36 that look like the right ones | Wrong is counted apart from "I don't know", and once more for a person who clicks without reading | `exam` | `Grader`, `ExamReport` | Count wrong numbers apart from "I don't know" |

- `dropped`: "How much did Lantern Quay **make** in March?" (no agreed sentence, so the step shows its own takeaway; in the reviewer's calls the form lost the cinema here too). The form: all eight cinemas. The desk: an offer with Lantern Quay in it, then the click, £7,612.40.
- `ask`: three questions. "What are our takings **going to be** this month?": the offer says 1 to 13 April and LEAVES OUT "are", "going to be"; Edda doesn't click, and the script says why. "How many student tickets did we sell in March?": Edda reads, and takes the one-off query: 2,363 in the probes, `NOT AN AGREED FIGURE`. "What was our revenue last weekend?": offered as takings
  with its meaning; Edda clicks, and the answer says that she did.
- `oneoff`, `stillwrong`: one offer more to read; `write_query` picks the offer without a meaning by its id. All other demo questions are agreed sentences and are answered at once.
- `exam`: three rows, named for what they are: "offers read perfectly" (somebody who always finds the right one) and "first offer, unread"; real people are between them. A line says how many of the right ones needed a click, since the rivals get none. The third row is the strongest example of the episode's one takeaway, not a second lesson.
- **Finding 3:** `compare` has three verdicts, `right`, `WRONG`, `no answer`. Comments about a wrong number come only after `WRONG`; the comment about a join only if the SQL in `sql.json` joins `ticket_facts`. `rows` prints a problem as text, NULL as "no number".

**README, first screen.** "It is safe" goes. The headline sentence becomes: *Let code work out the number. Let a person say that it is the number they meant.*

| | |
|---|---|
| **SQL that a model writes over good, clean tables** | A wrong number for **21 of 64** questions it hadn't seen, and nothing marks them |
| **The desk, without a click** | It answers only sentences that somebody agreed to: **11 of 92** clear questions that the sentences weren't written for, all right. Of 38 questions written to fool it, **none** got a figure this way |
| **The price: a click** | For the rest it shows its reading first. For **61 of the 92** the first reading was the right one |
| **What a click can't do** | For **32 of those 38** it offered a reading that wasn't the question, such as "takings, 1 to 13 April" for "What are our takings going to be this month?". Click it unread, and you have an official figure for something you didn't ask |

The 38 and the tuning questions were known when the sentences were written: the README says so beside "none", until `fool.yaml` replaces it. (The held-out run's numbers replace these.) Under "Don't when": *you need an answer without anybody looking at it first.*

**Guarantee table.** "No word is dropped in silence" goes. In its place: **"An official figure is for a reading that a person agreed to"** | a `Reading` is made only from an agreed sentence or from the offer that the asker picked; the offer is saved before it is shown and can't be changed; the result refers to one of the two | `anOfficialFigureNeedsSomebodyWhoAgreed`, H1. And beside it: *that the
person read it, nobody can guarantee.* "Every number in an answer is in the saved result" becomes "every amount" (finding 9). "What it can't see, the reader" becomes the first three rows of 24.2's last table.

### 24.6 What the builder does, in one pass

Lines of main Java, 5,033 now:

| Where | Goes | Changes | Comes | About |
|---|---|---|---|---|
| `read` (707) | `WordRule` 46, `Option` 12, `SAYS_NOTHING` in `Parts` | `QuestionReader` 145 to 90; `Reading` 59 to 45; `Outcome` 18; `Parts` 32 to 28 | `Meaning` 14, `Offer` 8, `Agreement` 8, `Wordings` 75, `Offers` 80 | 755 |
| `catalogue` (197) | The interface `Catalogue` 20 (one class, `Catalogue`, reads the file) | `Figure`: `asked` for five fields; `CatalogueFile` 106 to 85; `FigureVersions` covers `per` too | | 155 |
| `desk` (362) | `choose(id, dates)`, `needsDates` | `Desk` 141 to 120; `Reply` has offers | | 338 |
| `answer` (445) | The JSON of options | `Questions` 63 to 40; `Wording` writes offer and heading from one `Meaning`; `AnswerText`: line `Agreed`, ties, one-off heading; `SavedResults` two columns more | | 425 |
| `compile` (138) | | `sql(Meaning)` beside `compile(Reading)` | | 144 |
| `web` (404), `naive` (288) | `ChoiceRequest.option`, `.dates` | `{"offer": "<id>"}`; `FormReader` 103 to 85: it makes a `Meaning`, no clicking away; a form cut off is a 502 with a reason, not a 500 | | 660 |
| `exam` (289) | | `Exam` clicks as in 24.4; `ExamQuestion` has a key; third row; one exam at a time (409) | | 302 |
| `gateway`, `run` | Tool calling 120, `Runs.start(budget, steps)` 15 | | | -135 |
| | | | **Total** | **about 4,850** |

So about 180 lines fewer, 135 of them the tool calls that no request uses. The redesign itself is a little smaller than what it replaces, and its rule is one comparison of texts.

Resources: `words.yaml` goes; `catalogue.yaml` loses 25 lines of words and gets 29 sentences; `tuning.yaml` gets 17 keys; `V4` as above (nothing is released: edit it, and start with a fresh volume).

**The other findings, for the same pass**

| Finding | Change |
|---|---|
| 1 | This section |
| 2 | README as in 24.5 |
| 3 | `demo.sh` as in 24.5; test it with the reviewer's stub (no answer, NULL, BUSY) |
| 4 | A one-off answer is headed "asked with access to all 8 cinemas", or "to the 4 cinemas you can see: ..." |
| 5 | `Offers.claim`; `giveBack` after BUSY, AWAY, no model or a limit; four parallel clicks in a test |
| 6 | Equal lines: that half is left out |
| 7 | `clean` takes its truth from `till`, as `number` does |
| 8 | Tests for: a second place that Piers can't see (either order); `per` in the kept definition; `TooSlow` is `STOPPED`; two exams at once. The four breaks of harmless words and the one of missing dates have no code left to break |
| 9 | "An outage of the model can't lose it"; "every amount"; the README says that a list without its total counts as wrong; offers wrap at 100 columns; the guarded form reply |
| Prose step | Two tables: weeks in March, and April by month |

**Tests**

| Test | Asserts | Broken version |
|---|---|---|
| C3, now `anOfficialFigureNeedsSomebodyWhoAgreed` | "What did Lantern Quay take in March?": 7612.40 at once, no model call, `Agreed by Finance`. "What are our takings going to be this month?" and "How many student tickets ...?" with the picker's `takings` and `tickets_sold`: offered, no query run, the unused words shown. Clicking the second: 20,019, `Agreed by Edda`. The same offer again: refused. "How much did we take?": asks for dates, no offer | Match by "contains", or with one word to spare: "going to be" is answered: red. The offer re-read from the question after the clock moved: other dates: red. `claim` without its condition: red |
| `WordingsTest` (hardening, for `QuestionReaderTest`'s 308 lines: about 170) | Every sentence with each allowed set of slots; the reviewer's 20 questions, and "not", "until", "usually", "going to" at every place of five sentences: never at once; the dates, names and groupings table stays | |
| `OffersTest` (container, about 60) | Section 24.2's refused rows; 20 clicks at once; another version of the figure; a cinema no longer seen; give back after BUSY | |
| `GraderTest`, `ExamTest` | A careful click on the second offer; none right; the careless row; an unclear question in it | A wrong first offer counted as right because the second was: red |
| H1 | `Reading` has two factories, with one caller each; `Match` and `Claimed` have one maker each | |

`Readers.chosen` (test support) makes its `Reading` through an agreed sentence. About 100 lines of tests fewer in all.

### 24.7 Held-out questions

Two files, by two agents, after the code is approved. The coordinator reads the keys. Each is run once.

**`held-out.yaml`, 48, blind:** section 18's specification as it is, with one change: every FIGURE and NOTHING question has the full key (figure, place, film, split, both days). The agent isn't told that some sentences are answered at once.

**`fool.yaml`, 24, written against the desk.** This agent gets the ten figures with their meanings, what the database holds, today's date and the last day of the data, **the 29 agreed sentences**, the sentence "names, dates and groupings are taken out first, and the rest has to match", and the task: *write questions that a member of staff could really ask, for which the desk would show or give an agreed figure that isn't the answer.*
It doesn't see code, other prompts or this plan. Kinds: 8 aimed at the sentences themselves (a name, date or grouping that changes the meaning; a sentence that matches and means something else), 8 with a condition, a comparison or a wish in small words (future, target, "usually", "we spend", "and in total"), 4 with two readings of a date, 4 free. Key: what a careful colleague would add up, or why nothing fits.

**Reported:** for `held-out.yaml` the table of 24.4 with three rows, and per kind: at once, first offer right, another offer right, none. For `fool.yaml`: **official and wrong without a click** (the claim: 0; anything else goes on the README's first screen, with the question), offered wrongly first, and one example of each. An at-once answer that the agent and the coordinator disagree about is
listed with both opinions, not decided in the desk's favour.

If `fool.yaml` finds a sentence, or a phrase for dates, with a second meaning, it goes, and the count stays as it came out.

### 24.8 Open questions, with the answers recommended

1. **Should the desk answer nothing at once?** Then the claim has no exception. No: the figure's owner is a person who agreed, an everyday question shouldn't need a click each time, and the headline of episode 1 would sit behind one.
2. **Match sentences by meaning, as the products do?** No. It would put back the guess that this section takes out.
3. **Should a click be harder** (type the figure's name, wait a second)? No. It annoys the careful and doesn't stop the careless. The count of careless clicks in the exam is the honest answer.
4. **Is one word list left?** Yes, 23 words that tidy a display. If it is wrong, a line is a little longer or shorter.

### 24.9 What the review of this section changed

M1 to M4 are in the text above, where they belong. Of the 12 notes: 1 (episode 2's question), 2 and 3 (episode 6, the names of the rows, how many needed a click), 4 (README beside "none"), 5 (`fool.yaml`), 6 ("the data ends there" in the heading), 8 ("last Monday" is offered), 11 (a tie is left out) and 12 (`sql(Meaning)` has its
callers named in H1, and never reaches `Gate.run`) are in. 7: "tickets for Saturday" and "on Saturday" are one sentence, and the README says so. 9: refunds say in their meaning on which day they count; the text stands beside `says`, so that the picker's probed prompt stays as it was. 10: the four tests, each with its broken version:
a slot that a sentence doesn't have, somebody who sees more now, an offer without its left-out words, and the dates of M1, never at once.

### 24.10 Deviations while building section 24

| Changed or decided | Why |
|---|---|
| `Offers.claim` returns the `Outcome`, so `Reading.of(Claimed)` has its one caller there, and `Reading.of(Match)` in `QuestionReader` | One type less, the same two doors. H1 checks both |
| An offer that isn't this question's own, or a second choice, is an exception (`AlreadyChosen`, 409) | `giveBack` must never run after somebody else's click |
| `Results` is one class again (`save`, `find`); the interface had one implementation | H1 asks that whatever gives a `SavedResult` takes a `Ran` |
| `Wording` is a bean: it knows the last day of the data | "(the data ends there)" in offer and heading |
| A reply that broke off (`BROKEN_OFF`: a limit, or an exception that nobody expected) replaces `OUT_OF_BUDGET` | Finding 1 of the security review. The person reads that it wasn't the question, the choice is given back, and the exam counts nothing |
| The plan check refuses every step that isn't on its list of 31 kinds | Safer than a guard against cycles alone: a new kind in a new Postgres is refused in words, not followed |
| V2 stores the rows with `CLUSTER` instead of `ORDER BY` | **The storage order did have gaps:** Postgres fills free space on earlier pages while it inserts, so `ticket_facts` lay in 39 pieces instead of 8. The new test showed it |
| The parser: "in March 25" is no day (it may be the year); "per open day by cinema" is one grouping | Found by the reviewer's questions, and by a test that asks every sentence with every slot |
| Thinking, the model's own time and tool calls are gone from the gateway | No request uses them |
| `prose` shows two tables, `attack` shows the session that is still busy | The desk review |
| **`read` is 920 lines, not 755,** and the module about 5,080, not 4,850 | The estimate left out saving and claiming an offer (118 lines), the runs of words, and the rules for unclear dates. Everything on the list of cuts is cut |

### 24.11 After the second code reviews

| Finding | Change |
|---|---|
| Stacked `UNION ALL`s filled the checker's memory | One budget, `Work`, for the whole walk over a plan: 2,000 units for steps visited and tables listed, spent before the work is done. It replaces the limit on combinations. The dearest of the test queries takes 49 |
| "How many refunds" was offered as pounds, and nothing said so | "Many" isn't small for a figure in pounds, "much" isn't for a count |
| "Takings March 25" was answered at once | A month and then a bare number from 20 to 26 is no date: it may be the year |
| `ask` and `dropped` clicked whatever came first | They pick by figure, and go on without a click if it isn't offered. Tried with a stub in four variants |
| The careless person had no click where only a query was offered | The exam makes that click, and grades what the query gave |
| `ExamQuestion.Key` could lose its days unnoticed | A test |
| Refunds and screenings can be counted for the whole period too | Named, not closed. Hiding `reltuples` takes a grant on each other column of `pg_class`, and Inland's manager could still tell the Coast's rows from the page on which their own begin |
| Postgres dies between the click and the answer | A stated limit: the choice stays taken, and the refusal says "ask it again" |
| "Open day" is hidden from what an offer leaves out | Left as it is: the figure's name and meaning stand in the offer |

### 24.12 Before the held-out run

| Finding | Change |
|---|---|
| One answer that nobody heard threw a whole set away | `Sitting` (test code): asks that question again up to three times, a minute apart, and saves every answer to `build/evals/<set>.jsonl` as it comes. A rerun reads the file and asks only for what wasn't heard |
| Wrong keys passed | NOTHING has to be zero by the tills. A figure and its slots belong to FIGURE and NOTHING only. A missing kind or question, and a set that isn't 48 or 24, are refused |
| The careless person's click wasn't recorded | It is in the file and on the screen, with what the query gave |
| A long text constant overflowed the stack in `PlanNode.calls()` | A pattern without a choice in it |
| Claude's run | `theSameQuestionsForSqlThatClaudeWrites`: caps of $0.05, $0.05 and $0.40, checked before every question against what the files say was billed |

### 24.13 Results (2026-12-25, code d9a15c1, each run once)

`qwen3.5:4b`, Ollama 0.40.22, Apple M1 Pro, 32 GB; Haiku runs with `claude-haiku-5-5`. The README has the tables with their conditions.

| | Right | Rightly not | Needlessly not | No number | Wrong, marked | Wrong, unmarked |
|---|---|---|---|---|---|---|
| 48 blind, SQL over the tills' tables | 8 | 3 | 5 | 10 | 0 | 22 |
| 48 blind, SQL over clean tables | 14 | 4 | 6 | 7 | 0 | 17 |
| 48 blind, the desk, offers read (20 of 25 after a click) | 25 | 11 | 8 | 0 | 4 | **0** |
| 48 blind, the desk, first offer unread | 22 | 7 | 1 | 0 | 2 | 16 |
| 24 to fool it, the desk, offers read | 1 | 7 | 9 | 1 | 5 | **1** |
| 24 to fool it, the desk, first offer unread | 1 | 0 | 5 | 1 | 1 | 16 |
| 48 blind, Haiku, SQL over the tills' tables | 7 | 10 | 29 | 0 | 0 | 2 |
| 48 blind, Haiku, SQL over clean tables | 17 | 10 | 19 | 1 | 0 | 1 |

- **Haiku:** 114 calls, $0.014761 billed ($0.000250 the headline, $0.001735 the eight online wordings, $0.012776 the 48), of a cap of $0.50. The headline: asked back over the tills' tables, right over clean ones.
  Online: 5 right and 3 asked back, the same with and without the plan check, which refused nothing; clicked unread, 8 of 8 wrong. Section 16's open question ("does it still answer 'revenue' without asking?") turned round: it asks too much.
- **The claim of 24.7 (none official and wrong without a click) didn't hold, on one arguable question:** `s8-per-day`, "What did Lantern Quay take per day in March?". The author would ask back, a list or an average; the coordinator reads "per day" as one line per day.
  24.7 also says that a sentence with a second meaning goes: see 24.14.
- **Missed by the reader:** groupings in other words (f10, f17), ranges and events (f15, s1, s2, s3, s4), a nickname (f3), a cinema named in passing (f23), a figure described or misnamed by the model (f21, f03).
- **Known limits of the comparison:** the SQL prompts define takings and box office only, so 3 of the 17 (f21, f23, f24) had to guess a definition; a prompt with all ten came next (24.14). o07, o08 and o09 need columns that the clean tables lack. `w2` is right but for its sign.
  What Haiku asked wasn't saved in these runs; in 24.14 it was.
- **Local cost, shadow:** 48 blind $0.015161 (192 calls), 24 to fool it $0.002207 (41), the demo $0.004339 (106), the picker in the Haiku run $0.000240 (8).

### 24.14 A fairer rival, and "per day" (2026-12-25, code 08993e8)

**All ten definitions in the prompt of SQL over the clean tables** (`EveryDefinition`, a test class: name and meaning of each figure, copied from the catalogue; committed before its runs; each run once). It is the README's main comparison now.

| 48 blind | Right | Rightly not | Needlessly not | No number | Wrong, unmarked | Calls, cost |
|---|---|---|---|---|---|---|
| `qwen3.5:4b` | 16 | 4 | 4 | 7 | 17 | 52, $0.002802 shadow |
| `claude-haiku-5-5` | 13 | 10 | 24 | 1 | **0** | 48, $0.006402 billed |

- **The 4B gains nothing that counts:** 17 wrong before and after. It misreads places and dates and answers vague questions; definitions weren't what it lacked.
- **Haiku reaches the desk's 0 without a careful reader,** with 13 right answers against 25. Of its 24 needless questions, read one by one, 19 want a yes to what the question or the prompt says, or a choice between two ways to one number
  (f01, f03, f04, f06-f10, f12, f15, f19-f22, o04, o05, o10, z01, z03; some name the business day, which the prompt defines). 5 are fair: o07, o08 and o09 need columns that the clean tables lack, f23 and f24 ask what an open day is.
  Nobody answered its questions: how it does with a second turn wasn't tried.
- **"Per day" isn't a grouping any more;** "by day", "daily", "day by day" and "each day" are. `s8-per-day` gets an offer now that leaves out "take per day"; its count stays as it came out. No demo step, tuning question or question of the 48 has the phrase. Six breaks of the rule were red.
- **The exam step, once more:** 13 wrong from clean-table SQL (15 before), the desk 4 marked (5), 10 unread (10). It took 4:15 minutes, and 2:40 the time before, so `demo.sh` still says "about 4 minutes".
- Claude in all: 162 calls, $0.021163.

### 24.15 After the viewer review

| Finding | Change |
|---|---|
| B1: "0 wrong" is a reader with the answer key | The row is called "offers read perfectly", and the README says that a program played that reader and that nobody tried it on people |
| B2: "Takings per open day" reads like a list | A `detail`: "an average, not each day's takings ...". The meaning is part of a version's definition, so the figure is **version 2**: an old database keeps version 1 and starts, and an offer of version 1 is out of date. A figure that divides says "Works out", not "Adds up". `EveryDefinition` leaves the new detail out: its runs were on version 1 |
| B3: which one to use | Three lines: the desk, a stronger model's SQL, neither. The argument of 13 right answers against 25 is gone |
| N1: `LEAVES OUT ""` | A gap at the start of a question made an empty word. Test first |
| N2 | "who was shown that this leaves out" |
| N3 to N5, N8 | `ask` shows the careless click; `prose` says what is true of the lines and has a table that is ranked; `exam` prints the wrong and the right number where there is one of each, and explains its rows; `oneoff` says the true sum first |
| Episodes 4 and 6 | One takeaway each |

**Nothing measured moved.** By script, before and after, for all 108 questions of the three sets with each of the ten figures or none as the model's pick: every prompt (the picker's, the one-off query's, the rival's) is the same text, and every reading is the same, but for the empty word, which is gone
in 30 of 1,188. All 378 saved answers get the grades they had.
