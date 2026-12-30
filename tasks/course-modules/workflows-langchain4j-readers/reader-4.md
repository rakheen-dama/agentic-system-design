# Topic: route

Order: X, then Y.

## route / X

Classes that aren't there, and what I take them to do: `MeteredModel` wraps the chat model and counts calls and cost (`as(name, maxTokens, temperature)`); `ModelFailure` and `Run.LimitReached` are its two failures; `Centre` holds the bookings and the list of cancellations. The rest is LangChain4j.

### 1. What it does

`RouteGraph.run` makes a new `Centre`, puts the message and both booking lists into the inputs, and starts the graph from `RouteGraph.build`. The `Router` agent lists every team that could fit, and `Fits.FitsGate` turns its JSON into a `Fits`. If exactly one team is in it (`Fits.only`), the conditional runs that team's desk from `Desks`; the classes and rooms desks each have one cancel tool. If none or several are in it, `Fits.question` writes a question in code, with no model. `RouteGraph.run` returns an `Answer`: the text, what was cancelled, and why it stopped (or null).

### 2. What ends it early, or skips a step

If the member has already picked (`choice`), "fits" is set beforehand and the router's `activationCondition` skips it. With none or several candidates, no desk runs; the question is the reply. A model failure, a limit of the run, a reply cut off at its limit (`Gate.validate`) or a blank desk reply (`TextGate.read`) ends the run. How many tool rounds a desk may take: the code doesn't say; `Run.LimitReached` suggests a cap elsewhere.

### 3. When a step fails

If the model can't be reached, in the router or at a desk, `RouteGraph.run` catches it and returns `SORRY`, the cancellations made so far, and the reason from `Failures.why`. An unreadable router answer is no failure: `FitsGate` makes it `Fits.NONE`, and the member is asked about all teams; only a cut-off one ends in `SORRY`. A blank or cut-off desk reply also gives `SORRY` with the reason, and is never sent back. Wrong tool arguments or an unknown tool name go back to the model (`Desks.desk`). An exception that `Failures.why` doesn't know is thrown on to the caller.

### 4. A fifth team

- `Fits.Team` (lines 14-15): a new constant with its label.
- `Router.TEAMS` (lines 13-20): a new line with its description and examples.
- `Desks`: a new interface with its own `@SystemMessage` (like `Info`, lines 43-51), and a tool record if it may act.
- `RouteGraph.build`: a new `desk(...)` (after line 49) and a new `.subAgents(only(Team.NEW), ...)` (after line 57); `inputs` (lines 92-95) too if its prompt needs data.
- Nothing makes the compiler notice a forgotten branch or prompt line: a picked team without a branch would match no condition, and what the reply is then, the code doesn't say.

## route / Y

Classes that aren't there: `Route` is a record with id, label, goal, examples, rule pattern, instructions, facts, tools, thinking and token limit; `RouteRegistry` is the list with `find` and `all`; `RouteRules.claim` matches the patterns; `ModelGateway.complete` calls the model and charges the `Run`; `Run` also keeps the trace.

### 1. What it does

`FrontDesk.answer` calls `decide`, which takes the member's own pick first, then a rule (`RouteRules.claim`), then the model (`ModelRouter.route`). `RoutePrompt` builds the router's prompt and schema from the registry, and `RoutePrompt.decide` makes a `Dispatch` from exactly one known route and a `Clarify` from anything else. On `Dispatch`, `RouteHandler.handle` runs a loop with that route's instructions, facts and tools until the model answers without a tool call. On `Clarify`, `FrontDesk.question` writes the question in code. The caller gets a `DeskReply` with kind, route, text, options, changes, calls and cost.

### 2. What ends it early, or skips a step

A member's pick or a matching rule skips the router's model call. A `Clarify` skips the handler. `RouteHandler.handle` stops after `MAX_TOOL_ERRORS` (3) tool errors, on a reply cut off at its limit, on a `LimitException`, or on a `ModelException` other than a malformed tool call. A `choice` that isn't a route throws `IllegalArgumentException` in `FrontDesk.decide`. With `forced`, the model has to name one route (the baseline).

### 3. When a step fails

If the router's model is down or can't be paid for, `ModelRouter.route` returns a question about all routes (`NO_ANSWER`); an unusable answer gives the same question (`UNUSABLE_ANSWER`). If the handler's model fails, the caller gets a `DeskReply` of kind `STOPPED` with "Sorry, I couldn't finish this", what was already done, and the changes. The reason isn't in the reply, only in the run's trace. A blank answer becomes "Sorry, I have no answer to that", but with kind `ANSWERED`. Wrong tool calls go back to the model as errors (`useTool`); other exceptions reach the caller.

### 4. A fifth team

- `CentreRoutes.routes` (after line 50): one more `new Route(...)` with id, label, goal, examples, pattern or null, `instructions(...)`, facts, tools, thinking and token limit.
- If it needs a tool of its own: a method in `CentreTools` (not shown).
- The router's prompt, its schema, the question and the dispatch all read the registry, so they need no change.
- Only if the new team is easily confused with another: the hint in `RoutePrompt.ASK` (lines 33-34).

## route: which one I would rather change

**Y.** A fifth team is one entry in `CentreRoutes.routes`, and prompt, schema, question and dispatch follow from it, while X needs matching edits in four files and nothing complains if one is forgotten. Y is more code and does more (rules before the model, a hand-written tool loop, a trace), and X is quicker to read as a whole and hands the stop reason to the caller, but for this change Y's extra code can stay unread.

# Topic: chain

Order: Y, then X.

## chain / Y

Classes that aren't there: `ChainRecord` keeps the exhibit, the replies and the state of one chain across passes, and makes the `ChainReport`; `Outcome` is sealed: `Passed`, `Refused`, `NoAnswer`; `CheckedText` is the gate for texts; `FactsPrompt` and `TextPrompt` build the requests and repair messages; `ChainStopped` carries the reasons; `FactSheet.read` parses the JSON.

### 1. What it does

`Chain.run` takes the record's lock, starts a pass (with corrected notes, if given) and calls `takeSteps`. That runs four steps from `Steps`: `readFacts`, `writeLabel`, `writeAudio`, `retellForChildren`, each fed with the checked value of an earlier one. Each step goes through `GatedStep.run`: ask the model, let the gate judge, repair at most once. The facts gate is `CheckedFacts.check`: the maker has to be in the file and in the notes, the year in the notes, and the maker at work in that year. The caller gets a `ChainReport` from `record.report()`.

### 2. What ends it early, or skips a step

A reply kept from an earlier pass for the same request, which still passes the gate, replaces the model call (`GatedStep.run`, lines 42-46). A `NoAnswer` (the model says `NOT_LISTED`) stops the chain at once, without a repair. A second refusal stops it too. A `LimitException` or `ModelException` stops it in `Chain.takeSteps`. A second pass on the same record waits for the lock.

### 3. When a step fails

If the model can't be reached, `takeSteps` records STOPPED with the exception's message; whether the gateway tries again first, the code doesn't say. An unusable answer, a cut-off one included, goes back once with the refused reply and the reasons (`GatedStep.repair`); after that `ChainStopped` carries the reasons. The caller gets a report that is STOPPED, with step and reasons and no text (Javadoc of `Chain.run`). A later pass can reuse the replies that were paid for. Any other exception goes to the caller, after `endPass` and the unlock.

### 4. A second repair

- `GatedStep`, line 23: `MAX_ATTEMPTS = 3`. It then holds for all four steps.
- Line 65 builds each repair from the original `request`, so the second repair would show only the latest refused reply. To show both, pass `ask` instead of `request`.
- The comment on line 19 ("repair at most once").
- Whether the run's step or money limit leaves room for more calls: the code doesn't say.

## chain / X

Classes that aren't there: `Exhibit` has the notes, `entry()`, `years()` and `makers()` (I take it: those the notes mention); `Prompts` has the texts of the prompts; `MeteredModel`, `ModelFailure` and `Run` as in route / X.

### 1. What it does

`ChainGraph.run` builds a sequence of three agents and invokes it with the exhibit and its entry. `FactsReader` reads maker and year, and `CheckedFacts.FactsGate` checks them against the makers and the years in the notes. `LabelWriter` writes the label from entry and facts, and `AudioWriter` writes the audio text from entry, facts and label; `TextGate` only checks that both texts aren't blank. The caller gets an `Ending`: "DONE" with the `Texts`.

### 2. What ends it early, or skips a step

`NOT_LISTED` is a `Stop` in `FactsGate.read`, without a repair. A reply cut off at its limit is fatal in every step (`Gate.validate`), and a blank text is a `Stop` in `TextGate.read`. Facts that are still refused after the framework's one repair end it, as does a model failure or a limit of the run. No step is ever skipped with the chain going on, and nothing is kept for a later run.

### 3. When a step fails

If the model can't be reached, `ChainGraph.run` returns an `Ending` with "STOPPED: " and the reason from `Failures.why`, and no texts, also when the facts or label were already good. Unusable facts go back once with the reason and "Answer again." (`Gate.validate`, line 63); an unusable text isn't sent back. An exception that `Failures.why` doesn't know is thrown on to the caller. Whether the client tries again by itself: the code doesn't say.

### 4. A second repair

- No line here holds the number: the comment on `Gate` (line 19) says that one is the framework's default.
- `ChainGraph.build`, lines 49-50: add the guardrail setting for the number of retries to the `FactsReader` agent. From memory that is an output-guardrails config with `maxRetries`; I would look up its name on this builder, and whether it counts repairs or attempts.
- The comment on `Gate`, lines 19-20.
- The label and audio steps wouldn't change: `TextGate` never asks for a repair.
- What the second repair shows the model of the first one: the code doesn't say.

## chain: which one I would rather change

**Y.** The repair is a loop that I can read, with the number in a named constant, whereas in X the number and the repair conversation are inside the framework, and I'd have to look up how it counts. Y does more (a fourth step, repairs for texts, resuming from kept replies) and is longer for it; X is easier to take in at a glance, and would win if the change were a new step rather than a repair.

# Topic: parallel

Order: X, then Y.

## parallel / X

Classes that aren't there: `Section` splits the contract (`of`, `preamble`) and knows its heading and clause numbers; `MeteredModel`, `ModelFailure` and `Run` as before.

### 1. What it does

`ReviewGraph.run` splits the contract with `Section.of` and opens a fixed pool of three threads. The graph from `ReviewGraph.build` calls the `SectionReviewer` agent once for each section on that pool. `SectionResult.ReviewGate` accepts a reply only if it is the JSON asked for and every finding names a clause of that section. `ContractReview.of` pairs results and sections by position, and collects the findings and the missing sections. The caller gets a `ContractReview` with a summary, "Review complete" only if nothing is missing.

### 2. What ends it early, or skips a step

A failed section becomes `Missing`, and the others go on. There is no deadline for a section or for the whole review in these files; whether the model client has a timeout, the code doesn't say. If a limit of the run is reached, the sections it refuses become `Missing` with that reason. An exception that isn't the model, a limit or a gate ends the whole review (`Failures.instead` with `throwException`).

### 3. When a step fails

If the model can't be reached, the `errorHandler` turns the failure into `Missing` with the reason (`Failures.instead`). An unusable or cut-off answer is a fatal gate result, isn't sent back, and becomes `Missing` too. The caller gets a normal `ContractReview` that starts with "INCOMPLETE", names each missing section with its reason, and still has the other findings. That holds even if every section failed. A bug of the program's own reaches the caller as an exception.

### 4. Five at a time

- `ReviewGraph.run`, line 61: `newFixedThreadPool(5)`.
- The name `three` (lines 48, 53, 61, 62) and the comment on line 19 would then be wrong: rename them.
- Whether the model's server works on five at once: the code doesn't say.

## parallel / Y

Classes that aren't there: `Branch` is an id with a piece of work; `SectionReviewer.review` asks the model about one section and throws if the answer is unusable; `Contract` holds the sections; `ReviewAnswer` is sealed: `Complete`, `Partial`, `Insufficient`; `TimingReport` compares times from the trace.

### 1. What it does

`ReviewService.review` makes one `Branch` for each section and gives them to `FanOut.run`. That starts a virtual thread for each branch, and `FanOut.supervise` lets only `limits.slots()` of them work at a time, through a semaphore. `FanOut.call` runs the work with a time limit and returns `Done`, `Failed` or `TimedOut`. `ReviewAggregator.combine` uses `Coverage.of` to find the gaps from the plan, and orders the findings as in the contract. The caller gets a `Review`: the answer, every branch's result and the timing.

### 2. What ends it early, or skips a step

A branch that gets no slot before the group's deadline never starts (`TimedOut` with `started` false). A running branch is cancelled at its own limit or the group's, whichever comes first; one that ignores the interrupt holds `run` open. If the calling thread is interrupted, `FanOut.run` stops all branches and throws `CancellationException`. With fewer sections done than `minimumSections`, the answer is `Insufficient`. A contract without sections throws in `Coverage.of`.

### 3. When a step fails

An exception in a branch becomes `Failed`, with a kind from the `classify` function that `FanOut` was given; that function isn't here. The kinds are model error, unusable answer, refused by a limit, and internal error, so even a bug costs only its own section. The other branches go on; no retry is visible here. The caller gets `Partial` or `Insufficient` with the findings that came back and each gap's heading and reason (`Coverage.reason`).

### 4. Five at a time

- Nothing in these files: the number is `slots` in the `Limits` that the caller passes to `ReviewService.review`.
- There, `new Limits(5, ...)` or `limits.withSlots(5)`; the present number and its place: the code doesn't say.
- Whether the deadlines still fit with five at once is for that caller to check.

## parallel: which one I would rather change

**X.** The change is one number in a 65-line class that I can read in one go, and I don't have to touch or understand hand-written code with semaphores, cancellation and two deadlines. Y does more, and it matters: it has deadlines, survives a bug in one section and takes the number as a parameter, so if a hanging model has to be handled here, I would take Y instead of adding that to X.
