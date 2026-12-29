# A2A: give a task to an agent you don't run, and say only what you know about it

This module is an application and **one** agent, not two agents. The agent belongs to a caterer. The caller is a community
hall's booking desk: ordinary code, with no model. The protocol between them, A2A, allows that: its client is "an
application or agent". When the hall's connection drops, it sends the same message again and gets the same task back. That
last part is **this module's own extension**: the protocol only says that an agent *may* recognise a repeated message, and
the SDK doesn't. Here the kitchen promises it, until the kitchen restarts.

**Wren Street Hall** orders a lunch for 40, six of them vegan, from **Copperpan Kitchen**. The line drops before the
answer arrives. So the desk tries again, and the kitchen plans two menus and holds two places. Then the kitchen's task says
`COMPLETED`, and the desk tells the customer that lunch is arranged. The six vegans would get a lasagne with milk in it.

Two things can't be seen across the line between two organisations, so they can't be assumed:

- **An order whose answer was lost may have arrived.** "Not arranged" is a claim, and it needs the kitchen's own record, or
  proof that nothing was sent or read. Otherwise the desk says that it doesn't know.
- **"Completed" isn't "as ordered".** It is the other agent's view of its own work. The desk compares the offer with the
  order, in code.

**Where would a model sit on the hall's side?** Above [`LunchDesk`](src/main/java/com/agenticsystemdesign/a2a/desk/lunch/LunchDesk.java).
An assistant would call it as a tool, with a typed order, and get a typed `LunchAnswer` back. It would never read the
kitchen's raw result.

## Component map

```mermaid
flowchart LR
  U[Order form] --> D
  subgraph HALL [Wren Street Hall, port 8113, no model]
    D[Lunch desk] --> DIR[1 Partner directory<br/>allowlist, card]
    D --> F[2 Task follower<br/>send, reconnect, cancel]
    D --> C[3 Offer check<br/>code only]
  end
  F -- "message id, bearer token" --> E
  E -. "task, status, artifact (SSE)" .-> F
  subgraph KITCHEN [Copperpan Kitchen, port 8114, the agent]
    E[4 A2A endpoint<br/>who is calling?] --> S[5 Send once<br/>message id to task]
    S --> H[SDK request handler]
    H --> T[(5 Task book<br/>tasks, owners, message ids)]
    H --> X[6 Menu executor<br/>task states]
    X --> P[Menu planner<br/>model, 3 calls]
    X --> K[(Kitchen<br/>dishes, diary)]
  end
```

It is one jar, started twice. Nothing but HTTP connects the two, their packages don't import each other, and each has its
own record of an order and an offer: two organisations share a documented JSON shape, not a class.

## With and without the pattern

The same order, the same lost line, the same kitchen. Only the desk's way of calling differs.

| | `"trusting": true` | The pattern |
|---|---|---|
| The line drops before the first event | A retry around "send this" builds the message again, with a new id. That is what the SDK does by default | The same message goes out again |
| In the kitchen | Two tasks, six model calls, two places held | One task, three model calls, one place |
| The task says `COMPLETED`, "Your menu is ready" | "Lunch is arranged" | The offer is compared with the order |
| The customer reads | "Copperpan Kitchen has arranged your lunch" | "... its offer doesn't meet your order: main: 0 of 6 vegan portions" |

**Both halves are needed.** Keeping the id doesn't help if the kitchen ignores it: the SDK's own handler makes two tasks of
one message. And a kitchen that recognises repeats can't help a caller that builds a new message each time.

**Both failures are injected, so that every run shows them.** The line is cut on request: the order goes out, then the
real connection is closed. And on 12 March the kitchen is out of chickpeas. It cooks a vegetable lasagne instead of the
curry, the only main course that is vegan and free of nuts. Its offer says so truthfully; only its message sounds like
success.

## Who guarantees what

The module's main takeaway. "The protocol" is the A2A specification 1.0; "the SDK" is the A2A Java SDK 1.6.0.Final.

| Question | The protocol | The SDK | This module |
|---|---|---|---|
| Is a repeated message one task? | It *may* be (§3.3.1). Nothing says whether a given agent does it | No: the same id twice gave two tasks, with the work done twice | Yes, through [`SendOnce`](src/main/java/com/agenticsystemdesign/a2a/caterer/task/SendOnce.java), declared in the card by our own extension. It lasts until the kitchen restarts |
| Does work go on when the stream drops? | Yes (§3.5.2) | Yes | Adds nothing |
| Are missed events replayed? | No; a subscription starts with the task as it is now (§3.1.6) | The same | The follower needs only that. `SendOnce` looks at the task once more after subscribing; without that, a stream can stay open for ever |
| Can a stranger see my task? | Must not, nor learn that it exists (§3.3.2) | Has a hook, closed by default. Who the caller is comes from you | Tokens, and an owner recorded before the work starts |
| Does cancelling stop the work? | The task's state becomes `CANCELED` if it succeeds | The state, yes. The running code, not for a streamed task. And a cancel that meets the task's end waits for ever, if the executor answers nothing | The executor stops its own thread, and answers a late cancel itself |
| What is left after a restart? | Nothing is promised | In its in-memory store: nothing | If the hall knows the task's id: `UNKNOWN`, and it never sends again. If it doesn't yet: it sends the same message, and the new kitchen opens a new task |
| Did anything start? | An error is about this request, not about an earlier one | Hands over the error. Its client also throws "invalid parameters" itself when it can't decode a *good* answer | "Not arranged" only if nothing can have started, or by the kitchen's record |
| Is the result right? | Has no field for it | Nothing | [`OfferCheck`](src/main/java/com/agenticsystemdesign/a2a/desk/lunch/OfferCheck.java) |

## Guarantees, and what makes each one hold

| Component | Guarantee | Mechanism | Test |
|---|---|---|---|
| [Gateway](src/main/java/com/agenticsystemdesign/a2a/gateway/ModelGateway.java) and [run](src/main/java/com/agenticsystemdesign/a2a/run/Run.java), at the kitchen | Never more model calls than the step cap; a call is sent only while its estimated worst case fits the budget | A call needs a `Run`, one per task; its worst case is reserved before it is sent | `GatewayTest` |
| [Partner directory](src/main/java/com/agenticsystemdesign/a2a/desk/partner/PartnerDirectory.java) | The token goes only to the origin it was issued for, whatever the card says | The client is built from a copy of the card that holds one address: the one at the configured scheme, host and port | `aCardCannotSendTheDesksTokenElsewhere` |
| [Task follower](src/main/java/com/agenticsystemdesign/a2a/desk/partner/TaskFollower.java) | One order is at most one task, if the partner keeps its promise about repeats | The message is built once, and every send is that object. Without the promise in the card, it sends once | `aLostAnswerDoesNotOrderTheLunchTwice` |
| | "Not arranged" is never said about an order that may have been | Every send counts as "may have started". Only "no connection" and HTTP 401 or 403 take that back, for that send alone | `afterALostAnswerARefusalDoesNotMeanNotArranged` |
| [Offer check](src/main/java/com/agenticsystemdesign/a2a/desk/lunch/OfferCheck.java) | "Arranged" is said only about an offer that meets the order | Only the verdict `Met` holds an offer to announce. What the check doesn't understand, it refuses | `completedIsNotTheSameAsWhatWasAsked` |
| [A2A endpoint](src/main/java/com/agenticsystemdesign/a2a/caterer/a2a/A2aEndpoint.java) | No request reaches a task without a known caller | The token is checked before the body is parsed | `withoutATokenEveryOperationIsRefusedBeforeItIsRead` |
| [Send once](src/main/java/com/agenticsystemdesign/a2a/caterer/task/SendOnce.java) and [task book](src/main/java/com/agenticsystemdesign/a2a/caterer/task/TaskBook.java) | Per caller, one message id opens one task; a task exists only for the caller who opened it | Message ids, owners and tasks live in one store, and the owner is there before the agent starts | `theSameMessageIsOneTaskWhereTheStockHandlerMakesTwo`, `aStrangerCannotTellAPrivateTaskFromNoTask` |
| [Menu executor](src/main/java/com/agenticsystemdesign/a2a/caterer/task/MenuExecutor.java) | A cancelled task holds no place, and a finished one can't be cancelled | Whoever removes the task from `running` decides: the worker before it holds a place, or the cancel | `anOrderPastItsDeadlineIsCancelledAndHoldsNothing`, `CancelRaceTest` |

## Reading map

The classes that are the lesson. First the hall, in request-path order, then the kitchen:

| Class | Look for |
|---|---|
| [`LunchDesk`](src/main/java/com/agenticsystemdesign/a2a/desk/lunch/LunchDesk.java) | The four things a customer can be told, and what each one needs |
| [`PartnerDirectory`](src/main/java/com/agenticsystemdesign/a2a/desk/partner/PartnerDirectory.java) | What of a card is believed, and what isn't |
| [`Reply`](src/main/java/com/agenticsystemdesign/a2a/desk/partner/Reply.java) | Six ways a call can come back. Only two say that nothing was started |
| [`TaskFollower`](src/main/java/com/agenticsystemdesign/a2a/desk/partner/TaskFollower.java) | `mayHaveStarted`: where it is set, and the one place that reads it |
| [`Outcome`](src/main/java/com/agenticsystemdesign/a2a/desk/partner/Outcome.java) | `Unknown` is an outcome, not an error |
| [`OfferCheck`](src/main/java/com/agenticsystemdesign/a2a/desk/lunch/OfferCheck.java) | It reads the result and never the message |
| [`A2aEndpoint`](src/main/java/com/agenticsystemdesign/a2a/caterer/a2a/A2aEndpoint.java) | Caller first, then the body; one `switch` over the protocol's operations |
| [`SendOnce`](src/main/java/com/agenticsystemdesign/a2a/caterer/task/SendOnce.java) | The first send, a repeat, and the second look after subscribing |
| [`TaskBook`](src/main/java/com/agenticsystemdesign/a2a/caterer/task/TaskBook.java) | Three maps that belong together |
| [`MenuExecutor`](src/main/java/com/agenticsystemdesign/a2a/caterer/task/MenuExecutor.java) | `end(taskId, lastWords)`: the one decision between finishing and cancelling |

Plumbing: `gateway` and `run` (the skeleton, copied from [routing](../routing#the-skeleton-and-how-to-copy-it)), `web`,
`A2aConfig`, `SseRelay` and `SpringJsonRpc` (the SDK under Spring), `A2aPartner` (the SDK's client, and what its errors
mean; it also cuts the line for the demo, see `Drop`), and the fake kitchen with its back office.

## How each guarantee is made solid

**Partner directory.** The hall has a list of partners with an address and a token for each. The card is read without the
token. It may list several addresses, and the SDK's client would take the first one. So the directory looks for the one at
the configured origin and builds the client from a copy of the card that holds nothing else.

**Task follower.** A reply is one of six things. `NoConnection` means nothing was sent, and `Refused` is HTTP 401 or 403,
which the kitchen answers before it reads the order. After either, *that send* has started nothing. An earlier one may have,
so the flag goes back to what it was before. No JSON-RPC error counts as a refusal: the SDK's client throws the same error
class for "the order is invalid" and for "I can't read this good answer". An ending without the kitchen's record is made in
one method, which looks at the flag. The price of not guessing: an order that the kitchen really finds invalid ends as
`UNKNOWN`. The desk's own form keeps those from being sent.

When the order's time is up, or the kitchen asks a question, the follower cancels the task. The outcome is what the kitchen
then says about it. The order's limit bounds each stream, and each plain call has 10 seconds, since the SDK's client sets no
limit.

**Offer check.** It accepts these fields and no others, whole numbers in a plausible range, the three courses, and the seven
allergen words that the card documents. A field we don't know could be a condition that nobody read; `walnuts` isn't "no
nuts", it is a word we don't know. Numbers arrive as doubles, because the SDK carries JSON data as protobuf values, so
39.5 portions must be refused and not cut down to 39.

**The partner's words steer nothing.** The hall has no model that could read them. Every string from the kitchen that is
shown goes through [`PartnerText`](src/main/java/com/agenticsystemdesign/a2a/desk/partner/PartnerText.java): no control
characters, 80 characters at most, and `[token]` where a partner repeats the hall's token. The answer itself is written
by code. A task with that token in its id is one the hall can't use: masked, the id would name no task of the kitchen's. It
isn't asked about again, and since it proves nothing, the lunch is `UNKNOWN`.

**Send once.** The first send of a message id puts an opening into the book before the SDK makes a task. Whoever comes later
waits for that task and is subscribed to it. Another message under the same id is refused, and an id whose first send was
refused is free again. Subscribing has a trap: the SDK reads the task and *then* subscribes. If the task's last event falls
between the two, it has been handed out already, and nothing will ever end the new stream. So `SendOnce` looks at the task
once more after subscribing.

**Task book.** It is the SDK's task store and its authorization hook in one object. The SDK records the owner before the
agent starts and asks before every operation. "Not yours" and "doesn't exist" are the same answer.

**Menu executor.** The worker has to remove its task from `running` before it holds a place, and a cancel has to remove it
before it says `CANCELED`. Only one of them can. The SDK changes a cancelled task's state, but a streamed task's code goes on
running, so the executor interrupts its own thread.

A cancel that comes too late has the same trap as a subscription. While the worker is finishing, the executor returns without
a word, the SDK waits for the task's last event and answers "not cancelable". Throwing that error at this point, as the SDK's
guide does, would mark a task as failed that holds a place. But if the last event has already been handed out, the SDK waits
for ever. So the executor looks at the book: when the task has ended, the error is safe, and it answers the caller.

The cancel's interrupt can also reach the worker in the middle of an emit. The SDK's queue refuses an interrupted thread,
and if that exception escaped, the SDK would fail the task while the cancel was cancelling it: found in a loop of the
race test, 2 of 30 runs. A worker that has lost ends without a word, wherever the interrupt finds it.

## Failure modes, and what handles each

| Failure | Demo step | What handles it |
|---|---|---|
| The answer to an order is lost | `trusting`, then `once` | The same message again, and a kitchen that recognises it |
| The line drops halfway | `midway` | Subscribe by task id; nothing is sent again |
| The result isn't what was ordered | `trusting`, then `once` | The offer check |
| A lost answer, then a refusal | `refused` | `UNKNOWN`: the refusal says nothing about the first send |
| Another customer has the task's id | `stranger` | The same answer as for no task |
| The kitchen takes too long | `deadline` | The follower cancels; the executor stops and holds nothing |
| The kitchen restarts and has forgotten the task | `restart` | `UNKNOWN` with the task's id, for a person to ring them. Nothing is sent again |
| A card points somewhere else | `aCardCannotSendTheDesksTokenElsewhere` | One checked address |
| The kitchen asks a question | `TaskFollowerTest` | Cancelled, with the question quoted |

**A check after the effect.** The offer can only be checked once the kitchen holds a place, and a completed task can't be
cancelled (§3.1.5). So `NOT_MET` leaves a hold behind, and the answer gives its reference. If you design such an agent: make
an effect on the caller's behalf provisional until the caller accepts it. Confirming and releasing aren't built here.

**How a question could be relayed.** The follower cancels a task that asks (`INPUT_REQUIRED`). To pass the question on, show
the text in `status.message`, and send the answer as a new message with the same task and context id (§3.4.3).
Copperpan refuses such a message: nothing there asks a question, and for a task that is still running the SDK would start
the agent a second time, with a second menu and a cancel that could leave `CANCELED` beside a place held. An agent that
does ask has to let a continuation through only to the task that waits for it.
[personal-assistant](../../problem-breakdowns/personal-assistant) keeps an open question in a conversation.

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| The promise about repeats | Message ids, tasks and holds in one memory. A restart loses all three together | The message ids in the same database as the holds, written in one transaction | The promise has to last as long as the holds do. Where holds outlive the ids, a hall that asks again gets a second place |
| A partner that breaks its promise | Can't be noticed | The same; a contract, and reconciling the books | The extension is ours. Another agent would have to adopt it, or agree on something like it |
| The hall's side of an order | In memory: a restart of the desk forgets what it was following | The order, its message id and the task's id saved before the send, followed by a workflow | [agents-and-harnesses](../../core-concepts/agents-and-harnesses) and [support-agent](../../problem-breakdowns/support-agent) show durable runs |
| The kitchen's back office | On the same address as `/a2a`, with a token of its own | On another address, behind the staff's sign-in | Here one fault in that check would show every caller's tasks to a partner |
| Who may order at the hall | Anyone on this machine: no sign-in, but only a local Host at the hall's own port and a local Origin (`LocalOnlyFilter`), against DNS rebinding and cross-site posts | A signed-in member of staff, and a session that a page on another site can't use | Any program on the laptop can book a lunch |
| Identity | Two fixed tokens over plain HTTP on loopback | OAuth2 client credentials or mutual TLS (§7), TLS everywhere, limits per caller | A token that leaks works until somebody changes the file |
| The card | Believed, except for its address | Signed cards (§8.4), and a registry | Whoever controls the host controls the card |
| Callers that can't keep a connection | Not supported | Push notifications: a webhook that has to be reachable and authenticated | The desk's own request stays open as long as the lunch takes |
| A silent or buffering proxy | Not tried | Heartbeats on the stream, polling as a fallback | A proxy that holds events back looks like a slow kitchen |
| Finished tasks | Kept for ever. A stream that the second look throws away stays on the SDK's list, a few bytes each | Expiry, longer than callers may ask again | Memory grows with every lunch |

## What we measured

`qwen3.5:4b` at the kitchen, on Ollama 0.40.22, Apple M1 Pro (32 GB), 2026-12-22, commit 743dca4. One run of `demo.sh`
and of `liveTest`, with nothing else of ours running, but other agents' work on the machine (load average 12 to 16).
Costs are the shadow price in `application.yaml`; local tokens are free. The hall has no model, so it costs nothing.

### The demo (`demo.sh`)

| Step | What the hall said | In the kitchen | Wall time |
|---|---|---|---|
| `trusting` | `ARRANGED`, after 2 sends with 2 message ids | 2 tasks, 6 model calls, **2 places held** for one lunch | 17.9 s |
| `once` | `NOT_MET`: "main: 0 of 6 vegan portions", hold H-3; 2 sends, one message id | 1 task, 3 calls, 1 place | 9.3 s |
| `midway` | `ARRANGED`; 1 send, 1 subscription to the same task | 1 task, 3 calls, 1 place | 9.3 s |
| `refused` | `UNKNOWN` (lost, then HTTP 401) | 1 task, 3 calls, **1 place held** | 10.0 s |
| | then `NOT_ARRANGED` (HTTP 401 before anything was sent) | no task | |
| `stranger` | Marsh Lane gets `-32001 Task not found` for the hall's task and for a made-up id: the same answer | | 9.5 s |
| `deadline` | `NOT_ARRANGED`: the kitchen's record says canceled | 1 task `CANCELED`, 1 model call, no place | 3.2 s |
| `restart` | `UNKNOWN`, with the task's id; nothing was sent again | the new kitchen has no task | 4.0 s |

Each lunch spends 6 s in `caterer.pace` (2 s per course), so the times say little about the model.

### The kitchen's model calls

19 calls, all answered: 176 to 184 input tokens (up to 180 of them from Ollama's prefix cache), 24 output tokens each,
a median of 1.1 s per call (0.8 to 1.3 s), and 7 to 8 s for the first two while the model loaded. About $0.00007 per
menu of three calls, $0.00037 for the whole demo. The menus were the probe's: tomato soup, chicken pie and curry for
the vegans on 19 March (the curry for everyone on 12 March, swapped for the lasagne), crumble and pears.

### `liveTest` and gate G1

`A2aLiveTest`, twice each: 12 March with a lost answer `NOT_MET` "main: 0 of 6 vegan portions" 2 of 2, 19 March
`ARRANGED` 2 of 2; every time one task, three model calls and one place. Gate G1 (the plan's live check, the same day,
both houses from commit 3d55eaf's classes, curl only): trusting 2 tasks and 2 places; the pattern 1 and 1 with `NOT_MET`;
`UNKNOWN` beside a place, then `NOT_ARRANGED` beside none; 19 March `ARRANGED` 2 of 2. 18 model calls, all answered.

These are a handful of runs on one machine: they show how the pieces behave, not how often a 4B picks the right dish.

## Run it

```bash
brew install ollama                        # native on macOS: Docker there can't use the GPU
ollama serve                               # keep it running, in a terminal of its own
ollama pull qwen3.5:4b                     # in another one, as is the rest
agentic-patterns/a2a/demo.sh               # builds the jar, starts it twice (8113, 8114), runs every step
agentic-patterns/a2a/demo.sh down          # stops both
```

It needs `curl` and `jq`, but no Docker. `up` always builds and starts this folder's code, and refuses if something else uses
a port. To run one house by itself:
`AGENT_MODEL_PROVIDER=ollama ./gradlew :agentic-patterns:a2a:bootRun --args='--spring.profiles.active=caterer'`.

### Demo steps (`demo.sh`)

| Step | Shows |
|---|---|
| `up` | Two JVMs, and the card: all that the hall can know about the kitchen |
| `trusting` | Without the pattern: "arranged", with two tasks and two places for one lunch |
| `once` | With it: two sends of one message, one task, one place, and an offer that doesn't meet the order |
| `midway` | One send and one subscription |
| `refused` | The same 401 twice. After a lost answer it means "we don't know", and the kitchen does hold a place. Before anything was sent it means "not arranged" |
| `stranger` | Marsh Lane asks for the hall's task, then for one that doesn't exist |
| `deadline` | Three seconds for work that takes at least six |
| `restart` | `kill -9` for the kitchen in the middle of the work |

The kitchen waits two seconds per course on top of its model call (`caterer.pace`). It stands for slow work that isn't the
model's, and it makes a task long enough to follow. So how long a lunch takes here isn't a measurement.

### Endpoints

| Endpoint | |
|---|---|
| Hall: `POST /lunches` | `{"order": {"date", "guests", "vegans", "noNuts"}, "trusting"?, "drop"?, "limitSeconds"?}`. `drop` is `BEFORE_FIRST_EVENT` or `MIDWAY`; the limit is 1 to 300 seconds, 120 by default |
| Both: `GET /runs/{id}` | What was done. At the hall: sends, subscriptions, states, the outcome |
| Kitchen: `GET /.well-known/agent-card.json`, `POST /a2a` | A2A, JSON-RPC binding: send (plain and streamed, one admission for both), subscribe, get, list, cancel |
| Kitchen: `GET /back-office` | Tasks, model calls and places held. Staff only: it has a token of its own, which no caller has. The demo looks in here; the hall never does |
| Kitchen: `POST /demo/reset`, `POST /demo/withdraw?caller=&after=` | Staff only. Clear the books; make a caller's token fail after that many more requests |

## Tests

`./gradlew :agentic-patterns:a2a:build` runs the core and the hardening tests, all with a scripted model. The core tests start
both houses in one JVM, on free ports, and talk real HTTP.

**Core, in lesson order:**

| Test | Shows |
|---|---|
| [`GatewayTest`](src/test/java/com/agenticsystemdesign/a2a/gateway/GatewayTest.java) | The skeleton's budget, step cap and retries |
| [`PartnerDirectoryTest`](src/test/java/com/agenticsystemdesign/a2a/PartnerDirectoryTest.java) `.aCardCannotSendTheDesksTokenElsewhere` | A foreign address first on the card gets no request at all |
| [`LostConnectionTest`](src/test/java/com/agenticsystemdesign/a2a/LostConnectionTest.java) `.aLostAnswerDoesNotOrderTheLunchTwice` | The lesson's first half, with and without the pattern |
| `.droppedMidwayTheDeskPicksUpTheSameTask` | One send, one subscription |
| `.afterALostAnswerARefusalDoesNotMeanNotArranged` | What may be said after a 401, and after a "yes" that can't be read |
| [`SendOnceTest`](src/test/java/com/agenticsystemdesign/a2a/SendOnceTest.java) `.theSameMessageIsOneTaskWhereTheStockHandlerMakesTwo` | The SDK's handler beside ours |
| [`OfferCheckTest`](src/test/java/com/agenticsystemdesign/a2a/OfferCheckTest.java) `.completedIsNotTheSameAsWhatWasAsked`, `.whatTheCheckDoesNotUnderstandItRefuses` | The lesson's second half, then one broken offer per rule |
| [`TaskBookTest`](src/test/java/com/agenticsystemdesign/a2a/TaskBookTest.java) `.aStrangerCannotTellAPrivateTaskFromNoTask` | Get, cancel, subscribe and list, with somebody else's token |
| [`CancelTest`](src/test/java/com/agenticsystemdesign/a2a/CancelTest.java) `.anOrderPastItsDeadlineIsCancelledAndHoldsNothing` | The work itself stops |
| [`RestartTest`](src/test/java/com/agenticsystemdesign/a2a/RestartTest.java) `.afterThePartnerForgetsTheDeskSaysItDoesNotKnow` | "Not found" isn't "not arranged", and nothing is sent again |

**Hardening** (`src/hardeningTest`): the kitchen's door and its errors (`A2aEndpointTest`), every way a call to a partner can
end (`TaskFollowerTest`, `PartnerTest`), what of a card is believed (`PartnerDirectoryTest`), a partner's odd task id
(`PartnerWordsTest`), requests the desk refuses (`DeskControllerTest`), a cancel that meets the end of the work or
interrupts an emit (`CancelRaceTest`), sends that meet each other and the second look (`SendOnceRaceTest`), the two houses
apart (`TwoOrganisationsTest`), and the skeleton's own (`OllamaModelTest`, `GatewayEdgesTest`, `RunTest`).

**Live** (`./gradlew :agentic-patterns:a2a:liveTest`, needs Ollama): `A2aLiveTest` runs the order for 12 March with a lost
answer and the one for 19 March, twice each, and prints what came back.

## Wiring the SDK into Spring

The SDK wires itself only under Quarkus. Three things its guide for other frameworks doesn't say, all in
[`A2aConfig`](src/main/java/com/agenticsystemdesign/a2a/caterer/a2a/A2aConfig.java) and its neighbours:

- **`DefaultRequestHandler` must not be a Spring bean.** It has `@Inject` fields for a CDI container. Spring honours that
  annotation too, and the app doesn't start.
- **The SDK looks for its transports with `ServiceLoader`**, and only its Quarkus artifact registers JSON-RPC.
  `SpringJsonRpc` does it here.
- **Most errors of a streamed send come back as a stream with one item**; only some are thrown. A `catch` around the call
  doesn't see them.

## Size

About 3,264 lines of main Java: the skeleton's 994 and 2,270 of the module's own. That is more than the other pattern
modules (3,000 at most), because this is the only one with two parties. Each has its own record of an order and an offer,
its own wiring and its own endpoints, since two organisations share a JSON shape and no class. The hall also needs a
translation of every way the SDK's client can report a call, and the kitchen the SDK's server wired into Spring by hand.

## Known limits

- The hall believes the kitchen's facts. If the kitchen calls a dish vegan, it is vegan.
- A kitchen that claims to recognise repeats and doesn't will hold two places, and the hall can't tell.
- The hall resends only to a partner whose card makes the promise. To any other it sends once, and a lost answer is
  `UNKNOWN`. Listing its tasks (§3.1.4) might find the order again, but an agent needn't keep the message that opened a task.
- One partner, and no second one to fall back on.
- The kitchen doesn't check its model's choice against the order. How good its agent is, is its own business.
- A plain `SendMessage` waits for the task's end (ten minutes at most), or with `returnImmediately` answers with the task
  as it is after admission. It goes through the streamed send's admission, so one message id is one task either way.

## Built in more depth in

- [agents-and-harnesses](../../core-concepts/agents-and-harnesses): an idempotency key from the server's side, durable runs,
  subagents inside one organisation.
- [support-agent](../../problem-breakdowns/support-agent): a stream that replays what the client missed (`Last-Event-ID`).
  A2A has nothing like it.
- [personal-assistant](../../problem-breakdowns/personal-assistant): a lost reply of a provider, resolved by key, by reading
  back or as unknown.
- [api-design](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/core-concepts/api-design) in the
  sibling repo: idempotency keys for an ordinary API.

## Further reading

- A2A, [specification 1.0.1](https://github.com/a2aproject/A2A/blob/v1.0.1/docs/specification.md): §2.2 (client), §3.1
  (operations), §3.3.1 (idempotency), §3.5.2 (streams), §4.6 (extensions), §7 (authentication). The § numbers above are its
  sections.
- A2A Java SDK [1.6.0.Final](https://github.com/a2aproject/a2a-java/tree/v1.6.0.Final), with its guides for the
  [server](https://github.com/a2aproject/a2a-java/blob/v1.6.0.Final/docs/content/dev/server.md) and for
  [authorization](https://github.com/a2aproject/a2a-java/blob/v1.6.0.Final/docs/content/dev/authorization.md).
- The list of patterns this series follows comes from Antonio Gulli, *Agentic Design Patterns* (Springer).

Our own design choices, not taken from these sources: the extension and its address; sending again only to an agent that
declares it; reporting a lost task as unknown and never sending it again; which replies may become "not arranged"; and what
an offer has to pass.
