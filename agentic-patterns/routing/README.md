# Routing: send a message to the one handler it is for, or ask

Nadia has a swimming class and a hired studio on the same Thursday. She writes to her leisure centre: "I can't make
Thursday, please cancel it." The help desk has four specialised handlers, and each of the two that can cancel sees only
its own booking for that day. Send the message to either one and it cancels what it sees, without a doubt in the world.

**Routing** classifies a message once and hands it to one specialised handler. Specialising pays: each handler gets a
short prompt, few tools and settings of its own. Its price is that no handler can notice that a message was meant for
another one. The router is the last place where that can be noticed, so this module's router doesn't pick a route. It
lists **every** route that fits, and **code** decides: exactly one, and the message is handed over; none or several, and
the member is asked.

This is the first of the repo's **agentic patterns**: one control structure per module, shown with and without it. Its
gateway, run and trace are the [skeleton the other pattern modules copy](#the-skeleton-and-how-to-copy-it).

## Component map

```mermaid
flowchart TD
  M[Member's message] --> FD[FrontDesk]
  FD -->|member already picked a route| D
  FD --> RR[1 Rule router<br/>whole message matches one rule]
  RR -->|one rule| D
  RR -->|no| MR[2 Model router<br/>lists every route that fits]
  REG[(Route registry<br/>goal, examples, rule,<br/>tools, model settings)] --- RR
  REG --- MR
  MR --> DEC{3 RouteDecision<br/>code}
  DEC -->|exactly one| D[4 Route handler<br/>this route's prompt, facts and tools only]
  DEC -->|none, several or unusable| Q[Question with options<br/>written by code]
  Q -.->|member picks| FD
  D --> T[Desk tools] --> CD[(Centre desk<br/>bookings, payments)]
  CD -.->|the member's bookings<br/>of this route's kind| D
  MR --> G[Model gateway<br/>budget, step cap, trace]
  D --> G
  REP[5 Routing report<br/>labelled messages] --> FD
```

- **Rule router:** a plain cancellation by reference needs no router call.
- **Model router:** names the routes a message could be for. It has no tools, so it can't start anything.
- **Route decision:** turns that list into a hand-over or a question.
- **Route handler:** a small tool loop that works for one route.
- **Routing report:** counts a *guess* apart from a *needless question*, over labelled messages.
- **Model gateway:** every model call is checked against the run's budget and step cap before it is sent.

## With and without the pattern

The same message, member, handlers and model. Only the router's question differs.

| | `"forced": true` | The pattern |
|---|---|---|
| The router is asked | "Pick the one team this message is for." | "List every team this message could be for." |
| What can happen | A hand-over (or a question, if its answer is unusable) | A hand-over or a question |
| "I can't make Thursday, please cancel it." | One handler sees one Thursday booking and cancels it. Nobody asked Nadia whether it was the right one | "Is this about your class bookings or your room hire? If not, please put it another way." Nothing has changed |
| Then | | She picks room hire; the studio goes, the swim stays |

The forced router gets the same goals and examples. It isn't a bad prompt; it just has no way to say "it could be two".

## Guarantees, and what makes each one hold

| Component | Guarantee | Mechanism | Test |
|---|---|---|---|
| [Gateway](src/main/java/com/agenticsystemdesign/routing/gateway/ModelGateway.java) and [run](src/main/java/com/agenticsystemdesign/routing/run/Run.java) | Never more calls than the step cap; a call is sent only while its estimated worst case fits the budget | A call needs a `Run`; its worst case is reserved under the run's lock before it is sent | `GatewayTest` |
| [Route registry](src/main/java/com/agenticsystemdesign/routing/route/RouteRegistry.java) and [rules](src/main/java/com/agenticsystemdesign/routing/route/RouteRules.java) | A rule claims a message only if it accounts for all of it and no other rule does | `matches()` on the whole message, never `find()` | `aRuleClaimsOnlyAMessageItUnderstandsCompletely` |
| [Model router](src/main/java/com/agenticsystemdesign/routing/route/ModelRouter.java) | It can name only routes that exist, and it can't start anything | An enum in the schema, checked again by code; no tools in its request | `aMessageThatFitsOneRouteGetsThatRoutesPromptAndToolsOnly` |
| [Route decision](src/main/java/com/agenticsystemdesign/routing/route/RoutePrompt.java) | A message reaches a handler only when the member picked it, a rule claimed the message, or the model listed exactly one route | A [sealed type](src/main/java/com/agenticsystemdesign/routing/route/RouteDecision.java): a hand-over holds one route, a question holds none to run | `anAmbiguousCancellationIsAskedAboutInsteadOfGuessed`, `anUnusableRouterAnswerBecomesAQuestionNotADefaultRoute` |
| [Route handler](src/main/java/com/agenticsystemdesign/routing/desk/RouteHandler.java) | It can use only its route's tools, so a read-only route can't change anything | Tools are looked up in the route itself; there is no wider list | `aReadOnlyRouteHasNoWayToCancelABooking` |
| [Centre desk](src/main/java/com/agenticsystemdesign/routing/centre/CentreDesk.java) | Its one write cancels an active booking of this member and this kind, once | It checks owner, kind and status itself, under its lock | `theOneWriteChecksForItselfWhatItCancels` |
| [Routing report](src/main/java/com/agenticsystemdesign/routing/report/RoutingReport.java) | Every message is counted under exactly one outcome, and an outage gets no credit for asking | Only decisions are made; no handler runs | `theReportTellsAGuessFromANeedlessQuestion` |

**What no structure prevents:** the model may list one route, and the wrong one; or several, without the right one. The
report measures the first. For the second, the question ends with "If not, please put it another way." (and `choice` takes
any route from `GET /routes`, not only those offered). Two things bound the damage of a wrong hand-over: a read-only route
has nothing to do damage with, and the desk's only write checks for itself whose booking it is and of what kind.

## Reading map

The classes that are the lesson, in request-path order:

| Class | Look for |
|---|---|
| [`Route`](src/main/java/com/agenticsystemdesign/routing/route/Route.java) | A specialised handler written down as data: what the router reads, what the handler works with |
| [`CentreRoutes`](src/main/java/com/agenticsystemdesign/routing/centre/CentreRoutes.java) | The four routes. Compare their tools, facts and settings |
| [`FrontDesk`](src/main/java/com/agenticsystemdesign/routing/desk/FrontDesk.java) | The whole flow: the member's pick, then a rule, then the model; then a `switch` with two cases |
| [`RouteRules`](src/main/java/com/agenticsystemdesign/routing/route/RouteRules.java) | Why a rule has to match the whole message |
| [`RoutePrompt`](src/main/java/com/agenticsystemdesign/routing/route/RoutePrompt.java) | Both questions, and `decide`: the only place where a model's answer becomes a hand-over |
| [`ModelRouter`](src/main/java/com/agenticsystemdesign/routing/route/ModelRouter.java) | No second try and no default route |
| [`RouteDecision`](src/main/java/com/agenticsystemdesign/routing/route/RouteDecision.java) | Two outcomes; "we don't know" is one of them |
| [`RouteHandler`](src/main/java/com/agenticsystemdesign/routing/desk/RouteHandler.java) | The loop that sees one route only |
| [`RoutingReport`](src/main/java/com/agenticsystemdesign/routing/report/RoutingReport.java) | Why one accuracy figure would hide what matters |

Plumbing: `gateway`, `run` (the skeleton), `web` (endpoints), the rest of `centre` (the fake leisure centre and its
tools) and `ReportRunner`.

## How each guarantee is made solid

**Gateway and run.** `ModelGateway.complete` takes a `Run`, so a call that nobody pays for doesn't compile. `Run.reserve`
claims a step and the call's worst case in one locked step, before anything is sent. Whatever happens to the call, it is
settled once, in a `finally`; a call that fails is charged in full. The worst case rests on an estimate of the input that
allows for what the model's chat template adds. Where the estimate is too low, the run can end over its budget by that
much; every token the provider reports is charged, and nothing more is sent.

**Rules.** "Don't cancel RM-118" contains a perfect cancellation. A rule therefore has to match from the first character
to the last, and a message that two rules claim is claimed by neither. "Cancel my room CL-207" contradicts itself (`CL` is
a class), so no rule claims that either.

**Model router.** Its request has no tools and its answer is a list of ids from an enum. If the model is down, or the run
can't afford the call, the member is asked. There is no favourite route to fall back on.

**Route decision.** `decide` returns `Dispatch(route)` or `Clarify(options)`. Only a list with exactly one existing route
gives a `Dispatch`. An id that doesn't exist makes the whole answer unusable, also next to a valid one. The question is
put together by code from the routes' labels, so it can't promise anything. But
the model chose the options, so it ends with "If not, please put it another way."

**Route handler.** It gets the route's prompt, facts, tools and model settings. For a booking route, the facts are the
member's active bookings **of that kind**. So it can't see that the same day holds another booking, and that is the
point: no handler could have caught this. A tool name that isn't the route's own is answered with an error, as is a
missing or impossible argument; the third error ends the run. A reply cut off at its limit isn't passed on as an answer,
and when the desk has to apologise in its own words, it says what was already done.

**The one write.** `CentreDesk.cancel(member, kind, ref)` takes the member from the request and the kind from the tool.
The model only supplies the reference. An active booking becomes cancelled once, and the reply's `changes` come from
there, not from the model's text.

## Failure modes, and what handles each

| Failure | Demo step | What handles it |
|---|---|---|
| A message fits two routes | `guess`, then `ask` and `pick` | The router lists both, code asks |
| A route is asked for something it can't do | `readonly` | The handler has no such tool |
| The router is down, too expensive or unusable | `broke` | A question; no retry of a bad answer, no default route |
| A message fits no route | `report` | An empty list, and the question says what the desk can help with |
| A handler doesn't stop | `aHandlerThatGetsNowhereIsStoppedAndDoesNotHideWhatItDid` | The step cap, three tool errors at most, the reply limit |

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| Identity | The member's id is in the request body | A signed-in session | Anyone can claim to be Nadia |
| Conversation | The member sends the message again with a choice | The open question is kept, with an expiry | [personal-assistant](../../problem-breakdowns/personal-assistant) shows that version |
| Classifier | `qwen3.5:4b` | A small hosted model, or embeddings or a trained classifier where there are labelled messages | The control structure stays the same |
| Isolation between routes | Tool lists in one process | Services with credentials of their own | A bug in this process could reach every tool |
| Approval | A cancellation happens at once | A confirmation for writes that can't be undone | `human-in-the-loop` is the pattern for that |
| Runs and budget | In memory, the last 200 | A durable ledger | A restart forgets spend and traces |
| Bookings | A map in memory | A database | Nothing survives a restart |
| Labelled messages | 32, written by Claude | Sampled from real traffic, labelled by the teams | These say little about real members |

## What we measured

`qwen3.5:4b` on Ollama 0.40.22, Apple M1 Pro (32 GB), 2026-12-20. One run of everything, with nothing else on the
machine. Costs are the shadow price in `application.yaml`; local tokens are free.

### The Thursday message (`demo.sh`)

| Step | What happened | Model calls | Cost |
|---|---|---|---|
| `clear` | `CENTRE_INFO`; "The pool opens at 08:00 on Sunday." | 3 | $0.000099 |
| `guess` | Forced: `CLASS_BOOKINGS`, and **CL-207, the swim, was cancelled**. Nadia meant the studio | 3 | $0.000112 |
| `ask` | Both booking routes listed; a question, nothing changed | 1 | $0.000035 |
| `pick` | RM-118 cancelled, CL-207 still active | 2 | $0.000075 |
| `rule` | RM-118 cancelled, no router call | 2 | $0.000070 |
| `readonly` | "I am unable to cancel bookings for you."; nothing changed | 1 | $0.000051 |
| `payments` | The three payments behind the £60, after about 360 reasoning tokens (the gateway's estimate: Ollama doesn't report them apart) | 3 | $0.000271 |
| `broke` | The router call was refused before it was sent; a question | 0 | $0 |

A router call took 0.6 to 1.2 s in the demo, after a first one of 6.7 s that had to load the model. A handler call without
thinking took 0.6 to 2.5 s; the two `PAYMENTS` calls, with thinking on, 8.3 and 5.6 s.

### 20 held-out messages (`report`)

| | Forced to pick one route | The pattern |
|---|---|---|
| **12 with one right route:** went there | 11 | 11 |
| went elsewhere | 1 | 1 |
| asked about needlessly | 0 | 0 |
| **5 that fit several routes:** asked about | 0 | 5 |
| guessed into a route that can cancel | 5 | 0 |
| **3 that fit none:** asked about | 0 | 3 |
| guessed | 3 | 0 |
| Median router call | 373 ms | 389 ms |
| Cost of the 20 | $0.000141 | $0.000190 |

Listing cost no right routes on the 12 clear messages (two of which a rule decided), though a third more money. It kept
five messages out of a handler that could have cancelled something. The forced side's zeros are by construction; see
[how to read the report](#how-to-read-the-report). Twenty messages, one run: this shows how the pattern behaves, not how
often a router is right.

The question's last words were changed after this run. It printed "..., or something else?", for which there was no option.
Code writes the question, so no number here depends on it.

### Five wordings of the Thursday message (`liveTest`)

| | Count | In an earlier run the same day |
|---|---|---|
| The pattern asked, and offered the two booking routes | 5 of 5 | 5 of 5 |
| Forced, one Thursday booking was cancelled | 5 of 5 (always the swim) | 4 of 5 |
| After picking room hire, the studio was cancelled | 4 of 5 | 4 of 5 |

### What came out worse than hoped

- **A wrong route, with and without the pattern:** "Is there a fee if I cancel late?" went to `PAYMENTS` instead of
  `CENTRE_INFO`. The router was sure, so nobody was asked. `PAYMENTS` can't change anything, which is all that bounds it.
- **The right handler doesn't always act:** for "Thursday doesn't work for me any more, can you take it off?", the room
  handler cancelled nothing in both runs. In the last one it made up a rule ("Only bookings on a Monday, Tuesday, or
  Wednesday fit the cancellation criteria"). `changes` was empty, as it should be. Routing doesn't make a handler better.
- **An invented contact:** in `readonly`, the reply sent Nadia to "our booking team", which the prompt never mentions.

## Run it

```bash
brew install ollama                        # native on macOS: Docker there can't use the GPU
ollama serve                               # keep it running, in a terminal of its own
ollama pull qwen3.5:4b                     # in another one, as is the rest
agentic-patterns/routing/demo.sh           # builds the app, starts it on 127.0.0.1:8092, runs every step
agentic-patterns/routing/demo.sh down      # stops it
```

It needs `curl` and `jq`, but no Docker. `up` always builds and starts this folder's code, and refuses if something else
uses the port. To run the app by itself:
`AGENT_MODEL_PROVIDER=ollama ./gradlew :agentic-patterns:routing:bootRun`.

### Demo steps (`demo.sh`)

| Step | Shows |
|---|---|
| `up` | The four routes, and which tools write |
| `clear` | One route fits: handed over, with one tool offered |
| `guess` | Without the pattern: one booking is cancelled, and nobody asked which |
| `ask` | With it: a question with two options, and nothing has changed |
| `pick` | Nadia answers; no router call. Then, if `guess` ran, both Thursdays side by side |
| `rule` | "Please cancel RM-118.": decided by a rule, no router call |
| `readonly` | The information route is asked to cancel |
| `payments` | A route with other settings: thinking on |
| `broke` | The run can't afford the router, so the member is asked |
| `report` | 20 held-out messages, forced and with the pattern ([how to read it](#how-to-read-the-report)) |

### Endpoints

| Endpoint | |
|---|---|
| `POST /ask` | `{"member", "message", "choice"?, "forced"?, "budgetUsd"?}`. `budgetUsd` can only lower the cap |
| `GET /runs/{id}` | What a run used of its limits, and its trace |
| `GET /routes`, `GET /bookings?member=nadia` | The routes and their tools; a member's bookings |
| `POST /report?split=tuning\|heldout&forced=true\|false` | The routing report |
| `POST /demo/reset` | Puts the bookings back |

## Tests

`./gradlew :agentic-patterns:routing:build` runs the core and the hardening tests, all with a scripted model.

**Core, in lesson order:**

| Test | Shows |
|---|---|
| [`GatewayTest`](src/test/java/com/agenticsystemdesign/routing/gateway/GatewayTest.java) `.aCallIsSentOnlyWhenItsWorstCaseFitsTheRun` | Refused before it is sent: no step, no cost |
| `.aFailingModelIsRetriedAndEveryAttemptIsPaidFor` | Which failures are retried, and what each costs |
| `.aModelThatStaysDownIsAnOutageEvenWhenTheRunCannotAffordAnotherTry` | An outage isn't reported as a limit |
| [`RouterTest`](src/test/java/com/agenticsystemdesign/routing/RouterTest.java) `.aRuleClaimsOnlyAMessageItUnderstandsCompletely` | "Cancel RM-118", "Don't cancel RM-118" and "Cancel my room CL-207" |
| `.aMessageThatFitsOneRouteGetsThatRoutesPromptAndToolsOnly` | What each model is sent |
| [`FrontDeskTest`](src/test/java/com/agenticsystemdesign/routing/FrontDeskTest.java) `.anAmbiguousCancellationIsAskedAboutInsteadOfGuessed` | The lesson in one test, over HTTP |
| `RouterTest.anUnusableRouterAnswerBecomesAQuestionNotADefaultRoute` | Seven ways to get no usable answer |
| [`RouteHandlerTest`](src/test/java/com/agenticsystemdesign/routing/RouteHandlerTest.java) `.aReadOnlyRouteHasNoWayToCancelABooking` | A call that would work with a shared tool list |
| `.theOneWriteChecksForItselfWhatItCancels` | Tom's room, a wrong kind, half a reference, a second time |
| [`RoutingReportTest`](src/test/java/com/agenticsystemdesign/routing/RoutingReportTest.java) `.theReportTellsAGuessFromANeedlessQuestion` | The matrix and its counts |

**Hardening** (`src/hardeningTest`): the wire format and interrupts (`OllamaModelTest`), races on a run (`RunTest`),
edges of the budget (`GatewayEdgesTest`), what a handler tells the model and the member when something goes wrong
(`RouteHandlerRepairTest`), requests the API refuses and the report over HTTP (`DeskControllerTest`).

**Live** (`./gradlew :agentic-patterns:routing:liveTest`, needs Ollama): `RoutingLiveTest` sends five wordings of the
Thursday message three ways and reports counts. It only fails when a run breaks its limits.

## How to read the report

Every labelled message has one right route (12 of the 20 held-out ones), or several fit (5), or none does (3).

- **The forced router can't get those last 8 right, however good it is:** it has no way to ask. So don't compare the two
  routers by how many of 20 they got right; that mostly measures how many such messages we put in. Compare the 12 clear
  messages, which show what listing *costs*, and the guesses that went into a route that writes, which show what it
  *saves*.
- For the 3 messages that fit no route ("Write me a cover letter."), an ordinary router would often have an "other"
  route. This forced one hasn't, so its guesses there say little.
- A question counts as right when the router saw several routes or none. *Which* routes it offered isn't graded.
- If the router is down or its answer unusable, that is counted apart. The member is asked then too, but nobody noticed
  anything.

**How independent is the held-out set?** Not as much as the name suggests. No held-out message was sent to a model before
the router's prompt was final, and the prompt may not be changed after looking at that report. But Claude wrote the
prompt and the messages, in the same document, and three of the five ambiguous ones turn on "booking", a word the prompt
names as one that "doesn't say which". Two of the 20 are claimed by a rule, so the model sees 18.

The five wordings of the live test are no independent test either: one of the prompt's rules was written because two of
them went wrong.

## The skeleton, and how to copy it

`gateway`, `run` and `web/RunController` hold nothing about routing. Every pattern module starts from a copy:

- Copy the two packages, `RunController`, `build.gradle.kts`, the `agent` block of `application.yaml`, and the tests
  `GatewayTest`, `OllamaModelTest`, `GatewayEdgesTest` and `RunTest`. Then change the package name.
- `GatewayConfig` is the only class that reads the settings. A module may build more gateways by hand and pass them the
  same `Run`: they then share its budget.
- A `LimitException` means that nothing was sent. A `ModelException` means that something was, and its kind says what to
  do.
- There is no Claude adapter here. [evals](../../core-concepts/evals) has one with tools and structured output;
  `ModelAdapter` is all it has to implement.

## Known limits

- **Two bookings of one kind.** "Please cancel my class." fits one route and two classes, and the 4B model sometimes
  cancels one without asking. Routing can't solve that; a confirmation before the write can (`human-in-the-loop`).
- **The same pick sent twice is two requests.** After "Please cancel my class." has cancelled the swim, only yoga is left
  in the handler's prompt, and now exactly one booking fits. There is no idempotency key here.
- **Two requests in one message** ("when do you close, and cancel my yoga"): the desk asks which one first. Splitting them
  up is what `parallelization` and `planning` are about.
- **The reply's text can be wrong.** Trust `changes`.
- The desk doesn't charge the late cancellation fee that its own rules mention.
- The token estimate errs high for ordinary text and tools, but can be low for long hex ids.

## Built in more depth in

- [llm-fundamentals](../../core-concepts/llm-fundamentals): the gateway, tokens, structured output, thinking on and off.
- [support-agent](../../problem-breakdowns/support-agent): routing by difficulty, where "unsure" means the stronger model.
- [personal-assistant](../../problem-breakdowns/personal-assistant): routing to open tasks, with the question kept in the
  conversation.
- [context-engineering](../../core-concepts/context-engineering): code that picks tool definitions from the message.
- [evals](../../core-concepts/evals): labelled sets, held-out data, comparing two versions.

## Further reading

- Anthropic, [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents), on routing:
  classify, then hand over to a specialised follow-up; worth it when the categories are distinct and can be told apart.
- Anthropic, [Ticket routing](https://platform.claude.com/docs/en/about-claude/use-case-guides/ticket-routing): decide up
  front what happens to ambiguous messages and to messages with several requests.
- Larson et al. 2019, [An Evaluation Dataset for Intent Classification and Out-of-Scope
  Prediction](https://aclanthology.org/D19-1131/): classifiers that do well on known intents struggle to notice a message
  that fits none. That is why "fits nothing" is labelled and counted here.
- Ollama, [chat API](https://docs.ollama.com/api/chat) and [structured
  outputs](https://docs.ollama.com/capabilities/structured-outputs).
- The list of patterns this series follows comes from Antonio Gulli, *Agentic Design Patterns* (Springer).

Our own design choices, not taken from these sources: the router lists candidates and code decides; a rule has to account
for the whole message; an unusable answer becomes a question; and the question is written by code.
