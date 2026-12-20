# Parallelization: several model calls at once, and what to say when some don't come back

A contract check for a fictional tea company, Pellworth Teas. Its fulfilment agreement is reviewed by five model calls,
one per section and up to three at the same time, and one tricky yes/no question about a clause is put to the model five
times.

Those are the pattern's two forms. **Sectioning** gives each call a different part of one task. **Voting** gives every
call the same question. Starting the calls takes ten lines. The rest of this module is about the branch that doesn't
come back, because the two forms need opposite rules for it:

- **A missing section is a hole.** No other section can fill it, so the answer has to name it.
- **A missing vote is a smaller sample.** The decision can stand without it, if more than half of the votes *asked for*
  agree.

## The failure, with and without the pattern

The same contract, prompts and faults, sent to two endpoints. `data-protection` hangs and `termination` fails with a
500 on every attempt. Both sections contain a real problem.

| | `POST /reviews/naive` | `POST /reviews` |
|---|---|---|
| Fan-out | `CompletableFuture` with a timeout, errors logged and turned into `null`, nulls filtered out | [`FanOut`](src/main/java/com/agenticsystemdesign/parallelization/fanout/FanOut.java) |
| The answer starts | "Contract review complete. 1 issue found" | "INCOMPLETE: 3 of 5 sections reviewed. Not reviewed: Data protection (timed out after 60 s), Termination (the model failed: ...)" |
| The hung call | Still connected after the answer is back | Hung up at its deadline |

[`NaiveReview`](src/main/java/com/agenticsystemdesign/parallelization/review/NaiveReview.java) isn't a straw man: it has
a deadline, it handles errors, and its timeout looks like it works.

## Component map

```mermaid
flowchart LR
  C[demo.sh] -->|POST /reviews| RS[ReviewService]
  C -->|POST /votes| VS[VoteController]
  RS --> SP[SectionSplitter<br/>one branch per heading]
  VS --> VO[Voter<br/>N identical branches]
  SP --> F[FanOut<br/>virtual threads, slots,<br/>branch + group deadline]
  VO --> F
  F -->|one call per branch| G[ModelGateway<br/>reserve, call, settle]
  G --> B[(Run<br/>one budget and step cap<br/>for all branches)]
  G --> M{adapter}
  M --> S[scripted]
  M --> O[Ollama]
  M -.->|demo fault| H[HangingServer<br/>never answers,<br/>sees the hang-up]
  F -->|Done / Failed / TimedOut| CV[Coverage<br/>planned minus done = gaps]
  CV --> RA[ReviewAggregator<br/>merge by section]
  F --> MJ[Majority<br/>of the votes asked for]
  RA --> C
  MJ --> C
  C -->|POST /reviews/naive| N[NaiveReview<br/>CompletableFuture,<br/>drops what is missing]
  N --> G
```

| # | Component | Why it exists |
|---|---|---|
| 1 | Gateway, run, trace | Every call is paid for from one budget, whichever branch makes it |
| 2 | `SectionSplitter`, `Voter` | The plan: which branches there are. Everything later is checked against it |
| 3 | `FanOut` | Runs the branches side by side, with a limit on how many and for how long |
| 4 | `BranchResult`, `Coverage` | A result has three forms, and what is missing is worked out from the plan |
| 5 | `ReviewAggregator` | Combines sections: names the holes |
| 6 | `Majority` | Combines votes: counts against what was asked for |
| 7 | `TimingReport` | Shows waiting apart from model work, so nobody mistakes concurrency for speed |
| 8 | `NaiveReview`, `NaiveVote`, faults | The "without" side, for the demo only |

## Guarantees, and what makes each one hold

| # | Guarantee | Production design | Laptop stand-in (gap) | What makes it hold | Test |
|---|---|---|---|---|---|
| 1 | No interleaving of calls takes the run past its cap | A budget row in a database, shared by processes | In memory (one process, lost on restart) | [`Run.reserve`](src/main/java/com/agenticsystemdesign/parallelization/run/Run.java) tests and adds the worst case under one lock | C5 |
| 2 | Every line of the contract is in exactly one branch, and branches share no state | Splitting by document structure | Markdown headings | [`SectionSplitter`](src/main/java/com/agenticsystemdesign/parallelization/review/SectionSplitter.java) cuts from heading to heading and refuses duplicate ids and empty sections | C1 |
| 3 | One result per branch, at most N in flight, nothing still running when `run` returns | The same inside a process; a workflow engine across crashes | The same (a crash loses the run) | Two nested executors in [`FanOut`](src/main/java/com/agenticsystemdesign/parallelization/fanout/FanOut.java): closing one waits for its threads, and a slot is released only after that | C2, C4, C6 |
| 4 | A planned branch without a result is a gap with a reason | The same | None | [`Coverage`](src/main/java/com/agenticsystemdesign/parallelization/fanout/Coverage.java) takes the planned ids minus the done ids; it doesn't collect errors | C3 |
| 5 | "Nothing found" is only said about a complete review | The same, with the gaps queued for a person | Gaps are only returned | [`ReviewAnswer`](src/main/java/com/agenticsystemdesign/parallelization/review/ReviewAnswer.java) is sealed, and only `Complete` has those words. No model writes the combined text | C3, C5 |
| 6 | A decision needs more than half of the votes asked for | The threshold set by what each mistake costs | A fixed majority | [`Majority`](src/main/java/com/agenticsystemdesign/parallelization/vote/Majority.java) divides by the planned ids, so failed and late votes stay in the divisor | C7 |
| 7 | Waiting, for a slot and at the model, is shown apart from model work | Tracing | Worked out from the run's trace | [`TimingReport`](src/main/java/com/agenticsystemdesign/parallelization/report/TimingReport.java) subtracts the time Ollama reports for the call; if it isn't reported, it says so | C3 |

## Reading map

The classes that *are* the lesson, in request-path order. Pure means no framework and no I/O.

| Step | Class | What to look for |
|---|---|---|
| Plan the branches | [`SectionSplitter`](src/main/java/com/agenticsystemdesign/parallelization/review/SectionSplitter.java) (pure) | The preamble goes to everyone, each section to one branch |
| The work of a branch | [`SectionReviewer`](src/main/java/com/agenticsystemdesign/parallelization/review/SectionReviewer.java) | The clause numbers are an enum in the schema; an unusable reply is an exception, never an empty list |
| Run them | [`FanOut`](src/main/java/com/agenticsystemdesign/parallelization/fanout/FanOut.java) (pure) | Where the slot is released, the two deadlines, the second look at the clock, `cancel(true)` |
| How a branch ends | [`BranchResult`](src/main/java/com/agenticsystemdesign/parallelization/fanout/BranchResult.java) (pure) | `Done`, `Failed`, `TimedOut`: no null |
| Pay for them | [`Run`](src/main/java/com/agenticsystemdesign/parallelization/run/Run.java) (pure) | Check and reserve are one step |
| What is missing | [`Coverage`](src/main/java/com/agenticsystemdesign/parallelization/fanout/Coverage.java) (pure) | Gaps come from the plan |
| Combine sections | [`ReviewAggregator`](src/main/java/com/agenticsystemdesign/parallelization/review/ReviewAggregator.java) (pure) | The contract's order, and which of the three answers it may give |
| Combine votes | [`Majority`](src/main/java/com/agenticsystemdesign/parallelization/vote/Majority.java) (pure) | The divisor |
| The other way | [`NaiveReview`](src/main/java/com/agenticsystemdesign/parallelization/review/NaiveReview.java) | Two small lines that lose a section and leak a call |

**Plumbing:** `gateway` and the rest of `run` (the skeleton every pattern module shares, copied from
[routing](../routing)), `demo` (the faults), `web` (endpoints and what a request starts with), the records in `review`
and `vote`, `Fixtures`, `BranchFailures` and the configuration classes.

## How each guarantee is made solid

**Nothing outlives the fan-out.** Each branch has a supervisor thread, and each supervisor runs its call in an executor
of its own, both in try-with-resources. `close()` waits for every thread, so `run` can't return while a call is in
flight. At its deadline the supervisor cancels the call, which interrupts it. Then it waits until the call has really
ended, and only after that does it give its slot back. "At most three" therefore counts calls until
they have ended, not until they were told to stop.

**The dependency in that.** It needs work that stops when it is interrupted. Here the only blocking work is a gateway
call, and it does stop: the interrupt cancels the HTTP exchange, the connection closes, and Ollama drops the request.
Work that ignores interrupts would hold `run` open past its deadline. Java's `StructuredTaskScope` documents the same
condition. It is the same idea as a JDK API, and it was still a preview in Java 25, so it isn't used here.

**Two deadlines.** A branch's clock starts when it gets a slot, the group's when the request starts. A branch that never
got a slot sent nothing and cost nothing, and its gap says "not started". That needs a second look at the clock after
the slot arrives. When the group's deadline ends a hung branch, its slot comes free at that moment, and a waiting branch
could take it and start a call that nobody has time for.

**A cancelled call is paid for.** It is charged its worst case, because the provider may bill it. A timeout can't free
money for more calls. The bound holds only as long as the worst case errs high: the full reply limit, and an input
estimate that rounds up.

**The step limit leaves room for every retry.** A run may make 15 calls: five branches with three attempts each. With
fewer, branches that keep failing could use up the calls of one that doesn't. If a limit does refuse a retry, the gap
says both: "the model failed: ..., and the run's budget limit refused a retry".

**Gaps come from the plan.** If the aggregator collected errors, a result lost in a way nobody thought of would be
silent. Taking the planned ids minus the done ids leaves no such way. And because code writes the answer, no model can
leave the gaps out.

**Votes are counted against what was asked for.** Counted against the replies received, a single call that happened to
survive would be a majority, whichever way it voted. `POST /votes` also returns `amongSurvivors`, which is that mistake,
on the same ballots.

**What the vote is good for, and what it isn't.** `qwen3.5:4b` doesn't always answer this question the same way. At
temperature 0.8, the setting that makes the votes differ, 15 of 46 votes were wrong (M1 Pro, 32 GB, 2026-12-20). A single
answer would hide that; a split shows it. But a clear majority can be wrong: one full vote in the recorded run was, by 4
to 1. The votes come from one model reading one prompt, so they aren't independent: they share its mistakes, and more
votes don't fix that. All of this is one question, and a single call at temperature 0 wasn't measured, so nothing here
shows that voting beats one call.

## Failure modes

| Failure | In the demo | Handled by |
|---|---|---|
| A section that timed out reads as "no problem" | `naive`, then `gaps` | `Coverage`, `ReviewAnswer` |
| A timed-out call goes on in the background | `naive`: the server still sees it `OPEN` | `FanOut`; the server sees `HUNG_UP` |
| One surviving vote out of five reads as a majority | `quorum` | `Majority` |
| Branches race for the last of the budget | `budget` | `Run`; the refused sections are gaps |
| Concurrency sold as speed | `timing` | `TimingReport` |
| A broken or cut-off reply reads as "nothing found" | May happen live; scripted in the hardening tests | `UnusableAnswer`: a declared gap, with no repair call |

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| Durability | In memory | Child workflows, as in [incident-investigation-agent](../../problem-breakdowns/incident-investigation-agent) | A crash loses the run and what it paid for |
| Concurrency limit | Slots per request | A shared limit in front of the provider | Two requests together use twice the slots |
| Budget | One object per run | A row in a database, reserved by a conditional update | Only one process can share it |
| Model | One local model that may serve one call at a time | A provider that really serves calls side by side | Concurrency may gain no time here (see "Observed run") |
| Gaps | Returned to the caller | Queued for a retry or a person | Nobody follows them up |
| Vote threshold | More than half | Set by what a false alarm and a miss cost | A majority isn't always the right bar |
| Faults | `agent.demo.faults: true` | No such switch | Turn it off and the hanging server and its endpoints are gone |
| Access | Loopback, no login | Authentication | Anyone on the machine can call it |

## Run it

```bash
brew install ollama                          # native on macOS, not in Docker
ollama serve                                 # leave it running, and use a second terminal for the rest

ollama pull qwen3.5:4b
agentic-patterns/parallelization/demo.sh     # every step; or name them: demo.sh up gaps
agentic-patterns/parallelization/demo.sh down
```

The app listens on 127.0.0.1:8093 and needs no other infrastructure. It has adapters for `scripted` and `ollama` only;
if your shell sets `AGENT_MODEL_PROVIDER` to something else, start it with `AGENT_MODEL_PROVIDER=ollama`.
[`demo.http`](demo.http) has the same requests one by one.

| Step | What it shows |
|---|---|
| `review` | Five sections, up to three calls at a time, one answer |
| `naive` | Two sections missing (injected), and an answer that says "complete"; the hung call is still connected |
| `gaps` | The same request with the pattern: both sections named, the call hung up |
| `budget` | Five calls racing for money that is enough for two |
| `vote` | Five votes, then four (one injected failure). Three of the five have to agree: with four left, a 2 to 2 split ends `UNDECIDED` |
| `quorum` | Four injected failures: `UNDECIDED` with one vote of five counted, where a count of the survivors decides |
| `timing` | The same review at 1 and at 5 slots: where the branches waited, for a slot or at the model |

### How many calls does Ollama serve at once?

`OLLAMA_NUM_PARALLEL` sets it; the other calls wait in a queue. When it is unset, Ollama chooses a value as it loads the
model, from the memory that is free. With 1, five concurrent calls run one after another, and **the queue uses up the
branch deadline**: that is why the default is three slots and a minute per branch. The `timing` step prints the value
next to the numbers. To try another one, restart the server with `OLLAMA_NUM_PARALLEL=4 ollama serve`.

## Observed run

The whole demo and `liveTest`, once, on 2026-12-20: `qwen3.5:4b` on Ollama 0.40.22, MacBook with an M1 Pro and 32 GB.
Ollama served one request at a time (`parallel=1`, its own choice). The model was already loaded, with the prompts in
its cache from earlier runs. Prices are the repo's shadow prices.

| Step | What happened |
|---|---|
| `review` | Complete. All 3 planted problems found (1.2, 3.2, 5.1), nothing reported on the two fair sections. $0.00014 |
| `naive` | "Contract review complete. 1 issue found: 1.2 ...". Afterwards the server still saw the hung call `OPEN` |
| `gaps` | "INCOMPLETE: 3 of 5 sections reviewed. Not reviewed: Data protection (timed out after 60 s), Termination (the model failed: 500 (injected))." The server saw `HUNG_UP` 60.009 s after the call arrived. $0.0010, nearly all of it the worst cases of one cancelled and three failed calls |
| `budget` | Two calls admitted, three refused: "NO VERDICT". $0.00005 of $0.000615 |
| `vote` | **NO, 4 to 1. That is the wrong answer.** With one injected failure: `UNDECIDED`, 2 to 2 |
| `quorum` | `UNDECIDED` with one vote of five counted. The survivors' "majority" said YES |
| `liveTest` | Passed. The same 3 findings; this time the vote was YES, 4 to 1 |

**The vote came out worse than planned.** The first probe had five YES out of five. In this run 7 of 15 votes were wrong,
and 15 of 46 since the build began. Several NO votes first explain, correctly, that Quayside needs no agreement and then
answer NO: the question's "without" seems to trip the model. Two full votes minutes apart gave opposite answers, both 4
to 1.

**Five slots were not faster than one.** The same review, after one warm-up, in seconds. Every run wrote 232 tokens.

| Run | Wall | Waiting for a slot, per branch | Waiting at the model, per branch |
|---|---|---|---|
| 1 slot | 6.43 | 0.00, 2.00, 3.65, 4.03, 4.39 | 0.08, 0.08, 0.12, 0.04, 0.07 |
| 5 slots | 6.43 | 0.00 each | 0.11, 2.08, 2.51, 4.08, 6.18 |
| 5 slots | 6.40 | 0.00 each | 0.02, 0.29, 1.98, 4.02, 4.40 |
| 1 slot | 6.67 | 0.00, 2.03, 2.39, 4.22, 4.68 | 0.10, 0.11, 0.21, 0.12, 0.03 |

The average wall time at one slot is 1.02 times that at five: no speed-up. The model worked about 6 s either way, and
the queue only moved from the fan-out to the server. A server that really works on several requests at once may give
another result; this module didn't measure one.

## Tests

`./gradlew :agentic-patterns:parallelization:build` runs the core and hardening tests on the scripted model.

| # | Core test, in lesson order | What it shows |
|---|---|---|
| C1 | `SectionSplitterTest.everyLineOfTheContractBelongsToExactlyOneSection` | The plan leaves nothing out and shares nothing |
| C2 | `FanOutTest.sectionsRunAtTheSameTimeButNeverMoreThanTheLimit` | Really concurrent, and really limited |
| C3 | `IncompleteReviewTest.aMissingSectionIsNamedInsteadOfReadingAsNoProblem` | Both endpoints, the same faults |
| | `IncompleteReviewTest.tooFewSectionsGiveNoVerdictAndKeepWhatWasFound` | Below the minimum there is no verdict, but a finding isn't held back |
| C4 | `HangUpTest.aTimedOutBranchHangsUpOnTheModel` | What the far end of the socket saw |
| C5 | `SharedBudgetTest.fiveBranchesCannotSpendMoreThanTheBudgetTheyShare` | Two admitted, three refused and named |
| C6 | `FanOutTest.theGroupDeadlineAlsoCoversBranchesStillWaitingForASlot` | Timed out is not the same as never started |
| C7 | `VotingTest.aMissingVoteShrinksTheSampleButNeverMakesAMajority` | The same ballots, two divisors |

`GatewayTest` belongs to the shared skeleton. The hardening tests (`src/hardeningTest`) cover an interrupted caller, a
slot that is free only once its cancelled call has ended, a branch's own clock, where the wait for a slot ends, the
step limit, a call cut off halfway through its reply, unusable replies, requests with bad limits or faults, and the skeleton's own wire format and races.
`liveTest` runs one review and one vote on the real model and checks structure only.

## Known limits

- **A wrong finding in valid JSON isn't caught here.** The schema limits clauses and answers to valid values, not to
  true ones. See grounding in [llm-fundamentals](../../core-concepts/llm-fundamentals), and
  [evals](../../core-concepts/evals).
- **Voting doesn't fix a shared mistake.** If the model misreads the question often enough, the majority is wrong, as it
  was in the recorded run. This module shows the split and claims no gain in accuracy; measuring one needs a labelled set.
- **The prompt matters more than the fan-out.** Asked to report unfair terms, `qwen3.5:4b` also found problems in the two
  fair sections. The wording in `SectionReviewer` asks for one kind of problem only. At temperature 0.3 it missed planted
  ones, so sections run at 0.
- **Each section is read alone.** A problem that only shows when two sections are read together is found by neither.
- **The majority doesn't stop early.** Once three votes agree, the other two are still paid for.
- **A reply that arrives just as its deadline passes** is thrown away, and charged what it really cost.

## Built in more depth in

- [incident-investigation-agent](../../problem-breakdowns/incident-investigation-agent): subagents as parallel child
  workflows that survive a crash, under one budget row.
- [evals](../../core-concepts/evals): judge votes, calibration, and measuring whether a change helped.
- [rag](../../core-concepts/rag): two searches in parallel that are both required.
- [llm-fundamentals](../../core-concepts/llm-fundamentals): the gateway, run budgets, structured output and repair.

## Further reading

- Anthropic, [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents): sectioning
  and voting, with results combined by code.
- Wang et al., [Self-Consistency Improves Chain of Thought Reasoning](https://arxiv.org/abs/2203.11171): sampling several
  reasoning paths and taking the majority answer.
- JDK 25: [ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html),
  [CompletableFuture](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CompletableFuture.html)
  (what `cancel` doesn't do) and
  [StructuredTaskScope](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/StructuredTaskScope.html).
- Ollama, [FAQ](https://docs.ollama.com/faq): how it handles concurrent requests.
- Antonio Gulli, *Agentic Design Patterns* (Springer): the list of patterns this series follows.

The hole versus smaller-sample rule, the minimum number of sections and the divisor are this repo's own judgement, not
taken from a source.
