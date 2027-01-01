# Multi-agent coordination: check every write where it lands

Three AI agents plan a ruby wedding at an old mill (invented): music, supper, games. The music agent takes the big room at five. So does the supper
agent. Both report "booked". **Only one of them is in the diary,** and neither agent is told.

> **Check each write against what stands there now, and against the letter that it was made from.**

Then the second booking is refused, and its agent looks again. No room is taken twice, no budget broken: a property of the code.

Of 24 unseen letters, a small local model got 4 right without the check and 14 with it; Claude Haiku 5.5 got 5 and 19.

**The check doesn't know whether the letter was understood.** A fifth to a half of the checked plans were wrong, and nothing said so: a band at four,
where the music "can't begin before eight".

**One model that only reads the letter, with a search in code,** got 12 and 17, for under a third of the team's money. Two letters apart ranks nobody:
on the 20 we had tuned on, it was one ahead.

It needs the check, too. While it reads, the customer adds: "nothing with gluten, please". Unchecked, she gets gluten.

## What to expect from it

An AI agent that had seen neither prompts nor design wrote the 24 letters: 14 can be done, 5 can't, 5 want only one or two of the three parts. Each
version planned each letter once, and code compared the plan with the letter's key. If a letter can't be done, saying so is right.

| Model | Version | Right | Wrong, and nothing says so | Says that it can't, though it can | A room or the budget broken | Calls | Seconds | Tokens read | Price |
|---|---|---|---|---|---|---|---|---|---|
| `qwen3.5:4b` | Three agents, one shared map (without the fix) | 4 | **20** | 0 | **19** | 3.4 | 18.5 | 5,848 | $0.0006 |
| | One reader, and a search in code (the rival) | 12 | **12** | 0 | 0 | 1.0 | 9.9 | 864 | $0.0002 |
| | Three agents, one after the other, checked | 12 | **10** | 2 | 0 | 3.7 | 20.1 | 5,779 | $0.0006 |
| | **Three agents side by side, checked (the team)** | 14 | **10** | 0 | 0 | 5.1 | 28.9 | 8,485 | $0.0009 |
| Claude Haiku 5.5 | Shared map | 5 | **19** | 0 | **18** | 3.2 | 1.5 | 8,997 | $0.0011 |
| | One reader | 17 | **7** | 0 | 0 | 1.0 | 1.8 | 2,677 | $0.0004 |
| | One after the other | 17 | **6** | 1 | 0 | 3.2 | 5.0 | 8,593 | $0.0011 |
| | **The team** | 19 | **5** | 0 | 0 | 4.3 | 3.6 | 11,895 | $0.0015 |

One run, 2027-01-01, thinking off, Apple M1 Pro with 32 GB, Ollama 0.40.26. Calls to price are per letter; the 4B's price is Haiku's for its tokens.
Every reply could be read, and no call failed. This prints the tables from [the saved results](exam) without a model, and names what was wrong with
each plan. `SHARED_MAP`, `ONE_READER`, `IN_TURN` and `TEAM` are the four rows, in this order.

```bash
./gradlew -q :agentic-patterns:multi-agent-coordination:examTable
```

**These numbers don't rank the three checked versions.** They are two letters apart, or none. On [the 20 letters that we had tuned
on](#where-the-other-numbers-come-from) it was the other way round: the one reader had 16 and 17 right, the team 15 and 16.

### Why a checked plan is still wrong

Of the 8 letters that name no order, no hour and no price for one part, each checked version got 7 or 8 right. Of the other 16 it got 4 to 7 on the 4B
and 9 to 11 on Haiku.

| What the letter said | Why it went wrong |
|---|---|
| "The music can't begin before eight", "please don't spend more than £300 on the music", "cold food this time" | Our form has no field for an hour, the price of one part or a cold meal, so no code can check it. On the 4B this was in 7 of the reader's 12 misses and 6 of the team's 10; on Haiku in 6 of 7 and 1 of 5 |
| "It should be over before the meal is served" | Each agent of the team plans one part, and no code checks the order between two: 3 of the team's 10 misses on the 4B, 4 of 5 on Haiku |
| First something for the kids, then a hot meal, then dancing | The one reader is asked for an order, and code keeps it. But it takes **one**: the second vanishes, and the report doesn't mention it. On the 4B it also overlooked the only order in 4 letters |

So the report prints what was understood, and what nobody checked: a hint for a person, which catches nothing by itself.

### When to use it

**Check every write when something can change while your model thinks:**

- the customer can write again while her letter is being read. [Episode 2](#two-episodes) shows it with one agent;
- somebody at the counter books by hand, or another team's agent does (our tests book by hand, no demo step does);
- your own agents work side by side on one result.

**One reader or three agents?** Start with one reader, because it costs less: one call, and 25 % of the team's price on the 4B, 29 % on Haiku. Then
measure both on your own letters, since ours don't tell you which one plans better. The reader needs catalogues that are data, so that code can
choose. If the parts already belong to different teams, the choice is made. Either way, keep the check.

**Don't when**

- the agents share nothing. Then put their results side by side: [`parallelization`](../parallelization);
- the worry is a misread letter. This check can't see that; a person can: [`human-in-the-loop`](../human-in-the-loop).

## Two episodes

| Episode | The wrong line | The same letter, put right | Steps, with seconds | Code on screen | Take away |
|---|---|---|---|---|---|
| 1. **Two AI agents booked the same room, and both said "booked"** | `... was told "booked" for 2 hours, and has 0.` | `music refused: MILL_FLOOR is taken: ...`, then three bookings | `map` 18, `team` 14, `reader` 9 | `SharedMap.book`, `PartAgent.answer`, `Sheet.write`, `Rules.against` | If several agents write, check each write where it lands, against what stands there now |
| 2. **My AI agent booked for a letter that had changed** | `in the catalogue: ... bread has gluten`, and below it `Nobody has read it:` with her second letter | `refused: Hob and Ladle ...: she has written again since her letter was read`, then a supper without gluten | `reader` 9, `stale` 8, `again` 17, `table` 0 | `StaleReader.plan`, `OneReader.plan`, `Sheet.write`, `Sheet.customerWrites` and `close` | Keep the check with one agent, too: what it has read can change while it thinks |

Seconds: in the episode's command below, starting with an empty prompt cache. A second run is faster.

Show `PartAgent.answer` down to `AgentPrompt.read`: one reading of the sheet, seconds of a model, one choice. The rest sends back a choice that
doesn't fit its own needs.

**Episode 1.** `map` prints what each agent was told, and then the diary:

```text
  supper: Hob and Ladle, MILL_FLOOR from 17:00. Booked.
  music: The Tin Larks, MILL_FLOOR from 17:00. Booked.
  ...
  MILL_FLOOR 17:00  The Tin Larks (music)
  MILL_FLOOR 18:00  The Tin Larks (music)
  ...
Hob and Ladle was told "booked" for 2 hours, and has 0.
```

**Customer and agents only hear "booked".** The diary and the line under it are for you, the viewer: our report looks into the map afterwards. The map
itself says nothing, so the exam counts these plans as "wrong, and nothing says so".

`team` sends the same letter to the same agents, but they book on a *sheet*: a class whose one way to book checks first. Whoever comes back second is
refused, music or supper:

```text
  supper  Roast and Co              MILL_FLOOR 17:00 to 19:00  £1320
  games   Lantern Workshop          YARD       17:00 to 19:00  £210
  music   The Tin Larks             MILL_FLOOR 19:00 to 21:00  £480
On the way:
  music refused: MILL_FLOOR is taken: Roast and Co (supper), 17:00 to 19:00
```

The map is thread-safe, and that doesn't help: the race lasts as long as a model thinks. `putIfAbsent` would protect the hour. But it can leave half a
booking behind, and doesn't know the bill.

**One model plans this letter as well** (`reader`): 1 call and 754 tokens read, against 4 and 5,618. It hands all three parts in at once, so nobody is
there to clash with. On this letter both plans are right: the clash comes from several writers, not from the letter.

**Episode 2.** `reader` is the same step as in episode 1: one model, one call, a right plan. Then she writes again while it reads: her aunt is coming,
and "She's coeliac, so nothing with gluten, please." The script sends it as soon as the first call is out. `stale` books on a plain map, which checks
nothing: her supper has gluten. (`Nobody has read it` is again a line for you.) `again` books on the sheet, which compares the letters:

```text
  supper  Saffron Lane              MILL_FLOOR 17:00 to 19:00  £1140
          understood: no gluten, hot, at tables, indoors
  ...
  refused: Hob and Ladle (supper), 17:00 to 19:00: she has written again since her letter was read
```

## Run it

You need macOS or Linux, a JDK (17 or newer; Gradle fetches Java 25 itself), `curl`, `jq` and [Ollama](https://ollama.com). No Docker, no
database. On a Mac:

```bash
brew install ollama jq
ollama serve                 # in a terminal of its own, unless Ollama is running already
ollama pull qwen3.5:4b       # once, 3 to 4 GB
```

Then, from the root of the repository:

```bash
agentic-patterns/multi-agent-coordination/demo.sh                              # everything, about 80 seconds
agentic-patterns/multi-agent-coordination/demo.sh up map team reader           # episode 1
agentic-patterns/multi-agent-coordination/demo.sh up reader stale again table  # episode 2
agentic-patterns/multi-agent-coordination/demo.sh up turn                      # extra, 19 seconds: the three agents one after the other
agentic-patterns/multi-agent-coordination/demo.sh down                         # stops the app
```

`up` takes 5 to 12 seconds; on a new machine it downloads a lot first. The app answers on 127.0.0.1:8125 until `down`, and its log is in
`build/demo/app.log`. What the agents pick can differ. Sometimes the games want the big room, too.

**Your own letter,** on the map and then on the sheet, for 60 guests, 17:00 to 22:00 and £2,500. This one also shows what the check can't do:

```bash
agentic-patterns/multi-agent-coordination/demo.sh up letter "A hot supper at tables, please, and a band to dance to, but no music before eight. No children are coming."
```

It takes 30 to 40 seconds. In each of our runs both took the big room at five on the map. On the sheet both were booked, one after the other, **and
the band played before eight,** at five or at seven. The report quotes her wish, and adds only that nobody checked it.

**With Claude Haiku 5.5** the same steps cost real money, about $0.0015 a plan by the team: put `DEMO_MODEL=haiku` before the command. It needs
`ANTHROPIC_API_KEY`. A plan's budget is $0.02.

## Component map

```mermaid
flowchart TD
  T[Customer's letter<br/>and form] --> L
  subgraph S[1 Sheet: one lock, never held while a model thinks]
    L[Letter, version 1]
    B[Bookings, one a part]
    R{2 Rules: code}
  end
  S -->|the letter, and what is booked| M[3 PartAgent: music] & U[3 PartAgent: supper] & G[3 PartAgent: games]
  M & U & G -->|4 Team hands them in one by one:<br/>a booking, with the letter it was chosen from| R
  R -->|booked| B
  R -->|refused, with the reasons| D[That agent looks at the sheet again,<br/>three times at most]
  D --> M & U & G
  T2[She writes again] -->|version 2: the sheet is empty,<br/>and a new round begins| L
  B --> P[6 PlanReport: code]
  O[5 OneReader: one call for the letter,<br/>then PlanSearch in code] -->|all its bookings in one write| R
```

| Component | Why it exists |
|---|---|
| 1 [`Sheet`](src/main/java/com/agenticsystemdesign/multiagentcoordination/sheet/Sheet.java), [`Booking`](src/main/java/com/agenticsystemdesign/multiagentcoordination/sheet/Booking.java) | The only way to book. A booking carries the letter that it was chosen from |
| 2 [`Rules`](src/main/java/com/agenticsystemdesign/multiagentcoordination/sheet/Rules.java) | Every reason why a booking can't stand there now: room, hours, guests, sockets, money |
| 3 [`PartAgent`](src/main/java/com/agenticsystemdesign/multiagentcoordination/team/PartAgent.java) | One part, one catalogue. It writes down what the letter needs, then chooses from what is still free |
| 4 [`Team`](src/main/java/com/agenticsystemdesign/multiagentcoordination/team/Team.java) | Hands the three agents' choices in, and sends a refused one back. It sets money aside for the parts that are still open, as an estimate that never says no for good |
| 5 [`OneReader`](src/main/java/com/agenticsystemdesign/multiagentcoordination/rival/OneReader.java), [`PlanSearch`](src/main/java/com/agenticsystemdesign/multiagentcoordination/rival/PlanSearch.java) | One call fills in the same form for all three parts. Code looks for a plan |
| 6 [`Plans`](src/main/java/com/agenticsystemdesign/multiagentcoordination/plan/Plans.java), [`PlanReport`](src/main/java/com/agenticsystemdesign/multiagentcoordination/plan/PlanReport.java) | Every plan ends. Code writes the report |
| Without the fix: [`SharedMap`](src/main/java/com/agenticsystemdesign/multiagentcoordination/naive/SharedMap.java), [`StaleReader`](src/main/java/com/agenticsystemdesign/multiagentcoordination/naive/StaleReader.java) | The same agents and reader, on a map that checks nothing |

**What code can check, it checks against now. What only a reader can judge, it compares by version.** Rooms, hours and money are numbers: `Rules`
looks at them again. That a coeliac aunt touches the supper and not the band, code can't know. So every booking from the old letter is refused, and
the new letter empties the sheet.

**Both sides read the same words** about the letter, the rooms and the parts. An agent also gets its catalogue and what is booked already; only the
reader is asked whether one part has to be over before another.

**With LangChain4j** you would get the map. Its agents [share a scope](https://docs.langchain4j.dev/tutorials/agents), and `writeState` replaces
what stands under a key, as [the source of 1.26.0 shows](https://github.com/langchain4j/langchain4j/blob/1.26.0/langchain4j-agentic/src/main/java/dev/langchain4j/agentic/scope/DefaultAgenticScope.java#L378-L384).
Give each agent a key of its own, and let them book through a class like `Sheet`.

## Guarantees

| Guarantee | What makes it hold | Test |
|---|---|---|
| No room twice, no bill over the budget | `Sheet.write` holds each booking against everything that stands there, under one lock: several bookings together, or none. Nobody can book another way | `severalGoInTogetherOrNotAtAll`, `aRefusedAgentLooksAtTheSheetAgain`, `twoGoodBookingsCanBeTooDearTogether`, `whateverHappensThePlanIsRightOrSaysWhatIsOpen` (12,000 random evenings) |
| Nothing that was chosen from an old letter stands | `write` compares the booking's letter with the sheet's own by `!=`: the very letter, not one that reads the same. The plan closes only for the letter that it was made from. That a model heeded it isn't shown | `sheWritesAgainWhileSomebodyThinks`, `anOldChoiceIsRefusedHoweverMuchItsLetterLooksLikeTheNewOne` |
| A thinking model never blocks anybody | The lock is held for a few comparisons, never during a call | `theSheetIsFreeWhileTheReaderReads` |
| Every plan ends, with each part booked, not wanted, or open with the reason | Three looks a turn, 30 calls a plan. A failed call is an answer like any other | `everyPlanEndsAndSaysWhatIsOpen` |
| What a model wrote can't pass for a line of the report | It stands in quotes, on one line, cut to length | `whoeverForgesALineOfTheReportGetsNone` |

The lesson as tests: [`MultiAgentCoordinationTest`](src/test/java/com/agenticsystemdesign/multiagentcoordination/MultiAgentCoordinationTest.java). All
tests, without a model:

```bash
./gradlew :agentic-patterns:multi-agent-coordination:check
```

## Limits

**Reading the letter**

- An agent's first "not wanted" is believed. The report says it as loudly as a booking.
- Words that the report calls copied from her letter were copied by the model. Nobody compares.
- If her letter says 90 guests and the form 60, the form counts.
- A part that the money can't pay for is open without a question, also if she doesn't want it.

**Sharing one sheet**

- Whoever comes back first can take the room or the money that the last one needs. That part is then open, and says so, though another plan
  existed.
- If each part can be had, but not all together, the one reader books none. The team books what fits.
- What a person books by hand isn't held against the order that she asked for.
- Her next letter also clears what was booked by hand. Even a thank-you note has everything planned again. Five letters a plan.

**Running it**

- **Everything is in memory: a restart loses every plan.** Finished plans stay until then, and the traces of 200 runs.
- **Nobody checks who posts.** Whoever sits at this machine can write her second letter.
- Each plan has a sheet of its own, as if the mill had one party an evening.
- A call ends after 60 seconds and is tried three times, so without an answer a plan can take half an hour. A fifth plan at once gets a 429.

**In production** people sign in, a workflow engine carries a plan over a crash ([`agents-and-harnesses`](../../core-concepts/agents-and-harnesses)),
and bookings are rows. One transaction locks the party's row (`select ... for update`), compares the letter's version, reads the bookings and
inserts. Without that lock, two inserts can break the budget together, and PostgreSQL's Repeatable Read lets both commit, as in
[this example](https://www.postgresql.org/docs/current/transaction-iso.html#XACT-SERIALIZABLE).

## Where the other numbers come from

**The 20 earlier letters** are in [this folder](../../tasks/course-modules/multi-agent-coordination-probe), with every reply. Run there, the first line
prints their counts (it needs `python3`; three lines for the 4B, then three for Haiku; `relay` is one after the other). The second is episode 2
in four wordings of ours on both models: wrong each time without the check, right each time with it.

```bash
python3 tab.py raw/fresh-3.jsonl raw/fresh-3-reader.jsonl raw/haiku-3/fresh.jsonl raw/haiku-3/reader.jsonl
jq -r '[.case, .kept[0], .again[0]] | @tsv' raw/again-3.jsonl raw/haiku-again.jsonl
```

**We chose the letter of episode 1 so that the clash shows.** It names no order, hour or price. In four wordings, on both models, the map clashed each
time and each checked version was right each time.

```bash
./gradlew -q :agentic-patterns:multi-agent-coordination:examTable --args=exam/filmed
```

**To ask the 4B again,** with those four wordings (4 minutes) or [the 24 letters](src/test/resources/exam-letters.json) (half an hour). They are
public now: a changed prompt needs new ones.

```bash
EXAM=filmed ./gradlew :agentic-patterns:multi-agent-coordination:liveTest
./gradlew :agentic-patterns:multi-agent-coordination:liveTest
```

**This costs real money if your shell exports `AGENT_MODEL_PROVIDER=anthropic` and `ANTHROPIC_API_KEY`:** about $0.10 for the 24 letters. It stops at
$0.15 for all starts together, which it counts in `exam/ledger/billed.jsonl`.

## Further reading

- Cognition, [Don't Build Multi-Agents](https://cognition.com/blog/dont-build-multi-agents): "Actions carry implicit decisions, and conflicting
  decisions carry bad results".
- Anthropic, [How we built our multi-agent research system](https://www.anthropic.com/engineering/multi-agent-research-system): why
  tasks with many dependencies between agents fit badly.
- Kim et al., [Towards a Science of Scaling Agent Systems](https://arxiv.org/abs/2512.08296): from 81 % better than one agent to 70 % worse,
  depending on the task. On planning every kind of team did worse.
