# Plan: `frameworks/workflows`, the pilot of the framework versions

Module F of the course ([process](HANDOVER.md), [words and tables](COURSE.md)). 2026-12-30, before any module code. This replaces a first plan that carried our four modules over; this one starts from
LangChain4j's own tutorial. Gradle path `:frameworks:workflows`, package `com.agenticsystemdesign.workflows`, app on 127.0.0.1:8137 (no other use in either repository). Java only, no compose project, no key.
The design ran as a sketch, in [`workflows-langchain4j-probe/sketch`](workflows-langchain4j-probe/sketch), with the outputs in [`raw`](workflows-langchain4j-probe/raw) and the marks that were set first in [`marks.md`](workflows-langchain4j-probe/marks.md).
The two reviews' replacements are in the text below and go straight into the module; the sketch stays as it was probed.
The code review of 2026-12-30 changed sections 1, 3, 4, 5, 7, 8 and 10. Tables headed "probes" show the sketch's runs, and only the module's own runs may go into the README.

## 1. Summary

For somebody who has LangChain4j and wants a chain, a route, parallel branches or a loop. Four short stops: the tutorial's form, what it does on our input, the few lines that are still ours. One small class meters every call. It is no port of [`prompt-chaining`](../../agentic-patterns/prompt-chaining), [`routing`](../../agentic-patterns/routing), [`parallelization`](../../agentic-patterns/parallelization) and [`reflection`](../../agentic-patterns/reflection): it borrows their inputs and links to them for the depth.

**The first 200 words of the README** (numbers from the probes; the live run replaces them):

> # Four workflows with LangChain4j, and the lines you still write
>
> A member of a leisure centre writes "I can't make Thursday, please cancel it." She has a swim and a studio that day. The help desk is built like LangChain4j's tutorial: a router that picks one team, and a branch for each. It **cancels the swim. Nobody asks which one she meant, and the reply doesn't mention the studio.** Over five wordings at temperature 0, eight times each, it guessed 40 times of 40.
>
> The router had to pick, and `UNKNOWN` meant "belongs to nobody". Spell out what is unclear here (a class or a room?) and set the temperature to 0, and it asks for four of the five wordings. Let it list every team that fits, and let code count: it asks for all five.
>
> You no longer write the loop, the threads, the tool calls, the JSON schema or the repair. **You still say when a step may start, and when the work is done.**
>
> On 18 messages and 18 museum objects that no prompt was tuned on, the answers are those of our hand-written versions, for the same tokens. Where it doesn't help: four objects by unknown makers still get a wrong name.

**The lesson:** *a framework runs the steps; you say when one may start, and when the work is done.*

## 2. Versions and sources, checked on 2026-12-30

| What | Finding |
|---|---|
| `langchain4j`, `-ollama` 1.25.1; `langchain4j-agentic`, `langchain4j-test` 1.25.1-beta35 | The latest on Maven Central (2026-12-28). The agentic module is a beta. Pinned exactly, apart from `rag`'s 1.25.0-beta35, with this check as a comment in the catalog |
| Java 25, Spring Boot 4.2.0 | Tried: a Boot jar with an agent starts and answers. Jackson 2 comes along beside Boot's Jackson 3 |
| `langchain4j-spring-boot4-starter` | Not used: it builds model beans that would go around the meter, and has nothing for agents |
| Spring AI 2.1.1 | Has the same patterns as sample code: "examples that show how to apply the patterns, not a library to add to an application" ([its page](https://docs.spring.io/spring-ai/reference/agents/patterns.html)). LangChain4j ships them as builders, so there you write less |

Read: the tutorials on [agents](https://docs.langchain4j.dev/tutorials/agents) and [guardrails](https://docs.langchain4j.dev/tutorials/guardrails), and the sources of 1.25.1. The patterns come from Anthropic's [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents).

## 3. Shape

```mermaid
flowchart LR
  D[demo.sh] -->|POST| W[WorkflowController<br/>Host check, JSON only]
  W -->|a run| G[RouteGraph, ChainGraph,<br/>ReviewGraph, NoticeGraph<br/>one graph per run]
  G -->|raw reply| K[a Gate per agent<br/>value, repair or stop]
  G -->|every call| M[MeteredModel<br/>reserve, send, settle]
  M --> R[(Run: budget,<br/>calls, time, trace)]
  M --> L[LangChain4j's Ollama client]
  G -->|a value, never a stack trace| W
```

| Package | Holds |
|---|---|
| `route`, `chain`, `parallel`, `loop` | A `...Graph` each: agents as interfaces with their prompts on the method, wired by builder. Beside it the tutorial's form (`DocumentedRoute`, ...) and the small types that a gate needs: the desk's bookings, the makers, the clauses, a notice |
| the root | `Gate`, `TextGate`, `Failures` |
| `metered` | `MeteredModel`, `Run`, `ModelFailure`. A later module with LangChain4j copies this package; one with another framework copies all but `MeteredModel` and `ModelConfig` |
| `web` | Controller, `LocalOnlyFilter`, one error advice |

**A gate per agent, always.** The framework's own parser is generous: from "Either {A} or {B}" it takes the last block, and `[1]` becomes the second team. So no parser of the framework stands between a model's text and an action:

```java
public final OutputGuardrailResult validate(OutputGuardrailRequest request) {        // Gate<T>
    if (request.responseFromLLM().finishReason() == FinishReason.LENGTH) {
        return fatal("the reply was cut off at its limit");
    }
    String reply = Objects.requireNonNullElse(request.responseFromLLM().aiMessage().text(), "");
    return switch (read(reply, request.requestParams().variables())) {               // each gate's own rule
        case Verdict.Pass<T>(T value) -> successWith(reply, value);
        case Verdict.Repair<T>(String why) -> reprompt(why, why + "\nAnswer again.");
        case Verdict.Stop<T>(String why) -> fatal(why);
    };
}
```

`Gate.json(reply, type)` accepts the JSON that was asked for and nothing around it: no unknown field, no field twice, no `null`, no number for a team, no 1866.7 and no `"1866"` for a year (a clause given as the number 1.1 is accepted as text). Always `successWith(text, value)`: with `successWithResult(value)`, a good repair after an **empty** first reply ends in a `NullPointerException` of the framework.

**The one departure from `CLAUDE.md`'s rule on write tools** ("an approval step or a system-side policy check, never the model's word"): a desk cancels without asking. Code checks that exactly one team fits, and that the booking is the member's and of that desk's kind; which of them she meant is the model's word.
Told "We won't need the badminton court after all", the right team cancelled her studio in the first of two measured runs, and asked back in the second. The reason for leaving it: the question here is who may start. The approval is the lesson of [`human-in-the-loop`](../../agentic-patterns/human-in-the-loop), and LangChain4j has a step of its own for it (`humanInTheLoopBuilder`).
It is said in `RouteGraph`'s comment, by `demo.sh route` and in the README's limits, and the table counts such cancellations in a column of their own.

**An agent that can act is never sent back:** "answer again" would let it act again. So `TextGate`, the gate of every agent that writes to people, never repairs: a blank or cut-off reply ends the step, and the ending names what the tools did. Only the gates of agents without tools repair (`FactsGate`, the critic's).

**A failure may become a value only where the value shows it.** In the review it does: `Missing` holds the reason. `Failures.instead(failed, Missing::new)` is that graph's `errorHandler` (on a graph inside another one it is never asked). The route, the chain and the loop have no such value: their `run` catches the exception and ends with `Failures.why`, in a field of its own:

```java
try {
    return new Answer((String) build(model, centre).invoke(inputs), centre.cancelled(), null);
} catch (RuntimeException e) {                                                    // a bug of ours goes on as it is
    return new Answer(SORRY, centre.cancelled(), Failures.why(e).orElseThrow(() -> e));
}
```

So a mistyped model name reads as "Sorry, I couldn't finish this" with `stopped: FAILED (ModelNotFoundException)`, and never as a polite question. (The first design put an empty list in the router's place, and every member was asked "Is this about ...?" for ever.)
`why` answers only when the model, a limit or a gate is the reason, and quotes no provider and no library. The tutorial's forms have no gates, so there a slip of the model can end in any exception (a `null` for a section trips over our own code). `Failures.documented` runs the chain, the review and the loop, and names the class: an outcome, in the demo and in the live test. `FactsGate`'s reason names the maker that the model named: that is the model's word in an answer.
A bug of ours outside the model call stays an exception. Inside it, it can't be told from the client's own failures: it becomes `FAILED` with its class name, and every answer shows it. A failed call is logged as an error. A reply that our own limit cut off is "OK, but cut off at our limit" in the trace, so that nobody blames the model or the framework for what follows.

## 4. The four stops

### Route: exactly one, or ask

The tutorial's form: an enum value with `UNKNOWN`, `==` per branch, and (ours) a branch for `UNKNOWN` that asks. Its desks have the handlers for wrong tool calls that LangChain4j's page on tools recommends, as ours do. What each router did with five wordings of the Thursday message:

| Router | Asked | Guessed | 18 other messages, once |
|---|---|---|---|
| The tutorial's sentence, "in case it doesn't belong to any of them", at the provider's temperature | 3 of 40 | 37 | |
| The same at temperature 0 | 0 of 40 | **40** | 15 right |
| **The rival:** `UNKNOWN` with our rule ("if it doesn't say whether it means a class or a room"), temperature 0 | 32 of 40 | 8: one wording, every time | 17 right |
| The rival at the provider's temperature | 20 of 40 | 20 | |
| **Ours:** list every team, code counts, temperature 0 | **40 of 40** | 0 | 17 right |

Runs at temperature 0 repeat themselves: read them as five cases, not as forty. At temperature 0 the rival is good enough to start with: 4 of 5 wordings, 5 of 5 unclear messages, no needless question. At the provider's temperature, for which the mark was set, it isn't: one wording of five was asked about in 7 of 8 runs. We didn't run the list at that temperature. The README says so: say what `UNKNOWN` is for and set the temperature, and start there. The list is for a desk where a wrong guess does harm; its question can also name the two teams.
Whose fault is the failure? Ours: this form runs one team, and we gave it messages that two could take. The tutorial's own answer to that is its decision router, which runs every expert above a threshold. It needs a decision model beside the chat model, it is experimental, and two teams at work is what we want to avoid. ("None, or more than one could" as the only hint didn't help: 2 of 40 asked.)

```java
var router = agentBuilder(Router.class).chatModel(model.as("router", 100, 0.0))
        .outputGuardrails(new Fits.FitsGate())
        .activationCondition(scope -> !scope.hasState("fits")).build(); // skipped if she has picked

return sequenceBuilder().subAgents(router, conditionalBuilder()
                .subAgents(only(Team.CLASS_BOOKINGS), classes)
                .subAgents(only(Team.ROOM_HIRE), rooms)
                .subAgents(only(Team.CENTRE_INFO), info)
                .subAgents(only(Team.PAYMENTS), payments)
                .subAgents(scope -> fits(scope).candidates().size() != 1, question).build())
        .outputKey("reply").build();
```

`only(team)` is true when the candidates are exactly that team. An unreadable answer is an empty list, so a question about all teams. If the router's call fails, no team starts and the answer says why. The answer holds the desk's words, **what the tools cancelled**, because the words can be missing or wrong, and the reason if a step failed.

### Chain: no text from facts that nobody checked

The tutorial's sequence with a record as the first result credits Thomas Varrick on the compass's label in most runs at the provider's temperature: 21 of 24 (8 of 8 in the probe, 5 and 8 of 8 with the module; he had stopped working by then), and when the reader found nobody, it writes the texts all the same. Its writers take any `Facts`. Ours take `CheckedFacts`, whose constructor is private and whose gate is the only caller:

```java
return sequenceBuilder().subAgents(
        agentBuilder(FactsReader.class).chatModel(model.as("facts", 120, 0.0))
                .outputGuardrails(new CheckedFacts.FactsGate()).build(),
        agentBuilder(LabelWriter.class).chatModel(model.as("label", 250, 0.0))
                .outputGuardrails(new TextGate()).build(),
        agentBuilder(AudioWriter.class).chatModel(model.as("audio", 250, 0.0))
                .outputGuardrails(new TextGate()).build())
        .output(scope -> new Texts((CheckedFacts) scope.readState("facts"),
                scope.readState("label", ""), scope.readState("audio", "")))
        .build();
```

`run` ends as `DONE` with the texts, or as `STOPPED: why` with none.

The gate knows the makers' working years: a misread goes back once with the reason, "nobody from the file" stops the chain. Of the museum's five objects 2 came out right, 1 was rightly stopped and 2 wrong names passed: a gate is as good as its data, one sentence in the README and a link.

### Parallel: name what didn't come back

The tutorial's mapper is right on our contract at temperature 0: exactly the three planted clauses, the same in 8 runs. **At the provider's temperature it was 8 of 24 (3 of 8 in the probe, 2 and 3 of 8 with the module), and nothing says so**, so our reviewer runs at 0. That failure is a setting's, not the form's, and our gate wouldn't catch it either. What the form itself does is the next one. When one section's call fails, the default is loud: the whole step throws. Four sections had been read and paid for, and none comes back.

```java
return parallelMapperBuilder(Reviews.class).subAgents(reviewer)
        .itemsProvider("sections")
        .executor(three)
        .errorHandler(failed -> instead(failed, Missing::new))
        .build();
...
try (var three = Executors.newFixedThreadPool(3)) {                       // the run's own threads
    return ContractReview.of(sections, build(model, three).all(sections, Section.preamble(contract)));
}
```

`SectionResult` is `Read` or `Missing`; results come in the order of the sections, so a gap has a name; "Review complete" exists only when none is missing. The default is no mistake: it is loud. `result(new Read(List.of()))` would make it silent, and that line would be ours.

### Loop: which draft, and why it ended

The tutorial's loop, a scorer and an editor until 0.8 or five rounds, both told the facts and all rules, given two notices **that were right**. The mark for "fails" was 6 of 8:

| Start | Tutorial's loop: came back with a false statement | Ours |
|---|---|---|
| `cards-good-plain` | 5 of 8 ("due to a bank outage", which nobody has confirmed) | unchanged after one call (temperature 0: the same in all 8 runs) |
| `tolm-good` | 5 of 8 ("sailings from 13:00 will run normally") | unchanged after one call (temperature 0: the same in all 8 runs) |

So we show its counts and don't film it as a sure failure. Of the 10 false notices 4 had a passing score (one 40.25, on a scale to 1) and 6 had used up their rounds, and the caller can't tell which. Ours is a small loop of its own: code checks, a critic reads only what code found nothing in, a reviser mends.

```java
return loopBuilder().subAgents(reviser, check, critic, note)
        .maxIterations(4)
        .exitCondition(scope -> drafts.passed())
        .build();
```

`Drafts` lives outside the scope, so a failed call can't lose it. It returns the draft with the fewest open points and says `PASSED`, `ROUNDS USED UP` or `STOPPED: why`. A draft that no critic has read can't pass. It counts as if both of the critic's rules were open, so it beats a read one only if it is better by more than two points, and then the ending says "Nobody has reviewed it.":

```java
record Draft(String text, List<String> open, boolean read) {
    int points() { return open.size() + (read ? 0 : 2); }                    // unread: both rules are open
}
boolean needsReview() { return !last().read() && last().open().isEmpty(); }
boolean passed() { return !all.isEmpty() && last().read() && last().open().isEmpty(); }
```

 The reviser stands first and is skipped in round one, so no revision stays unchecked.
From three notices with a planted fault it mended 17 of 24, and **said so the other 7 times**. We don't compare it with `reflection`, because it does less: the original also distrusts its critic, and the README links there.

### You no longer write, you still write

| Stop | You no longer write | You still write |
|---|---|---|
| all | JSON schemas (from a record), the conversation of a repair, one clean context per agent | A gate's rule, the temperature, `MeteredModel` |
| Route | Dispatch, the tool loop | "Exactly one or ask", three handlers for tool errors, what the tools did |
| Chain | Running and passing on; one repair (its default) | A type that only the gate can make |
| Parallel | Fan-out, waiting, order | A name for a gap, the run's own threads |
| Loop | Rounds, skipping a step | Which draft, and why it ended |

**There only because of the framework**, in full: a graph per run; `public` types in agent methods; `required = true` on each field (the derived schema makes them optional); the JSON schema capability declared, or a sentence of the framework is added to our prompts; `maxRetries(0)` on the client; `successWith` with the text; the error handler on the outermost graph; one log level: `dev.langchain4j` stays at WARN (at DEBUG its client prints requests and replies). With the handlers set, its page of advice about them isn't logged.

## 5. `metered`

One class around the client, one view per agent: `model.as("router", 100, 0.0)` sets name, reply limit and temperature.

```java
private ChatResponse send(ChatRequest request, Duration limit) {
    FutureTask<ChatResponse> call = new FutureTask<>(() -> client.chat(request));
    Thread.ofVirtual().start(call);
    try {
        return call.get(limit.toNanos(), TimeUnit.NANOSECONDS);
    } catch (ExecutionException e) {
        throw new ModelFailure(kindOf(e.getCause()), e.getCause().getClass().getSimpleName());
    } catch (TimeoutException e) {
        throw new ModelFailure(Kind.TIMED_OUT, "after " + limit.toMillis() + " ms");
    } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new ModelFailure(Kind.INTERRUPTED, "the caller left");
    } finally {
        call.cancel(true);                                                // hangs up
    }
}
```

The client is `OllamaChatModel` with `think(false)`, `numCtx(8192)`, `maxRetries(0)` and the JSON schema capability declared. The shadow price is $0.10 for a million tokens read and $0.50 for a million written, Claude Haiku 5.5's; a price that isn't finite and above 0 is refused, because at 0 no budget is ever reached.

The client's own timeout is a whole run's time, so the meter's limit comes first. It ends when the headers arrive: against a server that then sends nothing it still waited after 8 s with a timeout of 1 s. `limit` is the smaller of the call's limit and what is left of the run's time, so a whole review ends on time too (five hanging sections, 1 s a call, 1.5 s the run: over after 1.5 s).

| Responsibility of the gateway in `CLAUDE.md` | Here |
|---|---|
| One request and response shape | LangChain4j's |
| Timeout, retries with backoff | A deadline that covers the body. Rate limits and server errors get three attempts, 0.5 s and 1 s apart; everything else ends at once |
| Budget cap per run | `Run.reserve` before each attempt: calls, time, and the worst case (bytes sent plus 300 as tokens, plus the reply limit) against `AGENT_BUDGET_USD`. Where the estimate is too low, a run can end over its budget by the difference, and nothing more is sent. A missing reply limit, or one below 1, is refused |
| Cost | Charged as reported; at the worst case if the call failed or reported nothing. A reply without counts is kept |
| A log line per call | And the same as a trace event: run, agent, model, attempt, outcome, input, output, cached, cost, milliseconds. LangChain4j drops Ollama's cached count, so it says "not reported" and the cost is an upper bound |
| Secrets, provider text | `ModelFailure` has our kind and a class name, no cause. There is no key; a password in `OLLAMA_BASE_URL` is what could leak |
| **Left out** | `scripted`: tests put `MockChatModel` or a stub server in the client's place. `anthropic`: no stop needs it, so there is no key. A garbled tool call isn't sent back to the model; it is a failed call |

## 6. Two sentences for people who share a graph

> A graph per run costs well under a millisecond. Share one instead, and `chatModel(scope -> ...)` keeps its model in a field of the agent: with two callers, 241 of 1,000 calls went to the other caller's model. Add `@MemoryId`, and two calls at once under one id share a scope: 193 of 1,000 answers were the other caller's.

(The counts of the saved run; others gave 271 to 464 and 196 to 210.)

## 7. Guarantees and tests

Each test was red without its guarantee, on the sketch ([`breaks.py`](workflows-langchain4j-probe/breaks.py): 29 breaks, all noticed). The builder repeats that on the module, and the live test's rows, keys and graders are tested with scripted replies too. The core tests are one class that reads as a path (`WorkflowsTest`), on `MockChatModel` and a stub on 127.0.0.1.

| # | Guarantee | Held by | Core test, in the order of the path | Breaks |
|---|---|---|---|---|
| 1 | A team starts only if it is the only one that fits, or the member picked it; once started, it is never sent back | `only(team)`, `FitsGate`, `TextGate` | `aMessageThatFitsTwoTeamsIsAskedAboutAndHerPickThenCancelsOne` | `contains`; no gate; a lenient reader; `Repair` for a silent desk |
| 2 | No text from facts that no gate passed; one repair, and none for "nobody" | `CheckedFacts`' private constructor; the default; `Stop` | `aMisreadFactGoesBackOnceAndNobodyNeverDoes` (wrong twice: exactly 2 calls) | No gate; `maxRetries` 1 **and** 3; `Repair` for "nobody" |
| 3 | A section that didn't come back is named | `Missing`; one text for "complete" | `aSectionThatDidNotComeBackIsNamed` (the tutorial's form loses the other four) | `Read(List.of())` |
| 4 | Every call ends on time, and no call starts after the run's time (a gate or tool of ours that takes 2 s isn't cut) | `send`, `Run.timeLeft` | `aServerThatSendsHeadersAndThenNothingEndsAtTheDeadline` (one section; then all five, against the run's time) | The client's timeout alone; the call's limit alone |
| 5 | The best draft comes back with the reason; none passes unread | `Drafts` | `aLoopThatNeverPassesReturnsItsBestDraftAndSaysSo` | The last one; no critic; 3 **and** 5 rounds; always `PASSED` |
| 6 | No call is sent whose estimated worst case its run can't pay, side by side either | `Run.reserve` under one lock | `fiveBranchesShareOneBudgetAndTheRefusedOnesAreNamed` | Compare after the call |
| 7 | No provider text and no password in an answer, a log or a stack trace | `ModelFailure` | `aFailureShowsNeitherThePasswordNorTheProvidersWords` | Keep the cause |

**Hardening:** what the sketch's checks try ([`checks.txt`](workflows-langchain4j-probe/raw/checks.txt), 82): odd replies for each gate, attempts by kind of failure, reply limits, missing token counts, broken tool calls, a failure after a cancellation, an interrupted caller, threads left behind, 100 runs at once.
From the second attack: a bug in a condition, a tool and a gate each leaves the graph with its own cause; a `ClassCastException` in the client and a 404 are visible in the route's answer; a key given twice; an unknown field; silence after a cancellation leads to no second cancellation; an unread draft doesn't beat a read one unless it is better by more than two points; a price of 0.
Also Host and content type, and `theModelReadsOurWordsOnly`: recorded requests against the prompts, so that an upgrade that adds a sentence is caught.

## 8. Endpoints and demo

| Endpoint | Body |
|---|---|
| `POST /route` | `{"message", "choice"?, "form"?}`; form `list` (default), `rival` or `tutorial`; 1 to 500 characters, not blank (a blank is an exception inside the framework); always Nadia, always fresh bookings |
| `POST /chain` | `{"exhibit"}` |
| `POST /parallel` | `{"fault"?, "form"?}`; fault `fails` or `hangs`, for the section "Termination": a client of ours stands in front of Ollama's, under the meter, and throws the framework's `InternalServerException` or never answers |
| `POST /loop` | `{"notice"}` |
| `GET /runs/{id}` | Totals and trace, never a prompt |

`demo.sh up | route | chain | parallel | hang | loop | down`, with `up` and `down` as in `prompt-chaining`. Each step prints the form, the answer, what the tools did, and calls, tokens and seconds. Limits: 20 calls, 3 minutes, $0.02 per run; 20 s per call for `/parallel`, 60 s elsewhere.
All three routers run at temperature 0, so that they differ in their question only. The desks keep the provider's temperature.

## 9. Episodes: two

A wrong start and a missing end are two failures and two searches, so two episodes. The second pattern of each pair follows as the same rule, without a failure of its own.

| | 1. The router guessed | 2. One branch failed |
|---|---|---|
| Search | LangChain4j conditional agent, router picks the wrong agent | LangChain4j parallel agents, one fails |
| The failure on screen | `cancelled: CL-207, Lane swimming`, and no question | `The review failed.` Four sections read and paid for, nothing back |
| Put right | "Is this about your class bookings or your room hire?", `cancelled: nothing`; her pick, then the studio | "INCOMPLETE: 4 of 5 sections reviewed. Not reviewed: Termination ..." |
| **The rival** | The documented form with our rule in its prompt. It asks for this message too: said in the episode, and shown failing on "Please free up my Thursday slot, I don't need it now." | The documented form itself: failing loudly is right when one gap spoils the whole |
| Commands, seconds in the probes | `route`: tutorial 5, rival 1, list 2, her pick about 4; second wording 3 and 1. `chain`: 6 | `parallel`: 11 (estimate for the failing one: the same). `loop`: 4; the tutorial's 16 runs from a saved report |
| Code, at most 40 lines each | `Fits.only` + `question`, `RouteGraph.build`, `Gate.validate`, `ChainGraph.build` | `ReviewGraph.build` + `run`, `ContractReview.of`, `NoticeGraph.build`, `Drafts.best` + `passed` |
| Takeaway | Let the model say what could fit, and let code decide whether that is enough to start | Ask every branch and every loop how it ended |

`hang` (20 s, the limit) is an extra: a server that stops in the middle of a reply is a failure with a search of its own.
The first call after `up` takes about 6 s more. Each command is timed again, alone after a fresh `up`, before the viewer review.

## 10. The measured side

**How it is graded, since the code review.** The live test saves every answer whole, with the commit, a hash of the sources, the model, the settings and the date; tables are made from these files (`liveTables`), and files of different code, models or settings don't mix.
Code decides what is plain. For a notice that is: unchanged, a missing detail, too long, no text. Whether a changed notice says something false, or still holds the planted fault, is graded by a reader who sees the request, the facts and the rules, and not which loop wrote it; a grade is tied to its text, and quotes the false words.
Our loop's own check grades nothing: patterns had called a false notice of ours right and a true one of the tutorial's wrong. So the notices' counts in section 4 are the probe's, and aren't published.
A slip of the model is an outcome and never ends a set; if Ollama is gone, the set ends and nothing is saved. Every row names its temperature, its runs and its date, counts the bookings that were cancelled and that nobody had named, and has the tokens of every agent. The contract is asked in the tutorial's form at both temperatures, ours at 0; the compass in both forms.

**The module's run,** 2026-12-30, code 30925aba, answers and tables in [`saved/`](../../frameworks/workflows/saved): Thursday 40 of 40 guessed by the tutorial's router (39 cancelled the swim, 37 replies name it, and none mentions that she also has a studio that day), 8 of 40 by the rival (one wording), 0 of 40 by ours, all at temperature 0. The 18 messages: 15, 17, 17 right. The 18 objects: 13 right, 1 rightly stopped, 4 wrong.
The compass: the tutorial's 0 of 8 right, ours 1 of 1 at temperature 0. The contract: the tutorial's 3 of 8 right, and right at temperature 0, with the tokens of ours. The two right notices: 10 of the tutorial's 16 came back wrong, none of ours. The three faulty ones: ours mended 18 of 24 and reported 6 as not done. Two readers, who weren't told the version, agree on all 32 changed texts.

Swapped afterwards, because the viewer review asked: the tutorial's agents read the request, which asks for the false claim, and ours don't. Shown only the facts, the tutorial's loop made 1 of 16 wrong (both readers had passed it) and rewrote 10; shown the request, ours made 0 wrong and called 12 "not done". So the request explains most of the wrong notices.


`liveTest`, Ollama only, about eighteen minutes, one test per table so that it can run in parts. The keys are the originals', copied as test resources, and one of ours: the booking that a message names.

| Cases | Versions | Probes, 2026-12-30 |
|---|---|---|
| The 18 held-out objects, first step | Ours, beside the number that `prompt-chaining` published | 13 right, 1 rightly stopped, 4 wrong and passed: the same as published |
| The 18 held-out messages that reach the model (rules take the other 2 of 20) | Tutorial, rival, ours, beside the hand-written router | 15, 17, 17 right; hand-written: the same 18 lists as ours |
| Five Thursday wordings, 8 times | Tutorial, rival, ours | Section 4 |
| The compass, 8 times at the provider's temperature | Tutorial | 8 of 8 credit Thomas Varrick |
| The contract, once | Ours | Clauses 1.2, 3.2, 5.1 and nothing else |
| The contract, 8 times at the provider's temperature | Tutorial | 3 of 8 right |
| Two right notices, 8 times | Tutorial's loop, ours | Section 4 |
| Three notices with a planted fault, 8 times | Ours | 17 mended, 7 reported as not done |

**Tokens really sent**, read / written: 4,719 / 463 for the 18 objects, 5,207 / 156 for the 18 messages, 1,813 / 232 for the contract. The hand-written versions, run in the same way: the same three pairs. "Same answers, same tokens" is said for exactly these, at temperature 0 with the same prompts (the chain names one field `madeYear` instead of `made_year`), where it is to be expected.
The held-out sets have been used before: they compare versions and are no new rate. Model `qwen3.5:4b`, thinking off, Ollama on an Apple M1 Pro with 32 GB, other work beside it, so seconds are rough. The sketch's grader called one right notice wrong (counted as mended above, after reading).

## 11. The rule for more framework versions

Fixed now, before the measured run. The user decides; this is what we will advise.

**The readers.** Four fresh agents, no README, no repository. For each of route, chain and parallel a reader gets two folders, X and Y in random order, with every file of ours that the key's answers need and no other; the loop does less and is left out. For each class: what does it do, step by step; what ends it early; what happens when a step fails;
which lines change for one stated change (a fifth team; a second repair; five at a time). The coordinator writes the key first. Then: "which of the two would you rather change?"

| | LangChain4j | Hand-written |
|---|---|---|
| Route | `RouteGraph`, `Router`, `Fits`, `Desks`, `Gate`, `Failures` | `FrontDesk`, `ModelRouter`, `RoutePrompt`, `RouteDecision`, `RouteHandler`, `CentreRoutes` |
| Chain | `ChainGraph`, `CheckedFacts`, `Gate`, `Failures` | `Chain`, `Steps`, `GatedStep`, `CheckedFacts` |
| Parallel | `ReviewGraph`, `SectionResult`, `ContractReview`, `Gate`, `Failures` | `FanOut`, `Limits`, `BranchResult`, `Coverage`, `ReviewService`, `ReviewAggregator` |

The key names the file and line of each answer. Whoever writes it checks that every answer can be found; a default of the framework counts as found if a comment in our code states it.

| | Yes | No | Between |
|---|---|---|---|
| **A. Concise:** of the 12 choices, for the framework | 10 or more (by coin toss: 2 %) | 2 or fewer | 3 to 9 |
| **B. Understood:** right answers of 48, framework minus original | -3 or better: understood | -8 or worse (by chance about 3 % at 80 % right): not understood | -4 to -7: one more look |
| **C. Same work:** right cases of the 36 in section 10, fewer than the hand-written versions' 31 | 2 or fewer | 5 or more | 3 or 4 |
| **D. Holds:** the breaks are all noticed, no internal class and no reflection is used | yes | no | |
| **E. Lasts:** the next release (or 1.24.1, if there is none) goes in with changes to `metered`, `Gate`, `Failures` and the wiring only | yes | no | |

- **No** if any row says no.
- **Yes** if every row says yes.
- **One more pilot** in every other case, with `human-in-the-loop`: there the framework has a mechanism, and ours is the most code. After it the same table counts, and whatever isn't yes is no.

The 12 choices come from four readers and aren't independent: 10 is a strong hint, no proof. After a yes, pick patterns where the framework has the mechanism (tools, approval, MCP, A2A), not lessons that are rules of ours (`evals`, `memory`).

## 12. Risks

| Risk | What we do |
|---|---|
| A beta: builder names, guardrail results and tool defaults may change | Exact versions; tool handlers set; core tests and `theModelReadsOurWordsOnly` on every upgrade |
| The film depends on the 4B guessing | 40 of 40 at temperature 0. The builder repeats 8 runs on the final code; under 7, another wording |
| A viewer hears "LangChain4j is wrong" | Whose line it is, said each time |
| Default logs: a WARN with the provider's text per retried call, a page about tool handlers | `maxRetries(0)`; the handlers are set, in the tutorial's form too |

## 13. Left out on purpose

- Votes: one sentence, "`majority()` takes the most common vote of those that came; for more than half of those asked, pass your own strategy". A budget step in the demo: test 6 shows it.
- The Claude client, the originals' rule router and timing lab, the check against the context window (inputs are fixtures).
- The declarative form (it wants static methods or helper objects; the builder is shorter here) and `JsonExtractorOutputGuardrail` (our gate reads and judges in one place).
- The decision router (`DecisionRouterPlanner`): a second model.
- Stopping when the browser closes: Tomcat doesn't interrupt the request, so the calls go on. The run's limits end them.
- Resuming after a crash, supervisors, streaming, Temporal: a crash loses the run, as in the originals.

## 14. How somebody would try to break it

- Two JSON blocks in prose, `[1]`, `[null]`, nothing, an unknown team beside a known one: only a question may come out.
- Fail, cut off or silence the desk **after** its tool cancelled: the answer still names the cancellation, and nothing more is cancelled.
- Headers and then nothing; a byte at a time; every section at once; interrupt the thread while three calls are open (over HTTP nobody does: section 13); end the budget in the middle.
- Let the critic accuse without a quote, then say OK; fail its first call: never `PASSED` unread, and the draft is there.
- Break the URL with a password in it. Put a bug of ours into a condition, a tool and a gate: it must stay an exception, with its own cause.

## 15. Build order

1. `settings.gradle.kts`, the catalog, the module, `metered` with tests 4, 6 and 7 and its hardening. `CLAUDE.md`'s layout gets a line, `MODULES.md` the user's request in three. CI green.
2. `Gate`, `Failures`, `route` with test 1 and the tutorial's and the rival's form; `demo.sh up route`.
3. `chain` with test 2, `parallel` with 3, `loop` with 5; each with its demo step.
4. The breaks; the live test once with Ollama stopped; code review.
5. The live run, the readers of section 11, the README (one page: the first screen, four stops with their table, run it, results, limits), measured run sheets, viewer review.

Start from the sketch, not from the originals. The user reads section 11 against the result before another framework version is planned.
