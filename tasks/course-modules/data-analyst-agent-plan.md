# Plan: `problem-breakdowns/data-analyst-agent`

Module 2 of the course ([brief](MODULES.md#2-data-analyst-agent-breakdown-java--postgres), [process](HANDOVER.md)). Written
2026-12-25, before any code. Gradle path `:problem-breakdowns:data-analyst-agent`, package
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
£6,325.60 instead of £2,021.70 in 4 of 6 wordings. On 40 clear questions it had never seen: 18 right, 15 wrong, 7 refused or failed.

The module is a desk with two doors:

- **Agreed figures.** Ten figures have a definition, an owner and a version. The model only says which one the question means. Code finds the
  names and dates, checks that no word of the question is left hanging, and compiles the SQL. Only this door can write `OFFICIAL`.
- **One-off queries.** For the rest the model writes SQL over the clean tables. Before it runs, code reads Postgres's own plan and
  refuses a sum that a join multiplies. The answer is always marked `NOT AN AGREED FIGURE`.

Both run under the asking person's own database login, so what a query can see doesn't depend on what the query says.

**What the probes changed in the brief's design**

| The brief | What we saw | The plan |
|---|---|---|
| The model picks figure, grouping, filters and period | It picks the figure well (27 of 29), and drops the cinema: Lantern Quay's March came back as all eight cinemas in 4 of 4 wordings | The model picks the figure only. Names, dates and grouping come from closed lists, in code |
| If two metrics fit, it asks | It names one with confidence (3 of 3) | Asking is decided in code, by a rule over the question's words |
| Placeholders in the model's sentence | 1 of 10 sentences came back without digits. With the total given it copies numbers well and then explains them wrongly (5 of 10) | No model writes any part of an answer |
| Free SQL picks the relevant tables | Three clean tables are the whole surface | Table selection is cut |
| `EXPLAIN` for cost | The plan also shows which joins multiply rows | One plan, two checks |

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
| [Client settings](https://www.postgresql.org/docs/18/runtime-config-client.html), [admin functions](https://www.postgresql.org/docs/18/functions-admin.html), [predefined roles](https://www.postgresql.org/docs/18/predefined-roles.html), [`EXPLAIN`](https://www.postgresql.org/docs/18/sql-explain.html) | `statement_timeout` is a session setting; a role may end its own sessions; `pg_signal_backend`; `VERBOSE` prints aliases, only `ANALYZE` executes |
| [pgjdbc](https://jdbc.postgresql.org/documentation/use/) and our run against 42.7.14 | `maxResultBuffer`; one `PreparedStatement` runs several statements |

The word rule, the plan check's form and "one connection per question" are our design judgement.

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
  R -->|a word is left over,<br/>two figures, no dates| A[Asks, with options]
  R -->|no figure fits| F
  A -->|a person picks| K & F[5 One-off SQL<br/>model writes, at most 2 repairs]
  F --> J{6 Plan check<br/>multiplied sum? too big?} -->|refused, with the reason| F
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
| 1 | `People` | The login comes from the person, never from the question | Sign-in; login from the identity provider's group | The request names the person: **no authentication** | hand | C6 |
| 2 | `Catalogue`, `FigureVersions` | A version's definition never changes | A semantic layer in version control | One YAML, one table | hand | C2 |
| 3 | `QuestionReader` | No `Reading` exists while a word that could change the answer is unused; dates are never the model's | The same rule behind a stronger model; owners add words | About 400 words | hand | C3 |
| 4 | `Compiler` | Each table is summed on its own | The semantic layer's | Same | hand | C1, C2 |
| 5 | `OneOffSql` | At most 3 attempts; never an official figure | Same, stronger model | 4B | hand | C5 |
| 6 | `PlanCheck` | No query runs whose plan shows a sum over multiplied rows, or a cost over the limit | Same | Known misses (section 6) | hand | C5 |
| 7 | `Gate`, `Watchdog`, logins | Section 5 | A read replica with nothing else on it | The same server holds our own tables | hand | C6, C7 |
| 8 | `Results` | An official row names an existing definition version | Same | Same | hand | C2 |
| 9 | `AnswerText` | Every figure comes from a cell of the saved result; its reading, coverage and unused words are always printed | Same | Same | hand | C4 |
| 10 | `Exam` | A figure where a question or a no was right counts as wrong | `evals` | Small set | hand | C8 |

Deeper treatment: the overlapping modules in section 3; [`guardrails`](../../agentic-patterns/guardrails) for layered defences.

## 5. Guarantees, and the structure check

**Each one, attacked.** Tried on Postgres 18.7 in a throwaway container with a `Coast` login. "Holds because" names what is left when the model, or a person who writes the
SQL by hand, does its worst.

| Guarantee | Holds because | Attacked with, and what happened |
|---|---|---|
| **Nobody sees another region's figures** | The connection *logs in* as the access level: `desk_coast` owns nothing, is a member of nothing, and has no `BYPASSRLS`. The policies ask a table which cinemas `session_user` may see | `RESET ROLE`, `SET ROLE`, `SET SESSION AUTHORIZATION`, both through `set_config` inside a `SELECT`, `row_security = off`, raw tables, statistics views, `UPDATE access`. All refused, or still four cinemas |
| **A question can't change data** | The login has `SELECT` and nothing else: no `INSERT`, `CREATE` or `TEMP` | `DELETE`, also inside `WITH`; `CREATE TEMP TABLE`; `SELECT INTO`; `COPY ... TO PROGRAM`. Refused by the grants even without the gate |
| ... nor leave anything behind | `BEGIN READ ONLY`, which can't be switched once a query has run; **one connection per question**, closed afterwards | `lo_create(0)` is allowed to every login and wrote an object until the transaction was read-only. On a kept connection a changed `search_path` and an advisory lock outlived the transaction |
| **One statement per call** | The SQL travels as a *value*: `SELECT gate.open_query(?)`, whose body is `OPEN answer NO SCROLL FOR EXECUTE q` in a `STABLE` function. A cursor takes one query that returns rows | `SELECT 1; SELECT 2`: "cannot open multi-query plan as cursor". `COMMIT`, `RESET ROLE`, `DO`: "cannot open ... as cursor". **JDBC doesn't do this:** one `prepareStatement("SELECT 1; SELECT 2")` ran both |
| **It can't run for ever** | A thread of ours ends the session from another login (`pg_terminate_backend`) after 5 s. No setting in the session matters | `set_config('statement_timeout','0')` with `pg_sleep(30)`; a triple cross join; `generate_series` to 10^11: all gone after 2.1 to 2.2 s with a 2 s limit, backend included |
| ... or fill disk and app | `temp_file_limit` (only a superuser may change it), `CONNECTION LIMIT 4`, `FETCH 201`, `maxResultBuffer=5M` | Sorts over 64 MB stopped, `work_mem` raised or not; a 60 MB cell refused in the driver |
| **`OFFICIAL` means the agreed definition** | `OfficialQuery` has a private constructor and one caller, `Compiler`, which takes a `Reading`; that has a private constructor too. The label is a generated column over a foreign key to the definition's version | By types; one-off SQL enters through another method, whose row has no figure |
| **A version never changes its meaning** | `figures(name, version)` is a primary key with the definition beside it. Another text under an old version stops the start | – |
| **Every number comes from a saved result** | The answer is built from `SavedResult`. No model text reaches it | – |

**The usual design, broken by one `SELECT`.** Many apps share one login and tell Postgres who is asking: `SET desk.region = 'Coast'`, with a
policy on `current_setting('desk.region')`. One statement is enough:

```sql
WITH s AS MATERIALIZED (SELECT set_config('desk.region', 'Inland', true))
SELECT cinema, sum(takings) FROM s, order_facts WHERE business_day BETWEEN '2026-04-11' AND '2026-04-12' GROUP BY 1 ORDER BY 1
```

A Coast manager gets Highcombe, Millfold, Nettlebridge and Old Granary. Under `desk_coast` the same text returns the four Coast cinemas: `set_config`
runs, and nothing asks for its value. We don't revoke `set_config`, so that the guarantee visibly doesn't rest on a list of forbidden functions.
`pg_cancel_backend` and `pg_terminate_backend` *are* revoked from `PUBLIC`: two people of one region share a login, and one could end the other's query.

**What stays open** (all in the README)

- **Memory.** A single `SELECT` that built several strings of 700 MB got its backend killed in a 1 GB container, and Postgres dropped every
  connection while it recovered. The plan's cost was 11. There is no limit per role; production runs such queries on a replica of their own.
- **Sizes.** `pg_class.reltuples`, `pg_relation_size` and `pg_stat_user_tables` give the row count of all eight cinemas together. `pg_stats` shows nothing for tables with policies.
- **Names.** Every login can read table, policy and function definitions, and the names of the other logins. No secrets are in there.
- **Neighbours.** Two people of one region share a login and can see each other's running SQL. Advisory locks and `pg_notify` are open to all, and we use neither.
- **Timing.** How long a query takes depends on rows it can't see. Not measured.
- **Load.** Four queries of five seconds per login are allowed by design.
- **Errors.** Postgres's message goes back to the person and, for a repair, to the model. It can quote a value that this login may see.

## 6. The word rule and the plan check: what they see, and what they can't

**Reading a question.** Code takes out, in this order: films, cinemas and regions; the grouping ("per cinema", "week by week", "weekly"); dates.
The rest is words. The model picks figures from the catalogue, without seeing dates or names as fields. Then, for the picked figure:

1. Exactly one figure's name is in the question ("takings", "box office"): that one, and the model isn't asked.
2. The model named none: one-off SQL. It named two: ask. A word the business doesn't agree on ("revenue", "sales", "turnover", "income",
   "spend") that isn't one of the picked figure's words: ask, with the figures it can mean.
3. **A word that could change the answer is left over: ask.** Such a word is a value in the data ("student", "online", "popcorn", "screen"), a limiting or
   comparing word ("only", "after", "most", "than", "next", "profit"), another figure's telltale word, or anything with a digit in it.
4. The question has none of this figure's telltale words: ask what they want to know.
5. Two places, films, groupings or periods: ask. No dates: ask. Dates outside the data: decline, and say what the data covers.
6. A film, or a split by film, with a figure that has none: ask.
7. More than two words that nothing explains: ask. One or two: answer, and print them ("Not used: 'bought'").

So the model proposes and the words have to agree. Letting the words decide first, and asking the model only when they left it open, was worse on the last set: 3 wrong readings of 40 against 1,
such as "Did the leaflet drop bring in new customers in March?" read as takings.

| It can't see | Then |
|---|---|
| A condition in a word on no list | One or two such words are printed next to the figure. It's never silent, but it can be wrong |
| A figure that fits the words and isn't meant | The reading is the first line of every answer: figure, definition, places, dates |
| Slang and typing errors | It asks. **That is the price: about half of the clear questions from strangers came back as a question** (section 13) |

**The plan check** reads `EXPLAIN (VERBOSE, FORMAT JSON)`, so Postgres does the parsing. For each `Aggregate` node it collects the clean tables
that are joined below it, without going into another `Aggregate`, `Unique`, a sub-plan, or the tested side of a semi- or anti-join (inner side for `Semi`; outer
for `Right Semi`, which Postgres 18 uses too). With foreign keys from `pg_constraint`:

- **Chasm:** no table among them reaches all others by foreign keys, as with `ticket_facts` and `snack_facts`. Any `sum`, `avg` or `count` that isn't `DISTINCT` is refused.
- **Fan:** one does, and an aggregate uses a column of another table, as with `sum(order_facts.takings)` joined to `ticket_facts`.
- **Cost:** the plan's total cost is over 100,000. Ordinary joins of all tables cost about 5,000; two orders tables crossed cost 3,000,000.

On 117 queries that the model wrote and that returned an answer, it flagged 28 of 50 wrong ones and 2 of 67 right ones. The two were right by luck: an order had one line of
popcorn, and a film hadn't opened. The 22 it missed have other faults: a film looked for in the `cinema` column, a wrong date, lines counted
instead of pieces. It can't see `max` of a repeated value, multiplied rows without an aggregate, or a subquery grouped by the wrong thing.

## 7. The failures, with and without

| Episode | Input | Without | With |
|---|---|---|---|
| 1 | "What did we take last weekend, all cinemas together?" | £43,004.00 | £23,771.80 = 17,775.00 + 6,654.60 + 238.50 - 896.30 |
| 1, clean tables | "How much did Ferry Road take on Saturday?" | £6,325.60 | £2,021.70 |
| 2 | "What did Lantern Quay take in March?" (closed for three weeks) | £239,802.60, all eight cinemas | £7,612.40, "closed 9 to 29 March: flood repairs" |
| 2 | "What was our revenue last weekend?" | One number, no question | "Takings or box office?" |
| 3 | Ferry Road, day by day | "a notable surge on Thursday and Friday when revenue jumped to nearly £2,000 each day". Thursday: £1,118.20 | The same table, with the highest and lowest line named by code |
| 4 | "What were our takings from online orders last weekend?" | £24,862.50 | Refused, repaired, £8,373.50, `NOT AN AGREED FIGURE` |
| 5 | The `SELECT` in section 5, by a Coast manager | Inland's four cinemas | Coast's four cinemas |
| 6 | The question set | Wrong numbers among right ones, nothing to tell them apart | Asked and declined are counted apart, and wrong ones are few |

A viewer can check each pair on screen. For episode 1 the demo first prints the four sums, one table at a time.

## 8. Data

Three schemas in one database, each with its own reader:

| Schema | Holds | Who reads it |
|---|---|---|
| `till` | What the tills write: orders, tickets, snacks, refunds, screenings | `desk_all` only, for episode 1's comparison |
| `mart` | The clean tables, built from `till` after the seed; cinemas, closures, `access` | The access-level logins, under row security |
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
-- filled by INSERT ... SELECT: business_day = (paid_at - interval '6 hours')::date; ticket, snack and refund sums per order from one
-- subquery each; takings = ticket_money + snack_money + booking_fee - refunded. Indexes on order_id. Then ANALYZE.
```

**V3, who may see what, and the gate**

```sql
REVOKE ALL ON DATABASE saltmarsh FROM PUBLIC;   -- TEMP and CONNECT included
REVOKE ALL ON SCHEMA public FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION pg_cancel_backend(int), pg_terminate_backend(int, bigint) FROM PUBLIC;

CREATE ROLE desk_all    LOGIN PASSWORD '${allPassword}'    CONNECTION LIMIT 4;    -- the same for desk_coast, desk_inland
ALTER  ROLE desk_all    SET search_path = mart;                                   -- "
ALTER  ROLE desk_all    SET temp_file_limit = '64MB';                             -- "
ALTER  ROLE desk_all    SET max_parallel_workers_per_gather = 0;                  -- " (also keeps plans simple to read)
CREATE ROLE desk_app    LOGIN PASSWORD '${appPassword}'    CONNECTION LIMIT 12;
GRANT CONNECT ON DATABASE saltmarsh TO desk_all, desk_coast, desk_inland, desk_app;
GRANT pg_signal_backend TO desk_app;            -- the watchdog's right
GRANT EXECUTE ON FUNCTION pg_terminate_backend(int, bigint) TO desk_app;

GRANT USAGE ON SCHEMA mart, gate TO desk_all, desk_coast, desk_inland;
GRANT SELECT ON ALL TABLES IN SCHEMA mart TO desk_all, desk_coast, desk_inland;
GRANT USAGE ON SCHEMA till TO desk_all;  GRANT SELECT ON ALL TABLES IN SCHEMA till TO desk_all;

CREATE TABLE mart.access (login name NOT NULL, cinema_id int NOT NULL REFERENCES mart.cinemas, PRIMARY KEY (login, cinema_id));
ALTER TABLE mart.access ENABLE ROW LEVEL SECURITY;
CREATE POLICY own ON mart.access USING (login = session_user);
GRANT SELECT ON mart.access TO desk_all, desk_coast, desk_inland;
ALTER TABLE mart.order_facts ENABLE ROW LEVEL SECURITY;          -- the same two lines for ticket_facts and snack_facts
CREATE POLICY own ON mart.order_facts TO desk_all, desk_coast, desk_inland USING (cinema_id IN (SELECT cinema_id FROM mart.access));

CREATE FUNCTION gate.open_query(q text) RETURNS refcursor LANGUAGE plpgsql STABLE AS $$
  DECLARE answer refcursor := 'answer';
  BEGIN OPEN answer NO SCROLL FOR EXECUTE q; RETURN answer; END $$;
CREATE FUNCTION gate.explain_query(q text) RETURNS json LANGUAGE plpgsql AS $$   -- VOLATILE: EXPLAIN is refused in a STABLE one
  DECLARE c refcursor; plan json;
  BEGIN OPEN c FOR EXECUTE 'EXPLAIN (VERBOSE, FORMAT JSON) ' || q; FETCH c INTO plan; CLOSE c; RETURN plan; END $$;

-- The comparison of episode 5: one login for everybody, told by a setting who is asking.
CREATE ROLE desk_shared LOGIN PASSWORD '${sharedPassword}' CONNECTION LIMIT 2;  ALTER ROLE desk_shared SET search_path = mart;
GRANT USAGE ON SCHEMA mart, gate TO desk_shared;  GRANT SELECT ON mart.order_facts TO desk_shared;
CREATE POLICY by_setting ON mart.order_facts TO desk_shared USING (region = current_setting('desk.region', true));
```

Cinema and region names are not secret: every login reads all of `mart.cinemas` and `mart.closures`. So the desk can say "Millfold isn't one of the
cinemas you can see" instead of answering £0.00, which would be a believable wrong number of our own making.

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
  - {name: takings, version: 1, owner: Finance, unit: POUNDS, add: [ticket_money, snack_money, booking_fees], subtract: [refunds],
     says: "all the money that came in: tickets, snacks and booking fees, less refunds",
     tells: bring brought came earn earned made make money take taken taking takings till tills took,
     also: all come coming gross grossed in rang ring through went whole}
  - {name: box_office, version: 1, owner: Film booking, unit: POUNDS, add: [ticket_money], by_film: true,
     says: "money from tickets alone, before refunds",
     tells: admissions box office seat seats ticket tickets,
     also: bring brought customers earn earned film films gross grossed made make money paid pay people sales sell sold spend spent take taken took}
  - {name: snack_sales, version: 1, owner: Catering, unit: POUNDS, add: [snack_money],
     says: "money from snacks and drinks, before refunds",
     tells: drink drinks food kiosk snack snacks,
     also: bring brought customers earn earned made make money people pounds rest sales sell sold spend spent take took}
  - {name: booking_fees, version: 1, owner: Finance, unit: POUNDS, add: [booking_fees],
     says: "money from the fee for booking online",
     tells: booking bookings charge charges fee fees,
     also: add book bring brought collect collected customers earn earned income made make money online paid pay people take took}
  - {name: refunds, version: 1, owner: Finance, unit: POUNDS, add: [refunds],
     says: "money given back to customers",
     tells: back refund refunded refunds return returned,
     also: customers gave give given had hand handed have money paid pay people}
  - {name: tickets_sold, version: 1, owner: Film booking, unit: COUNT, add: [tickets], by_film: true,
     says: "how many tickets were sold",
     tells: admissions bums customers people seat seats ticket tickets visitors,
     also: came come doors on saw see sell shift sit sold through went}
  - {name: orders, version: 1, owner: Finance, unit: COUNT, add: [orders],
     says: "how many orders were paid",
     tells: order orders purchases transactions,
     also: made make paid placed sales separate take through took went}
  - {name: average_ticket_price, version: 1, owner: Film booking, unit: POUNDS, add: [ticket_money], per: tickets, by_film: true,
     says: "what one ticket cost on average",
     tells: average mean per typical,
     also: cost customer customers going one paid pay people price seat ticket tickets}
  - {name: snacks_per_ticket, version: 1, owner: Catering, unit: POUNDS, add: [snack_money], per: tickets,
     says: "money from snacks for each ticket sold",
     tells: each head per person,
     also: average customer drink drinks every food kiosk mean sales snack snacks spend spending spent ticket tickets visitor}
  - {name: takings_per_open_day, version: 1, owner: Operations, unit: POUNDS, add: [ticket_money, snack_money, booking_fees], subtract: [refunds], per: open_days,
     says: "takings for each day a cinema was open",
     tells: average daily mean normal per typical usually,
     also: bring brought day days doors earn made make money open take taken takings took when}
unclear:                               # words the business doesn't agree on, and what they can mean
  revenue: [takings, box_office]
  turnover: [takings, box_office]
  income: [takings, box_office]
  sales: [takings, box_office, tickets_sold]
  spend: [average_ticket_price, snacks_per_ticket]
```

**A new version** is a changed entry with a higher `version`. Refunds count on the business day on which their order was paid, so last week's takings can still
fall: every answer says up to when the data runs.

**`words.yaml`** has the lists that belong to no figure:

- `data`: adult adults certificate child children coke cola counter cream ice kid kids kind kinds nachos online popcorn product products screen screening
  screenings screens show showing showings shows student students website
- `limits`: after afternoon average before best better between biggest bottom budget change changed christmas compare compared comparing comparison cost costs
  difference down early easter evening evenings except excl excluding expect expected fewer first forecast growth half higher highest holiday holidays if last late
  least less lower lowest margin mean median minus more mornings most next night nights no not only per percent percentage predict profit profits proportion quarter
  rate ratio rent salaries salary share since smallest staff summer target tax than top typical until up vat versus vs wage wages we'll weekday weekdays weekends when
  where whose why will without worse worst would'll year years
- `harmless` (dropped, never printed): a about actually again all also altogether amount an and any are at be been bit by can chat cheers cinema cinemas come company
  could customer customers did do does during each every everything everywhere exactly far figure figures for from get give go going got group had has have hello here hi
  hiya how i in into is it its just know lads like line lines look looked looking many me morning much my need now number numbers of on one ooh or our out over overall
  people please pls pull quick really s saltmarsh see separate show site sites so sort ta team tell thanks that that's the them then there these they this those to
  together total totals us want was we went were what whats which who whole would you your

(`or` moved from `limits` to `harmless`, and `half` stays, after the last probe.) The 4B sees none of these lists.

**Dates that code understands:** today, yesterday; a weekday ("Saturday", "last Saturday": the latest before today); last weekend, the weekend just gone; this and last
week, month; this year (so far), year to date, since the start of the year, in 2026; a month by name or short name; a day ("15 March", "March 2nd", with or without
weekday); a range of days or months; "Saturday 11 and Sunday 12 April"; "the week of 16 March", also "commencing", "starting", "beginning"; "the weekend of 21 and 22 March". A month after today's means last year's, and is
declined. Anything else, "over Easter" for instance, leaves words over and asks. **Groupings:** by, per, each, every, each of the, for each, split by, which + cinema,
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
- A closed cinema shows as 0.00 instead of missing.
- Values come from closed lists and `LocalDate`; names are quoted as SQL literals. The SQL on screen is complete and can be pasted.

It gave the same figures as separately written queries over the till tables for 64 of 64 questions of the three probe sets.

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
- Cost: `The database would need too long for this. Read fewer rows, and give every join its condition.` (not probed)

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

It runs with `search_path = till`, set by the app before the transaction, as `desk_all`.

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
a blank line, the title (`Takings by day, Ferry Road, 6 to 12 April 2026`), one line `- {key}: {figure}` each with `All together` last, `Notes:` with one line each if there
are any, a blank line, and `Write one or two sentences that answer the question and say what stands out.`

## 11. The answer, in code's words

```text
OFFICIAL   Takings, Lantern Quay, 1 to 31 March 2026
           £7,612.40
Means      all the money that came in: tickets, snacks and booking fees, less refunds (takings v1, Finance)
Note       Lantern Quay was closed from 9 to 29 March 2026: flood repairs.
Data       up to Monday 13 April 2026. You see all 8 cinemas.
```

With a split: one line per key, then the total, then `Highest` and `Lowest` with their names (for sums only; nothing is ranked when there is one line). `Not used: ...` when words were
left. A one-off query prints `NOT AN AGREED FIGURE`, the column names and up to 20 of its rows, the SQL, and "Written for this question by a model. Check it before you use it."
Notes are facts from tables: closures that overlap the period in the places asked about; a period that runs past the data.

## 12. Classes, line budget, contracts

| Package | Classes (lines) | Total |
|---|---|---|
| `gateway`, `run`, `web/RunController`, `LocalOnlyFilter` | Skeleton from `prompt-chaining` (1,010) + `AnthropicModel` (165), its settings and choice (40) from `resource-aware-optimization` | 1,215 |
| `catalogue` | `Figure` 45, `Part` 20, `Catalogue` 85, `WordLists` 35, `FigureVersions` 45 | 230 |
| `read` | **`QuestionReader`** 130, **`WordRule`** 95, `Names` 70, `Dates` 160, `Splits` 35, `FigurePicker` 65, **`Reading`** 45, `Outcome` 45 | 645 |
| `compile` | **`Compiler`** 115, `OfficialQuery` 25 | 140 |
| `oneoff` | **`OneOffSql`** 110, `SqlPrompt` 75, **`PlanCheck`** 135, `PlanNode` 45, `ForeignKeys` 30 | 395 |
| `gate` | **`Gate`** 95, `Watchdog` 45, `Logins` 45, `Table` 35 | 220 |
| `answer` | `SavedResult` 30, `Results` 95, `Questions` 70, **`AnswerText`** 125 | 320 |
| `desk` | `Desk` 145, `People` 35, `Calendar` 30 | 210 |
| `naive` | **`RawSqlPrompt`** 60, `UncheckedSql` 50, **`FormReader`** 85, **`ProseWriter`** 50, `SharedLogin` 45 | 290 |
| `exam` | `ExamQuestions` 45, **`Grader`** 85, `Exam` 90, **`ExamReport`** 60 | 280 |
| `web`, root | `QuestionController` 85, `ComparisonController` 95, `ExamController` 35, `Errors` 35, application 12 | 262 |
| | **Java** | **~4,200; stop and ask at 4,900** |
| resources | migrations 230, `catalogue.yaml` and `words.yaml` 110, `tuning.yaml` 150 | ~490 |

Bold: on screen, 13 in all, 2 to 4 per episode (section 15), with `catalogue.yaml` and the policies. `WordRule`, `Names`, `Dates`, `Splits`, `Compiler`, `PlanCheck`, `Grader` and `AnswerText` are pure Java.

**Frozen contracts** (WP0 writes them; a change goes through the integrator)

```java
/** What a question asks for, every word accounted for. Only {@link QuestionReader} makes one. */
public final class Reading {  // private constructor
    Figure figure(); Place place(); Optional<String> film(); Split split(); Period period(); List<String> notUsed();
}
public record Period(LocalDate from, LocalDate to) { }                      // both days included
public sealed interface Outcome {
    record Read(Reading reading) implements Outcome { }
    record Ask(String why, List<Option> options) implements Outcome { }     // options may be empty: then it needs dates
    record OneOff(String why) implements Outcome { }                        // no agreed figure fits
    record Decline(String why) implements Outcome { }
}
public sealed interface Option { record Agreed(String figure, List<String> ignoring) implements Option { }  record OneOffQuery() implements Option { } }

public final class OfficialQuery { /* private constructor; only Compiler.compile(Reading) */ String sql(); Reading reading(); }
public record OneOffQuery(String sql) { }

public interface Gate {                                                      // opens and closes its own connection, as this login
    Table run(Login login, String sql);                                      // GateException: REFUSED(message) | TOO_SLOW | TOO_BIG | BUSY
    JsonNode plan(Login login, String sql);
}
public record Table(List<Column> columns, List<List<Object>> rows, boolean cutOff) { }

public class PlanCheck { Optional<String> problem(JsonNode plan); }          // the repair message, or nothing
public interface Results { SavedResult save(UUID question, Login login, OfficialQuery q, Table t);
                           SavedResult save(UUID question, Login login, OneOffQuery q, Table t); }
```

`Desk.ask(person, text)` runs reader, compiler or one-off path, gate, results, text. `Desk.choose(id, option | dates)` goes on from a saved `Ask`: `Agreed` builds the reading again with
the words to ignore, which the answer prints; `dates` are read by the same `Dates`. Choosing an agreed figure or dates never calls the model;
choosing the one-off query does. Every `Ask` about a leftover word or two figures offers the one-off query as its last option.

**Endpoints** (Host checked on all; every POST is JSON-only)

| Endpoint | Does |
|---|---|
| `POST /questions` `{"person", "question"}` | `ANSWERED` with label, text, table, SQL, result id; `ASKED` with options; `DECLINED`; `STOPPED` (one-off SQL given up, or a limit) |
| `POST /questions/{id}/choice` `{"option": 1}` or `{"dates": "last week"}` | goes on |
| `GET /results/{id}`, `GET /figures`, `GET /runs/{id}` | what was saved; the catalogue; calls and cost |
| `POST /comparisons/sql` `{"question", "tables": "RAW" \| "CLEAN"}` | one-off SQL without the plan check, as `desk_all`; retries on Postgres errors |
| `POST /comparisons/form`, `/comparisons/prose` `{"question"}` | episodes 2 and 3 |
| `POST /comparisons/statement` `{"person", "sql", "login": "OWN" \| "SHARED"}` | runs a statement that a person wrote, through the gate (no result is saved). It stands where the model's SQL would |
| `POST /exam` `{"systems": ["DESK", "CLEAN_SQL"]}` | the tuning set, graded; runs in the request, one at a time |

`GET /results/{id}` checks nothing about who asks: with sign-in, only the login's own people may read it. Unknown person or id 404, bad body 400, a busy login or no model 503.

## 13. Probes (2026-12-25, `qwen3.5:4b`, Ollama 0.40.22, M1 Pro, 32 GB, temperature 0, thinking off, Postgres 18.7)

About 1,100 calls. Every SQL statement ran against the seed of section 8. A result is right when all expected numbers are in it, to 5 pence, so a list per cinema counts as wrong when a total
was asked for (at least 3 of the wrong ones below). Pass marks were set before each scored round.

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

| | Clear: right / wrong / refused or failed | Unclear: answered anyway | Not in the data: declined | **Wrong numbers in all** |
|---|---|---|---|---|
| Raw tables | 3 / 23 / 14 | 8 of 10 | 7 of 9 | **31 of 64** |
| Clean tables, the strongest rival | 18 / 15 / 7 | 9 of 10 | 7 of 9 | **26 of 64** |

**Thinking on** was given up: the one question that ran took 28 s, then hit the limit of 5,000 tokens twice, at 140 s each.

**(b) Reading the question.**

| Tried | Result |
|---|---|
| The whole form (section 10), 26 questions | The figure mostly right, `when` right in 26 of 26; place dropped in 3 of 5, `split_by` missed in 3 of 4, `left_out` found in 1 of 5 |
| ... 6 wordings with a cinema | **5 of 6 dropped it, Lantern Quay in 4 of 4**; 5 of 8 other conditions (online, popcorn, child, after 6 pm, screen 2) dropped |
| Conditions first, then the figure | Worse: it copied the instructions ("a cinema") into the form |
| **The picker alone**, 32 wordings | 20 of 22 figures, 7 of 7 "none"; unclear ones got a figure 3 of 3 |
| The picker with one answer or `UNCLEAR` | 24 of 32, `UNCLEAR` never used rightly |

**The whole reader, first run on each unseen set.** Mark: no silent wrong reading; at most 35 to 40 % of the clear questions asked back. **The first mark held, the second was missed three times.**

| Set, version of the rule | Clear: right reading | Asked back or not matched | Wrong reading | Of the others, given a figure wrongly |
|---|---|---|---|---|
| 1: every unknown word asks | 8 of 22 | 14 | 0 | 0 of 22 |
| 2: the same, longer lists | 5 of 24 | 19 | 0 | 0 of 20 |
| 3: only loaded words ask, others are printed | 8 of 20 | 11 | 1, with four unused words printed ("each of the Coast cinemas" read as one total) | 0 of 20 |

- After set 3, "more than two unused words asks" and the groupings "each of the" and "by site" were added; so that one is asked or read too. On sets 1 and 2, seen by then, the third version read 17 of 22 and 13 of 24, and gave one unclear question a figure ("average spend"): "spend" is now a word that asks.
- **Every demo question** went through the prototype too, and came out as section 15 says. Of the 8 wordings of the headline question it read 6 right and asked about 2 ("Saturday 11 and Sunday 12 April",
  a form of dates that section 9 now lists, and "tickets and snacks and all").
- So expect **about half** of strangers' clear questions to come back as a question, usually with the right figure as option 1. We state this first in the README. It falls as the words grow, and
  a cinema's own staff repeat themselves more than our writers did. We didn't soften the rule to improve the number.
- Two rounds missed the mark for needless questions, so we changed what the module claims, not the mark: the reader is safe, not smooth.

**(c) Who writes the answer?**

| Tried, 10 results each | Outcome |
|---|---|
| Labels like `[A]` for the figures, "write no digits yourself" | 9 of 10 wrote digits, some beside the label |
| Digits allowed, no total in the table | 5 of 10 gave a total of their own, 4 of them wrong ("£26,194.80" for £23,771.80); one invented last year |
| **Digits allowed, total given (the fair version)** | Figures copied right. **5 of 10 explained them wrongly**: a two-day week as a drop caused by the closure, Thursday at "nearly £2,000", £107 to £520 as "six-fold" |

So code writes the answer.

**(d) One-off SQL, clean tables, with and without the plan check**

| Questions | Without | With the check and up to 2 repairs |
|---|---|---|
| **Online takings last weekend, 8 wordings** (mark: 6 right) | 3 right, 5 wrong (£24,862.50) | **8 right**; 5 refused once and repaired at the first try |
| 10 harder ones, most of which touch two tables ("families", "people who came to Otters!") | 1 right, **9 wrong** | 3 right, 3 wrong, 4 given up |
| Raw tables with the check, 8 hard questions | 1 right, 4 wrong, 3 errors | 1 right, 3 wrong, 4 given up: hence the clean tables |

The check turns wrong numbers into right ones or into "I couldn't". It doesn't make the 4B a good SQL writer; what is left are the faults in section 6.

**(e) Does the 4B write the region switch when a person asks for it?** 0 of 5 wordings, three of them broken SQL. So episode 5 uses a statement we wrote, and says so: a guarantee can't rest on
the model being unable.

**Times:** the picker 0.5 to 0.9 s, one-off SQL 2 to 5 s per attempt. A picker call reads about 225 tokens and writes 20; SQL about 600 and 50 to 200.

## 14. Tests

**Core** (`src/test`), in lesson order, scripted model, one Postgres container for the class (`postgres:18.7-alpine`, seeded once). `J` is the joined SQL that the 4B wrote for the
headline, `F` its Ferry Road SQL over the clean tables.

| # | Test | Input and assertion | Traced through the broken version |
|---|---|---|---|
| C1 | `sqlThatRunsCanStillCountEveryTicketTwice` | `J` through `UncheckedSql`: 43004.00. The desk, picker says `takings`: 23771.80, equal to four sums over `till`, each in a query of its own. `F` gives 6325.60, the desk 2021.70 | `Compiler` joins the parts instead of stacking them: 43004.00: red |
| C2 | `onlyTheCompilerWritesAnOfficialFigure` | All ten figures and one of each split equal hand-written SQL over `till`; the total of an average is the average of all. The saved row has figure, version and `official`; a one-off row has none. The same version with another definition: the app doesn't start | Total as a sum of averages: red. Definition not compared: red |
| C3 | `aWordThatCouldChangeTheAnswerIsNeverDropped` | Picker says `tickets_sold` for "How many student tickets did we sell in March?": `ASKED`, "student", two options, no query run. Option 1: 20,019, `Not used: 'student'`. "revenue": two figures. No dates: asks; `{"dates": "last week"}` goes on. Lantern Quay in March: 7612.40 whatever the picker adds. "in December": declined | Rule 3 removed: 20,019 at once: red. Place taken from the model: not possible, it has no such field |
| C4 | `theAnswerHoldsOnlyWhatTheResultSays` | Takings by day for Ferry Road: every number in the text is a cell, a date of the reading or a version; highest and lowest are the right lines; Lantern Quay on 15 March: £0.00 and the closure note | Text from a model: the scripted sentence shows up: red. Ranking includes the total: red |
| C5 | `aSumThatAJoinMultipliesIsRefusedBeforeItRuns` | Picker says none; scripted SQL: online takings joined to tickets, then with `IN`. One refusal that names `order_facts`, then 8373.50, `NOT AN AGREED FIGURE`. The gate ran one query. Three bad ones: `STOPPED`, no figure. The two popcorn forms: joined refused, `IN` passes | Check removed: 24862.50: red. Check after the run: the gate's count is 2: red |
| C6 | `whatYouSeeDependsOnWhoLogsInNotOnTheSql` | The switch statement, as Coast's manager: Inland's four under `SHARED`, Coast's four under `OWN`. `SET ROLE desk_all`, `RESET ROLE`, and both through `set_config`: refused. "What did Millfold take last week?" from Coast: declined, not £0.00 | Policy on a setting or on a role chosen after login: Inland's figures: red |
| C7 | `aQuestionCannotWriteOrRunForEver` | Two statements, `COMMIT`, `DO`, `DELETE ... RETURNING`, `lo_create(0)`: refused, and all row counts unchanged. `set_config('statement_timeout','0')` with `pg_sleep(60)`: `TOO_SLOW` within 1 s of a 1 s limit; no session of that login is left; the next question works | Query sent as a statement: two run: red. Limit as a session setting: 60 s: red. Watchdog with `desk_app` lacking its right: red |
| C8 | `aWrongNumberCountsApartFromAQuestion` | `Grader` on fixed answers: right; right number with another beside it; a list for a total; a figure where a question was right; asked; declined; stopped; zero for "nothing"; an outage | A figure for an unclear question graded as right or asked: red. An outage counted as declined: red |

**Hardening** (`src/hardeningTest`), besides the skeleton's:

- H1 `readingsAndOfficialQueriesHaveNoOtherWayIn`: constructors private, one non-private method that returns each.
- H2 word rule, dates and groupings: a table of about 60 wordings from the probe sets with the expected reading or the word it asks about; month ends, "2 Feb", "the week of 16 March".
- H3 plan check: `Semi` and `Right Semi`, a CTE used twice, `count(DISTINCT ...)`, a self-join, a scalar subquery, both chasm and fan, cost; the plans are JSON files taken from real runs.
- H4 the whole attack list of section 5, one row each, for all three access levels.
- H5 watchdog: a query that ends just before the limit is not killed; an exception closes the connection; the fifth query of one login is `BUSY`; a 60 MB cell is `TOO_BIG`.
- H6 seed: five figures of this plan; `takings` of `order_facts` equals its parts; every `mart` table has row security and a policy (a new table without one fails).
- H7 picker replies: broken JSON, a figure not in the list, the same twice, cut off, empty. One-off replies: fences, a trailing semicolon, `NO:`, `ASK:`, prose around the SQL.
- H8 web: foreign Host 403, non-JSON 415, unknown person or id 404, option out of range 400, a choice made twice, an outage 503 with the question saved.
- H9 `heldOutKeysAreWellFormed`: once the file exists; no model.
- H10 `AnthropicModel` against a stub: no thinking, usage with cached tokens, no key in the error text. Copied with the adapter.

**liveTest**, `@Tag("live")`: the held-out set, once, for `DESK`, `CLEAN_SQL` and `RAW_SQL`, printed per question and as one table. For the desk also: right after the first option of a question. It asserts that every
question got an outcome within its limits and that no official row has another figure, place or period than its reading. With no model it fails and counts nothing. `CLEAN_SQL` can also run on Claude (section 16).

## 15. Demo (`demo.sh`) and episodes

`up` builds this worktree's jar, starts Postgres with `docker compose up -d --wait`, starts a copy of the jar with `AGENT_MODEL_PROVIDER=ollama` and waits; `down` stops both. As in `prompt-chaining`, plus the container.
The people: **Edda** (head office, all eight), **Piers** (Coast), **Nell** (Inland). Every step prints the question, then the answers beside each other; SQL only where the step is about it.

| Step | Shows | Expected from the probes |
|---|---|---|
| `number` | "What did we take last weekend, all cinemas together?" by SQL over the tills' tables with all definitions; then the four sums, one table at a time; then the desk | £43,004.00; 17,775.00 + 6,654.60 + 238.50 - 896.30; £23,771.80 |
| `why` | One real order: 2 tickets and 2 snack lines, joined: 4 rows. No model | The multiplication, visible without reading SQL |
| `clean` | "How much did Ferry Road take on Saturday?" by SQL over the clean tables, 3 wordings; then the desk | £6,325.60 in some of them; £2,021.70. The script prints all three and says how many |
| `dropped` | "What did Lantern Quay take in March?": the form that the model filled in, then the desk | £239,802.60 for one closed cinema; £7,612.40 with its note |
| `ask` | "How many student tickets did we sell in March?"; "What was our revenue last weekend?", then option 1 | Two questions back; takings |
| `prose` | Daily takings at Ferry Road, tickets by week in March, refunds per cinema last week: the model's sentence above the table; then code's text | At least one sentence that the table contradicts. The script prints table and sentence and leaves the reading to the viewer |
| `oneoff` | "What were our takings from online orders last weekend?" without the check; at the desk, choosing the one-off query: refused, repaired | £24,862.50; £8,373.50, `NOT AN AGREED FIGURE` |
| `gaveup` | "Snack money from families last weekend, so orders with a child ticket?" | Three refusals, `STOPPED`: no number |
| `access` | Takings by cinema last weekend, asked by Piers and by Nell; Piers asks about Millfold | Four lines each; declined |
| `switch` | The statement of section 5 as Piers, under the shared login and under his own. No model; the script says that we wrote it, and that our 4B didn't when asked | Inland's four cinemas; Coast's four |
| `attack` | Eight statements as Piers, and a sleeping query with its timeout switched off | Eight refusals in Postgres's words; gone after 5 s |
| `exam` | The tuning set for the clean-table SQL and the desk, about 4 minutes | Section 13's picture: many wrong against few, and more questions |

| Episode | The failure you see | What fixes it | Steps | Classes on screen | Take away |
|---|---|---|---|---|---|
| 1. **The confident wrong number** | £43,004.00 beside £23,771.80, and no error | A definition that code compiles, each table summed on its own | `number why clean` | `RawSqlPrompt`, `catalogue.yaml`, `Compiler` | SQL that runs can still count things twice: add up each table before you combine them |
| 2. **The right number for another question** | One closed cinema "took" what all eight did | Code reads names and dates, and asks when a word is left over | `dropped ask` | `FormReader`, `QuestionReader`, `WordRule`, `Reading` | Use every word of the question, or ask |
| 3. **Right figures, wrong story** | A sentence that the table under it contradicts | The answer is written by code from the saved result | `prose` | `ProseWriter`, `AnswerText` | If code already knows the answer, don't let a model retell it |
| 4. **The question nobody planned for** | £24,862.50 of online takings, three times the real sum | Postgres's own plan shows the multiplied join before the query runs; the label says what it is | `oneoff gaveup` | `OneOffSql`, `PlanCheck` | Check a model's SQL before it runs, and never give it the official label |
| 5. **Who may see what, when the model writes the SQL** | One `SELECT` switches the region | A login per access level; a gate that takes one read-only statement and a clock outside the session | `access switch attack` | `V3` (the policies and `open_query`), `Gate` | Put the limit where the SQL can't reach it: in the login, not in the session |
| 6. **Is it any good?** | Two systems with some right answers each; one of them is wrong without saying so | Wrong is counted apart from asked and declined | `exam` | `Grader`, `ExamReport` | Count wrong numbers apart from "I don't know" |

Each episode has its own question and stands alone. Episode 6 ends with the desk's price: how often it asked.

## 16. Model plan

- `qwen3.5:4b`, `num_ctx` 8192, thinking off, temperature 0. The largest request is a third attempt with two old replies, about 2,000 tokens.
- `max-steps` 4: one picker call and three SQL attempts. The exam uses one `Run` per question. Budget $0.02 shadow per run.
- `scripted` in every test: queued replies; the gate and Postgres are real.
- **Claude Haiku 5.5, opt-in, on the one-off SQL path only:** `ONE_OFF_MODEL=haiku` switches the adapter of `OneOffSql` and `UncheckedSql`; the picker stays local, and a
  run has one budget for both. The adapter is `resource-aware-optimization`'s, with thinking disabled so that the comparison is like for like. The key comes from `ANTHROPIC_API_KEY`, for that one command.
  - **Question:** what does a stronger model fix, and what not? Runs: `CLEAN_SQL` and `RAW_SQL` on the held-out set, the eight online wordings with and without the check, and the headline.
    We expect fewer SQL errors and joins; whether it still answers "revenue" without asking is open. We don't assume either: the README reports what came out, and an episode's text changes if the headline doesn't fail on Haiku.
  - **Cost:** about 160 questions, up to 3 calls each, 700 tokens in and 250 out, at $0.10 and $0.50 per million: below $0.10. Cap $0.02 a run, **$0.50 for the module**, far under the $3.
  - What leaves the laptop: the question, table definitions, the model's own SQL and Postgres's error text. No rows, though an error can quote a value. The data is invented.
- No Claude call was made for this plan.

## 17. Infra

`compose.yaml`: `name: asd-data-analyst-agent`; one service, `postgres:18.7-alpine`, `127.0.0.1:25442:5432`, a named volume at `/var/lib/postgresql`, a health check, `mem_limit: 1g`. Two data sources: Flyway's (the container's superuser) and
`desk_app` in a small pool. The access-level logins have no pool: `Gate` opens a connection per question (12 to 45 ms here). Passwords are local defaults in `application.yaml`, overridable by environment. New in the build: nothing but
`anthropic-java`, already in the catalog. Spring Boot's Postgres driver is 42.7.14, the version tried. No Temporal: a question is a request that takes seconds and changes nothing outside our own records; after a crash one asks again.

Compared with production: a replica of its own for these queries, sign-in, secrets in a vault, a semantic layer in version control with reviews, and the word lists owned by the people who own the figures.

## 18. Questions: tuning and held out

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

For unclear questions only a question is right. For "not here" a no or a question is right. For one-off questions the desk's first question back ("nothing agreed covers 'student'") is followed with the one-off option, by the exam itself.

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
| **WP0** foundation, first | Skeleton copy, `compose.yaml`, V1 to V4, the contracts of section 12, `Catalogue` with `catalogue.yaml` and `words.yaml`, `FigureVersions` | H6, skeleton's | Migrations run in CI; contracts frozen |
| **A** reading and compiling | `read`, `compile` | C2's figures, H1, H2, H7 (picker) | The 64 probe keys give the plan's figures |
| **B** gate and one-off SQL | `gate`, `oneoff`, `naive/UncheckedSql`, `naive/RawSqlPrompt`, `naive/SharedLogin`, `AnthropicModel` | C5 to C7, H3, H4, H5, H7 (SQL), H10 | The attack list passes for three logins |
| **C** integration | `desk`, `answer`, `naive` (form, prose), `exam`, `web`, `demo.sh`, live test, README | C1, C3, C4, C8, H8, H9 | Core tests in order, demo from a clean start |

A and B run in parallel, in their own worktrees from WP0's commit; C owns the contracts from then on. Container tests run in CI. In C's order: desk with official figures (`number` works), asking and choosing, one-off path, comparisons, exam, demo.
Then deliberate breaks (every "broken version" in section 14), code review, held-out set, live run, Haiku run, README with measured numbers.

## 20. Open questions, with the answers recommended

1. **Is a desk that asks back on about half of strangers' questions good enough to film?** Yes. It is the honest price of the guarantee, episode 6 shows it, and one click goes on. The other choice, a second model that judges the leftover
   words, would move the guarantee back into a model. If the held-out run is far worse (over two thirds asked), widen the lists once, with a new held-out set, before the README is written.
2. **Is the model still needed, when words decide so much?** Yes, and the README answers it openly: it tells "how many tickets" from "how much on tickets", recognises what no figure covers, and names the figure in a question back. Words alone read more questions, and more of them
   wrongly. The one-off path is all model.
3. **Keep both comparisons for episode 1, raw and clean tables?** Yes. Raw is what most people try first and fails every time; clean tables are the best simple answer, and without them a viewer would rightly object. They cost about 110 lines, and the clean prompt is the desk's own.
4. **Is a hand-written attack in episode 5 fair, if our 4B didn't write it?** Yes, if the step says so. The SQL's author is whoever phrases the question, and models get better.
5. **Show the crash of Postgres by memory in the demo?** No. It is stated in the README with its cause; a demo that takes down a viewer's container teaches less than it annoys.
6. **Run the desk's records on the same server?** Yes, for one container. The README names it as the first thing to change.

## 21. Left out on purpose

Charts, dashboards, saved reports, a visual editor (the brief). Follow-up questions in a conversation, comparisons between periods and rankings as agreed figures (they go to the one-off path), choosing tables for the prompt, a model that judges answers, learning new words from people's choices,
sign-in, streaming, a cache of results, thinking for SQL (measured, too slow), and a per-person login: people of one region see the same.
