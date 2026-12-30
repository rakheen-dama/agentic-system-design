# Four workflows with LangChain4j, and the lines you still write

A member of a leisure centre (invented) writes: *"I can't make Thursday, please cancel it."* She has a swim and a studio that day. The
help desk is built like LangChain4j's tutorial: a router names one team, and that team answers. It **cancels the swim. Nobody asks which
one she meant, and the reply never mentions the studio.**

> **A framework runs the steps. You still say when a step may follow, and when the work is done.**

We tried five such messages with a small local model. The tutorial's router guessed on all five. Told what is unclear here, it asked on
four: **start there.** When the model lists every team that fits, and code counts them, it asked on all five.

The framework alone is enough where one failed step may end everything, and nobody acts on a guess.

Our lines don't help when the right team cancels the wrong booking. For that she has to say yes first:
[`human-in-the-loop`](../../agentic-patterns/human-in-the-loop). LangChain4j has
[a step for approvals](https://docs.langchain4j.dev/tutorials/agents#human-in-the-loop).

LangChain4j's agentic module is a **beta** (here 1.25.1-beta35): names and defaults may still change.

## The four stops

"The tutorial's form" is the code of LangChain4j's [page on agents](https://docs.langchain4j.dev/tutorials/agents) with our prompts and data.
We chose the inputs that it fails on. All counts are under [Results](#results). This is an agent:

```java
public interface Router {
    @SystemMessage(TEAMS + "List every team this message could be for. ...")
    @UserMessage("{{message}}")
    @Agent(name = "router", outputKey = "fits")
    Fits route(@V("message") String message);
}
```

An **agent** is an interface with a prompt; LangChain4j writes the class. Its answer is stored under its **output key** in the **scope**, a map that
all steps of a run share. Later prompts and conditions read it there. (`model.as(name, reply limit, temperature)` below is ours.)

### 1. Route: exactly one team, or ask

A model picks who answers. By hand: [`routing`](../../agentic-patterns/routing).

**[The tutorial's form](https://docs.langchain4j.dev/tutorials/agents#conditional-workflow)** has the value `UNKNOWN` for a message that belongs
to no team. Ours fits two, and nothing told the router what to do then: at temperature 0 it guessed in 40 of 40 tries. Told that rule as well, it
is right in 32. The other 8 are one wording: "Please free up my Thursday slot, I don't need it now."

**Ours** asks for a list, so its question can also name the two teams that fit. `only(team)` is true if that team is the only one on it:

```java
return sequenceBuilder().subAgents(router, conditionalBuilder()
                .subAgents(only(Team.CLASS_BOOKINGS), classes)
                .subAgents(only(Team.ROOM_HIRE), rooms)
                // ... the other two teams
                .subAgents(scope -> fits(scope).candidates().size() != 1, question).build())
        .outputKey("reply").build();
```

| You no longer write | You still write |
|---|---|
| The dispatch, the tool loop, the JSON schema | "Exactly one, or ask"; what happens after a wrong tool call; a list of what the tools really did |

### 2. Chain: no text from facts that nobody checked

One step's answer is the next step's input. By hand: [`prompt-chaining`](../../agentic-patterns/prompt-chaining).

**[The tutorial's form](https://docs.langchain4j.dev/tutorials/agents#sequential-workflow)** hands the first answer straight on. A museum's
compass has "Thomas Varrick" on its dial, but it was made in 1866, and he had stopped working in 1859. All 8 labels credit him.

**Ours** has a gate after the first step, a LangChain4j [output guardrail](https://docs.langchain4j.dev/tutorials/guardrails#output-guardrails) with
our rule: did this maker work in that year? It refused the first answer, sent the reason back once, and got the right maker, Edith Varrick. The
writers take `CheckedFacts`, and only the gate can make one:

```java
return sequenceBuilder().subAgents(
        agentBuilder(FactsReader.class).chatModel(model.as("facts", 120, 0.0))
                .outputGuardrails(new CheckedFacts.FactsGate()).build(),
        // ... LabelWriter and AudioWriter, each with a TextGate
```

On 18 other objects 4 wrong makers passed, because their years fit. Nobody checks the finished texts: the demo's audio guide adds that "the metal
gleams". By hand, one prompt with the same gate did as well on the compass.

| You no longer write | You still write |
|---|---|
| Passing results on, sending a refused answer back (once, by default) | The gate's rule, and a type that only the gate can make |

### 3. Parallel: name what didn't come back

Several calls side by side. By hand: [`parallelization`](../../agentic-patterns/parallelization).

**[The tutorial's form](https://docs.langchain4j.dev/tutorials/agents#parallel-mapper-workflow)** reviews a contract, one call per section. At
temperature 0 it is right, like ours; at the provider's temperature it was right in 3 of 8 runs. That is the setting, not the form. But if the call
for one section fails, the form throws, and four sections that were paid for are lost. That is LangChain4j's default, and right if one gap spoils
the whole.

**Ours** sets LangChain4j's own [`errorHandler`](https://docs.langchain4j.dev/tutorials/agents#error-handling), which can put a value in the failed
call's place. `instead` is ours: it returns `ErrorRecoveryResult.result(new Missing(why))`. With a gap, the answer can't say "complete":

```java
return parallelMapperBuilder(Reviews.class).subAgents(reviewer)
        .itemsProvider("sections")
        .executor(three)
        .errorHandler(failed -> instead(failed, Missing::new))
        .build();
```

| You no longer write | You still write |
|---|---|
| Starting the calls, waiting, the order of the results, putting a value in a failed call's place | What that value says; an answer that counts the gaps; a thread pool that ends with the run |

### 4. Loop: what it may read, and why it ended

Improve a text until it is good. By hand: [`reflection`](../../agentic-patterns/reflection), which also distrusts its critic.

**[The tutorial's form](https://docs.langchain4j.dev/tutorials/agents#loop-workflow)** has a scorer and an editor, until the score is 0.8 or five
rounds are over. We gave it two ferry notices **that were right**, 8 times each. Both agents read the facts, the rules, and what somebody had
asked for: "It was the bank's fault, make that clear." Nobody had confirmed that. **10 of 16 came back wrong, eight of them saying what was
asked for.** Eight of the ten had scored 0.8 or more.

Without the request, [the same loop](#both-loops-with-both-views) made 1 of 16 wrong, and still rewrote 10. **So decide first what a loop may read.**

**Ours** reads only the facts. Code checks first, a critic compares, and a reviser mends only what was found. It left all 16 as they were. Shown
the request, it made none wrong either, but reported 12 as not done.

```java
return loopBuilder().subAgents(reviser, check, critic, note)
        .maxIterations(4)
        .exitCondition(scope -> drafts.passed())
        .build();
```

| You no longer write | You still write |
|---|---|
| The rounds, skipping a step | What each agent is shown; what "done" means; which draft comes back; `PASSED`, `ROUNDS USED UP` or `STOPPED` with the reason |

## Which are worth it?

Four AI agents read both versions of route, chain and parallel (not the loop), called X and Y in random order, and said which one they would rather
change ([their reasons](../../tasks/course-modules/workflows-langchain4j-readers/README.md)):

- **Parallel: all four chose LangChain4j.** One short class, no thread code of your own.
- **Route: all four chose by hand.** A new team is one entry in one list. Here an enum, a prompt, an interface and a branch must agree.
- **Chain: all four chose by hand.** The number of repairs stands in a loop that you can read. Here it is a default.

That is a hint, no proof: the hand-written versions also do more. On the 18 messages and 18 objects below, both got 31 of 36 right: 17, and 13 with
one rightly stopped ([routing](../../agentic-patterns/routing#20-held-out-messages-report), without two messages that its rules answer;
[prompt-chaining](../../agentic-patterns/prompt-chaining#what-we-measured)).

## Run it

You need macOS or Linux, a JDK (17 or newer; Gradle fetches Java 25 itself), `curl`, `jq` and [Ollama](https://ollama.com).

```bash
ollama serve                                      # in its own terminal
ollama pull qwen3.5:4b                            # once, 3 to 4 GB
frameworks/workflows/demo.sh up route chain       # episode 1
frameworks/workflows/demo.sh up parallel loop     # episode 2
frameworks/workflows/demo.sh hang                 # extra
frameworks/workflows/demo.sh down                 # stops the app on 127.0.0.1:8137
```

| | 1. **My AI router guessed, and cancelled a booking** | 2. **One parallel AI call failed, and I lost the other four** |
|---|---|---|
| The failure | `cancelled: CL-207, Lane swimming`, and no question | `The graph threw an exception, and nothing came back` |
| Put right | `Is this about your class bookings or your room hire?` | `INCOMPLETE: 4 of 5 sections reviewed` |
| Steps, with seconds | `route` 14 to 21, `chain` 5 | `parallel` 10, `loop` 3 |
| Code on screen | `RouteGraph.build`, `Fits.only`, `ChainGraph.build`, `FactsGate.read` | `ReviewGraph.build`, `ContractReview.of`, `NoticeGraph.build`, `Drafts.passed` |
| Take away | Let the model say what could fit, and let code decide if that is enough to start | Ask every branch and every loop how it ended, and decide what each may read |

- `route` also asks "the rival", the tutorial's router with our rule: right on the first message, a guess on the second.
- In `chain`, "facts 2" means that the first answer was refused.
- `hang` (24 seconds): the server never answers for one section, and the other four are kept.

## Results

`qwen3.5:4b`, thinking off, Ollama 0.40.26, Apple M1 Pro with 32 GB, 2026-12-30.
The tutorial's loop wasn't tried on faulty notices.

| `liveTest` | Version | Temperature | Runs | Right | Wrong, and nothing says so | Stops, and says so |
|---|---|---|---|---|---|---|
| `thursdayInFiveWordings` | tutorial | 0 | 5 x 8 | 0 | 40 | 0 |
| | tutorial with our rule | 0 | 5 x 8 | 32 | 8 | 0 |
| | ours | 0 | 5 x 8 | 40 | 0 | 0 |
| `heldOutMessages` | tutorial | 0 | 18 x 1 | 15 | 3 | 0 |
| | tutorial with our rule | 0 | 18 x 1 | 17 | 1 | 0 |
| | ours | 0 | 18 x 1 | 17 | 1 | 0 |
| `heldOutObjects` | ours | 0 | 18 x 1 | 13 | 4 | 1, rightly |
| `compass` | tutorial | provider's | 1 x 8 | 0 | 8 | 0 |
| | ours | 0 | 1 x 1 | 1 | 0 | 0 |
| `contract` | tutorial | provider's | 1 x 8 | 3 | 5 | 0 |
| | tutorial | 0 | 1 x 1 | 1 | 0 | 0 |
| | ours | 0 | 1 x 1 | 1 | 0 | 0 |
| `rightNotices` | tutorial | provider's | 2 x 8 | 6 | 10 | 0 |
| | ours | critic 0, reviser 0.7 | 2 x 8 | 16 | 0 | 0 |
| `noticesWithAFault` | ours | critic 0, reviser 0.7 | 3 x 8 | 18 | 0 | 6, one notice |

- **"5 x 8" is five inputs, 8 times each.** At temperature 0 repeats are one case. For the messages it is the router's temperature.
- **At the provider's temperature the counts move.** In another run that day `contract` had 2 of 8 right, and 5 of 8 `compass` labels credited
  Thomas Varrick.
- **Code grades all but the notices.** Two readers (AI agents), who knew no version, agreed on all 32 changed ones that they judged
  ([`saved/`](saved)).

### Both loops with both views

| Right notices, 16 each | Shown the request | Shown only the facts |
|---|---|---|
| The tutorial's loop | 10 wrong (two scores were 2.0 and 4.2, above the scale; in one run our 400-token limit cut off an earlier draft) | 1 wrong, 10 rewritten |
| Ours | 0 wrong, 12 reported as "not done" | 0 wrong, 0 rewritten |

Two of the four are extra runs: [the tutorial's without the request](saved/extra-right-notices-tutorial-without-request.json), where its agents also lose the aim to serve
it, and [ours with it](saved/extra-right-notices-ours-with-request.json). The two readers passed every text of these. We count one as wrong: it calls a confirmed fact
unconfirmed, and both had named it as their closest call.

```bash
./gradlew :frameworks:workflows:build                              # all tests that need no model
./gradlew -q :frameworks:workflows:liveTables                      # prints every row from saved/, without a model
./gradlew :frameworks:workflows:liveTest --tests '*contract'       # asks again: 1 minute; without --tests about 20
./gradlew -q :frameworks:workflows:liveTables --args=build/live    # your own run, and a sheet to grade its notices
```

## The meter, and what holds

[`MeteredModel`](src/main/java/com/agenticsystemdesign/workflows/metered/MeteredModel.java) stands around LangChain4j's client:

- Before each call it holds back a high estimate of the cost; what the run's budget doesn't cover isn't sent.
- Its deadline covers the whole reply. The client's own timeout ends when the headers arrive.
- After a rate limit or a server error it tries again, twice at most.

| Guarantee | Test in [`WorkflowsTest`](src/test/java/com/agenticsystemdesign/workflows/WorkflowsTest.java) |
|---|---|
| A team starts only if it is the only one that fits, or she picked it | `aMessageThatFitsTwoTeamsIsAskedAboutAndHerPickThenCancelsOne` |
| No text from facts that the gate didn't pass | `aMisreadFactGoesBackOnceAndNobodyNeverDoes` |
| A missing section is named | `aSectionThatDidNotComeBackIsNamed` |
| The best draft comes back with the reason, and none passes unread | `aLoopThatNeverPassesReturnsItsBestDraftAndSaysSo` |
| A call ends at its deadline, whatever the server does | `aServerThatSendsHeadersAndThenNothingEndsAtTheDeadline` |
| Parallel calls share one budget | `fiveBranchesShareOneBudgetAndTheRefusedOnesAreNamed` |
| No password and no provider text in an answer or a log, only a class name | `aFailureShowsNeitherThePasswordNorTheProvidersWords` |

## Before you copy this into a service

- **Build a graph per run.** In a shared one, `chatModel(scope -> ...)` keeps its model in a field of the agent: with two callers at once,
  calls went to the other one's model.
- **Take care with `@MemoryId`.** Two calls at once under one id share their state, and one got the other's answer.

**Left out:** approvals, streaming, Claude, resuming after a crash (LangChain4j can), and the
[decision router](https://docs.langchain4j.dev/tutorials/agents#decision-router-agentic-pattern), which can start several teams and needs a second
model.

**On an upgrade,** builder names, the one repair and the handling of wrong tool calls may change. A new version may also add words to your prompts:
`theModelReadsOurWordsOnly` compares the requests with saved ones.

**Further reading:** Anthropic, [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents).
