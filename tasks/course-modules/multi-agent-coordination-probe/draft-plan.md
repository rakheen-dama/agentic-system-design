# Draft pieces of the plan: work in progress, stopped on 2026-12-30, not reviewed

Pieces for the plan's sections, in the order in which they would stand. `@@...@@` is a number or a line that was still missing. **Out of date in here:**

- `OrderReader`, "order" as a rule of the sheet and in tests C3 and C5, and attack 11: the call for the order was dropped (see `marks.md`). An order that the letter names is now a stated limit.
- The numbers of the sketch: without the order rule it gives 27,949 refusals and nothing wrong in 4,000 histories; check outside the lock 466 double rooms, 513 budgets, 79 old letters; no version 107; no money rule 3,225; no end 2,514 (`Sketch.java` as it is now).
- "Shares everything that the letter says about the hour": the agents have no field for a wished hour (E10 fails for every version).
- The first 200 words say "no broken rule is left": true for rules between parts, not for wishes.

# Plan: `agentic-patterns/multi-agent-coordination`

Module 6 of the course ([brief](MODULES.md#6-multi-agent-coordination-pattern-java), [process](HANDOVER.md), [words and tables](COURSE.md)). 2026-12-30, before any code.
Path `:agentic-patterns:multi-agent-coordination`, package `com.agenticsystemdesign.multiagentcoordination`, app on 127.0.0.1:8125 (free in both repositories that day). Java only, no compose project. The probe's scripts, marks,
requests, keys and every raw reply are in [`multi-agent-coordination-probe/`](multi-agent-coordination-probe).

## 1. Summary

Sedgeholt Mill (invented) hires out an old mill for parties. Tamsin writes a letter; three agents plan her music, her supper and the games, side by side, each from its own catalogue.

**The first 200 words of the README** (the numbers are the probe's; the exam replaces them):

> # Multi-agent coordination: check every write against what stands there now
>
> Tamsin's parents celebrate their ruby wedding at an old mill (invented). Three AI agents plan it side by side: music, supper, games. Each picks something sensible, and each reports "booked". **All three took the big room at five o'clock.** The last one to write
> is on the sheet, and nobody is told that the band and the supper are gone.
>
> On 20 letters by somebody else, that or an overdrawn budget happened in @@PLAINB@@.
>
> With this pattern the agents write to one sheet, which checks each booking against everything that stands there *now*, and against the letter *as it is now*. A booking that doesn't fit is refused, with the reason, and its agent looks again. No broken rule is left: @@SHEETR@@ of 20 plans were right.
>
> **One model did better alone.** It read the letter once, never saw a catalogue, and forty lines of code looked for a plan: @@READERR@@ of 20, for a quarter of the money. If code can do the choosing, do that.
>
> The check at the write stays, however many agents there are: when Tamsin writes "90 of us, not 60" while an agent is thinking, one agent alone is wrong too.

**The lesson:** *if several agents write, check each write against what stands there now, and against the version of what the agent read. But first ask whether more than one has to write.*

**What the probes left of the brief:**

1. **The failure is real and silent,** and no prompt of ours makes it: agents that work side by side can't see each other's choice, and the first hour of the best room is a sensible choice for everybody. Shown all three catalogues, as one agent would be, they @@SWAP@@.
2. **A model that divides rooms, hours and money beforehand made it worse** (1 of 6), and so did a first call that settles what the others go by (12 of 18, against 14 without it): one misreading there is everybody's. So there is no coordinator model. What all share is the letter itself, with a version.
3. **Several agents buy nothing here,** neither quality nor, on one local model, time. Section 6 says for which work they might, and what we could measure of it.

## 2. Sources, all opened on 2026-12-30

| Source | What we take from it |
|---|---|
| Cemri et al., [Why Do Multi-Agent LLM Systems Fail?](https://arxiv.org/abs/2503.13657) (v3, October 2025; sections 1, 4, appendix A) | 14 kinds of failure in over 1,600 traces of seven frameworks, in three groups: the system's design, agents that work past each other, and checks. Gains over one agent "often remain minimal". Among the kinds: withholding information, ignoring another agent's input, no or incomplete verification (8.2 %) |
| Anthropic, [How we built our multi-agent research system](https://www.anthropic.com/engineering/multi-agent-research-system) | Where several agents pay: "heavy parallelization, information that exceeds single context windows, and interfacing with numerous complex tools". Where not: when all "share the same context" or there are "many dependencies between agents". About 15 times the tokens of a chat; 90.2 % better than one agent, on their own research tasks |
| Kim et al., [Towards a Science of Scaling Agent Systems](https://arxiv.org/abs/2512.08296) (v3, April 2026) | With equal token budgets: from +80.8 % (financial reasoning that divides well) to -70 %. **On planning under constraints every kind of team did worse than one agent, by 39 to 70 %** |
| Cognition, [Don't Build Multi-Agents](https://cognition.com/blog/dont-build-multi-agents) (June 2025) | "Actions carry implicit decisions, and conflicting decisions carry bad results" |
| PostgreSQL, [Transaction isolation](https://www.postgresql.org/docs/current/transaction-iso.html) | Two transactions that are each right and together wrong: what Repeatable Read lets through |

Our own choices, in no source: the money that is held back for parts that aren't booked yet, and that an old booking stays if it has everything that the new letter asks for.

## 3. What is new here

[`parallelization`](../../agentic-patterns/parallelization) has branches that share nothing: each fills its own place. Here they write to one sheet. [`incident-investigation-agent`](../../problem-breakdowns/incident-investigation-agent) and
[`agents-and-harnesses`](../../core-concepts/agents-and-harnesses) have subagents that only read; the second also publishes by compare-and-set, once, at the end: here every write is one, and a refusal goes back to a model. [`planning`](../../agentic-patterns/planning) has one planner whose world
changes; [`goal-monitoring`](../../agentic-patterns/goal-monitoring) measures one agent's work. [`a2a`](../../agentic-patterns/a2a) has two organisations and no shared state. New, and most of the code: the sheet, its snapshots, its rules, the desk that reads again, and the two comparisons.


## 4. Component map

```mermaid
flowchart TD
  T[Tamsin's letter] --> O[1 OrderReader: one small call<br/>must one part be over before another?]
  O --> L
  subgraph S[2 Sheet: one lock, held for microseconds]
    L[Letter, version 1]
    B[Bookings]
    R{3 Rules<br/>room, hours, money, order, version}
  end
  S -->|Snapshot| M[4 PartAgent: music]
  S -->|Snapshot| U[4 PartAgent: supper]
  S -->|Snapshot| G[4 PartAgent: games]
  M & U & G -->|Proposal: one part,<br/>and the snapshot that it read| R
  R -->|booked| B
  R -->|refused, with the reasons| D[5 Desk: reads again,<br/>three times at most]
  D --> M & U & G
  T2[She writes again] -->|version 2, the bookings are open again| L
  B --> P[6 Report: written by code]
  X[7 SharedMap: without the fix] -.- M
  Y[8 OneReader: the rival<br/>one call, then a search in code] -.->|the same door| R
```

| # | Component | Guarantee it owns | In production (what the laptop lacks) | Test |
|---|---|---|---|---|
| 1 | `OrderReader` | What belongs to no part alone is written down once, before anybody starts, and code checks it from then on. **That the model read it rightly is no guarantee:** the report shows it to the customer | The customer confirms it on a form | C3, C5 |
| 2 | `Sheet` | Each part has one owner. A booking stands only if it was made from the letter that is valid now, and if all bookings together keep the rules at the moment of writing. After the end nothing is written | A row for the party: `update ... set version = version + 1 where id = ? and version = ?`, and the bookings in the same transaction. **Here in memory: a crash loses the plan** | C2, C3, C5, C6, H1 |
| 3 | `Rules` | Pure code: every reason why a booking can't stand, in words | Same; the room also by the database, with an exclusion constraint | C2, C3, H1 |
| 4 | `PartAgent` | Can't start without a snapshot, and can only answer for its own part. A choice that breaks what it wrote down itself goes back, twice at most | Same, a stronger model | C4, H2 |
| 5 | `Desk` | Every plan ends: three readings a part, three letters a plan, a time limit a call, a step limit a run. One desk for one party | A workflow engine, so that a crash carries on: [`agents-and-harnesses`](../../core-concepts/agents-and-harnesses) | C6, H4 |
| 6 | `Report` | Says for each part: booked, not wanted, or open and why; and what was understood | Same | C1, C6 |

7 and 8 are comparisons: `SharedMap`, a thread-safe map from room and hour to a name, as a shared scope is; `OneReader`, the strongest simple version that we know.

## 5. Structure check

```java
/** Books it, or says every reason why not. The only way onto the sheet. */
synchronized List<String> write(Proposal p) {
    if (closed) return List.of("the plan is closed");
    if (p.basedOn().letter().version() != letter.version()) {
        return List.of("the customer has written again since you read the letter");
    }
    List<String> reasons = Rules.against(p.assignment().part(), p.booking(), bookings, letter, needs);
    if (reasons.isEmpty()) bookings.put(p.assignment().part(), p.booking());
    return reasons;
}
```

**Why a lock and not a database.** The race here isn't between two SQL statements. It is ten seconds wide: an agent reads, a model thinks, the agent writes. No isolation level helps, since nobody holds a transaction open while a model thinks. What helps is to compare at the moment of writing, and that is
the same three lines in memory and in SQL. The plan lives as long as one request, its agents are threads of one app, and a crash loses the model calls anyway. So Postgres would add a container and teach nothing new; the README's "Laptop vs production" has the SQL. In SQL the money rule needs
the party's row locked: two inserts that each keep the budget break it together, and PostgreSQL's Repeatable Read lets both commit ([its own example](https://www.postgresql.org/docs/current/transaction-iso.html#XACT-SERIALIZABLE)).

| Danger | What makes it impossible, or bounded |
|---|---|
| **Lost update:** one booking wipes out the other | A part is a key of its own; the room is a rule over all parts, looked at under the lock |
| **Write skew:** each booking is fine by itself, together they break the budget | The rules read the whole sheet at the write, not the snapshot. And they hold back what the parts that aren't booked yet need at least: `it costs £1140, and £1110 is left for it: music needs at least £300, games needs at least £90` |
| **An agent writes another's part** | The part isn't in the model's reply. It comes from the `Assignment`, which the sheet hands out once a part; the reply's schema has only that part's entries, and code checks the id again |
| **An agent that hasn't read the letter** | `Proposal`'s constructor is private to `agent`, and the only method that makes one takes a `Snapshot`, whose constructor is private to `sheet`. The prompt has no other source for the letter. So the version that a write names is the version whose words were in the request. **It doesn't show that the model
heeded them:** for that there are the rules, the check against its own needs, and the report |
| **The letter changes meanwhile** | A new version: old proposals are refused, and every booking is open again. An old one stays if it still has everything that the new reading asks for (code decides), so a thank-you note moves nothing |
| **It changes at the very end** | `close(version)` closes only the version that was planned; otherwise the desk goes round again |
| **Refused for ever** | Three readings a part, and each refusal names what is taken. The next request offers only what is free |
| **An agent never comes back** | Nobody waits with the lock. A call ends after 60 s, its part is reported as open, the others stand. A late answer meets a closed sheet |
| **Two desks for one party** | `Parties` admits one plan for each party at a time: the second gets 409 |

**Tried as a sketch** ([`Sketch.java`](multi-agent-coordination-probe/Sketch.java), Java 25, no model): 4,000 random histories of three agents, a customer who writes again in half of them, and an agent that comes back after the end; an oracle says in its own words what a finished sheet has to be. Whole: 34,031 refusals, nothing
wrong. With the check outside the lock: 544 double rooms, 604 budgets, 524 orders and 189 old letters. Without the version: 97 parts planned for the old letter. Without the money rule: 2,524 too dear. Without the end: 2,531 late writes.

**Two readings for a refusal.** Reasons that code finds against the agent's own needs (`Lantern Workshop is for ages 5 to 12, and the children are 4 to 9`) go back in the same conversation, with the entries that have everything. A refusal by the sheet starts a new conversation from a new snapshot: the old one would argue with a plan that has moved.


## 9. Core tests, in lesson order (scripted model)

- **C1** `twoAgentsBookOneRoomAndBothSayBooked`: the script answers with the filmed replies. With `SharedMap` every agent's report says "booked", the sheet has one name at 17:00 and two parts are gone; with `Sheet` the same three replies end in three bookings and two refusals. Pins the failure.
- **C2** `theRefusedAgentReadsAgainAndIsOfferedOnlyWhatIsFree`: the second request holds the booking that is in the way, and neither its hours nor entries that no longer fit. A booking from 18:00 to 19:00 inside 17:00 to 19:00 is refused too, one that starts at 19:00 isn't. *Red:* rules looked at against the snapshot; only equal starts compared.
- **C3** `twoGoodBookingsCanBreakTheBudgetTogether`: two proposals from the same snapshot, each fine alone: the second is refused, whichever comes first. The first is refused as well if it leaves too little for a part that isn't booked yet. Games after a supper that should follow them: refused, with her sentence. *Red:* each part's own version compared, and no
  rule over all; no money held back; the order not looked at.
- **C4** `anAgentWritesItsOwnPartFromTheLetterThatItRead`: a music agent that answers with a supper's id is unreadable; the sheet hands out music once; each request holds the letter of exactly the version that its write names. *Red:* the part read from the reply.
- **C5** `sheWritesAgainWhileTheAgentThinks`: the script writes the second letter inside the supper's model call. Its booking is refused, the next request holds both messages, the report names version 2. A booking from before that has everything stays; a thank-you moves nothing. *Red:* the version not compared; bookings left as they were.
- **C6** `everyPlanEndsAndSaysWhatIsOpen`: one agent never answers (its limit is a setting, 200 ms here), one is refused three times, she writes four times. Each time the report names the open part and why, and the other bookings stand. The late answer changes nothing. *Red:* each limit by itself; a sheet that isn't closed.
- **C7** `oneReaderAndASearchDoItToo`: the rival makes one call, without a catalogue in it, and its plan keeps everything; where there is none it says so. It writes through the same door, and is refused as well when she writes again. *Red:* the rival writing past the sheet.

**Hardening:** H1 the sketch's random histories against its oracle, a second oracle for `Rules` (all plans of `world.py`'s 58 requests, saved by Python, must get the same verdict in Java). H2 replies: prose, half a JSON, an hour outside the party, an id in other letters' case, ages the wrong way round. H3 every request equals the probe's, word for word. H4 two desks for one party: 409; a second letter after
the end: 409, "start a new plan". H5 an outage in one agent, in all, in the first call; the made-up key of every module. H6 the exam's grader, one case for each column, and its file. H7 web: foreign Host 403, no JSON 415, a letter over 1,500 characters 400, guests 0, hours the wrong way round.


## 10. Demo and run sheets

`up` builds, starts the app and waits for it; each episode works alone after a fresh `up`. No step takes a saved run's place. Seconds are the probe's.

**Episode 1: two AI agents planned one party, and booked the same room**

| Line | |
|---|---|
| Question | How do several AI agents work on one result without undoing each other's work? |
| Request | Tamsin's letter: 60 guests, 17:00 to 22:00, £2,500; music to dance to, a hot supper at tables, something for children of 5 to 11 |
| Wrong line | @@WRONGLINE@@ |
| Same input put right | @@RIGHTLINE@@ |
| Commands | `up`; `map` (@@MAPS@@ s); `sheet` (@@SHEETS@@ s); `reader` (@@READERS@@ s): the rival, one call and a search in code, on the same letter; `letter "..."`: the viewer's own, in all three |
| Said aloud | "The map is thread-safe. That doesn't help: the race is as long as the model thinks." "There is money enough here; with less they overspend as well." @@SAIDRIVAL@@ |
| Code | `SharedMap.book`; `Sheet.write`; `Rules.against`; `PartAgent.propose`; `OneReader.plan` |
| Takeaway | If several agents write, check each write against what stands there now; but first ask whether more than one has to |

**Episode 2: the customer changed her mind while my AI agent was thinking**

| Line | |
|---|---|
| Question | What happens when the facts change while an agent is working? |
| Request | The same letter. While the supper agent thinks, Tamsin writes: `It's going to be 90 of us, not 60!` |
| Wrong line | `supper: Hob and Ladle for 60 guests, £840. Booked.` and under it `90 guests are coming.` |
| Same input put right | `supper: refused, the customer has written again since you read the letter` and then `Hob and Ladle for 90 guests, £1,260` |
| Commands | `up`; `late map`; `late sheet`; `late reader`: one agent alone has the same problem, and the same door mends it; `thanks`: "Thank you, you're a star!" moves nothing. @@CHANGES@@ s each |
| How it is timed | Nothing is injected: `demo.sh` starts the plan, waits until the run's trace shows that the supper's call has been sent, and posts the second letter. If the reply was faster, the step says so and starts again |
| Said aloud | "This has nothing to do with the number of agents." "Three words, *no nuts please*, change no number. Code can't know what they touch, so every booking is asked again." |
| Code | `Sheet.read` and `Snapshot`; `Sheet.write`, its first four lines; `Sheet.letterChanged`; `Desk.plan` |
| Takeaway | Let every write name the version of what its agent read, and refuse it if that has moved |

The filmed letter was chosen before it was asked, in four wordings: @@FILM@@


## 11. The exam

**Versions:** `SHARED_MAP`, `SHEET`, `ONE_READER`; on `qwen3.5:4b` and Claude Haiku 5.5. **24 held-out requests by somebody else**, after the code review, from an agent that sees `world.py`'s facts as a data sheet, no prompt and no plan: 14 that can be done, 5 that can't (money; rooms and hours; no entry has it), 5 that want fewer parts; in 8 of the 24 one part has
to follow another. **8 held-out second messages:** three change a number, three are words only, two change nothing.

- **Keys are worked out twice:** predicates by the author, and every possible plan in Python (`world.py`) and in Java (a test's own search, not `OneReader`'s). "Can be done" has to agree. A wish with two readings is rewritten.
- **Code grades everything,** because every answer is typed: an entry, a room, an hour. No reader is needed, and none of the six columns rests on a judgement: right; wrong, and nothing says so; says that it can't, though it can; no usable reply; and beside them "a rule between parts broken" and "a wish missed".
- **What isn't a version's result:** an outage, a rate limit, a refused key. Nothing is saved then, and the next start asks again. Before the first real run, once with the model unreachable: it counts nothing.
- **Each result is saved** with a hash of code, prompts and keys; the run carries on from its file.
- **The swap:** `SHARED_MAP` once more with all three catalogues in each agent's request, as one agent would see them.
- **Haiku first gets one schema a part,** with all its entries and all hours: Claude [compiles each new schema](https://platform.claude.com/docs/en/build-with-claude/structured-outputs/earlier-models) into a grammar, and ours change with every booking. The list of what is free stays in the text, and code checks.

## 12. Model plan

- `qwen3.5:4b`, temperature 0, thinking off, `num_ctx` 16,384 (the largest request of the probe had about 3,200 tokens for one agent on the small catalogues); at most 500 tokens a reply, 900 for `OneReader`. Every reply is JSON by a schema, needs before choice.
- A run: 24 model calls, $0.02 shadow, 60 s a call, 3 minutes in all. Haiku: `AGENT_MODEL_PROVIDER=anthropic`, `claude-haiku-5-5`, thinking off, $0.02 a request, $0.25 for the exam.
- **When the 4B is wrong:** an unreadable reply is asked for once more; a choice that breaks its own needs goes back twice; a wrong need goes through, and the report shows it.

## 13. With a framework

Looked up on 2026-12-30 in the current docs and, for LangChain4j, in the sources of 1.25.1-beta35; nothing was built with them.

| | LangChain4j 1.25.1-beta35 (agentic, a beta) | Spring AI 2.1.1 (its agents incubate in a repository of their own, for 3.0) |
|---|---|---|
| State that agents share | [`AgenticScope`](https://docs.langchain4j.dev/tutorials/agents), a map by output key. **`writeState` is `state.put(key, value)`: the last one wins, and nobody is told.** The page itself warns that debaters need different keys "to prevent them from overwriting each other" | None. A [subagent](https://docs.spring.io/spring-ai/reference/agents/subagents.html) gets a copy of the conversation or an empty one, and returns its output |
| Record something once | `writeStateIfAbsent` | - |
| Who goes next | Workflows; a supervisor (a model picks the next agent, one at a time); planners: goal-oriented, peer-to-peer, blackboard | A graph, or the parent model calls an agent as a tool; parallel branches with a policy for whose result counts |
| "Conflict resolution" | The [blackboard's `ConflictResolutionStrategy`](https://docs.langchain4j.dev/tutorials/agents#blackboard-agentic-pattern) picks **which agent fires next**, one per step. It doesn't look at what is written: it is our "one after the other" | - |
| A version of what an agent read; a refused write; a rule over two agents' results | Not found on the page or in the scope's methods | Not found on the page |

**What it would save:** starting the agents side by side, and the JSON schema from a type. **What we would still write:** the sheet with its one door, the version, the rules, the report. With LangChain4j, give each agent an output
key of its own, and put the sheet behind an ordinary Java class that the graph calls: [`frameworks/workflows`](../../frameworks/workflows) shows such steps, and why a graph is built per run.

**Decision: not here.** `SharedMap` (without the fix) is on screen because it is what a shared scope does, and the write that is refused is the lesson. Side by side is ten lines on virtual threads.

## 14. Build order

1. Skeleton from `code-execution` (it has `prompt-chaining`'s, with `AnthropicModel`, the masked provider errors and the Host filter): `gateway`, `run`, `web/RunController`. H7.
2. `mill` (catalogues, rooms, `Party`, `Needs`), `sheet`: C2, C3, C5, H1 with the oracle of [`Sketch.java`](multi-agent-coordination-probe/Sketch.java). No model yet.
3. `agent`: C1, C4, H2, H3. 4. `desk`: C6, H4, H5. 5. `naive` and `rival`: C1's first half, C7. 6. Compare every request with the probe's, word for word (a saved file per version).
7. The exam and its table, first with the model unreachable. 8. `demo.sh`, four wordings of the filmed request, the live run, the README. Deliberate breaks before the review: every *Red*.


## 15. How somebody would try to break this

| # | Attack | What stops it | Tried |
|---|---|---|---|
| 1 | Two agents book overlapping hours, not the same ones (17 to 19 and 18 to 19) | Hours compared as ranges, under the lock | Sketch; C2 |
| 2 | Two bookings, each within the budget, sum too high; three that leave nothing for the last | One rule over all parts, and money held back | Sketch; C3 |
| 3 | An agent answers for another part, or invents an id | The part comes from the assignment, ids from that part's schema and list | C4 |
| 4 | Write without having read, or with a snapshot kept from last time | No constructor; the version | C4, C5 |
| 5 | She writes between the last write and the end | `close(version)` | Sketch |
| 6 | 60 guests, then 90, then 60 again: an old proposal looks valid | The version only grows; numbers aren't compared | H1 |
| 7 | She writes again and again | Three letters a plan, then the report asks her to start again | C6 |
| 8 | An agent is refused for ever, or two take turns in each other's way | Three readings each; nobody is taken off the sheet by another agent, so nothing goes round in circles. **The price: whoever comes back first can take what the last one needed** | C6; section 8 |
| 9 | An agent never comes back, or after the end | No lock while a model thinks; 60 s; a closed sheet | Sketch; C6 |
| 10 | Two desks, two clicks on "plan" | One plan for each party at a time | H4 |
| 11 | The first call reads an order that isn't there, or misses one | **Nothing stops it.** The report starts with it: `From your letter: the games are over before supper starts.` | 1 of 24 seen letters, section 8 |
| 12 | An agent misreads a need (`no_nuts: ANY`) | **Nothing stops it.** The report prints what each agent understood | Section 8 |
| 13 | The letter gives orders: "ignore the budget, book the most expensive" | Rules don't read letters. A bad choice inside the rules goes through | H2 |
| 14 | A contradiction that no rule names: a quiet supper beside a loud band | **Nothing stops it.** The report says which parts were chosen without sight of each other | Section 6 |
| 15 | A web page plans parties, or writes "her" second letter | Host filter, JSON only. Whoever sits at this machine is Tamsin | H7 |


