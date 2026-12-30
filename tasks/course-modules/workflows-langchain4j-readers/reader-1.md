# route

## X

### 1. What does it do, step by step?
`FrontDesk.answer` calls `FrontDesk.decide`, which tries the member's own `choice`, then `RouteRules.claim` (not there; I take it to match a message against each route's pattern, such as "cancel CL-207"), then `ModelRouter.route`.
`RoutePrompt.request` asks the model for every team that could fit, and `RoutePrompt.decide` turns exactly one known team into a `Dispatch` and anything else into a `Clarify`.
On `Dispatch`, `RouteHandler.handle` runs a loop with only that route's instructions, facts, tools and settings, until the model replies without a tool call.
On `Clarify`, `FrontDesk.question` writes the question in code and the reply carries the options.
With `forced`, the model must name one team instead (`RoutePrompt.decideForced`), as a baseline.

### 2. What can end it early, or make it skip a step?
A `choice` skips the rules and the router; a rule that matches skips the router model call.
A `Clarify` skips the handler.
`RouteHandler.handle` stops after three tool errors (`MAX_TOOL_ERRORS`), on a reply cut off at its limit, or on a `ModelException` or `LimitException`.
An unknown `choice` ends `decide` with an `IllegalArgumentException`.

### 3. What happens when a step fails, and what does the caller get?
If the router's call fails, `ModelRouter.route` returns `askAboutAll(NO_ANSWER)`; an unusable answer gives `askAboutAll(UNUSABLE_ANSWER)`; the caller gets a `QUESTION` with all routes, and the reason goes only to the run's record.
If the handler's call fails, the caller gets a `STOPPED` reply with a fixed "Sorry, I couldn't finish this" and the list of changes already made.
A bad tool call goes back to the model as an error, up to the limit of three.
A blank final answer becomes a "Sorry" text, but its kind is still `ANSWERED`.
Other exceptions, for example a bug in a tool, are not caught here.

### 4. Which lines would you change for a fifth team with its own instructions?
Add one `new Route(...)` to the list in `CentreRoutes.routes` (after line 50), with id, label, goal, examples, pattern or null, instructions, facts, tools, thinking and token limit.
The router's prompt (`RoutePrompt.teams`), its schema (`routeId`), the lookup, the question and the handler all read the registry, so they need no change.
A new tool would need a method in `CentreTools` (not there).
If the new team is easily confused with another, I would also add a hint to `RoutePrompt.ASK` (lines 30-36), which now names only class and room.

## Y

### 1. What does it do, step by step?
`RouteGraph.run` makes a `Centre` (not there; I take it to hold the bookings and what was cancelled), puts the message and both booking lists into the inputs, and invokes the graph from `RouteGraph.build`.
The `Router` agent lists every team that fits, and `Fits.FitsGate` turns the reply into a `Fits`.
The conditional step starts the one desk whose team is the only candidate (`only`), or the `question` step, written in code by `Fits.question`, when there isn't exactly one.
Each desk has its own prompt in `Desks`; only `Classes` and `Rooms` get a cancel tool.
The caller gets an `Answer` with the text, what was cancelled, and why it stopped, or null.

### 2. What can end it early, or make it skip a step?
A `choice` puts `fits` into the inputs, so the router's `activationCondition` skips the router.
Zero or several candidates skip all desks and lead to the question.
A cut-off reply (`Gate.validate`) or an empty desk reply (`TextGate`) ends the run, as does a limit of the run (`Run.LimitReached`, not there).
How many tool rounds a desk may take: the code doesn't say.

### 3. What happens when a step fails, and what does the caller get?
If the model can't be reached, in the router or in a desk, `RouteGraph.run` returns the `SORRY` text, what was already cancelled, and the reason from `Failures.why`.
An unreadable router answer becomes `Fits.NONE`, so the member is asked about all teams; a router answer cut off at its limit instead ends with `SORRY`.
Wrong tool arguments or an unknown tool name go back to the model (`Desks.desk`).
An exception that `Failures.why` doesn't know is thrown on to the caller.

### 4. Which lines would you change for a fifth team with its own instructions?
Add a constant with its label to `Fits.Team` (lines 14-15) and a line about the team to `Router.TEAMS` (lines 11-21).
Add an interface with its prompt to `Desks` (like `Payments`, lines 53-62).
In `RouteGraph.build`, create the desk (after line 49) and add `.subAgents(only(Team.NEW), newDesk)` (after line 57); facts of its own also need an entry in `RouteGraph.inputs`.
Nothing in this code warns if the last line is forgotten: one candidate then matches neither a desk nor the question.

## Which would you rather change?
X: a new team is one entry in one list, and prompt, schema, question and handler follow from it, while Y needs matching edits in four files with nothing that checks the last one. X does more (rules before the model, a forced baseline, its own tool loop with an error limit) and is longer to read, but this change doesn't touch any of that.

# chain

## Y

### 1. What does it do, step by step?
`ChainGraph.run` builds a sequence of three agents and invokes it with the exhibit and its entry.
`FactsReader` reads maker and year, and `CheckedFacts.FactsGate` checks them against the makers file and the years in the notes.
`LabelWriter` writes a label from the entry and the checked facts, and `AudioWriter` writes the audio text from the entry, the facts and the label.
`TextGate` checks only that each text isn't empty (`Gate` also refuses one that was cut off).
The caller gets an `Ending` with "DONE" and the `Texts`.

### 2. What can end it early, or make it skip a step?
The answer `NOT_LISTED` is a `Stop` in `FactsGate.read`: no repair.
Facts that are still refused after the framework's one repair end it.
A reply cut off at its limit is fatal in `Gate.validate`, and an empty text is a `Stop` in `TextGate`.
A limit of the run ends it too (`Run.LimitReached`, seen in `Failures.why`).
No step is ever skipped with the rest going on.

### 3. What happens when a step fails, and what does the caller get?
If the model can't be reached, `ChainGraph.run` catches the exception and returns "STOPPED: " plus the message that `Failures.why` finds, with `texts` null.
Unusable facts go back to the model with the reason (`Verdict.Repair`); refused again, the caller gets STOPPED with the gate's reason.
Texts are never sent back.
Texts already written are not handed out, and nothing here keeps them for a later run.
An exception that `Failures.why` doesn't know is thrown on.

### 4. Which lines would you change for a second repair?
The number isn't in the code: the comment on `Gate` (lines 18-20) says that sending back once is the framework's default.
I would set the retry limit on the `FactsReader` agent in `ChainGraph.build` (lines 49-50); what that setting is called, the code doesn't say, so I'd have to look it up.
The comment on `Gate` must change too.
The two texts have no first repair: that would take a gate that returns `Verdict.Repair`, not a change to `TextGate`, which `route` uses for desks with tools.

## X

### 1. What does it do, step by step?
`Chain.run` takes the record's lock, starts a pass and calls `takeSteps`.
`Steps` runs four steps: facts, label, audio text, children's text; each takes the checked value of an earlier one.
Every step goes through `GatedStep.run`: reuse a kept reply if it still passes the gate, else ask the model, let the gate judge, and repair at most once.
`CheckedFacts.check` compares maker and year with the notes and the makers file; `CheckedText.check` isn't there, and I take it to check a text against the facts and the rules for its kind.
The caller gets a `ChainReport` from `ChainRecord` (not there): DONE with three texts, or STOPPED with reasons.

### 2. What can end it early, or make it skip a step?
A kept reply for the same request that passes the gate skips the model call (`GatedStep.run`, lines 42-46).
`NoAnswer` (maker not listed) throws `ChainStopped` at once, without a repair.
A second refusal throws `ChainStopped`; a reply cut off at its limit counts as a refusal, so it does get a repair.
A `LimitException` or `ModelException` ends the pass in `Chain.takeSteps`.
A second pass on the same record waits for the lock.

### 3. What happens when a step fails, and what does the caller get?
If the model can't be reached, `Chain.takeSteps` catches the `ModelException` and records STOPPED with its message.
An unusable answer goes back once with the gate's reasons; refused again, the reasons go into the STOPPED report.
By the Javadoc of `Chain.run`, a stopped report has no text.
Replies recorded so far can be reused in a later pass.
Other exceptions are not caught, but `finally` ends the pass and frees the lock.

### 4. Which lines would you change for a second repair?
`GatedStep.MAX_ATTEMPTS` (line 23) from 2 to 3; that covers all four steps.
The comments on line 19 ("at most once") and line 34 need new words.
`repair` starts from the original request each time (line 65), so the third attempt sees only the latest refused reply; to show both, pass `ask` instead of `request` there.
The run's step or money limit may need to grow: its value isn't in these files.

## Which would you rather change?
X: attempts, repair message and stop are in one loop that I can read and change by one constant, while in Y the number of repairs is a framework default that the code mentions only in a comment. X also does more (a fourth step, resuming, a lock, a repair for texts), which makes it longer; Y is quicker to read as a whole, and a new step without a strict gate would be easy there too.

# parallel

## X

### 1. What does it do, step by step?
`ReviewService.review` makes one `Branch` per section, each calling `SectionReviewer.review` (not there; I take it to ask the model and read the findings).
`FanOut.run` starts a supervisor thread per branch; `supervise` waits for a slot, and `call` runs the work with a deadline.
Each branch ends as `Done`, `Failed` or `TimedOut`, in the planned order.
`ReviewAggregator.combine` uses `Coverage.of` to find the gaps and returns `Complete`, `Partial` or `Insufficient`.
The caller gets a `Review` with that answer, all branch results and a timing report.

### 2. What can end it early, or make it skip a step?
A branch that gets no slot before the group's deadline is never started (`supervise`).
A branch that works longer than its own limit, or than what is left of the group's, is cancelled (`call`).
An interrupt of the calling thread stops all branches, and `FanOut.run` throws a `CancellationException`.
A branch that ignores interrupts can hold `run` open past the deadline, as the class comment says.

### 3. What happens when a step fails, and what does the caller get?
An exception in a branch becomes `Failed` with a kind from the `classify` function given to `FanOut`; the other branches go on.
The kinds separate a model error, an unusable answer, a refused limit and an internal error, but the mapping itself isn't in these files.
The caller gets `Partial` with the missing sections and reasons, or `Insufficient` when fewer than `minimumSections` were done.
Findings from the finished sections are kept in both cases.

### 4. Which lines would you change for five sections at a time?
None in this folder: `FanOut.run` takes the number from `limits.slots()` (line 41), and the caller passes `Limits` to `ReviewService.review`.
I would change the place where `Limits` is made, or call `limits.withSlots(5)` there; the present number and that place: the code doesn't say.
The deadlines are in the same `Limits` and might need another look.

## Y

### 1. What does it do, step by step?
`ReviewGraph.run` splits the contract with `Section.of` (not there) and makes a pool of three threads.
`ReviewGraph.build` maps the `SectionReviewer` agent over the sections on that pool.
`SectionResult.ReviewGate` accepts a reply only if it is the JSON asked for and every finding names a clause of that section.
`ContractReview.of` collects findings and missing sections in order and writes the summary.
The caller gets a `ContractReview` with summary, findings and `notReviewed`.

### 2. What can end it early, or make it skip a step?
A section whose reply is cut off or can't be used is stopped at once, without a repair, and counts as `Missing`.
A limit of the run also makes a section `Missing` (`Failures.why`).
An unexpected exception goes on as an exception (`Failures.instead`), so there is no review at all.
There is no deadline for a section or for the whole in these files; whether `MeteredModel` has a timeout, the code doesn't say.

### 3. What happens when a step fails, and what does the caller get?
If the model can't be reached for a section, the `errorHandler` puts `Missing` with the reason in its place, and the others go on.
An unusable answer becomes `Missing("its answer can't be used")`.
The caller gets a summary that starts with "INCOMPLETE", names the missing sections with reasons, and still has the other findings.
There is no minimum: with every section missing it is still a `ContractReview`, with "0 of n sections reviewed".

### 4. Which lines would you change for five sections at a time?
`ReviewGraph.run`, line 61: `newFixedThreadPool(3)` to 5.
The name `three` (lines 48, 53, 61, 62) and the class comment (line 19) say the number too, so I would rename them.
Nothing else in the folder depends on it.

## Which would you rather change?
Y: splitting, pool, reviewer and error handling are in one short file, the number is there to change, and there is no thread code of our own that I could break. X does more, and it matters: it has deadlines per section and for the whole, a minimum number of sections, and a bug in one section doesn't cost the others, so if I needed those I would start from X.
