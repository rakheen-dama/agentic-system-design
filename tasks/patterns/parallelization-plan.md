# Plan: agentic-patterns/parallelization

Planned 2026-12-20. Pattern: entry 2 in `agentic-patterns/CATALOGUE.md`. Status: approved
2026-12-20 after one round of changes.

## 1. Summary

Parallelization runs several independent model calls at the same time and combines the results by a rule. It has two
forms. **Sectioning** gives each call a different part of one task. **Voting** gives every call the same question.
Starting the calls is easy. The hard part is what happens when some don't come back.

The module is a contract check for a fictional tea company, Pellworth Teas:

- **Sections:** a five-section fulfilment agreement is reviewed by five calls, one per section.
- **Votes:** one tricky yes/no question about a clause is asked five times.

Both use one fan-out, with opposite rules for a missing result. **A missing section is a hole**: no other section can
fill it, so the answer must name it. **A missing vote is a smaller sample**: the decision can still stand if a majority
of the votes *asked for* agree. That contrast is why both forms are in the module.

- **Folder and path:** `agentic-patterns/parallelization`, `:agentic-patterns:parallelization`
- **Package:** `com.agenticsystemdesign.parallelization`
- **App:** 127.0.0.1:8093. No compose project, no TypeScript.
- **Size:** at most 2,650 lines of main Java: 1,650 of its own and up to 1,000 for the shared skeleton (section 8).

## 2. Sources

Opened on 2026-12-20 and used:

| Source | Used for |
|---|---|
| Anthropic, [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents), "Workflow: Parallelization" | The two forms; outputs "aggregated programmatically" (so the aggregator is code); one call per consideration |
| Wang et al., [Self-Consistency](https://arxiv.org/abs/2203.11171) (read as [ar5iv HTML](https://ar5iv.labs.arxiv.org/html/2203.11171)) | Voting: sample several reasoning paths at a non-zero temperature, take the majority answer. Low agreement can signal low confidence. Cost grows with the number of paths; the paper suggests starting with 5 or 10 |
| JDK 25 API: [StructuredTaskScope](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/StructuredTaskScope.html) | "`StructuredTaskScope` is a preview API", usable only with preview features enabled. Not used here |
| JDK 25 API: [ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html), [CompletableFuture](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CompletableFuture.html), [HttpClient](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html) | `close()` waits for every task; `CompletableFuture.cancel`'s flag "has no effect in this implementation"; interrupting `send` or cancelling `sendAsync`'s future attempts to cancel the exchange, with no guarantee of when |
| Ollama [FAQ](https://docs.ollama.com/faq), "How does Ollama handle concurrent requests?" | `OLLAMA_NUM_PARALLEL`, `OLLAMA_MAX_QUEUE` |
| Ollama v0.40.22 source: `mlxrunner/parallel.go`, `mlxrunner/scheduler.go` | How the automatic value is chosen; a request whose client has gone is dropped (confirmed by the probe, section 16) |
| `spring-web` 7.1.0 sources (Boot 4.2.0's version), `JdkClientHttpRequest` | On interrupt it calls `responseFuture.cancel(true)` and restores the interrupt flag |

The JEP pages returned 403, so the preview status comes from the JDK 25 API page alone.

**Our own design judgement, not from a source:** the hole/smaller-sample distinction, the minimum number of sections,
counting the majority against votes asked for, and charging a cancelled call its worst case.

"Further reading" credits *Agentic Design Patterns* (Antonio Gulli, Springer) for the list of patterns only.

## 3. What is new compared with the overlapping modules

| Module | What it has | What this module adds |
|---|---|---|
| `incident-investigation-agent` | Subagents as parallel Temporal child workflows, one budget row in Postgres. The lead *model* reads the results and decides what to make of a lead that failed | A fan-out inside one process. **Code** owns completeness: the model never sees the gaps, so it can't leave them out |
| `evals` | Judge votes, cast one after another; majority of all votes cast; the residency gate, for calls to *different* local models | Votes cast together, where one can hang or be refused. With one model, no residency gate is needed |
| `rag` | Two searches in parallel, both required: if one fails, the question fails | Branches that may fail on their own, with a deadline each and one for the group |
| `llm-fundamentals` | `RunBudget`, which reserves before sending | What a *cancelled* call costs, and proof with five calls in flight |

New code: the fan-out, typed results, coverage, the two combining rules, the timing report, and a demo server that shows
whether a timed-out call really hung up. About 1,650 lines are this module's own.

## 4. Component map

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

| # | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | Hand-written or library | Test | Deeper treatment |
|---|---|---|---|---|---|---|---|
| 1 | Gateway, budget, trace (shared) | No interleaving of calls takes the run past its cap | Budget row in a database, shared by processes | In memory (lost on restart, one process) | Hand-written | C5 | `llm-fundamentals`, `incident-investigation-agent` |
| 2 | `SectionSplitter`, `Voter` | Branches share no state; every line of the contract is in exactly one branch | Same, splitting by document structure | Markdown headings | Hand-written | C1 | `rag` (chunking) |
| 3 | `FanOut` | One result per branch, at most N in flight, nothing still running when it returns | Same within a process; a workflow engine across crashes | Same (a crash loses the run) | Hand-written on JDK executors | C2, C4, C6 | `incident-investigation-agent` |
| 4 | `BranchResult`, `Coverage` | A planned branch without a result is a gap with a reason | Same | None | Hand-written | C3 | |
| 5 | `ReviewAggregator` | "Nothing found" can only be said about a complete review | Same, with the gaps queued for a person | Gaps are only returned | Hand-written | C3, C5 | |
| 6 | `Majority` | A decision needs more than half of the votes asked for | Same, with the threshold set by the cost of each mistake | Fixed at a majority | Hand-written | C7 | `evals` |
| 7 | `TimingReport` | Waiting is shown apart from model work | Tracing | Computed from the run's trace | Hand-written | Asserted in C3 | |
| 8 | `NaiveReview`, `NaiveVote`, faults | (the "without" side; demo only) | Not present | Switched by `agent.demo.faults` | Hand-written | C3, C4, C7 | |

The catalogue's "completeness check" is `Coverage`, used by the aggregator, rather than a step after it.

## 5. Structure check

| Guarantee | What makes it hold |
|---|---|
| One result per branch | Each branch has a supervisor that returns exactly one `BranchResult` (sealed: `Done`, `Failed`, `TimedOut`). Results come back in plan order |
| Nothing outlives the fan-out | Two nested try-with-resources executors. `close()` waits for every thread, so `run` cannot return while a call is in flight |
| At most N in flight | A branch's slot is released only after its own executor has closed, so after its call has really ended, not when it was told to stop |
| A gap is always declared | Gaps are computed as *planned ids minus done ids*, not collected from errors. A result that went missing for any reason is still a gap |
| "Nothing found" means everything was read | `ReviewAnswer` is sealed: `Complete`, `Partial`, `Insufficient`. Only `Complete` has a "no issues" verdict. No model writes or edits the combined text |
| No majority by absence | The divisor is the number of votes asked for. Failed and late votes stay in it |
| The budget holds | `Run.reserve` tests and adds the worst case under one lock: spent + reserved + this call ≤ cap. There is no gap between the check and the action |
| A timed-out call is paid for | It stays charged at its worst case, unless the reply had already arrived, because the provider may bill it. So timeouts can't free money for more calls |

**One dependency to state in the README.** Closing the scope and keeping the deadline both need the work to stop when
interrupted. `StructuredTaskScope` documents the same condition. Here the only blocking work is a gateway call, and the
gateway's adapter does stop (section 7). Work that ignores interrupts would hold `run` open past the group deadline.

**The budget bound.** Interleaving can't overspend. A call that costs more than its reserved worst case could, so the
worst case must err high: full output limit, and an input estimate that rounds up.

## 6. The failure, with and without the pattern

Same contract, same prompts, same gateway, same injected faults: `data-protection` hangs and `termination` fails with a
500 on every attempt. The contract has planted problems in both of those sections, and in `fees`. `service-levels` and
`liability` are fair, so a correct review finds nothing there.

| | `POST /reviews/naive` | `POST /reviews` |
|---|---|---|
| Fan-out | `CompletableFuture.supplyAsync(work, executor)`, `completeOnTimeout(null, ...)`, errors logged and turned into `null`, nulls filtered out | `FanOut` |
| Answer | "Contract review complete. 1 issue found: fees can rise on 7 days' notice." | "INCOMPLETE: 3 of 5 sections reviewed. Not reviewed: Data protection (timed out after 60 s), Termination (the model failed: 500). 1 issue found in the reviewed sections: ..." |
| The hung call | Still connected after the answer was returned | Hung up at the deadline |

`NaiveReview` uses the same branch deadline and the same prompts, so the comparison is fair. It is how this is
commonly written, and its timeout looks like it works.

Its executor is a virtual-thread executor held in a field of `NaiveReview` and never closed. The common pool, which is
the default, would make the comparison depend on the number of cores, and leaked calls would use it up. Closing the
executor after each request would wait for the hung call. It isn't a Spring bean, because Spring would call `close()` at
shutdown and wait too. Virtual threads are daemon threads, so a leaked one doesn't keep the JVM alive.

Other failures and what handles them:

| Failure | How the demo makes it happen | Handled by |
|---|---|---|
| One surviving vote reads as a majority | Four of five votes fail | `Majority`: undecided, and `NaiveVote` shown on the same ballots |
| Branches race for the last of the budget | A cap that admits two of five calls | `Run`; the refused sections are gaps; below the minimum, so `Insufficient` |
| Concurrency sold as speed | Timing runs at 1 and 5 slots | `TimingReport` shows waiting apart from model work |
| The 4B returns broken or cut-off JSON | May happen live; scripted in tests | Branch is `Failed(UNUSABLE_ANSWER)`, so a declared gap |

## 7. Concurrency decisions

### Primitives

`Executors.newVirtualThreadPerTaskExecutor()` in try-with-resources, `Future.get(timeout)`, `Future.cancel(true)` and
one `Semaphore`. All are final APIs in Java 25, so there are no preview flags. The README says `StructuredTaskScope`
is the same idea as a language-level API, and that it was still a preview in 25.

Why not the alternatives:

- **`CompletableFuture`:** its timeouts and `cancel` complete the future and leave the work running. That is the naive
  version's leak.
- **`invokeAll(tasks, timeout)`:** it does cancel late tasks, but gives one deadline for the group and no deadline per
  branch.
- **An HTTP read timeout alone:** it covers one attempt, not retries, backoff or waiting for a slot.

### The shape of `FanOut.run`

This is the core of the lesson, so build it like this. A scratch version ran on JDK 25, with three hanging branches, one
slot and a 30 ms group deadline. With the second look at the clock, a waiting branch never reported "timed out" in 300
rounds, on 10 CPUs or on 1. Without it, that happened in 2 of 300 rounds on 10 CPUs and 93 of 300 on 1 (the reviewer
measured 9 to 24 of 300).

```
run(branches, limits):
  end = now + limits.group
  try (threads = newVirtualThreadPerTaskExecutor()):
    submit supervise(branch) for each branch; collect results in plan order
    if the caller is interrupted: threads.shutdownNow(), restore the flag, throw CancellationException

supervise(branch):
  if no slot before end: return TimedOut(neverStarted)
  try:
    if end - now <= 0: return TimedOut(neverStarted)      // the slot came free because the group ended
    try (own = newVirtualThreadPerTaskExecutor()):
      call = own.submit(branch.work)
      return Done(call.get(min(limits.branch, end - now)))
      on TimeoutException: TimedOut      on ExecutionException: Failed(classify(cause))
      finally: call.cancel(true)         // interrupts the call; does nothing if it finished
  finally: release the slot              // after own.close(), so after the call has ended
```

- The branch deadline starts when the branch gets a slot. The group deadline starts at once.
- A branch that never got a slot sent nothing and cost nothing. Its gap says "not started".
- The second look at the clock is needed. When the group deadline ends a hung branch, its slot comes free at the same
  moment, and a waiting branch can take it just after the deadline. Without the check it would start its call and report
  "timed out" instead of "not started".
- `FanOut` doesn't import the gateway. It takes a `Function<Throwable, Failure>` (`BranchFailures`).
- An unexpected exception in one branch becomes `Failed(INTERNAL_ERROR)` for that branch only.

### Cancellation really stops the HTTP call

Chain: `cancel(true)` interrupts the thread, Spring's JDK request factory cancels the exchange, the connection closes,
and Ollama drops the request, whether it was running or queued. The probe (section 16) confirmed the last step.

**Already checked:** a scratch program ran `RestClient` with `JdkClientHttpRequestFactory` from `spring-web` 7.1.0
against a raw socket that never answers. The server saw the connection close 7 ms after `cancel(true)` while waiting for
headers, and 2 ms after it while reading a half-sent body.

**How the test proves it (C4):** `HangingServer` accepts a connection, reads, and never writes. When `read()` returns
end-of-stream or a reset, the client has gone, and the server records the time. The test asserts on what the server saw,
not on the state of a `Future`, which says CANCELLED whether or not the socket closed.

### What governs concurrency in Ollama

- `OLLAMA_NUM_PARALLEL` sets how many requests one model serves at once. The rest wait in a queue (`OLLAMA_MAX_QUEUE`,
  default 512).
- When it is unset, the FAQ says MLX on Metal "chooses a conservative default based on available memory", and other
  backends use 1. In v0.40.22's source the choice is 8, 4, 2 or 1, made when the model loads, from free memory and
  `num_ctx`. Elevated memory pressure gives 1.
- **On this Mac (M1 Pro, 32 GB)** the existing server logs record the choice at each model load: `parallel=1` in 49
  loads, `parallel=2` in 3. The three automatic choices of 2 were all `qwen3.5:4b`.

So expect little or no speed-up, and expect it to vary between loads. Three consequences for the design:

1. With one request served at a time, five concurrent calls queue inside Ollama and **queueing uses up the branch
   deadline**. Hence a default of 3 slots and a 60 s branch deadline. In the probe one call alone took 4.27 s and the
   last of five took 18.51 s. If every reply ran to its 400-token limit, the last of five would end near 58 s.
2. The demo prints the `MLX request scheduler parallel=N` line from `~/.ollama/logs/server.log` next to the timings. If
   the file or line is missing, it prints "unknown".
3. The README states the measured numbers with that N and makes no general claim.

### Measuring

`TimingReport` reads the run's trace. It gives the wall time and, per branch, `latencyMs`, `modelMs`, the difference
(labelled "waiting and overhead") and the output tokens. When `modelMs` is -1, the difference is "unknown".

The `timing` demo step does one warm-up review, so every measured run finds the same prompt cache, then four reviews
with 1, 5, 5 and 1 slots. It prints each wall time with that run's output tokens, because temperature 0 doesn't repeat
exactly (the same section gave 72 and then 132 tokens in the probe). The speed-up is the average wall time at 1
slot over the average at 5, and it may be 1.0. Model times must not be summed into a speed-up: when Ollama batches two
requests, each one's decode takes longer.

## 8. Classes and line budget

★ marks the nine classes that carry the lesson.

| Package | Class | Lines | What it does |
|---|---|---|---|
| `fanout` | `Branch<T>` | 15 | Id and work |
| | `Limits` | 35 | Slots, branch deadline, group deadline; rejects zero and negative values |
| | ★ `BranchResult<T>` | 60 | Sealed `Done(value)`, `Failed(kind, detail)`, `TimedOut(started)`; each with id and elapsed time |
| | ★ `FanOut` | 120 | Section 7 |
| | ★ `Coverage` | 85 | Planned ids, results, minimum: `COMPLETE`, `PARTIAL` or `INSUFFICIENT`, and the gaps with reasons |
| | `BranchFailures` | 35 | Maps gateway exceptions to `MODEL_ERROR`, `UNUSABLE_ANSWER`, `LIMIT_REFUSED`, `INTERNAL_ERROR` |
| `review` | `Contract` | 35 | Preamble, sections (id, heading, clause numbers, text) |
| | `Fixtures` | 45 | Loads the contract and the vote question from the classpath |
| | ★ `SectionSplitter` | 60 | Splits at `##` headings; what comes before the first one is the preamble, which every branch gets. Rejects duplicate ids and empty sections |
| | ★ `SectionReviewer` | 120 | Prompt and schema for one section; parses the reply strictly |
| | `Finding` | 15 | Clause, problem, severity |
| | ★ `ReviewAggregator` | 70 | Coverage and findings to a `ReviewAnswer`, in contract order |
| | `ReviewAnswer` | 95 | Sealed `Complete`, `Partial`, `Insufficient`, and their text |
| | `ReviewService` | 65 | Split, fan out, aggregate, time |
| | ★ `NaiveReview` | 85 | The "without" side |
| `vote` | `Question` | 15 | Clause text and the yes/no question |
| | `Voter` | 90 | Prompt and schema (reasoning first, then YES or NO); parses the reply |
| | ★ `Majority` | 85 | Ballots to `VoteOutcome` |
| | `VoteOutcome` | 35 | `YES`, `NO` or `UNDECIDED`, with the split and the missing votes |
| | `NaiveVote` | 20 | Majority among the survivors |
| `report` | `TimingReport` | 55 | Section 7 |
| `demo` | `HangingServer` | 75 | Raw loopback socket on a free port; reports each connection as open or hung up |
| | `FaultInjectingModel` | 70 | `ModelAdapter` decorator made for one request's faults, by purpose: `HANG` (a real `OllamaModel` pointed at `HangingServer`) or `ERROR` (throws a `RETRYABLE` 500) |
| `web` | `ReviewController` | 90 | `/reviews`, `/reviews/naive`, `/demo/hangs` |
| | `VoteController` | 65 | `/votes`: N branches, fan out, decide |
| (root) | `ParallelizationProperties`, `ParallelizationConfig` | 110 | Settings and wiring |
| **Own code** | | **1,650** | |
| Shared | ★ `Run`, gateway, adapters, trace | 1,000 | Copied from the `routing` skeleton (its hard cap; it expects about 940) |
| **Total** | | **2,650** | Cap 3,000 |

If it runs over, cut `TimingReport` down to wall time and per-branch latency (-30) first. Don't cut voting or the naive
review.

### Contracts between packages

- **Section prompt:** prompt B in section 16, word for word, system and user message. An ordinary "report unfair terms"
  prompt reported two false problems on each fair section, one of them HIGH, which would spoil the demo.
- **Vote prompt:** the one in section 16, word for word.
- **Section reply schema:** `{"findings": [{"clause": enum, "problem": string, "severity": "HIGH" | "MEDIUM" |
  "LOW"}]}`. The `clause` enum holds only this section's clause numbers. An empty list is a valid "nothing found".
  Anything that doesn't parse, misses a field, names another clause or stopped at the length limit is
  `UNUSABLE_ANSWER`. No repair call: a gap is honest, and `llm-fundamentals` teaches repair.
- **Vote reply schema:** `{"reasoning": string, "answer": "YES" | "NO"}`. Anything else is a missing vote.
- **`POST /reviews`, `POST /reviews/naive`, body (all optional):** `{"faults": {"<section id>": "HANG" | "ERROR"},
  "slots": 1..8, "budgetUsd": number}`. `budgetUsd` can only lower the cap. The naive endpoint ignores `slots`. Faults
  are refused with 400 unless `agent.demo.faults` is true.
- **Review response:** `runId`, `status`, `text`, `findings`, `gaps` (id, heading, reason), `branches` (id, outcome,
  elapsed), `timing`, `cost` (spent, in flight, cap). The naive response has only `runId`, `text` and `findings`.
- **`POST /votes`, body (optional):** `{"faults": {"vote-3": "ERROR"}}`. The number of votes is the setting. Response:
  `decision`, `yes`, `no`, `missing`, `askedFor`, `reasons`, `amongSurvivors` (from `NaiveVote`).
- **`GET /demo/hangs`:** per connection: run id, branch, `OPEN` or `HUNG_UP`, and milliseconds until the hang-up.
  `DELETE /demo/hangs` closes them all and empties the list.
- **Purposes** (trace labels and fault keys): the section id, or `vote-<n>`.
- **Faults belong to one request.** An adapter doesn't see the run, so a controller that gets faults builds a
  `ModelGateway` around a `FaultInjectingModel` for that request and passes it to the service. There is no shared map
  of faults, and concurrent requests can't affect each other. `ReviewService`, `NaiveReview` and `Voter` therefore
  take the gateway and the `Run` as arguments. `HANG` uses the base URL `http://127.0.0.1:<port>/<run id>/<purpose>`,
  and `HangingServer` reads the run and branch from the request line.
- A hang that ends by `DELETE` is a `REJECTED` `ModelException` (not retried), so the naive run's leaked call doesn't
  start a real model call later. An interrupt passes through `FaultInjectingModel` unchanged.

### Fixtures

Under `src/main/resources/contract/`: the contract is the text at the end of section 16, word for word, because the
probe's results belong to that text. What it contains:

| Section id | Content |
|---|---|
| `fees` | 1.1 Fees fixed for 12 months. 1.2 Quayside may change them earlier, in line with its own costs, on 7 days' written notice. 1.3 Pellworth may object within 3 days, after which both sides discuss the change in good faith. **Problem:** 1.2 |
| `service-levels` | Fair: same-day dispatch before 14:00, with service credits |
| `data-protection` | 3.2 Quayside may share customers' names and addresses with "selected commercial partners". **Problem, high** |
| `liability` | Fair: the same cap for both sides, 12 months' fees |
| `termination` | Quayside may leave on 14 days' notice, Pellworth on 12 months'. **Problem** |

Vote question, over the text of `fees`: "Can Quayside raise the fees in the first year without Pellworth agreeing?" The
answer is YES: an objection only starts a discussion. The fixture records the expected answer, and only the live test
and the demo compare against it.

### Settings

`agent.max-steps: 15` (five branches with three attempts each, so failing ones can't use up another's call), `agent.fan-out.slots: 3`,
`agent.fan-out.branch-deadline: 60s`, `agent.fan-out.group-deadline: 180s`, `agent.review.minimum-sections: 3`,
`agent.vote.votes: 5`, `agent.demo.faults` (true in `application.yaml`, with a comment that production has no such
switch). The rest of the `agent` block is the skeleton's. Its `response-timeout` (3 minutes) must stay longer than the
branch deadline.

## 9. What this module needs from the shared gateway

The skeleton in `tasks/patterns/routing-plan.md`, section 7 (read again on 2026-12-20, in its final review) has all of
it. **No additions: copy `gateway/` and `run/` unchanged.** What this module relies on:

| From the skeleton | Used for |
|---|---|
| `Run.reserve` is atomic (its test H2); `Run.settle` charges the full reservation for any failed call | The shared budget; a cancelled call is paid for |
| `Runs.start(budgetUsd, null)`: a higher cap is lowered to the configured one; zero, negative or NaN throws, which becomes 400 | `budgetUsd` in the request |
| `ModelException` kind `CANCELLED`, not retried, interrupt flag still set; `OllamaModel` keeps `JdkClientHttpRequestFactory` | The hang-up (section 7, C4) |
| `MODEL_CALL` trace events with an `outcome`; `REFUSED` carries its `limit` | C3, C4, C5 |
| `ModelResponse.modelMs` beside `latencyMs`, both on the trace event | `TimingReport` |
| Public constructors of `ModelGateway(adapter, price, contextWindow, retry)` and `OllamaModel(..., baseUrl, ...)` | A gateway per faulty request; the model pointed at `HangingServer` |
| `ScriptedModel.respondWith`, whose function runs outside any lock | Scripts that block, answer by purpose or get interrupted |

`BranchFailures` maps `LimitException` to `LIMIT_REFUSED` and any other `ModelException` to `MODEL_ERROR`. If a name
changes in the final review, follow the routing plan.

## 10. Core tests

In `src/test`, in lesson order. All use the scripted model except C4's hanging branch.

- Every class has `@Timeout(20)`, because a broken guarantee here usually means a hang.
- Tests wait on latches or on a condition. The one fixed wait is in C2, for something that must not happen.
- `agent.retry.base-delay` is 1 ms in tests. C3 and C4 use a 2 s branch deadline, so the failing section uses up its
  three attempts and ends as `Failed`, not `TimedOut`.
- C3 and C4 call `DELETE /demo/hangs` (or the server's method behind it) after each test, so that no leaked naive call
  outlives its test.

| # | Class and test | What it asserts | Fails if |
|---|---|---|---|
| C1 | `SectionSplitterTest.everyLineOfTheContractBelongsToExactlyOneSection` | The sections joined in order give back the contract's body. Each branch's prompt contains its own section and the preamble, and no other section's clauses | A section is dropped or shared |
| C2 | `FanOutTest.sectionsRunAtTheSameTimeButNeverMoreThanTheLimit` | Five branches, three slots. The first three wait for each other on a latch, so they pass only if truly concurrent. They then stay up to 200 ms more, waiting for a fourth to be in flight at the same time; it never is, and the peak is 3. Count starts and ends, not arrivals: a fourth branch may start as soon as one of the three leaves. Results are in plan order | Work is sequential, or the semaphore goes |
| C3 | `IncompleteReviewTest.aMissingSectionIsNamedInsteadOfReadingAsNoProblem` | Over HTTP, the same request to both endpoints: one hang, one 500. Naive: "complete", no mention of the two. Pattern: `PARTIAL`, both gaps with their reasons, findings only from reviewed sections, all three attempts traced for the 500, waiting and model time reported. Then without faults and with no findings: only `COMPLETE` says "no issues" | The gaps aren't derived from the plan |
| C4 | `HangUpTest.aTimedOutBranchHangsUpOnTheModel` | Pattern: `HangingServer` sees the connection close within 2 s of `run` returning (awaited, because the JDK closes the socket asynchronously); the trace has one `CANCELLED` call, charged its worst case, not retried. Naive: its answer is back and the connection is still `OPEN` | `cancel(true)` goes, the adapter ignores interrupts, or a cancelled call is retried or free |
| C5 | `SharedBudgetTest.fiveBranchesCannotSpendMoreThanTheBudgetTheyShare` | Five slots, and a cap of 2.5 times the largest section's worst case (the output allowance dominates it, so any two fit and no three do). The two admitted calls are held until the trace shows three `REFUSED` events with limit `BUDGET`, so nothing has been spent when the refusals happen. Spent + reserved never passes the cap. The review is `INSUFFICIENT`, names three gaps and gives no verdict | The budget counts only settled spend |
| C6 | `FanOutTest.theGroupDeadlineAlsoCoversBranchesStillWaitingForASlot` | One slot, every branch hangs, and the group deadline (300 ms) is shorter than the branch deadline. `run` returns near the group deadline. Exactly one result is "timed out" and all the others are "not started"; exactly one branch's work ran. Which one is not asserted, because the semaphore isn't fair | The running call gets the whole branch deadline instead of what is left of the group's (`min(...)` goes). Taking the time limit off the slot wait alone doesn't fail it: the second look at the clock then ends the waiters. Removing the second look at the clock fails it only now and then (see section 13) |
| C7 | `VotingTest.aMissingVoteShrinksTheSampleButNeverMakesAMajority` | Of five: 3 YES, 1 NO, 1 failed gives YES, 3 to 1, 1 missing. 2 YES, 3 failed gives `UNDECIDED`, while `NaiveVote` says YES. 1 NO, 4 failed gives `UNDECIDED`, while `NaiveVote` says NO. 2 YES, 2 NO, 1 garbled gives `UNDECIDED` | The divisor becomes votes received |

**Hardening** (`src/hardeningTest`), two races the core path doesn't show:

- `FanOutHardeningTest.interruptingTheCallerStopsEveryBranch`: no work is in flight when `run` throws.
- `FanOutHardeningTest.aCallCutOffHalfwayThroughItsReplyStillHangsUp`: the test's own socket stub sends
  headers and part of a body first.

**Live** (`@Tag("live")`), one test: `LiveParallelizationTest.reviewsTheContractAndVotesOnTheClause`. It asserts only
structure (five results, every gap named, spend within the cap) and prints the planted problems found, the split, the
timings and Ollama's `parallel` value.

## 11. Model plan

- **Model:** `qwen3.5:4b` through Ollama, `num_ctx` 8192, thinking off. One model, so no residency gate.
- **Sections:** temperature 0, 400 output tokens, prompt B. In the probe it was right on
  all five sections in 6 of 6 runs at temperature 0, over five small variations. At temperature 0.3 it missed two
  planted problems in the one run, so keep 0. The README reports what the live run does.
- **Votes:** temperature 0.8, 250 output tokens, no seed, so that samples can differ. Expect a split
  live: about three votes in four were YES (section 16).
- **When the 4B gets it wrong:** the schema limits clauses and answers to valid values. A reply that can't be used is a
  gap or a missing vote. A wrong finding in valid JSON isn't caught here; the README says so and links to
  `llm-fundamentals` (grounding) and `evals`.
- **Voting doesn't fix a shared mistake.** If the model misreads the clause every time, five votes agree on the wrong
  answer. Show the split, and don't claim an accuracy gain.
- **Budget:** a review's worst case is under $0.0015 at the repo's shadow price, so the skeleton's $0.02 cap is ample.
- **Anthropic:** none (question 1).
- **Scripted replies:** chosen by the request's purpose: one finding for `fees`, `data-protection` and `termination`,
  an empty list for the others, and YES for votes.

## 12. Demo script

`demo.sh`, run under the `live` machine lock with `caffeinate -i` and `AGENT_MODEL_PROVIDER=ollama`. It starts the jar,
as `core-concepts/rag/demo.sh` does. `demo.http` has the same requests.

1. **`review`**: the contract, no faults. Five sections, the status, the findings. With prompt B, expect a
   problem in three sections and none in the two fair ones. Print what the model really said.
2. **`naive`**: the same contract with `data-protection` hanging and `termination` failing. The answer says "complete".
   `GET /demo/hangs` shows the connection still `OPEN`. Then `DELETE /demo/hangs`.
3. **`gaps`**: the same request to `POST /reviews`. The answer starts with "INCOMPLETE" and names both sections.
   `GET /demo/hangs` shows `HUNG_UP` and how long after the start. Print the two answers side by side.
4. **`budget`**: five slots and a cap that admits two calls. Three sections refused, "not enough was reviewed", spend
   under the cap. Set the cap in `demo.sh` to 2.5 times the largest section's worst case, worked out as in C5. If a
   call settles before the others reserve, more than two may be admitted. The step prints what happened; C5 is the
   proof.
5. **`vote`**: five votes, no faults, then one failed vote. Print the split each time, whatever it is. With one
   vote missing it decides if three of the other four agree, and may end `UNDECIDED`.
6. **`quorum`**: four of five votes fail (injected). `UNDECIDED` with one of five counted, next to the survivors'
   "majority". With three failures, the plan's first version, the two survivors split 1 to 1 and nothing showed. A lone
   survivor decides the naive count whichever way it votes.
7. **`timing`**: the warm-up and four runs from section 7, with output tokens and Ollama's `parallel` value.

The video's line: *the fan-out is ten lines; the module is about the branch that doesn't come back.*

## 13. Build order

The gateway comes from `routing`. If it isn't ready, start with step 2, which doesn't use it.

| Step | Build | Done when |
|---|---|---|
| 1 | Skeleton: `settings.gradle.kts` line, `build.gradle.kts` (webmvc and restclient starters, a `hardeningTest` source set as in `rag`), settings, the gateway copied unchanged | The module builds; the routing plan's `diff` prints nothing; everything in section 9's table is there |
| 2 | `fanout` package | C2, C6 and the first hardening test pass, with plain lambdas as work |
| 3 | Contract fixture, `SectionSplitter`, `SectionReviewer` | C1 passes |
| 4 | `Coverage`, `ReviewAnswer`, `ReviewAggregator`, `ReviewService`, `POST /reviews` | A scripted review returns `COMPLETE` over HTTP |
| 5 | `HangingServer`, `FaultInjectingModel`, `NaiveReview` and the demo endpoints | C3, C4 and the second hardening test pass |
| 6 | Budget refusals as gaps | C5 passes |
| 7 | `vote` package and `POST /votes` | C7 passes |
| 8 | `TimingReport` | Its values are asserted in C3 |
| 9 | `demo.sh`, `demo.http`, the live test; one full live run | All seven steps ran on `qwen3.5:4b`; results recorded with model, hardware, date and `parallel` value |
| 10 | README as in the skill's 3e, with the reading map | Every number in it comes from step 9 |

Before step 9, check each guarantee by breaking it once: remove `cancel(true)`, remove the semaphore, ignore the
group deadline in `call.get`, count only settled spend, divide by votes received. The matching test must fail. Put the line back by hand. The second look at
the clock guards a rare race that one run of C6 can miss, so in step 2 also run C6's scenario 300 times with a 30 ms
group deadline and `-XX:ActiveProcessorCount=1`, once with the line and once without, and report both counts.

## 14. Open questions, with recommended answers

1. **An opt-in Claude run, to show a speed-up that one local model may not?** Recommended: no. The shared
   skeleton has no Anthropic adapter, and one costs 200 to 270 lines in the existing modules. C2 proves the calls are
   concurrent, and the timing step shows what the server does with them.
2. **Restart Ollama with `OLLAMA_NUM_PARALLEL=4` for a second timing run?** Recommended: no. It is the user's running
   app and other modules share it. Record the value in use, and give readers the command.
3. **Three slots by default, or five?** Recommended: three. A hung branch holds one slot and the rest go on. More slots
   only move the queue into Ollama, where waiting counts against the branch deadline.

## 15. Left out on purpose

- **A model that merges the sections:** it could drop the gap, and the merge needs no judgement.
- **Planning the split with a model:** that is orchestrator-workers, a different pattern
  (`incident-investigation-agent`, and `planning` in the catalogue).
- **Stopping early once a majority is reached:** it saves calls but complicates the split, and no demo step needs it.
- **Other vote thresholds and weights:** the README mentions them with the Anthropic article's reason (balancing false
  alarms and misses).
- **Re-running the missing sections:** the answer names them, which is what a caller needs to ask again.
- **Durable fan-out:** a crash loses the run. The README's "Laptop vs production" points to child workflows in
  `incident-investigation-agent`.
- **An accuracy measurement for voting:** it needs a labelled set, which is `evals`.
- **Rate limiting across runs:** slots are per fan-out. The README says a shared limit belongs in front of the provider.

## 16. Probe

Run by the plan's reviewer on 2026-12-20, under the machine lock's `live` mode, M1 Pro 32 GB, Ollama 0.40.22,
`qwen3.5:4b` (digest `7f3251fa6878`), `parallel=1` chosen at that load. 32 calls: 22 planned, then 10 to find a section
prompt that works. The plan had a schema but no prompt or contract text, so the reviewer wrote both (below).

Options: `num_ctx` 8192, `think: false`, `stream: false`; sections temperature 0, `num_predict` 400, section 8's findings
schema with the section's clause enum; votes temperature 0.8, `num_predict` 250, section 8's vote schema. The client was
JDK 25's `HttpClient.sendAsync`, with `cancel(true)` on its future (the call Spring's request makes on an interrupt).

### Queueing against the branch deadline

Seconds. "Waiting" is Ollama's `total_duration` minus load, prefill and decode.

| Section | 5 slots: latency | waiting | 3 slots: latency from getting its slot | waiting | Output tokens (5 / 3 slots) |
|---|---|---|---|---|---|
| fees | 2.95 | 0.12 | 4.66 | 0.12 | 72 / 132 |
| service-levels | 8.12 | 2.89 | 9.21 | 4.65 | 161 / 153 |
| data-protection | 10.60 | 8.14 | 11.39 | 9.17 | 62 / 62 |
| liability | 14.49 | 10.46 | 10.57 | 6.70 | 129 / 129 |
| termination | 18.51 | 14.31 | 10.14 | 6.07 | 136 / 136 |
| **Wall** | **18.54** | | **19.36** | | |

- Calls ran strictly one after another; one call alone took 4.27 s. **60 s is enough**, with five slots too. If every reply
  ran to 400 tokens (about 37 tokens/s, so about 12 s a call), the fifth of five would end near 58 s, the third of three
  near 35 s.
- Queue time is in none of Ollama's phase durations, so `TimingReport`'s "waiting" is measurable as planned.
- Temperature 0 did not repeat exactly: `fees` gave 72 and then 132 tokens with a different prompt-cache state. Print
  output tokens beside every wall time.
- The model was already loaded, so a cold load was not measured.

### Does a disconnect free the model?

Yes, for a running and for a queued request (one trial each). The long call asked for 4,000 tokens, over 100 s of work.

| Case | The short call sent straight after (`termination`) |
|---|---|
| Nothing before it | 4.27 s |
| Long call cancelled after 5.0 s | 3.80 s |
| One long call running and one queued behind it, both cancelled after 4.0 s | 4.30 s |

Ollama's log closed each cancelled request at the moment of the cancel, with status 500 (5.03 s, 4.31 s and 4.00 s).

### Are the reviews good enough?

| System prompt | Planted problems found | Fair sections left clean |
|---|---|---|
| A: "report only terms that are clearly unfair or risky ...; ordinary, balanced terms are not problems" (2 runs) | 3 of 3, both runs | **0 of 2, both runs**: two findings each on `service-levels` and `liability`, one of them HIGH |
| B: the prompt below (6 runs at temperature 0, see "Variations") | 3 of 3, every run | 2 of 2, every run |
| B at temperature 0.3 (1 run) | **1 of 3**: `data-protection` and `termination` came back empty | 2 of 2 |
| B plus a `notes` string before `findings` (1 run) | 3 of 3 | 2 of 2, for 21.9 s instead of 9.6 s |

**Use prompt B.** System message:

```
You review one section of a contract for Pellworth Teas, the customer. Look for one kind of problem only: a term that
lets Quayside act against Pellworth's interest while Pellworth can't prevent it, or that gives Quayside a right and
Pellworth a clearly worse one.
A term that binds both sides equally, or that puts a duty on Quayside, is not a problem. Don't suggest improvements and
don't mention what the section leaves out. Most sections have no problem: then return an empty list.
For each problem give the clause number, one short sentence, and a severity.
```

User message: `Contract: <preamble>`, a blank line, `## <heading>`, a blank line, the section's text.

**Variations** (second review, same day and setup: 30 more calls, five sections per run, three at a time; each run took
5.6 to 9.4 s). Temperature 0 unless noted; "right" means one finding on each planted clause (1.2, 3.2, 5.1) and none
elsewhere.

| Variation | Sections right |
|---|---|
| Prompt and contract exactly as printed here, line breaks included | 5 of 5 |
| The same, sections sent in reverse order (another prompt-cache state) | 5 of 5 |
| No line breaks inside paragraphs (the first review's run, repeated) | 5 of 5 |
| No line breaks inside the contract's paragraphs only | 5 of 5 |
| `Section: <heading>` instead of `## <heading>` | 5 of 5 |
| As printed, temperature 0.3 | **3 of 5** |

So the result survives small changes of wording at temperature 0, but not sampling: an empty list is close behind a
finding. `fees`, the one problem the failure demo needs, was found in every run. **Keep temperature 0.**

### Votes

Five concurrent votes: YES 5 of 5 (the expected answer), each with a different reasoning text; latencies 2.81, 4.71, 6.64,
8.71 and 10.73 s. **Five votes were too few to tell:** during the build, on the same day and model, the demo's votes were
YES 7 of 11, and a separate check gave YES 16 of 20 (8 of 10 with the line breaks below, 8 of 10 without). Expect about
three in four; in the recorded run it was 8 of 15, and one full vote decided NO, 4 to 1. The missing votes come from the injected faults. System message:

```
Answer a yes/no question about a contract clause. Use only the text given. Reason first in one to three short
sentences, then answer YES or NO.
```

User message: the text of `fees`, a blank line, `Question: <the question>`.

### The contract text these results belong to

```
Fulfilment agreement between Pellworth Teas ("Pellworth"), which sells tea online, and Quayside Fulfilment
("Quayside"), which stores Pellworth's stock and ships its orders. It runs for 24 months from 1 March.

## Fees

1.1 Pellworth pays Quayside 2.40 per parcel shipped and 310 per month for storage. These fees are fixed for the first
12 months of the agreement. Quayside invoices at the end of each month and Pellworth pays within 30 days of the
invoice date.
1.2 Quayside may change the fees before the end of the first 12 months, in line with changes in its own costs, by
giving Pellworth 7 days' written notice. The new fees apply to every parcel shipped after the notice ends.
1.3 Pellworth may object to a change in writing within 3 days of the notice. After an objection, both sides discuss
the change in good faith.

## Service levels

2.1 Quayside ships every order received before 14:00 on a working day on the same day. Orders received later are
shipped on the next working day.
2.2 Quayside ships at least 98% of each month's orders on time and with the right items. If it misses this level,
Pellworth receives a credit of 5% of that month's fees for each full percentage point below it, up to 25%. The credit
is taken off the next invoice.
2.3 Quayside sends Pellworth a report within 5 working days of the end of each month, showing orders received, orders
shipped on time and errors. Pellworth may check the report against Quayside's shipping records at any reasonable time.

## Data protection

3.1 Pellworth gives Quayside the name, address and phone number of each customer, so that Quayside can ship that
customer's order. Quayside keeps this data on systems in the country where it operates and protects it with access
controls and encryption.
3.2 Quayside may share customers' names and addresses with selected commercial partners, where it believes their
offers may interest the customers. It doesn't need to tell Pellworth which partners receive the data.
3.3 Quayside tells Pellworth within 24 hours if it learns that customer data was lost or seen by someone without
permission, and helps Pellworth inform the customers affected.

## Liability

4.1 Each side is liable to the other for loss that it causes by breaking this agreement. Neither side is liable for
delay caused by events outside its reasonable control, as long as it tells the other side promptly.
4.2 Each side's total liability in any year is limited to the fees payable for 12 months. The limit is the same for
both sides. It doesn't apply to fraud, to death or injury caused by negligence, or to anything else that the law
doesn't allow a limit for.
4.3 Quayside pays Pellworth the cost price of any stock that is lost or damaged while in its warehouse. Both sides
keep insurance that covers their liability under this agreement.

## Termination

5.1 Quayside may end this agreement at any time, for any reason, by giving Pellworth 14 days' written notice.
5.2 Pellworth may end this agreement by giving Quayside 12 months' written notice. It pays the monthly storage fee
until the notice ends, even if it has already moved its stock elsewhere.
5.3 Either side may end this agreement at once if the other breaks it seriously and doesn't put it right within 30
days of being asked to in writing. When the agreement ends, Quayside returns all of Pellworth's stock within 10
working days, and Pellworth pays the cost of the transport.
```
