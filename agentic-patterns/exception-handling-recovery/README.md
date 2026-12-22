# Exception handling and recovery: write the undo down before you act

Hartwell Days Out plans outings. Every one needs a hall, a coach and a lunch, from three different companies, and it is no
use without all three. The hall is booked. The coach firm books too, but its answer gets lost. Then no kitchen can take
the group, so the outing is off, and what was booked has to go.

An agent that tidies up carefully cancels the bookings it knows of, and its reply never mentions the coach (20 of 20
replies in the plan's probe). One
coach still is: the one whose answer never came. The model didn't lie. Nobody had written down that there might be a
coach.

**Recovery** here means that an undo is on record *before* the thing it undoes is asked for, and that every way a plan
can end runs the same list of undos. The customer then reads that list, written out by code.

**Is this an agent?** Strictly, it is a workflow with a model step. The model reads what a request needs ("two are
coeliac" means gluten-free), once per need, before that need's first booking. Code picks the supplier, decides what happens
after a failure, undoes and reports. It belongs among the agentic patterns because it acts in other people's systems on
the strength of a sentence somebody typed. `request(need, supplier)` doesn't care who picked the supplier, so the recovery
would be the same for an agent that does more by itself.

## Component map

```mermaid
flowchart TD
  C[Customer's request] --> W{2 Plan workflow<br/>hall, coach, lunch}
  W -->|what does the request<br/>need from the lunch?| O[1 Organiser<br/>model ticks needs on a list]
  O -->|needs| K[(Catalogue<br/>code: who meets them?)]
  K -->|suppliers, in order| W
  W -->|first: register the undo| L[(3 Undo ledger<br/>one entry per request)]
  W -->|then: book under the entry's key| P[4 Recovery policy<br/>how often, how long]
  P --> S[(5 Suppliers<br/>one fate per key)]
  S -->|yes, no, or no answer| L
  W -->|any ending: undo what isn't kept,<br/>last first| P
  L --> R[6 Closing report<br/>written from the ledger]
  O --> G[0 Model gateway<br/>budget, step cap, trace]
  T[(Temporal<br/>history)] --- W
```

- **Organiser:** asks the model what a request needs from the hall, the coach or the lunch, as ticks on a short list.
- **Catalogue:** who meets those needs is a comparison in code, and so is who comes next after a no.
- **Plan workflow:** books one need after the other, and owns every way a plan can end.
- **Undo ledger:** one entry per request to a supplier, written before the request is sent.
- **Recovery policy:** how often each kind of failure is tried again, and what happens then.
- **Suppliers:** other companies. They keep one fate per key.
- **Closing report:** what the customer reads, put together from the ledger.
- **Model gateway:** every model call is checked against a budget and a step cap before it is sent.

## With and without the pattern

The same request, suppliers, accident, model and prompts. [`NaiveOrganiser`](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/naive/NaiveOrganiser.java)
is an honest first version: it notes every error, cancels what it booked, and asks the model to say only what is true.

| | Without | With |
|---|---|---|
| The key of a request | Made up per call and forgotten, as most clients do | The ledger entry's |
| No answer | Noted as "didn't answer"; the next supplier | The same key again, four tries; then the next supplier, and the entry is undone at the end |
| Where the bookings are kept | A list in memory | The ledger, in Temporal's history |
| Cleaning up | The bookings it knows of | Every entry that isn't kept, answered or not |
| The reply | Written by the model from the notes | Written by code from the ledger |
| **The lunch fails for good** | One coach still booked, and the reply doesn't mention it (20 of 20 in the probe) | Nothing booked, and a line per supplier |
| **The process is killed after the coach was booked** | Hall and coach booked for nobody, and no reply | After the restart the plan goes on, and reports |

Giving the model a `cancel` tool wouldn't help the first side. It has no reference for the lost coach, and no key to ask
about.

## The suppliers' promise, which many real APIs don't make

"The undo works before the thing it undoes" rests on a promise from the other side: **a key that is cancelled before it was
booked stays cancelled, and a late request under that key is refused.** Our [`SupplierBook`](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/supplier/SupplierBook.java)
makes it. Read your supplier's documentation before you assume it. With less, do this:

- **It takes a key on booking, but cancelling an unknown key leaves no mark:** ask again under the same key until it answers,
  then cancel what it names. A late copy then meets a key that is used up. This holds only while the supplier remembers the
  key.
- **It takes no key, or has forgotten it:** a late request can still book. You need a known bound on how late it can be, wait
  that long, then read back and cancel. Without such a bound, a person has to look.

## Every moment, and what is declared for it

`key` is `<planId>-<n>`, where n is the entry's place in the ledger.

| Moment | On record | What happens | The entry ends as |
|---|---|---|---|
| Crash before the call | Nothing yet, or the entry and the scheduled call | The next worker replays the same code, gets the same key, and calls | As if nothing had happened |
| The supplier is busy, its answer is lost, or the worker died after the supplier committed | `REQUESTED` | Again under the same key: the supplier gives its first answer once more. Four tries | `BOOKED` or `REFUSED` |
| Still no answer | `REQUESTED` | The next supplier that meets the needs. The entry is undone at the end, also when the plan succeeds | `CANCELLED` or `NOTHING_THERE` |
| Called off while a booking is on its way | `REQUESTED` | The undo may overtake the booking. It marks the key, and the booking is refused when it lands | `NOTHING_THERE`, or `CANCELLED` if the booking was first |
| Called off when everything is booked, while a silent supplier's entry is being undone | Three `BOOKED`, one `REQUESTED` | The workflow looks again after that undo, and undoes the rest too | `CANCELLED` each |
| Crash during an undo, or its answer is lost | As it was | The same key again. Cancelling twice gives the first answer. Undos already done are in the history | `CANCELLED` or `NOTHING_THERE` |
| The supplier won't cancel | `BOOKED` | No retry: it has answered. The other undos go on | `NEEDS_A_PERSON`, with its words |
| No answer to an undo in six tries | As it was | The other undos go on | `NEEDS_A_PERSON`, "may still be booked" |
| The model is down or out of budget, or everybody who would do said no | Whatever was booked | The same undo. It needs no model | `CANCELLED` each |
| Temporal is down | The history, on its disk | Nothing moves until it is back | – |

**What stays open:**

- `temporal workflow terminate`, a reset or an execution timeout ends a plan without any undo. The app sets no execution
  timeout and has no endpoint that terminates.
- A bug in the workflow's own code blocks the plan until a fixed worker is deployed. Its bookings stay on record, and nobody
  is told unless somebody watches for that.
- The undo is as good as the supplier's contract (see above).
- A report lives as long as its closed workflow: 24 hours on the dev server. A booking that needs a person lives longer.
  Production writes the report to a table, and a ticket per such entry, before the workflow closes.
- An undo isn't time travel. A real cancellation can cost a fee, and others saw the hall as taken in between.

## Guarantees, and what makes each one hold

| Component | Guarantee | Mechanism | Test |
|---|---|---|---|
| [Undo ledger](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/booking/UndoLedger.java) | No request without an undo on record; no entry without a result | `book` takes an `Entry`, and the workflow gets entries only from `register`, which writes first. What is left to undo is worked out from the entries' states | `theSameLostAnswerLeavesACoachBehindWithoutThePatternAndNothingWithIt` |
| The same | At most one booking per need is kept | `register` refuses a need that is booked; an unanswered entry beside it is undone | `noAnswerIsAskedAgainUnderTheSameKeyAndNeverLeavesTwoCoaches` |
| [Plan workflow](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/plan/PlanWorkflowImpl.java) | Every ending runs the same undo; a crash costs only time | One way out of `organise`, in a scope that a cancellation doesn't reach; the ledger is workflow state | `twoCrashesLaterEverythingIsUndoneOnceAndPaidForOnce` |
| [Suppliers](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/supplier/SupplierBook.java) | One fate per key, also when it is cancelled before it was booked | The first fate is written down under a lock before it is answered | `aRequestThatArrivesAfterThePlanWasCalledOffBooksNothing` |
| [Recovery policy](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/plan/RecoveryPolicy.java) | Each kind of failure has one treatment, and an end | Temporal's retry options; a no is an answer and never an exception | `anUndoThatCannotBeDoneIsNamedAndTheOthersGoOn` |
| [Closing report](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/plan/ClosingReport.java) | It says what was recorded, for every entry | A pure function of the ledger and the ending; no model writes any of it | `whateverFailsTheReportMatchesWhatTheSuppliersHold` |
| [Organiser](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/organiser/Organiser.java) | The model can only tick needs on our list, and nothing that fails can sway it | A schema with one fixed item per need; no supplier and no failure in the prompt | `theModelReadsTheRequestAndIsNotNeededToCleanUp` |
| [Spend](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/plan/Spend.java) and [gateway](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/gateway/ModelGateway.java) | No model call past a plan's budget, also across a crash | A slice is taken from workflow state before the question is asked; a lost question keeps its slice | The same, and `GatewayTest` |

**What no structure prevents:** the model can miss a need, so that a lunch is booked that somebody can't eat. It can tick one
that nobody asked for, so that a supplier who would do is passed over. And a need that isn't on our list (sesame, a guide
dog) isn't looked for. So the report says what we took from the request, quotes the customer's own words only where code
found them there, and names everything we can look for. A person who confirms all that *before* the first booking is the
`human-in-the-loop` pattern.

## Reading map

The classes that are the lesson, in request-path order:

| Class | Look for |
|---|---|
| [`PlanWorkflowImpl`](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/plan/PlanWorkflowImpl.java) | The one way out of `organise`; `register` before `book`; the second look at the cancel request |
| [`Organiser`](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/organiser/Organiser.java) | What the model is asked, and what it isn't told |
| [`UndoLedger`](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/booking/UndoLedger.java) | `toUndo`: worked out from states, with no second list |
| [`RecoveryPolicy`](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/plan/RecoveryPolicy.java) | The table: what is done about each kind of failure, forwards and backwards |
| [`SupplierBook`](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/supplier/SupplierBook.java) | One fate per key, and the mark for a key nobody has seen |
| [`Spend`](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/plan/Spend.java) | A budget that outlives the process |
| [`ClosingReport`](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/plan/ClosingReport.java) | One sentence per state |
| [`NaiveOrganiser`](src/main/java/com/agenticsystemdesign/exceptionhandlingrecovery/naive/NaiveOrganiser.java) | What a careful agent without the pattern can't know |

Plumbing: `gateway` and `run` (copied from [routing](../routing)), `temporal` (client and worker), `web` (endpoints),
`Catalogue` (the fixtures), `Faults` (the accidents a demo step orders), and the records in `booking`, `plan` and
`organiser`.

## How each guarantee is made solid

**Undo ledger.** `register` appends an entry and returns it, and `PlanActivities.book` accepts nothing but an entry. Both
happen in one workflow task, so Temporal has either both on record or neither. The key is the entry's place in the
ledger. A replay after a crash walks the same code and arrives at the same key; a random key made in the call wouldn't
survive that. A supplier that stays silent leaves its entry `REQUESTED`, and `toUndo` returns everything in that state,
whatever became of the plan.

**Plan workflow.** Everything that books stands in one `try`. After it, there is one line that undoes, in a detached
cancellation scope, because a cancelled workflow can't call anything in its own. The bookings are kept only for a plan that
has everything and wasn't called off. The workflow looks for a call-off twice, since undoing a silent supplier's entry can take
a minute and a half, and the customer may change their mind in that time. Temporal's own `Saga` class isn't used: it runs the undos and forgets how
each one went.

**Recovery policy.** "Busy", "timed out" and "the worker died" are one class. With a key that the supplier honours, asking
again is safe in all three cases, and so is undoing. Many lists of error classes have four: transient, permanent, unknown outcome, and the model's own
fault. Here the first and the third merge, because nothing would be done differently.

**Suppliers.** The fate of a key is written to a file under a lock, then answered. They are other companies, so they must
survive our crash, and after `kill -9` the operating system still has the file.

**Spend.** A `Run` lives in memory and a plan outlives a process. So each question takes a slice of the plan's budget
before it is asked, and gives back what it didn't use. If the worker dies meanwhile, the slice stays taken, and the
question's trace is lost. The plan is then charged its whole slice, never less, even if that call cost more.

**Failures in the history.** Temporal stores an exception with its whole chain of causes. The activities therefore throw a
failure with a message and a kind only, so that nothing from deeper down, such as a URL, ends up there.

**The model's part.** Earlier versions let the model choose or judge suppliers. Each was swayed by what it read: by the
kitchen that had just said no, by the first offer on the list. So it now sees neither. Each item on the list is described by
who needs it ("for people who use a wheelchair"), since that is how requests are written.

## Failure modes, and what handles each

| Failure | Demo step | What handles it |
|---|---|---|
| An answer is lost, then the job fails for good | `without`, `with` | The entry that was registered before the call |
| A supplier is down, another says no, and the day can still be saved | `swap` | The next supplier that meets the needs; the silent one is undone |
| The process dies between two bookings | `crash-without`, `crash` | Temporal's history, and keys that a replay arrives at again |
| Called off while a booking is on its way | `calloff` | One fate per key |
| An undo can't be done | `stuck` | Named in the report, with its reference; the others go on |
| The model is down or the budget is gone | – (`OrganiserTest`) | The same undo, which needs no model |

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| Suppliers | Seven fakes in the app, one file | Other companies' APIs | Not all of them keep a cancelled key cancelled |
| Workflow engine | Temporal's dev server, one SQLite file | A Temporal cluster | One machine, and 24 hours of closed plans |
| Workers | One, inside the app | Several, apart from the API | A worker that dies here takes the API with it |
| Noticing a dead worker | 10 s for a supplier call, 2 min for a model call | The same, or heartbeats on long calls | A plan stands still that long |
| Undo retries | Six, over a minute and a half at most | Hours, then an alert | Seconds, so that it fits a demo |
| A booking that needs a person | A line in the report | A ticket, written before the workflow closes | Here somebody has to read it within 24 hours |
| Admission | Posting a plan twice makes two plans | A submission key | [agents-and-harnesses](../../core-concepts/agents-and-harnesses) builds it |
| What we can look for | Nine needs | A list kept by the people who know the suppliers | Whatever isn't on it is only named as a gap |
| Identity | None | A signed-in session | Anybody can call off anybody's plan |
| Budget | Shadow price, per plan | A durable ledger per tenant | – |

## What we measured

`qwen3.5:4b` on Ollama 0.40.22, Apple M1 Pro (32 GB), 2026-12-20, commit `918b0af`. Thinking off, temperature 0. Costs
are the shadow price in `application.yaml`; local tokens are free. One run of the demo and one of `liveTest`, with
nothing else on the machine.

### The demo (`demo.sh`)

| Step | What we said | What was true | Model |
|---|---|---|---|
| `without` | "we could not secure a venue or coach ... St Anne's Hall and Vale Travel have both been cancelled" | **Harbour Coaches still booked, B-0002** | 4 calls, $0.000221 |
| `with` | Nothing is booked, a line per supplier | Nothing booked; Harbour asked twice under one key | 3 calls, $0.000153 |
| `swap` | Booked: St Anne's, Vale, Green Table; Harbour "didn't answer", and is cancelled | Those three, nothing else; Harbour asked 4 times | 3 calls, $0.000167 |
| `crash-without` | Nothing: the caller's connection broke | Hall and coach booked for nobody | – |
| `crash` | Nothing is booked, after a restart nobody touched | Nothing booked | 3 calls, $0.000153 |
| `calloff` | Called off; Harbour "didn't answer" | Nothing booked; Harbour's late request arrived 7 s later and was refused | 2 calls, $0.000091 |
| `stuck` | The day is off, 1 booking needs a person: Harbour, B-0002 | Harbour B-0002 booked, nothing else | 3 calls, $0.000167 |

The model ticked the same needs in every plan: step-free access, a wheelchair lift, gluten-free food. The three questions took
about 1.4, 1.9 and 3.3 s (hall, coach, lunch). The naive reply misses the coach as it did in the probe (20 of 20 there).

### Seven wordings on both dates (`liveTest`)

14 plans: 5 wordings with coeliacs and someone who can't manage stairs, 2 without any need, each on 13 and 20 March.

| | Count |
|---|---|
| Ended as a person would want (13 March: off with coeliacs, booked without; 20 March: booked) | **14 of 14** |
| An unsuitable supplier booked (the bakehouse or the Boathouse for coeliacs) | 0 |
| Called off although somebody would have done | 0 |
| Gluten-free ticked for the 10 coeliac plans; step-free access too | 10 of 10; 10 of 10 |
| A wheelchair lift ticked for them (not scored: a walking frame needs none) | 7 of 10 |
| Anything ticked for the 4 plans without a need | 0 of 4 |

### Races and crashes (no model: a fake one that answers at once or after up to 2 s)

Run against the real app jar and Temporal's dev server, 2026-12-20, with `kill -9`:

| Run | Plans | Wrong reports | Left open | Charged too little | Booked or cancelled twice |
|---|---|---|---|---|---|
| Two `kill -9` each, plans at random points (twice; the second aimed at the undo) | 160 | 0 | 0 | 0 | 0 |
| Called off at random moments | 120 | 0 | 0 | – | – |
| Called off during the last undo of a plan that had everything (179 of 200 landed there; 21 had closed and got 409) | 200 | 0 | 0 | – | – |

Where the plans stood at each kill (240 looks, one per open plan per kill): 85 booking, 49 waiting for the model, 62 undoing
or moving on to the next supplier (25 of them right after a supplier had cancelled, before its answer came), 44 closed.

## Run it

```bash
brew install ollama                        # native on macOS: Docker there can't use the GPU
ollama serve                               # keep it running, in a terminal of its own
ollama pull qwen3.5:4b                     # in another one, as is the rest
agentic-patterns/exception-handling-recovery/demo.sh        # Temporal, the app on 127.0.0.1:8099, every step
agentic-patterns/exception-handling-recovery/demo.sh down   # stops both and deletes the plans' history
```

It needs Docker, `curl` and `jq`. `up` always builds and starts this folder's code, and refuses if something else uses the
port. Temporal's web UI is on <http://127.0.0.1:28237>. To run the app by itself:
`AGENT_MODEL_PROVIDER=ollama ./gradlew :agentic-patterns:exception-handling-recovery:bootRun`.

### Demo steps (`demo.sh`)

| Step | Shows |
|---|---|
| `up` | No bookings yet. On 13 March both gluten-free kitchens say no |
| `without` | The model's reply, and the coach that still stands |
| `with` | Harbour asked twice under one key, the lunch that can't be had, the undo, the report. Nothing stands |
| `swap` | 20 March: Harbour silent and the Mill closed, and the day still happens |
| `crash-without` | `kill -9` right after the coach was booked: no reply, two bookings for nobody |
| `crash` | The same with a plan: it goes on after the restart |
| `calloff` | The undo overtakes the booking, which is refused when it arrives |
| `stuck` | The coach firm won't cancel; the hall is cancelled all the same |

### Endpoints

| Endpoint | |
|---|---|
| `POST /plans` | `{"day", "people", "wishes"}`; returns an id. A 503 names the id too, because the plan may have started |
| `GET /plans/{id}` | The entries, and once it has ended, the report; also what its model calls cost, with their trace |
| `DELETE /plans/{id}` | Calls it off. What came of that is in the report |
| `POST /naive` | The agent without the pattern; answers when it is done |
| `GET /suppliers` | What is really booked, and every key's fate |
| `POST /demo/faults` | `{"supplier", "operation", "kind", "times", "seconds"}`: orders an accident |
| `POST /demo/reset` | Clears the suppliers and the faults. JSON content type only, so that a form on another page can't |
| `GET /runs/{id}` | A naive run's limits and trace |

## Tests

`./gradlew :agentic-patterns:exception-handling-recovery:build` runs the core and the hardening tests, all with a scripted
model. `CrashTest` needs Docker.

**Core, in lesson order:**

| Test | Shows |
|---|---|
| [`GatewayTest`](src/test/java/com/agenticsystemdesign/exceptionhandlingrecovery/gateway/GatewayTest.java) | The skeleton: what is sent, retried and paid for |
| [`RecoveryTest`](src/test/java/com/agenticsystemdesign/exceptionhandlingrecovery/RecoveryTest.java) `.theSameLostAnswerLeavesACoachBehindWithoutThePatternAndNothingWithIt` | The lesson in one test |
| `.noAnswerIsAskedAgainUnderTheSameKeyAndNeverLeavesTwoCoaches` | One lost answer, then a supplier that is silent for good |
| `.aRequestThatArrivesAfterThePlanWasCalledOffBooksNothing` | The undo that overtakes, and the last moment for calling a plan off |
| `.anUndoThatCannotBeDoneIsNamedAndTheOthersGoOn` | A supplier that won't cancel, and one that doesn't answer |
| [`OrganiserTest`](src/test/java/com/agenticsystemdesign/exceptionhandlingrecovery/OrganiserTest.java) `.theModelReadsTheRequestAndIsNotNeededToCleanUp` | What the model is asked, what the report repeats of it, and five ways to lose it |
| [`CrashTest`](src/test/java/com/agenticsystemdesign/exceptionhandlingrecovery/CrashTest.java) `.twoCrashesLaterEverythingIsUndoneOnceAndPaidForOnce` | Two dead workers on a real Temporal server |
| [`RandomFailuresTest`](src/test/java/com/agenticsystemdesign/exceptionhandlingrecovery/RandomFailuresTest.java) `.whateverFailsTheReportMatchesWhatTheSuppliersHold` | 300 plans with random needs and accidents |

**Hardening** (`src/hardeningTest`): the skeleton's `OllamaModelTest`, `GatewayEdgesTest` and `RunTest`; the suppliers' file
across a restart and with a torn last line (`SupplierBookTest`); requests the API refuses, and a call-off over HTTP
(`PlanControllerTest`).

**Live** (`./gradlew :agentic-patterns:exception-handling-recovery:liveTest`, needs Ollama): `RecoveryLiveTest` plans seven
wordings on both dates and counts how many end as a person would want. It fails only if a report and the suppliers
disagree.

**A worker that dies without a word:** `CrashTest` stops the worker with `shutdownNow`. The interrupted call's failure
never reaches Temporal, so the next try waits until the call's 10 seconds have run out, as after a real `kill -9`: with
those 10 seconds raised to five minutes, `CrashTest` fails. The demo's `crash` step shows the same with a real `kill -9`.

**About Temporal's in-memory test server:** it never hands a dead worker's tasks to a new one, so `CrashTest` uses the real
server. It can also hang a plan whose booking is answered at the very moment it is called off, which the real one doesn't;
so `RecoveryTest` lets its late booking go only after the plan has closed.

## Known limits

- **The model's answer can run on.** For "Half of us wear hearing aids, so we need a hall with a loop." the 4B used up its
  300 tokens in a probe. That counts as no answer, so the plan is undone, and the report says that our assistant couldn't work
  out what is needed.
- **It can tick too much.** In the same probe "The twins are three and can't sit in a normal seat yet" also got step-free
  access.
- **The undo runs one entry at a time,** so a silent supplier holds up the others for a minute and a half at most. The order
  is easier to follow on screen.
- **"The best supplier" is the first one in our list.** Every supplier that meets the needs would do.
- **All three or nothing.** "Keep the hall, I'll bring sandwiches" is a decision for a person (`human-in-the-loop`).
- **No circuit breaker.** One plan asks each supplier about one booking; a breaker belongs to many callers and one ailing
  provider. The sibling repo's [webhooks](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/system-designs/webhooks)
  has one.

## Built in more depth in

- [agents-and-harnesses](../../core-concepts/agents-and-harnesses): activity retries, dead workers, publishing once.
- [personal-assistant](../../problem-breakdowns/personal-assistant): an action whose outcome nobody knows, for providers
  without keys: read it back, or ask the user.
- [support-agent](../../problem-breakdowns/support-agent): a refund that is safe to repeat.
- [llm-fundamentals](../../core-concepts/llm-fundamentals): the gateway, its retries and its budget.
- engineering-with-spring-boot, [multi-step-processes](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/multi-step-processes):
  an order saga, by hand and on Temporal. It registers each undo *after* its step, and retries a step without limit, so none
  is ever left unanswered.

## Further reading

- Garcia-Molina and Salem, [Sagas](https://www.cs.cornell.edu/andru/cs711/2002fa/reading/sagas.pdf), SIGMOD 1987: a compensating
  transaction undoes a step "from a semantic point of view"; compensations run in reverse order; and when one can't be
  completed, the way out is another block of code or a person.
- Temporal, [Saga pattern](https://docs.temporal.io/design-patterns/saga-pattern): register the compensation before the
  activity, make it cope with a step that never ran, and run it in a detached scope.
- Temporal, [Detecting Activity failures](https://docs.temporal.io/encyclopedia/detecting-activity-failures): an attempt that timed
  out keeps running.
- Temporal, [Cancellation and termination](https://docs.temporal.io/encyclopedia/workflow/cancellation-and-termination): only the
  first lets a workflow clean up.
- Recent preprints, read in abstract and in the sections used:
  [Where Does Exactly-Once Live?](https://arxiv.org/abs/2609.29095) (a timed-out write can land late, and then reading back is no
  proof without a known bound on the delay, while a key on every write is),
  [UndoBench](https://arxiv.org/abs/2610.05622) (agents that lose an acknowledgement recover far less often than their
  competence suggests), [From Confident Closing to Silent Failure](https://arxiv.org/abs/2606.09863) (check the
  environment's state, not the closing text).
- The list of patterns this series follows comes from Antonio Gulli, *Agentic Design Patterns* (Springer).

Our own design choices, not taken from these sources: all three or nothing; "no answer" needs no class of its own once undo
copes with "never happened"; the report is written by code; and the model reads the request, but never picks a supplier,
retries, undoes or reports.
