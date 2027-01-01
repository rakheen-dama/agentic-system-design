# Multi-agent coordination: check every write where it lands

Three AI agents plan a ruby wedding at an old mill (invented): music, supper, games. The music agent takes the big room at five. So does the
supper agent. Both report "booked". **Only one of them is in the diary,** and nobody is told.

> **Check each write against what stands there now, and against the letter that it was made from.**

Then the second booking is refused, and its agent looks again. No room is taken twice, no budget broken: a property of the code.

Of 24 unseen letters, a small local model got 4 right without the check and 14 with it; Claude Haiku 5.5 got 5 and 19.

**The check doesn't know whether the letter was understood.** A fifth to a half of the checked plans were wrong, and nothing said so: a band
at four, where the music "can't begin before eight".

**One model that only reads the letter, with a search in code,** got 12 and 17, for less than a third of the team's money. Two letters apart
ranks nobody: on the 20 we had tuned on, it was one ahead.

It needs the check, too. While it reads, the customer adds: "nothing with gluten, please". Unchecked, she gets gluten.

## What to expect from it

An AI agent that had seen neither prompts nor design wrote the 24 letters: 14 that can be done, 5 that can't, 5 that want only one or two
of the three parts. Each version planned each letter once, and code compared the plan with the letter's key. For a letter that can't be
done, saying so is right.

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

One run, 2027-01-01, thinking off, Apple M1 Pro with 32 GB, Ollama 0.40.26. Calls to price are per letter; the 4B's price is Haiku's for its
tokens. Every reply could be read, and no call failed. This prints the tables from [the saved results](exam), with the reason for every
plan that wasn't right, and asks no model:

```bash
./gradlew -q :agentic-patterns:multi-agent-coordination:examTable
```

**The numbers don't rank the three checked versions.** They are two letters apart, or none. On the 20 letters that we had tuned the design on, it
was the other way round: the one reader had 16 and 17 right, the team 15 and 16 ([how to print that](#where-the-other-numbers-come-from)). That is
what two letters are worth. The price does differ: the reader makes one call and costs 25 % of the team's price on the 4B, 29 % on Haiku.

### Why a checked plan is still wrong

We had hoped for at most 3 silent mistakes in 20 letters. No version managed that on either model. On the 8 letters that name no order, no
hour and no price for one part, each checked version got 7 or 8 right. On the other 16 it was 4 to 7 on the 4B and 9 to 11 on Haiku.

| What the letter said | Why it went wrong |
|---|---|
| "The music can't begin before eight", "please don't spend more than £300 on the music", "cold food this time" | The form that the models fill in has no field for an hour, the price of one part or a cold meal, so no code can check it. On the 4B this was in 7 of the reader's 12 misses and 6 of the team's 10; on Haiku in 6 of 7 and 1 of 5 |
| "It should be over before the meal is served" | Each agent of the team plans one part, and no code checks the order between two: 3 of the team's 10 misses on the 4B, 4 of 5 on Haiku |
| First something for the kids, then a hot meal, then dancing | The one reader is asked for an order, and code keeps it. But it takes **one**: the second vanishes, and the report doesn't mention it. On the 4B it also overlooked the only order in 4 letters |

So the report prints what was understood, and names what nobody checked: a hint for a person. It catches nothing by itself.

### When to use it

**Check every write when you can't choose who writes, or when:**

- the customer can write again while her letter is being read. [Episode 2](#two-episodes) shows it with one agent;
- somebody at the counter books by hand, or another team's agent does (our tests do this, no demo step does);
- your own agents work side by side on one result.

**One reader or three agents?** Our runs don't decide it. The reader needs catalogues that are data, so that code can choose. An agent of the
team reads its catalogue as text, and every look is a call.

**Don't when**

- the agents share nothing. Then put their results side by side: [`parallelization`](../parallelization);
- the worry is that the letter is misread. This check can't see that. Ask a person: [`human-in-the-loop`](../human-in-the-loop).

## Two episodes

| Episode | The wrong line | The same letter, put right | Steps, with seconds | Code on screen | Take away |
|---|---|---|---|---|---|
| 1. **Two AI agents booked the same room, and both said "booked"** | `... was told "booked" for 2 hours, and has 0.` | `music refused: MILL_FLOOR is taken: ...`, then three bookings | `map` 18, `team` 23 | `SharedMap.book`, `PartAgent.answer`, `Sheet.write`, `Rules.against` | If several agents write, check each write where it lands, against what stands there now |
| 2. **My AI agent booked for a letter that had changed** | `in the catalogue: ... bread has gluten`, and below it `Nobody has read it:` with her second letter | `refused: Hob and Ladle ...: she has written again since her letter was read`, then a supper without gluten | `reader` 10, `stale` 9, `again` 18, `table` 0 | `StaleReader.plan`, `OneReader.plan`, `PlanSearch.around`, `Sheet.write`, `Sheet.customerWrites` and `close` | Keep the check with one agent, too: what it has read can change while it thinks |

Seconds: each step alone after a fresh `up`, on a model server that had just been started with an empty prompt cache. Ollama keeps prompts on
disk, so your second run is faster.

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

`team` sends the same letter to the same agents. Whoever comes back second is refused, music or supper:

```text
  supper  Roast and Co              MILL_FLOOR 17:00 to 19:00  £1320
  games   Lantern Workshop          YARD       17:00 to 19:00  £210
  music   The Tin Larks             MILL_FLOOR 19:00 to 21:00  £480
On the way:
  music refused: MILL_FLOOR is taken: Roast and Co (supper), 17:00 to 19:00
```

The map is thread-safe, and that doesn't help: the race lasts as long as a model thinks. `putIfAbsent` would protect the hour, and could leave half
a booking behind. It knows nothing of the bill, nor that the letter has changed.

**Episode 2.** `reader` gives the letter of episode 1 to one model: a right plan from 1 call and 754 tokens read, where `team` took 4 calls and
5,618. Nobody is there to clash with. Then she writes again while it reads: "my aunt Maud is coming after all. She's coeliac, so nothing with
gluten, please." No number on her form changes. `stale` books on the map, for a letter that isn't the last one any more. `again` books on the sheet:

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
agentic-patterns/multi-agent-coordination/demo.sh                              # everything
agentic-patterns/multi-agent-coordination/demo.sh up map team                  # episode 1
agentic-patterns/multi-agent-coordination/demo.sh up reader stale again table  # episode 2
agentic-patterns/multi-agent-coordination/demo.sh up turn                      # extra: the three agents one after the other
agentic-patterns/multi-agent-coordination/demo.sh down                         # stops the app
```

`up` takes 5 to 12 seconds; on a new machine it first downloads Java 25 and the libraries. The app answers on 127.0.0.1:8125 until `down`, and its
log is in `build/demo/app.log`. Which bands and suppers the agents pick, and who comes back first, can differ from run to run.

**Your own letter,** on the map and then on the sheet. The form stays as it is (60 guests, 17:00 to 22:00, £2,500). This one asks for an hour,
so it also shows what the check can't do:

```bash
agentic-patterns/multi-agent-coordination/demo.sh up letter "A hot supper at tables, please, and a band to dance to, but no music before eight. No children are coming."
```

It took about 30 seconds and came out the same way twice. On the map both took the big room at five. On the sheet both were booked, one after
the other, **and the band played before eight.** The report quotes the wish, and warns only that nobody checked it:

```text
  music   Night Bus                 MILL_FLOOR 19:00 to 21:00  £650
          understood: for dancing, indoors
          in its words: "A band to dance to, but no music before eight."
  ...
Nobody checked what your letter says about hours, or about which part comes first.
```

**With Claude Haiku 5.5** the same steps cost real money: about $0.0015 a plan by the team, with a budget of $0.02 a plan. It needs `ANTHROPIC_API_KEY`:

```bash
DEMO_MODEL=haiku agentic-patterns/multi-agent-coordination/demo.sh up map team
```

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
| 1 [`Sheet`](src/main/java/com/agenticsystemdesign/multiagentcoordination/sheet/Sheet.java), [`Booking`](src/main/java/com/agenticsystemdesign/multiagentcoordination/sheet/Booking.java) | The only way to book, for agents and people. A booking carries the letter that it was chosen from |
| 2 [`Rules`](src/main/java/com/agenticsystemdesign/multiagentcoordination/sheet/Rules.java) | Every reason why a booking can't stand beside what stands there now: room, hours, guests, sockets, money |
| 3 [`PartAgent`](src/main/java/com/agenticsystemdesign/multiagentcoordination/team/PartAgent.java) | One part, one catalogue. It writes down what the letter needs, then chooses from what is still free |
| 4 [`Team`](src/main/java/com/agenticsystemdesign/multiagentcoordination/team/Team.java) | Starts the three, hands their choices in, and sends a refused one back. It sets money aside for the parts that are still open: an estimate, which never says no for good |
| 5 [`OneReader`](src/main/java/com/agenticsystemdesign/multiagentcoordination/rival/OneReader.java), [`PlanSearch`](src/main/java/com/agenticsystemdesign/multiagentcoordination/rival/PlanSearch.java) | One call fills in the same form for all three parts. Code looks for a plan |
| 6 [`Plans`](src/main/java/com/agenticsystemdesign/multiagentcoordination/plan/Plans.java), [`PlanReport`](src/main/java/com/agenticsystemdesign/multiagentcoordination/plan/PlanReport.java) | Every plan ends. Code writes the report |
| Without the fix: [`SharedMap`](src/main/java/com/agenticsystemdesign/multiagentcoordination/naive/SharedMap.java), [`StaleReader`](src/main/java/com/agenticsystemdesign/multiagentcoordination/naive/StaleReader.java) | The same agents and the same reader, on a map that checks nothing |

**What code can check, it checks against now. What only a reader can judge, it compares by version.** Rooms, hours and money are numbers, so
an old reading of the sheet does no harm: `Rules` looks again. That an aunt with coeliac disease touches the supper and not the band, code can't
know. So a booking from the old letter is refused whatever it is, and her new letter empties the sheet.

**What each side is shown.** The letter, the rooms, the rules and the questions about each part are the same words. An agent also gets its own
catalogue and what is booked already. The reader gets neither, and it alone is asked whether one part has to be over before another.

**With LangChain4j** you would get the map: `writeState` in [the scope that its agents share](https://docs.langchain4j.dev/tutorials/agents)
replaces what stands under a key (1.26.0-beta36, read on 2027-01-01). Give each agent a key of its own, and let them book through a class like `Sheet`.

## Guarantees

| Guarantee | What makes it hold | Test |
|---|---|---|
| No room twice, no bill over the budget | `Sheet.write` holds each booking against everything that stands there, under one lock. Nobody can book another way | `aRefusedAgentLooksAtTheSheetAgain`, `twoGoodBookingsCanBeTooDearTogether`, `whateverHappensThePlanIsRightOrSaysWhatIsOpen` (12,000 random evenings) |
| Nothing that was chosen from an old letter stands | The booking carries its letter, and `write` compares it with the sheet's own by identity. The plan closes only for the letter that it was made from. This doesn't show that a model heeded the letter | `sheWritesAgainWhileSomebodyThinks`, `anOldChoiceIsRefusedHoweverMuchItsLetterLooksLikeTheNewOne` |
| Several bookings go in together or not at all | One `write` takes them all | `severalGoInTogetherOrNotAtAll` |
| A thinking model never blocks anybody | The lock is held for a few comparisons, never during a call | `theSheetIsFreeWhileTheReaderReads` |
| Every plan ends, with each part booked, not wanted, or open with the reason | Three looks a turn, 30 calls a plan. A failed call is an answer like any other | `everyPlanEndsAndSaysWhatIsOpen` |
| What a model wrote can't pass for a line of the report | It stands in quotes, on one line, cut to length | `whoeverForgesALineOfTheReportGetsNone` |

The lesson as tests, in order: [`MultiAgentCoordinationTest`](src/test/java/com/agenticsystemdesign/multiagentcoordination/MultiAgentCoordinationTest.java).
This runs all tests, without a model:

```bash
./gradlew :agentic-patterns:multi-agent-coordination:check
```

## Limits

**Reading the letter**

- An agent's first "not wanted" is believed. The report says so as loudly as a booking.
- The form can't say "music to listen to, not to dance to". Dance music may be booked.
- What the report calls copied from her letter is what the model says it copied. Nobody compares.
- If her letter says 90 guests and the form 60, the form counts.
- A part that the money can't pay for at all is open without a question, also if she doesn't want it.

**Sharing one sheet**

- Whoever comes back first can take the room or the money that the last one needs, and a need that nobody asked for makes a part dearer. The
  last one is then open, and says so, though another plan existed.
- One after the other, only the price of the cheapest entry is set aside for each later part.
- If each part can be had, but not all together, the one reader books none. The team books what fits.
- What a person books by hand isn't held against the order that she asked for.
- Her next letter also clears what was booked by hand, and a thank-you note has everything planned again. Five letters a plan.

**Running it**

- **Everything is in memory: a restart loses every plan.** The traces of the last 200 are kept, and finished plans until the app stops.
- **Nobody checks who posts.** The app answers on this machine only, and whoever sits at it can write her second letter.
- Each plan has a sheet of its own, as if the mill had one party an evening.
- A call ends after 60 seconds and is tried three times. If the model never answers, a plan can take half an hour. A fifth plan at once gets a 429.

| Concern | Here | Production |
|---|---|---|
| The sheet | An object with one lock | Rows. Lock the party's row (`select ... for update`), compare the letter's version, read the bookings, insert, commit |
| A plan that is cut off | Lost | A workflow engine: [`agents-and-harnesses`](../../core-concepts/agents-and-harnesses) |
| Who writes | Anybody here | Sign-in, and a name on each booking |

Without that lock, two inserts that each keep the budget can break it together. PostgreSQL's Repeatable Read lets both commit, as in
[this example of its documentation](https://www.postgresql.org/docs/current/transaction-iso.html#XACT-SERIALIZABLE).

## Where the other numbers come from

**The 20 earlier letters** are in [this folder](../../tasks/course-modules/multi-agent-coordination-probe), with every reply. Run there, the first line
prints their counts (`relay` is one after the other). The second is episode 2 in four wordings of ours, on the 4B and on Haiku: the plan without
the check was wrong each time, and right once the second letter had been read.

```bash
python3 tab.py raw/fresh-3.jsonl raw/fresh-3-reader.jsonl raw/haiku-3/fresh.jsonl raw/haiku-3/reader.jsonl
jq -r '[.case, .kept[0], .again[0]] | @tsv' raw/again-3.jsonl raw/haiku-again.jsonl
```

**The letter of episode 1** names no order, hour or price. We chose it so that the clash shows: in four wordings of ours, on both models, the map
clashed each time, and each checked version was right each time.

```bash
./gradlew -q :agentic-patterns:multi-agent-coordination:examTable --args=exam/filmed
```

**To ask the models again,** with those four wordings (about 4 minutes on the 4B) or with [the 24 letters](src/test/resources/exam-letters.json) (half
an hour). The letters are public now: a changed prompt needs new ones.

```bash
EXAM=filmed ./gradlew :agentic-patterns:multi-agent-coordination:liveTest
./gradlew :agentic-patterns:multi-agent-coordination:liveTest
```

**This costs real money if your shell exports `AGENT_MODEL_PROVIDER=anthropic` and `ANTHROPIC_API_KEY`:** about $0.10 for the 24 letters. It stops
at $0.15 for all starts together, which it counts in `exam/ledger/billed.jsonl`.

## Further reading

- Cognition, [Don't Build Multi-Agents](https://cognition.com/blog/dont-build-multi-agents): "Actions carry implicit decisions, and conflicting
  decisions carry bad results".
- Anthropic, [How we built our multi-agent research system](https://www.anthropic.com/engineering/multi-agent-research-system): where a team
  paid off, and why tasks with many dependencies between agents fit badly.
- Kim et al., [Towards a Science of Scaling Agent Systems](https://arxiv.org/abs/2512.08296): from 81 % better than one agent to 70 % worse,
  depending on the task. On planning every kind of team did worse.
- Cemri et al., [Why Do Multi-Agent LLM Systems Fail?](https://arxiv.org/abs/2503.13657): 14 kinds of failure in over 1,600 recorded runs.
- In this repository: [`parallelization`](../parallelization) (branches that share nothing),
  [`incident-investigation-agent`](../../problem-breakdowns/incident-investigation-agent) (agents that only read),
  [`workflows`](../../frameworks/workflows) (parallel steps in LangChain4j).
