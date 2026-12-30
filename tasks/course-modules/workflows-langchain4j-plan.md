# Plan: `frameworks/workflows`, the pilot of the framework versions

Module F of the course ([process](HANDOVER.md), [words and tables](COURSE.md)). First version, 2026-12-30, before any module code. Gradle path `:frameworks:workflows`,
package `com.agenticsystemdesign.workflows`, app on 127.0.0.1:8137 (no other use of that port in either repository). No compose project. Java only.
The probes behind this plan are in [`workflows-langchain4j-probe/`](workflows-langchain4j-probe).

## 1. Summary

One small Spring Boot app shows four workflow patterns with LangChain4j's agentic module, on the inputs, prompts and rules of the four hand-written modules:
[`prompt-chaining`](../../agentic-patterns/prompt-chaining), [`routing`](../../agentic-patterns/routing), [`parallelization`](../../agentic-patterns/parallelization), [`reflection`](../../agentic-patterns/reflection).
Each graph fits on one screen. With the same prompts both versions give the same answers, so the question is **what you no longer write, and what you still do**.

**The first 200 words of the README** (numbers from the probes; the comparison run replaces them):

> # Four workflows with LangChain4j, beside the hand-written ones
>
> A member of a leisure centre writes "I can't make Thursday, please cancel it." She has a swim and a studio that day. Built with a framework in the obvious way, the help desk **cancels both, and its reply mentions one**.
>
> LangChain4j runs a chain, a route, parallel branches or a loop from one screen of code. On 18 museum objects and 18 messages it gave exactly the answers of our hand-written versions, for the same tokens.
> What it doesn't do is decide what counts as finished: two branches run if two conditions hold, a loop that never passed returns its last draft, and nothing limits what a run may spend.
>
> So each graph here has a few lines of ours: a check between steps, "exactly one", a name for what is missing, the best draft instead of the last. One small class meters every call. **These lines are the pattern. The framework does the rest.**
>
> The agentic module is a beta (1.25.1-beta35): pinned here, and it may change with any release.

**The lesson:** *a framework runs the steps; you still say when a step may follow, and when the work is done.*

## 2. Versions and sources, checked on 2026-12-30

| What | Finding |
|---|---|
| `langchain4j`, `-core`, `-ollama`, `-anthropic` 1.25.1; `langchain4j-agentic` and `langchain4j-test` 1.25.1-beta35 | The latest on Maven Central (2026-12-28); 1.25.0 was seventeen days older |
| Java 25, Spring Boot 4.2.0 | **Tried:** a Boot jar with an agent behind a controller starts and answers. LangChain4j brings Jackson 2.23.0 (`com.fasterxml`), Boot keeps Jackson 3.1.8 (`tools.jackson`). It calls the model with the JDK's HTTP client |
| `langchain4j-spring-boot4-starter` 1.25.1-beta35, built on Boot 4.2.0 | **Not used.** It scans `@AiService` interfaces and builds model beans; it has nothing for agents, and its beans would go around our meter |
| Upgrade | The probes compile unchanged against 1.23.0 and 1.24.1; against 1.20.0 (five minor versions back) six symbols were missing. Compiled only, not run |

Read: the tutorials on [agents](https://docs.langchain4j.dev/tutorials/agents), [guardrails](https://docs.langchain4j.dev/tutorials/guardrails), [structured outputs](https://docs.langchain4j.dev/tutorials/structured-outputs),
[observability](https://docs.langchain4j.dev/tutorials/observability), [logging](https://docs.langchain4j.dev/tutorials/logging), and the source jars. The patterns' source is Anthropic's
[Building effective agents](https://www.anthropic.com/engineering/building-effective-agents), which the tutorial cites too.

## 3. What the framework gives, and what we still write

T = tried against a stub server or `qwen3.5:4b`; R = read in the 1.25.1 sources only. Shortened, this is the centre of the README.

| The originals' guarantee | In LangChain4j | What we write |
|---|---|---|
| A gate between two steps | **Built in:** an `OutputGuardrail` on the agent. It may return an object of ours (`successWithResult`), so the step returns `CheckedFacts`. Without the gate the step fails, because `CheckedFacts` has no public way in (T) | The gate's rule; three lines to map its verdict |
| One repair with the reason | **Built in:** `reprompt(message, prompt)`. It sends the whole conversation, like ours (T) | `maxRetries(2)`: the setting counts attempts. **1 means no repair**, 2 (the default) means one (T) |
| "No answer" never goes back | **Built in:** `fatal(reason)`: one call, then stop (T) | Choosing it |
| Broken JSON | An exception that **quotes the model's text**; no repair by itself (T) | The gate reads the raw text first, so it can repair |
| A reply cut off at its limit | Broken JSON is noticed. **Half a text passes as a text** (T) | The gate looks at the finish reason |
| Code decides the route | **Built in:** `conditionalBuilder`. **Every** branch whose condition holds runs, at the same time; if none holds, the result is `null` (T) | "Exactly one", and a branch that asks |
| Only this route's tools | **Built in** per agent. A missing required argument arrives as `null`; the default for an unknown tool or bad arguments is to fail; 100 rounds (T) | A check in the tool, three handlers, a limit of 6 |
| Branches side by side, N at once | **Built in:** `parallelMapperBuilder` with an `Executor` (T) | A pool of three threads |
| A branch that fails | By default the **whole step throws**, after all have finished, and the paid results are lost. An `errorHandler` can put a value in its place (T) | A `Missing` value, and an answer that names it |
| A deadline per branch | **No.** The HTTP client's timeout does it, and hangs up (T) | A model client with a short timeout |
| A deadline for the group | **No.** Shutting the pool down leaves the caller **waiting for ever** if a branch was still queued; an interrupted caller leaves its branches running and paid for (T) | Not built: section 14 |
| A majority of the votes asked for | `VotingPlanner` exists. Its `majority()` takes the most common vote of those that came: one vote of five decides, a tie goes to either, `null` throws (T) | The original's `Majority` |
| A critic in a clean context | **Built in:** an agent sees only its own template's variables (T) | Nothing |
| The loop ends | **Built in:** `maxIterations`. It **ends silently**: the caller gets the last draft, and no word that the condition never held (T) | A stop reason |
| Keep the best version | **No.** `outputKey` gives the last (T) | The original's `VersionHistory` |
| One budget, reserved before a call; a step cap | **No.** A `ChatModelListener` can't refuse: its exception is logged and **the call is sent** (T) | `MeteredModel` |
| A trace with tokens and cost | `AgentMonitor`: agents, inputs, outputs, times, tokens, repairs included (T). No cost; Ollama's cached tokens aren't read (R) | One line per call |
| Errors without key or provider text | **No.** Exceptions carry the provider's body, and by default two WARN lines per failed call print it **with a key that the server echoed**. A key with a line break is printed whole (T, made-up keys) | `ModelFailure`: kind and class name, no cause |
| Retries by kind | Built in: 2 more tries for everything not marked non-retriable, timeouts and unusable headers included, seen by no budget (T) | `maxRetries(0)`, and our loop inside the meter |
| A scripted model | **Built in:** `MockChatModel` in `langchain4j-test`: steps, answers by request, recorded requests (T) | Nothing. Test scope only: the artifact also registers a listener that receives every call |

**One trap decides the shape.** `chatModel(scope -> ...)` looks like the place for a per-run model. The function's result is stored in a field that all callers of the agent share. With two callers, 442 of 1,000 calls went to the other caller's model (T).
So a graph is **built for each run**, around that run's meter. That costs 0.2 to 0.4 ms (T), and "a call that no run pays for" can't be written.

**The hidden prompt.** If the model doesn't declare `RESPONSE_FORMAT_JSON_SCHEMA`, the framework appends "You must answer strictly in the following JSON format" with the fields of our class: 115 tokens more in the facts step (T). Declared, the requests
have our words only, and both versions read 1,152 and wrote 185 tokens on the compass. The derived schema makes every field optional unless `@JsonProperty(required = true)`, and it **ignores a name** given there, so an answer that follows it can't be read (T).

**A schema that depends on the input** (this object's makers, this brief's facts) can't come from a type. An agent method may take `ChatRequestParameters`, and these win over the derived schema (T). It matters: with the fact id as free text, the critic's accusations
stayed unproven to the end in 3 of 5 runs; with an enum of ids, in 0 of 5. The mapper hands an item to the first parameter only, so a schema per *section* isn't possible there: the clause is free text, and code checks it.

## 4. Shape

```mermaid
flowchart LR
  C[demo.sh] -->|POST| W[WorkflowController<br/>Host check, JSON only]
  W -->|a run| G{Graph for this run}
  G --> CH[ChainGraph<br/>sequence + gates]
  G --> RO[RouteGraph<br/>router, then exactly one]
  G --> PA[ParallelGraph<br/>mapper + Missing]
  G --> RE[ReflectGraph<br/>loop + best version]
  CH & RO & PA & RE -->|every call| M[MeteredModel<br/>reserve, send, settle,<br/>trace, own errors]
  M --> R[(Run<br/>budget, step cap, trace)]
  M --> L[LangChain4j client<br/>Ollama, or Claude opt in]
  CH & RO & PA & RE -.->|ask| K[rules<br/>copied unchanged from the originals]
  G -->|result or exception| E[Ending<br/>done, asked, incomplete, stopped]
  E --> C
```

| Package | Holds |
|---|---|
| `chain`, `route`, `parallel`, `reflect` | One `...Graph` each: the agents' interfaces with their prompts, and the wiring. Plus the plain form of the same graph, in `naive` |
| `metered` | `MeteredModel`, `ModelFailure`, `Models` (the clients), and `Run`, `Runs`, `LimitException`, `TraceEvent` copied from `prompt-chaining` |
| `rules.<pattern>` | The originals' pure classes, **unchanged except for the package line and a few added `public`s**, with what they need: `CheckedFacts`, `CheckedText`; `CentreDesk`, the teams' texts; `SectionSplitter`, `Majority`; `CodeChecks`, `FindingFilter`, `VersionHistory`, `StopRule`, `RevisionOrder` |
| `web` | Controller, `LocalOnlyFilter`, `Ending`, error advice |

**Decisions**

- **Agents by annotation, wiring by builder.** A prompt reads best on its method, and that is how both styles write it. The declarative wiring needs static methods for the model, the pool and the error handler, and ours belong to a run. One style of wiring, not both.
- **A shared package is justified.** `metered` depends on `langchain4j-core` only and holds no pattern. Later framework versions copy it, as the pattern modules copied the gateway.
- **The rules are copied, not rewritten.** The framework has nothing for them, and the comparison is worthless if they differ. `compare.sh` refuses to run when a copy has drifted.
- **`planning` stays out.** Its lesson is a plan as data that code can refuse. The framework's planners work differently, so there is nothing to put side by side.

### `MeteredModel`

It implements `ChatModel` around the real client and forwards `defaultRequestParameters()` and `supportedCapabilities()`. `with(ChatRequestParameters)` gives a view with other defaults (reply limit, temperature, thinking) on the same run. `doChat`:

1. Worst case = (UTF-8 bytes of messages, tool definitions and schema, plus 300) at the input price, plus the reply limit at the output price. A token is at least one byte, so this errs high and needs no estimator.
2. `run.reserve(worst)`. A refusal is a `LimitException`; nothing was sent.
3. Send. Settle with the reported tokens, or with the worst case if it failed. Claude reports cached tokens apart from the input: add them.
4. `RateLimitException` and `InternalServerException` are tried again, three attempts in all, each reserved again. Everything else, timeouts included, ends at once.
5. Any exception becomes `new ModelFailure(kind, className)`: no cause, no message from outside. One log line and one trace event per attempt.

The clients are built with `maxRetries(0)` (this also silences the WARN lines), no request logging, and the JSON schema capability.

## 5. The four graphs

Sketches of what was tried; `FactsGate` ran as printed. Prompts are the originals', word for word.

**Chain.** `FactsGate` turns the original's `Outcome` into the framework's words; `TextGate` does the same for texts.

```java
interface FactsReader {
    @SystemMessage(SYSTEM) @UserMessage("{{question}}")
    @Agent(outputKey = "facts")
    CheckedFacts read(@V("question") String question, @V("exhibit") Exhibit exhibit, @V("schema") ChatRequestParameters schema);
}

record FactsGate(MakersFile makers) implements OutputGuardrail {
    public OutputGuardrailResult validate(OutputGuardrailRequest request) {
        var exhibit = (Exhibit) request.requestParams().variables().get("exhibit");
        return switch (CheckedFacts.check(exhibit, makers, request.responseFromLLM().aiMessage().text())) {
            case Passed<CheckedFacts>(var facts) -> successWithResult(facts);
            case NoAnswer<CheckedFacts>(var why) -> fatal(why);
            case Refused<CheckedFacts>(var problems) -> reprompt(String.join("; ", problems), FactsPrompt.repair(problems));
        };
    }
}

static final OutputGuardrailsConfig ONE_REPAIR = OutputGuardrailsConfig.builder().maxRetries(2).build(); // counts attempts

sequenceBuilder(LabelChain.class).subAgents(
        agentBuilder(FactsReader.class).chatModel(model).outputGuardrails(new FactsGate(makers)).outputGuardrailsConfig(ONE_REPAIR).build(),
        label, audio, children)
```

The text writers take `@V("facts") CheckedFacts`; an `agentAction` after the gate writes entry, maker and year for their templates. A string under `facts` is refused before a call is sent (T).

**Route.** The router returns `record Fits(List<Team> candidates)`: here the schema comes from the type alone.

```java
conditionalBuilder()
    .subAgents(only(CLASS_BOOKINGS), classes)         // only(team): candidates, without doubles, are exactly [team]
    .subAgents(only(ROOM_HIRE), rooms)
    .subAgents(only(CENTRE_INFO), info).subAgents(only(PAYMENTS), payments)
    .subAgents(scope -> fits(scope).size() != 1, question)   // nonAiAgentBuilder: code writes the question
```

The plain form has `candidates.contains(team)`, the direct translation of "list what could fit". A member's `choice` goes to the handler without a router. A `null` list and an unknown team end as a question, as in the original.

**Parallel.** Sections and votes use the same mapper; what differs is how code combines the results.

```java
parallelMapperBuilder(Reviews.class).subAgents(reviewer).itemsProvider("sections")
    .executor(threeThreads)
    .errorHandler(error -> ErrorRecoveryResult.result(new Missing(Ending.reasonFor(error.exception()))))
```

Results come back in the order of the items (T), so a section is known by its position. The plain form returns empty `Findings` from the error handler.

**Reflect.** Check, criticise if code found nothing, judge, revise.

```java
loopBuilder().subAgents(check, critic, judge, reviser)   // critic: activationCondition(failures are empty)
    .maxIterations(4)
    .exitCondition(scope -> !scope.readState("stop", "").isEmpty())
```

`check` and `judge` are `agentAction`s. **`check` also resets the last review:** a skipped agent leaves its old answer in the scope (T). `judge` adds the version to `VersionHistory` and writes the stop reason or the next `RevisionOrder`. `CriticGate` keeps the first
review and merges the second into it with the original's `repairedBy`: an accusation that is taken back is no approval. If a call is refused or fails, `Ending` returns the best version so far, because the history belongs to the run and not to the scope.
The plain form is the tutorial's loop: a critic that gives a score, an editor that improves, out at 0.95 or after five rounds.

## 6. Guarantees

Each test is red without its guarantee. The builder shows that with a list of breaks for `plaintest.py`.

| # | Guarantee | What makes it hold | Test | The break |
|---|---|---|---|---|
| 1 | No text is written from facts that no gate passed | `CheckedFacts` has one way in, the gate | C1 | Let the step return the plain record, without the gate |
| 2 | One repair; "nobody" is never sent back | `ONE_REPAIR`; `fatal` | C1, C2 | `maxRetries(1)`; `reprompt` for `NoAnswer` |
| 3 | A handler runs only if exactly one team fits | `only(team)` | C3 | `contains` |
| 4 | A branch that didn't come back is named | `Missing` in its place; `ReviewAnswer` is sealed and only `Complete` says "nothing found" | C4 | Return empty findings |
| 5 | A decision needs more than half of the votes asked for | `Majority` divides by the plan | C5 | `VotingStrategy.majority()` |
| 6 | The caller gets the best version and why it ended | `VersionHistory`, `StopReason` | C6 | `outputKey("draft")` |
| 7 | No call is sent that its run can't pay for, in parallel either | `Run.reserve` under one lock; a graph takes a `MeteredModel` | C7 | Meter with a listener |
| 8 | No key and no provider text in an answer, a log or a stack trace | `ModelFailure` without a cause; `maxRetries(0)` | C8 | Keep the cause; leave `maxRetries` out |
| 9 | The model reads our words only | The capability is declared; recorded requests are compared with the originals' text | H1 | Remove the capability |
| 10 | Runs at the same time don't share a meter | A graph per run | H2 | One shared agent with `chatModel(scope -> ...)` |

## 7. Tests

**Core**, one class that reads as a path (`WorkflowsTest`), on `MockChatModel`:

1. `aMisreadFactIsRepairedOnceBeforeAnyTextIsWritten`
2. `nobodyFromTheFileEndsTheChainAndIsNotSentBack`
3. `aMessageThatFitsTwoTeamsIsAskedAboutAndCancelsNothing` (and the plain graph cancels two)
4. `aSectionThatDidNotComeBackIsNamedInsteadOfReadingAsNoProblem`
5. `aMissingVoteNeverMakesAMajority`
6. `aLoopThatNeverPassesReturnsItsBestVersionAndSaysSo`
7. `fiveBranchesShareOneBudgetAndTheRefusedOnesAreNamed`
8. `aFailureShowsNeitherTheKeyNorTheProvidersWords`: a stub server that echoes a made-up key, both clients, a key with a line break; reads the answer, the captured output and the printed stack trace

**Hardening** (`src/hardeningTest`): H1 `theModelReadsOurWordsOnly`; H2 `twoRunsAtOnceEachPayForTheirOwnCalls`; retries by kind, and each one paid; a hung call hangs up at its timeout (a socket that waits for the end of the stream); a half text is refused; a skipped critic
leaves no old review; a tool called without its argument, or one that isn't there; `null` and unknown candidates; the step cap ends a model that calls a tool for ever, and the answer names what was already cancelled; Host and content type; the claims of `Run` that came with the copy.
H1 also catches an upgrade that adds a sentence to a prompt.

**No test reaches a paid model.** Tests get a `MockChatModel` or a stub on 127.0.0.1 as the client bean; the convention plugin takes the keys out of the environment; `anthropic` has to be chosen by name. `liveTest` is Ollama only unless it is told otherwise.

## 8. Endpoints and demo

| Endpoint | Body |
|---|---|
| `POST /chain` | `{"exhibit", "plain"?}` |
| `POST /route` | `{"message", "choice"?, "plain"?}`; at most 500 characters; the member is always Nadia; every call starts with fresh bookings |
| `POST /parallel` | `{"faults"?, "budgetUsd"?, "plain"?}` |
| `POST /votes` | `{"faults"?}` |
| `POST /reflect` | `{"draft", "plain"?}` |
| `GET /runs/{id}` | Totals and trace: per call the agent, tokens, cost, time, outcome; never the prompt |

`demo.sh up`, then the steps `chain`, `route`, `parallel`, `reflect`; extras `votes`, `budget`; `down`. It copies the rules for `up` and `down` from `prompt-chaining`. **Each step shows the plain graph's failure first, then the same input put right**, then one line that names the original's step
with the same input. The numbers below each step are calls, tokens and seconds.

| Step | Plain graph | Put right |
|---|---|---|
| `chain`: the compass | Three texts credit Thomas Varrick, 1866 | Refused, repaired once: Edith Varrick, 1866 |
| `route`: "I can't make Thursday, please cancel it." | Swim **and** studio cancelled, the reply names one | "Your class bookings or your room hire?", nothing cancelled; then her choice |
| `parallel`: the contract, with `data-protection` hanging and `termination` failing (injected) | "Review complete. 1 issue found" | "INCOMPLETE: 3 of 5 sections reviewed. Not reviewed: ..." |
| `reflect`: `cards-good-plain`, a notice that is right | The last draft blames the bank, which nobody has confirmed; no sign that five rounds weren't enough | Version 1 comes back, `PASSED` |

`reflect` can come out either way, so its plain side runs three times and prints every ending. The branch timeout is 20 s here (60 s in the original), so that nobody waits a minute.

## 9. Episodes: two

Four stops in one episode would be four failures. In pairs, each has one.

| | 1. **Who checks between two steps?** | 2. **Finished, or just over?** |
|---|---|---|
| The question somebody searches for | LangChain4j agentic workflow: how do I validate a step? | LangChain4j parallel agents, loop agent: what if one fails? |
| The failure | The framework goes on with whatever the model said: two bookings cancelled | Work that isn't finished looks finished: "Review complete" with two sections unread |
| Demo | `chain route` | `parallel reflect` |
| On screen | `FactsReader` + `FactsGate`, `ChainGraph.build`, `RouteGraph.build`, `MeteredModel.doChat` | `ParallelGraph.build`, `ReflectGraph.build`, `Ending.of` |
| The takeaway | A framework runs the steps; you say when the next one may start | Ask every branch and every loop how it ended |
| Seconds (from the probes; measured again before the viewer review) | `chain` about 7 + 9; `route` about 9 + 1 + 3 | `parallel` about 22 + 22; `reflect` about 3 x 25 + 4: shown from a saved run after the first |

Each command stands alone after a fresh `up`. The first model call takes about 6 s more, while the model loads. The hand-written graph isn't shown again: the viewer gets the link and the sentence that names what differs.

## 10. What the probes showed

`qwen3.5:4b`, Ollama 0.40.26, Apple M1 Pro with 32 GB, 2026-12-30, builds of another project running beside it. Both versions in one process, same prompts.

| Pattern, cases | Hand-written | LangChain4j | Tokens read / written |
|---|---|---|---|
| Chain: compass, barograph, telescope | right / wrong and passed / stopped | the same, all texts equal to the letter | 2,485 / 392 both |
| Chain, first step: the 18 held-out objects | 13 right, 1 rightly stopped, 4 wrong and passed | the same 18 answers | equal in each |
| Route: 18 of the 20 held-out messages (rules take 2) | 9 of 10 clear ones right, 5 of 5 and 3 of 3 asked | the same 18 lists | 5,207 / 156 both |
| Handler after the choice, 5 wordings | 4 cancelled the studio, 1 nothing | the same (temperature isn't 0: other words) | |
| Contract, twice | 1.2, 3.2, 5.1; nothing else | the same | 1,813 / 232 both |
| Vote, twice 5 at temperature 0.8 | 4 to 1 for YES, twice | 4 to 1 for YES, twice | 1,140 / 294-395 |
| Reflection from 5 labelled drafts, **critic's schema simplified** | 4 `PASSED`, 1 `NO_IMPROVEMENT` | 2 `PASSED`, 3 `NOTHING_TO_FIX`, 1 of these with its planted fault still in | the schema's doing: section 3 |
| Plain route, 5 wordings | | **both bookings cancelled in 3, one in 2** | 4-5 calls |
| The tutorial's loop, 3 drafts x 2 | | **all 6 ended with a fault** that code or the grader sees, the 4 from right drafts too; 5 at the round limit, without a word | 3-10 calls |

**Equal requests.** With a stub that always answers the same, the two reflection loops send the same words, call by call, repair included. What differs: the framework's Ollama client drops `additionalProperties: false` and adds empty `stop` and `tool_calls` lists.

**An open doubt.** With the exact schema the same 5 drafts ended `PASSED` 5 times by hand and 4 with the framework. The fifth, `skerra-refund`, was then run four more times each: the planted fault was mended in **5 of 5 by hand and 2 of 5 with the framework**. We found no cause: the critic's
first answer is identical, and the reviser alone mends the fault as often with either request (11 and 13 of 14). At temperature 0.7 it may be chance. The comparison run looks here first.

**Whoever goes second looks faster:** the first step took 1.5 s and then 0.9 s, because the second version found the prompt in Ollama's cache. The comparison run has to alternate.

## 11. The comparison run

`frameworks/workflows/compare.sh`, once, on the final code, with the machine to itself. It builds the four originals and this app, starts one original at a time beside this one, sends each case to both, and **swaps who goes first from case to case**. Results are saved as they come. It refuses to start if
a rules class differs from its original in anything but package, imports and `public`, or if a version doesn't answer.

| Pattern | Cases | Graded by |
|---|---|---|
| Chain | The museum's 5 objects, whole chain; the 18 held-out objects, first step (both `liveTest`s, same session: the original has no endpoint for them) | Code, with the original's keys. Texts: if not equal, the blind reader |
| Route | The 20 held-out messages, router only; the 5 wordings, asked and then chosen | Code: the key, and the bookings cancelled, not the reply |
| Parallel | The contract 3 times without faults, once with; the vote 5 times | Code: planted clauses 1.2, 3.2, 5.1, and any other; YES |
| Reflect | The 12 labelled drafts, twice; `skerra-refund` ten times | Code (the original's `TrapGrader` and `CodeChecks`), and the blind reader |

The held-out sets have been used by the originals. Here they compare two versions on equal input; they are no new rate for either. **The blind reader** is a fresh agent. It gets each brief and two final texts in random order, isn't told where they come from, and says for each: any false statement, any lost detail,
which is better, or neither. The key is opened afterwards.

The table has a row per pattern and version: right, wrong and nothing says so, asked or stopped, calls, tokens, seconds per case, cost. **Cost is counted for both without the cache discount**, since LangChain4j doesn't report Ollama's cached tokens. Claude Haiku 5.5 is opt in and not part of the run; the
Claude client was tried against a stub only.

## 12. The rule for "more framework versions"

Written on 2026-12-30, after the probes and before the comparison run. The user decides; this is what we would read out of the result.

**For,** if all of these hold:

1. At temperature 0 the two versions differ in at most 2 of the 43 cases (5 + 18 + 20). On reflection and votes neither side has 3 more wrong results than the other. A difference has a cause that we can name.
2. The framework adds at most 5 % tokens, and no call escapes the meter.
3. A reader who knows only the original's README explains each graph after one look, and says what the framework does in it. The viewer reviewer does this for all four; three must succeed.
4. What we still write is either the pattern's own rule or the shared `metered` package. At most two workarounds for the framework itself. Today: a graph per run, and resetting a skipped agent's answer.
5. The next release goes in with changes to `metered` and the graphs' wiring only, and H1 stays green.

**Against,** if one of these holds: a guarantee needs an internal class or reflection; the graph needs so many lines around it that a reader asks why the framework is there; a new shared-state fault like the one in section 3 turns up in a part that we use; or 3 fails.

**If it is a yes, pick by lesson:** a framework version makes sense where the framework has the pattern's *mechanism* (tool loops, guardrails, `human-in-the-loop`, `mcp`, `a2a`). Where the lesson is a rule of ours (`evals`, `memory`, `data-analyst-agent`), it would show our code again.
Equal answers alone aren't an argument for either side: with equal prompts they are to be expected.

## 13. Risks

| Risk | What we do |
|---|---|
| The agentic module is beta, guardrails are "experimental" | Exact versions in the catalog, with the check beside them and apart from `rag`'s 1.25.0-beta35. Most exposed on an upgrade: guardrail results, builder names, and the tool error defaults, which the framework already says will change (so we set all three) |
| Hidden prompts | H1, and the token counts side by side |
| Hidden retries | `maxRetries(0)`. By default a call is sent up to 3 times, so a timeout lasts three times as long |
| Default logs | INFO: skipped agents. WARN: retries with the provider's text, swallowed listener exceptions, a page about tool error handlers. The first is turned off by its log level, the others by the settings above |
| Tomcat logs the root cause of an uncaught exception | No exception of the framework leaves a graph: `Ending`, and one error advice behind it |

## 14. Left out on purpose

- **A deadline for the whole group.** Five branches, three threads and 20 s each end within 40 s, and a failing server adds its retries. The original has a real one; the README says so.
- Hanging up when the *caller* leaves: the framework doesn't cancel its branches.
- Resuming a stopped chain, timing reports, the originals' rule router and lab. The framework has recovery of its own (`AgenticScope` stores): another day.
- The check against the context window: inputs are fixtures, and a message has at most 500 characters.
- The original tells the model when Ollama can't parse its tool call; here it is a server error and tried again.
- Supervisor and other planners, streaming. Spring AI and Embabel were considered: one framework answers the question, and LangChain4j has all four workflows by name.
- No Temporal: a crash loses the run, as in the originals.

## 15. How somebody would try to break it

- Put text under the key `facts` from another step: refused before a call.
- Answer `["ROOM_HIRE","ROOM_HIRE"]`, `[]`, `null`, an unknown team, all four teams: only the first may reach a handler.
- Send a message with `{{teams}}` in it: it stays text (T).
- Start 200 routes at once and add up each run's calls. End the budget in the middle of five branches: nothing sent after the refusal, every gap named, every call settled.
- Answer 200 with the key in a body that isn't JSON; look for it in the log, the answer and the trace.
- Let the critic accuse without proof, then say OK: not `PASSED`.
- Fail the reviser's call in round 2: the better version comes back, not an error.
- Change one word in a copied rules class: `compare.sh` stops.

## 16. Build order

1. `settings.gradle.kts`, the catalog entries with their comment, the module, `metered` with C7, C8 and its hardening tests. CI green.
2. `rules` (copied), then `chain` with C1, C2, H1; `demo.sh up chain`.
3. `route` with C3 and H2; `parallel` with C4, C5; `reflect` with C6. After each, its demo step.
4. The breaks of section 6; the live test with Ollama stopped (it must fail and count nothing); code review.
5. The comparison run, the blind reader, the README (one page: the first screen, the table of section 3, four short stops, run it, results, limits), measured run sheets, viewer review.

After step 5 the user reads section 12 against the result, before any other framework version is planned.

## 17. Questions, decided by the recommendation

| Question | Recommendation |
|---|---|
| One episode or two? | Two: each pair shares one failure |
| Copy the rules, or call the originals' classes? | Copy: modules stand alone. `compare.sh` guards the copies |
| Is the plain graph a fair picture of the framework? | Yes, if we say whose fault it is. `contains` is our mistake, which the framework allows; the loop is the tutorial's own form; the empty result is a documented option. The README says so in these words |
| Show the original's code again? | No: link, and name the difference |
| Haiku in the comparison? | No: equal requests are the point, and a second model adds nothing to it |
| Report the shared `chatModel(scope -> ...)` field to the project? | The user decides; the small repro is in the probe folder. Look for an existing issue first |
| `frameworks/` as a new top folder? | Yes, as the brief says. `CLAUDE.md`'s layout gets one line in the module's pull request |
