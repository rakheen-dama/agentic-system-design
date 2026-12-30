# Answers

Order of reading: `route` X then Y, `chain` Y then X, `parallel` X then Y.
"I take it" marks a guess about a class or a framework method that isn't in the folder.

# route

## X

### 1. What it does
`RouteGraph.run` makes a new `Centre` and puts the message and the member's bookings into a map. If the member has already picked a team, it puts that in as `fits`, too. `RouteGraph.build` makes a sequence: the `Router` agent lists every team that fits, and `Fits.FitsGate` turns its reply into a `Fits`. A conditional then runs the one desk from `Desks` whose team is the only candidate; the classes and rooms desks each have a cancel tool. With any other number of candidates, `Fits.question` writes a question in code, and the caller gets an `Answer`.

### 2. What ends it early or skips a step
A `choice` skips the router, through the `activationCondition` in `RouteGraph.build`. No candidate, or several, means that no desk runs and the member is asked. `Gate.validate` stops the run when a reply is cut off at its limit, the router's included, and `TextGate.read` stops it when a desk's reply is empty. A `Run.LimitReached` ends it as well; I take it that `MeteredModel` throws that, and the code doesn't say what the limits are.

### 3. What happens when a step fails
If the model can't be reached, in the router or at a desk, `RouteGraph.run` catches it and returns `Answer(SORRY, cancelled, reason)`, with the bookings already cancelled listed. An unreadable router reply is no failure: `FitsGate.read` makes it `Fits.NONE`, and the member gets the question about all teams. At a desk, `Desks.desk` sends unreadable arguments and unknown tool names back to the model; the code doesn't say how often. Which tool errors "visible to the LLM" covers is the framework's matter, and the code doesn't say. An exception that `Failures.why` doesn't know is thrown on to the caller.

### 4. A fifth team
Four places in three existing files plus one new interface: a constant with its label in `Fits.Team`, a line in `Router.TEAMS`, an interface with its `@SystemMessage` in `Desks`, and in `RouteGraph.build` a `desk(...)` variable and an `.subAgents(only(Team.NEW), ...)` line. If its prompt needs facts of the member, `RouteGraph.inputs` changes too; if it has a tool, a record like `Desks.CancelClass`. `Fits.question` picks the new label up by itself. Nothing in these files makes the compiler complain if the line in `Router.TEAMS` or the branch in `build` is forgotten.

## Y

### 1. What it does
`FrontDesk.answer` calls `decide`, which tries the member's own pick, then `RouteRules.claim` (I take it to match the route's pattern, such as "cancel CL-207"), then `ModelRouter.route`. `RoutePrompt.request` builds the router's prompt and schema from the `RouteRegistry`, and `RoutePrompt.decide` makes a `Dispatch` from exactly one known route and a `Clarify` from anything else. For a `Dispatch`, `RouteHandler.handle` runs a loop of model calls and tool calls with only that route's prompt, facts and tools. For a `Clarify`, `FrontDesk.question` writes the question, with options. The caller gets a `DeskReply` with kind, text, changes, calls and cost.

### 2. What ends it early or skips a step
A pick by the member or a rule skips the router's model call. A `Clarify` skips the handler. `RouteHandler.handle` stops after `MAX_TOOL_ERRORS` (3), when a reply is cut off, or on a `ModelException` or `LimitException`. An unknown `choice` ends in an `IllegalArgumentException` from `FrontDesk.decide`. With `forced`, the router must name one route: a baseline that X's folder doesn't have.

### 3. What happens when a step fails
If the router's model can't be reached or a limit refuses the call, `ModelRouter.route` returns a question about all routes, not an error; an unusable answer ends the same way. If the handler's model fails, the caller gets a `DeskReply` of kind `STOPPED`, whose text names what was already changed (`RouteHandler.sorry`), and the changes as a list. An unreadable tool call or wrong arguments go back to the model and count as an error. An empty reply gets "I have no answer to that", but the kind is still `ANSWERED`. The reason for a stop is only in the run's trace, not in the reply.

### 4. A fifth team
One place: another `new Route(...)` in the list in `CentreRoutes.routes`, with id, label, goal, examples, pattern or null, instructions, facts, tools, thinking and token limit. The router's list of teams, its schema and the question all come from the registry, so they follow. If it needs a new tool, that goes into `CentreTools`, which isn't here. If it is easily confused with another team, I'd also add a line to `RoutePrompt.ASK`.

## Which would I rather change?
**Y.** A new team is one entry in `CentreRoutes.routes`, and prompt, schema, question and dispatch follow from it, while in X I have to keep an enum, a prompt text, an interface and a branch in step by hand. Y does more (rules before the model, a forced baseline, cost in the reply) and has its own tool loop to read, but that loop shows me what happens on each error, where X leaves part of it to the framework.

# chain

## Y

### 1. What it does
`ChainGraph.run` starts the sequence that `ChainGraph.build` makes from three agents. `FactsReader` reads maker and year from the exhibit, and `CheckedFacts.FactsGate` judges them against the makers and the years of the exhibit. `LabelWriter` writes a wall label from the entry and the checked facts. `AudioWriter` writes the audio text from the entry, the facts and the label. The caller gets an `Ending`: "DONE" with `Texts`.

### 2. What ends it early or skips a step
Every early end is an exception that `ChainGraph.run` catches; no step is ever skipped. `FactsGate.read` stops at once on `NOT_LISTED`, and after the repair if the facts are still wrong. `Gate.validate` stops at once when a reply is cut off, without a repair. `TextGate.read` stops on an empty text; it checks nothing else about the label or the audio text. A limit of the run ends it too (`Run.LimitReached`).

### 3. What happens when a step fails
Facts that fail the gate go back to the model with the reason (`Verdict.Repair`), once, as the comment on `Gate` says. If that fails too, or the model can't be reached, the caller gets `Ending("STOPPED: " + reason, null)`. There are no texts in it, not even a label that was already written, and nothing here lets a later run go on from there. The reason doesn't say which step it was, unless its words do. An exception that `Failures.why` doesn't know is thrown on.

### 4. A second repair
No line here holds the number: the comment on `Gate` says that one repair is the framework's default. I'd have to add a setting for the number of retries to `agentBuilder(FactsReader.class)` in `ChainGraph.build`, beside `.outputGuardrails(...)`; the code doesn't say what it is called. The comment on `Gate` changes with it. Only the facts step is affected, because `TextGate` never returns a `Repair`. Whether the second repair would also show the model its first mistake, the code doesn't say.

## X

### 1. What it does
`Chain.run` takes the record's lock, starts a pass (with corrected notes, if there are any) and calls `takeSteps`. That runs four steps from `Steps`: `readFacts`, `writeLabel`, `writeAudio`, `retellForChildren`. Each goes through `GatedStep.run`: use the kept reply if it still passes the gate, else ask the model, let the gate judge, and repair once. A later step takes only a `CheckedFacts` or a `CheckedText`, so unchecked words can't be handed on. The caller gets a `ChainReport` from the `ChainRecord`.

### 2. What ends it early or skips a step
A reply kept from an earlier pass for the same request skips the model call, if it passes the gate again (`GatedStep.run`). A `NoAnswer` from the gate, such as "not listed" in `CheckedFacts.check`, stops the chain at once, without a repair. A second refusal stops it with a `ChainStopped`. A `LimitException` or `ModelException` stops it too. A second pass on the same record waits for the lock in `Chain.run`.

### 3. What happens when a step fails
An unusable or cut-off reply is a `Refused`: `GatedStep.repair` sends it back once with the reasons. If that is refused too, or the model can't be reached, `Chain.takeSteps` catches it and calls `record.stopped(...)`. The caller gets a report that is `STOPPED`, with the step and the reasons and no text. The attempts were recorded, so a later pass with the same record can reuse the steps that passed. Any other exception goes to the caller, after the lock is released.

### 4. A second repair
`GatedStep.MAX_ATTEMPTS`, from 2 to 3, for all four steps at once. The class comment ("repair at most once") and the `@throws` line change with it. One thing to decide: `repair(request, ...)` starts from the first request each time, so the third try would see only the second refused reply; to show both, pass `ask` instead of `request` there. For a second repair of the facts only, the number would have to become a parameter of `GatedStep.run`.

## Which would I rather change?
**X.** The repair is a loop that I can read, with its number in one constant, and I can see what the model is sent at each try, while in Y the number is a default of the framework that no line shows. X does more (a fourth text, reuse of paid replies, a lock, a repair for texts too), so there is more to read, but Y is the shorter one only because the step I'd have to change isn't in it.

# parallel

## X

### 1. What it does
`ReviewService.review` makes one `Branch` for each section, which calls `SectionReviewer.review` (not here; I take it to make the model call and read the findings). `FanOut.run` starts a virtual thread for each branch, and a semaphore lets `limits.slots()` of them work at a time. Each branch ends as `Done`, `Failed` or `TimedOut`. `ReviewAggregator.combine` puts the findings in the contract's order and names the gaps that `Coverage.of` finds. The caller gets a `Review`: the answer, the result of every branch and a timing report.

### 2. What ends it early or skips a step
A branch ends at its own deadline or at the group's, whichever comes first (`FanOut.supervise` and `call`). A branch that gets no slot before the group's deadline is never started. If the calling thread is interrupted, all branches are cancelled and `FanOut.run` throws a `CancellationException`. A branch that ignores the interrupt holds `run` open past its deadline, as the class comment says. A limit of the run can refuse a call (`FailureKind.LIMIT_REFUSED`).

### 3. What happens when a step fails
An exception in a branch becomes a `Failed` with a kind from `classify`, and the other branches go on; a bug of our own costs only its branch, too. The caller gets `Complete`, `Partial` with the missing sections and reasons, or `Insufficient` when fewer than `minimumSections` were read. The findings of the sections that were read are in all three. Which exception becomes which kind, and whether an unusable answer is tried again, the code doesn't say: `classify` and `SectionReviewer` aren't here.

### 4. Five sections at a time
No line in these files: the number is `slots` in the `Limits` that the caller of `ReviewService.review` passes in. I'd change it where that `Limits` is made, or call `limits.withSlots(5)`. What the present number is, the code doesn't say. The deadlines are separate values and can stay.

## Y

### 1. What it does
`ReviewGraph.run` cuts the contract into sections and makes a pool of three threads. `ReviewGraph.build` makes a parallel mapper that calls the `SectionReviewer` agent once for each section. `SectionResult.ReviewGate` accepts a reply only if it is the JSON asked for and every finding names a clause of that section. `ContractReview.of` collects the findings in the order of the sections and lists the ones not reviewed. The caller gets a `ContractReview` whose summary says "Review complete" or "INCOMPLETE".

### 2. What ends it early or skips a step
There is no deadline for a section or for the whole review in these files; whether `MeteredModel` has a timeout, the code doesn't say. A section is given up when its reply is cut off (`Gate.validate`) or can't be used (`ReviewGate.read`); neither is tried again. A limit of the run makes the sections it hits missing. An exception that `Failures.why` doesn't know ends the whole review. With no sections at all, `ContractReview.of` would say "Review complete"; whether `Section.of` prevents that, the code doesn't say.

### 3. What happens when a step fails
The `errorHandler` in `ReviewGraph.build` calls `Failures.instead`, which puts a `Missing` with the reason in the section's place. The other sections go on, and the caller gets an `INCOMPLETE` summary that names the section and why. If the model is down for every section, that is still a normal `ContractReview`, with "0 of n sections reviewed"; there is no minimum. A bug of our own in one section is thrown to the caller, and the other findings are lost.

### 4. Five sections at a time
`Executors.newFixedThreadPool(3)` in `ReviewGraph.run`, to 5. The variable and the parameter called `three`, in `run` and `build`, need a new name, and the class comment says "three at a time". Nothing else depends on the number.

## Which would I rather change?
**Y.** The whole flow fits on one page, the number is in one visible place, and I wouldn't have to touch hand-written semaphores, nested executors and cancellation to change what the review does. X does more, and it matters: it has deadlines for a section and for the group, a minimum below which there is no verdict, and it keeps the other findings when one branch has a bug, so if a hung call must not hold up the review, I'd have to add that to Y first.
