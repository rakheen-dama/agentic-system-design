# Topic: route

## Folder X

### 1. What does it do, step by step?
`FrontDesk.answer` calls `decide`, which takes the member's own `choice` if there is one, else a route claimed by `RouteRules.claim` (not in the folder; I take it to match each route's `cancels` pattern), else asks the model through `ModelRouter.route`.
`RoutePrompt.decide` turns the model's list into a `Dispatch` if it holds exactly one known route, and into a `Clarify` otherwise.
On `Dispatch`, `RouteHandler.handle` runs a tool loop with only that route's instructions, facts, tools and settings from `CentreRoutes.routes`.
On `Clarify`, `FrontDesk.question` writes the question in code and the options go back with it.
With `forced` the model must name one route (`RoutePrompt.decideForced`); the comments call that the baseline.

### 2. What can end it early, or make it skip a step?
A `choice` skips the rules and the router, and a rule that claims the message skips the router's model call.
A `Clarify` (no route, several routes, unusable answer, no answer) means that no handler runs.
In `RouteHandler.handle`, three tool errors (`MAX_TOOL_ERRORS`), a reply cut off at its limit, a `ModelException` other than a malformed tool call, or a `LimitException` stop the loop.
An unknown `choice` ends in an `IllegalArgumentException` from `FrontDesk.decide`.
`handle` has no cap of its own on successful tool calls; I take `Run` to have one (it throws `LimitException`).

### 3. What happens when a step fails, and what does the caller get?
If the router's call fails, `ModelRouter.route` returns `askAboutAll(NO_ANSWER)`, and an unreadable answer gives `UNUSABLE_ANSWER`: either way the caller gets a `DeskReply` of kind `QUESTION` with all routes as options.
If the handler's call fails, the caller gets kind `STOPPED`, an apology from `RouteHandler.sorry` that names what was already done, and the list `changes`.
A wrong tool call goes back to the model as an error (`useTool`, or the "could not be read" message) until the third.
A blank reply becomes an apology too, but with kind `ANSWERED`.
The reason for a stop is not in the `DeskReply`; the comment says that the run's trace has it.

### 4. Which lines would you change for a fifth team?
One new `new Route(...)` in the list in `CentreRoutes.routes`, after line 50, with its id, label, goal, examples, claim pattern or null, instructions, facts, tools and settings.
The router's prompt (`RoutePrompt.teams`), the schema's enum (`routeId`), the question and the dispatch all read the registry, so they need no change.
If the team needs a new tool, that goes into `CentreTools` (not in the folder).
If it is easily confused with another team, I would add a rule to `RoutePrompt.ASK` (lines 30-36), which now speaks of classes and rooms only.
The word "four" in the comment on line 14 changes too.

## Folder Y

### 1. What does it do, step by step?
`RouteGraph.run` makes a `Centre`, puts the message and the member's class and room bookings into a map, and invokes the graph from `build`.
The `Router` agent lists every team that could fit, and `FitsGate` turns its reply into a `Fits`.
A conditional step then runs the one desk for which `Fits.only(team)` holds, each with its own prompt from `Desks`; only classes and rooms have a cancel tool.
If the number of candidates isn't one, the code step `question` writes the question with `Fits.question`.
The caller gets an `Answer` with the text, what was cancelled, and `stopped`.

### 2. What can end it early, or make it skip a step?
A `choice` puts `fits` into the inputs, and the router's `activationCondition` then skips it.
Zero or several candidates skip all desks.
A reply cut off at its limit ends the run in `Gate.validate`, at the router as well as at a desk, and an empty desk reply ends it in `TextGate.read`.
A `ModelFailure` or `Run.LimitReached` (neither class is in the folder; I take them to be "model unreachable" and "budget or step limit") ends it too.
How many wrong tool calls a desk may make before it is stopped, the code doesn't say.

### 3. What happens when a step fails, and what does the caller get?
If the model can't be reached, at the router or a desk, `RouteGraph.run` catches the exception and returns `Answer(SORRY, centre.cancelled(), why)`.
An unreadable router answer is no failure: `FitsGate` makes it `Fits.NONE`, and the member gets the question about all teams.
Wrong tool arguments and unknown tool names go back to the model, by the handlers in `Desks.desk`; any other tool exception fails the call unless it is marked as visible to the model (I read that from the handler's name).
The apology does not mention a cancellation that already happened; it is only in the field `cancelled`.
Any exception that `Failures.why` doesn't know is thrown on to the caller.

### 4. Which lines would you change for a fifth team?
Five places in four files: a constant with its label in `Fits.Team` (lines 14-15), a line in `Router.TEAMS` (lines 13-20), and a new interface with its prompt in `Desks` (after line 62).
Then in `RouteGraph.build` a line that builds the desk (after 49) and a line `.subAgents(only(Team.NEW), ...)` (after 57).
If its prompt needs the member's data, `RouteGraph.inputs` (lines 92-95) gets an entry, and a tool would be a new record beside `CancelClass`.
If line 57's counterpart is forgotten, it still compiles, and a message for the new team matches no branch, so there is probably no reply (what the framework returns then, the code doesn't say).
`Fits.question` follows the enum by itself.

## Which would I rather change: X
A fifth team is one entry in one list in X, and prompt, schema, question and dispatch follow from it, while Y needs matching edits in four files that the compiler doesn't check against each other. X does more (rules before the model, options in the reply, a forced baseline) and has its own tool loop to maintain, but this change doesn't touch any of that.

# Topic: chain

## Folder Y

### 1. What does it do, step by step?
`Chain.run` takes the record's lock, starts a pass (with corrected notes, if given) and calls `takeSteps`.
That runs four steps of `Steps`: `readFacts`, `writeLabel`, `writeAudio` and `retellForChildren`, each fed with the checked result of the one before.
Each step goes through `GatedStep.run`: reuse a kept reply, or ask the model, let the gate judge, and repair at most once.
The facts gate is `CheckedFacts.check`, which compares maker and year with the notes and the makers file; the text gate is `CheckedText.check` (not in the folder).
At the end `record.done` keeps the three texts, and the caller gets `record.report()`.

### 2. What can end it early, or make it skip a step?
A reply kept from an earlier pass for the same request skips the model call, if it still passes the gate (`GatedStep.run`, lines 42-46).
A `NoAnswer` (the model says NOT_LISTED) stops the chain at once, with no repair.
A second refusal stops it with `ChainStopped`.
A `LimitException` or `ModelException` stops it as well.
A second pass on the same record waits for the lock; it isn't refused.

### 3. What happens when a step fails, and what does the caller get?
An unusable reply, one cut off at its limit included, is a `Refused`: the model gets its reply and the reasons back once, and after that `ChainStopped` carries the reasons.
If the model can't be reached, `Chain.takeSteps` catches the exception and records its message; retries, if any, would be in `ModelGateway`, which isn't in the folder.
In both cases the caller gets a `ChainReport` that is STOPPED, with the step and the reasons, and no text (so says the comment on `Chain.run`).
Later steps don't run, and replies already paid for can be reused in the next pass.
Other exceptions go through to the caller, after `endPass` and the unlock in `finally`.

### 4. Which lines would you change for a second repair?
`GatedStep`, line 23: `MAX_ATTEMPTS = 3`, and "at most once" in the comment on line 19.
That holds for all four steps; for one step only, `run` would need a parameter.
The second repair is built from the original `request` (line 65), so the model sees only its latest refused reply, not the first one; to show both, pass `ask` instead of `request` there.
Whether the run's step limit leaves room for the extra calls, the code doesn't say (`Run` isn't there).

## Folder X

### 1. What does it do, step by step?
`ChainGraph.run` builds a sequence of three agents and invokes it with the exhibit and its entry text.
`FactsReader` reads maker and year, and `FactsGate` makes a `CheckedFacts` of them, judged by the exhibit's makers and years.
`LabelWriter` writes a label from the entry and the facts, and `AudioWriter` writes the audio text from those and the label.
Both texts pass `TextGate`, which only asks that they aren't blank.
The caller gets `Ending("DONE", Texts)`.

### 2. What can end it early, or make it skip a step?
NOT_LISTED is a `Stop` in `FactsGate.read`, with no repair.
A facts reply that is refused again after its repair ends the chain; the comment in `Gate` says that the framework sends a reply back once.
A reply cut off at its limit (`Gate.validate`) and a blank text (`TextGate.read`) end it at once.
A `ModelFailure` or `Run.LimitReached` (not in the folder) ends it too.
No step is skipped on its own, and nothing is kept for a later run.

### 3. What happens when a step fails, and what does the caller get?
Bad JSON, an unknown maker, a year not in the notes or a year outside the maker's working years is a `Repair`: the model gets the reason and "Answer again".
If that fails, or the model can't be reached, an exception ends the sequence, and `ChainGraph.run` turns it into `Ending("STOPPED: " + reason, null)`.
There are then no texts, not even a label that was already written, and no field says which step it was.
An exception that `Failures.why` doesn't know is thrown on as a bug.
Retries of an unreachable model: the code doesn't say (`MeteredModel` isn't there).

### 4. Which lines would you change for a second repair?
No line here holds the number: the one repair is the framework's default, as the comment in `Gate` (lines 19-20) says.
I would set the guardrails' maximum of retries on the facts agent in `ChainGraph.build`, lines 49-50; I expect a guardrail configuration on the builder, but these files don't show its name, or whether its number counts tries or repairs.
Then I would correct the comment in `Gate`.
The two writers need nothing, because `TextGate` never asks for a repair.

## Which would I rather change: Y
The number of tries is a named constant in Y, inside a loop that I can read from top to bottom, while in X I first have to look up a framework default and how it counts. Y does more (a fourth text, resuming, a lock, the failed step in the report) and depends on more classes that aren't shown, so for a plain three-step chain X's single page would be easier to take in, but not to change in this respect.

# Topic: parallel

## Folder X

### 1. What does it do, step by step?
`ReviewGraph.run` cuts the contract into sections with `Section.of` and opens a pool of three threads.
The graph from `build` runs the agent `SectionReviewer` once for each section on that pool, with the contract's preamble.
`ReviewGate` accepts a reply only if it is the right JSON and every finding names a clause of that section.
`ContractReview.of` walks over sections and results by index, and collects findings and missing sections.
Its summary says "Review complete" only when nothing is missing.

### 2. What can end it early, or make it skip a step?
An exception that `Failures.why` doesn't know makes `Failures.instead` rethrow, which ends the whole review.
A known failure ends only its own section.
There is no deadline for a section or for the review in these files; if a call hangs, `run` waits, unless `MeteredModel` (not in the folder) has a timeout.
No code skips a section, but with no sections at all the summary would say "Review complete", if the framework accepts an empty list.

### 3. What happens when a step fails, and what does the caller get?
A model that can't be reached, a limit reached, or a reply that is cut off or unusable becomes `Missing(why)` through the `errorHandler` in `ReviewGraph.build`.
There is no repair: `ReviewGate` answers with `Stop`.
The caller gets a `ContractReview` with the findings of the other sections, `notReviewed` with heading and reason, and a summary that starts with "INCOMPLETE".
That is so even if every section failed: "0 of n sections reviewed".
For an unknown exception the caller gets the exception and no review.

### 4. Which lines would you change for five sections at a time?
`ReviewGraph.run`, line 61: `newFixedThreadPool(5)`.
The variable and parameter `three` (lines 48, 53, 61, 62) and the comment on line 19 need another name and number.
Whether the model's server takes five calls at a time, the code doesn't say.

## Folder Y

### 1. What does it do, step by step?
`ReviewService.review` makes one `Branch` for each section of its contract and gives them to `FanOut.run` with the caller's `Limits`.
`FanOut.supervise` waits for a slot, looks at the clock again, and `call` runs the branch under the shorter of its own limit and what is left for the group.
Each branch ends as `Done`, `Failed` or `TimedOut`, in the planned order.
`ReviewAggregator.combine` works out the gaps from the plan with `Coverage.of` and collects the findings in the contract's order.
The caller gets a `Review` with the answer, all branch results and a timing report.

### 2. What can end it early, or make it skip a step?
A branch that gets no slot before the group's deadline is never started (`TimedOut` with `started` false).
A branch over its own limit or the group's is interrupted by `call.cancel(true)`; one that ignores the interrupt holds `run` open, as the comment says.
If the calling thread is interrupted, all branches are cancelled and `run` throws a `CancellationException`.
A limit of the run can refuse a call before it is sent (`LIMIT_REFUSED`).
A contract without sections is an `IllegalArgumentException` in `Coverage.of`.

### 3. What happens when a step fails, and what does the caller get?
The exception of a branch goes through `classify` and becomes a `Failed` with a kind such as `MODEL_ERROR`, `UNUSABLE_ANSWER` or `INTERNAL_ERROR`; which exception gives which kind is decided outside this folder.
The other branches go on, also when the cause is a bug of our own.
The caller gets `Complete`, `Partial` with the gaps named, or `Insufficient` if fewer than `minimumSections` came back.
`FanOut` doesn't try a branch again; whether `SectionReviewer` (not in the folder) does, the code doesn't say.

### 4. Which lines would you change for five sections at a time?
None in these files: `slots` is a component of `Limits`, and the caller of `ReviewService.review` passes it.
I would change the place where that `Limits` is made, or call `limits.withSlots(5)` there; the present number and that place are not in the folder.
`FanOut.run`, line 41, makes its semaphore from that number and needs no change.

## Which would I rather change: X
X is one literal in the one short method that runs the review, and the whole path from section to summary fits in three small files, while Y spreads it over a hand-written fan-out with nested executors, a semaphore and two deadlines. Y does more, and it matters: it has deadlines, a minimum for a useful result, and a bug in one branch doesn't lose the others, so if a hung call must not hold up the review I would need Y's design, or a timeout added to X.
