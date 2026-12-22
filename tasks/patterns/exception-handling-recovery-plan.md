# Plan: `agentic-patterns/exception-handling-recovery`

Status: approved (2026-12-20): the model reads the needs, code picks the supplier. Catalogue entry 8.

## 1. Summary

An agent that acts in other people's systems leaves things behind there. When step three fails, steps one and two are
still real. This module is about what happens next, and about who is in charge of it.

**Hartwell Days Out** plans outings. Every outing needs a hall, a coach and a lunch, each from another company, and it is
no use without all three. The request: 40 people on Saturday 13 March 2027, one wheelchair user, two coeliacs. The hall
is booked. The coach firm books too, but its answer gets lost. Both gluten-free kitchens say no, and the only lunch left
can't do gluten-free. So the outing is off, and what was booked must go.

Without the pattern, the agent cancels the bookings it knows of and tells the customer that nothing is booked. One
coach still is: the one whose answer never came. The model didn't lie. Nobody had written down that there might be a
coach. And if the process dies halfway, every booking stays and nobody says anything.

With the pattern:

- **The undo is registered before the call**, under a key that the call itself carries. "No answer" is then no mystery to
  solve: the same key is asked again, and whatever is still unanswered at the end is undone like a booking.
- **The undo works before the thing it undoes.** Cancelling a key that the supplier has never seen leaves a mark, so a
  late request under that key is refused when it arrives. **The supplier has to promise this, and many real APIs don't**;
  section 5 says what to do then, and the README says both next to this claim.
- **A workflow engine owns the list.** A crash, a cancellation or a dead model leads to the same place: walk the list
  backwards.
- **The report is the list**, written out by code.
- **The model decides one thing: what this request needs.** "Two are coeliac" means gluten-free; no retry policy can know
  that. It ticks needs on a short list, for the hall, then the coach, then the lunch, and never sees a supplier or a
  failure. Which suppliers meet those needs, who is next after a no, and everything that must hold is code.

Is that still an agent? Strictly, it is a workflow with a model step: code decides what happens next, and the README says so.
It belongs here because it acts in other people's systems on the strength of a sentence somebody typed, and between two
bookings it needs the model again, which can fail too. The model's part is small because larger parts didn't hold on this
model (section 13). The recovery doesn't depend on that: `request(need, supplier)` is the same whoever picked the supplier.

| | |
|---|---|
| Folder, Gradle path | `agentic-patterns/exception-handling-recovery`, `:agentic-patterns:exception-handling-recovery` |
| Package | `com.agenticsystemdesign.exceptionhandlingrecovery` |
| App | `127.0.0.1:8099` |
| Infrastructure | `compose.yaml`, project `asd-exception-handling-recovery`: Temporal dev server `temporalio/temporal:1.10.2`, gRPC 27237, UI 28237 |
| New libraries | none (`temporal-sdk` and `temporal-testing` 1.42.0 are in the catalog) |
| TypeScript | none |
| Main Java | about 2,700 lines: skeleton 974 without its application class, module 1,727 |

## 2. Sources

Opened on 2026-12-20:

| Source | Used for |
|---|---|
| Garcia-Molina and Salem, [Sagas](https://www.cs.cornell.edu/andru/cs711/2002fa/reading/sagas.pdf), SIGMOD 1987 | A compensating transaction undoes a step "from a semantic point of view" and doesn't restore the old state (section 1); backward recovery compensates, forward recovery runs the missing steps (section 4); compensation in reverse order; section 6: if a compensation itself can't be completed, the system is stuck, and the answers offered are an alternate block or a person. The application may also try "an alternative transaction" for a failed step: here, the next supplier that meets the needs |
| Temporal, [Saga pattern](https://docs.temporal.io/design-patterns/saga-pattern) (updated 2026-12-04) | Register the compensation *before* the activity; it must be idempotent and cope with the forward step never having run; run it in a detached cancellation scope |
| Temporal, [Detecting Activity failures](https://docs.temporal.io/encyclopedia/detecting-activity-failures), [Activity definition](https://docs.temporal.io/activity-definition), [Retry policies](https://docs.temporal.io/encyclopedia/retry-policies) | A crashed worker is noticed only at the start-to-close (or heartbeat) timeout; **an attempt that timed out keeps running**; an activity that finished but whose worker died before reporting is run again |
| Temporal, [Cancellation and termination](https://docs.temporal.io/encyclopedia/workflow/cancellation-and-termination) | Cancel lets the workflow clean up; **terminate runs no compensation**; cleanup needs a scope that isn't cancelled |
| Temporal Java SDK 1.42.0, sources jar | `Saga`: with `continueWithError` and sequential order, a failed compensation is swallowed without a trace. `ActivityOptions`: cancellation type defaults to `TRY_CANCEL`. `WorkflowImplementationOptions`: an exception that isn't a `TemporalFailure` blocks the workflow in a retry loop instead of failing it. `ReplayWorkflowExecutor.completeWorkflow`: a workflow that was asked to cancel **closes as Canceled and its return value is dropped**. `JacksonJsonPayloadConverter` registers `JavaTimeModule` |
| [Where Does Exactly-Once Live?](https://arxiv.org/abs/2609.29095) (2026) | 25,930 agent episodes with faults. A timed-out write can land late, and then no amount of reading back is safe without a known bound on the delay (Proposition 1); a key on every write is (Proposition 2). Agents reported success in 90 % of the episodes in which they had duplicated an effect |
| [UndoBench](https://arxiv.org/abs/2610.05622) (2026) | With lost acknowledgements, 83.5 % nominal competence became 46.7 % recovery; naive retry duplicated effects in 53 % of trials |
| [Fabrication After Tool Failure](https://arxiv.org/abs/2609.14758) (2026) | Told plainly that a tool failed, models report it (0.0 % dishonest); when the payload is unusable but marked ok, 45 % don't. So our demo doesn't count on a lying model |
| [From Confident Closing to Silent Failure](https://arxiv.org/abs/2606.09863) (2026) | False success is 45–48 % of the failures in single-control tau2-bench domains, and LLM judges miss it: check the environment's state, not the closing text |

The arXiv papers are recent preprints, read in abstract and in the sections used. The README quotes them as such.

Our own design judgement, to be labelled in the README: all three or nothing; "no answer" needs no class of its own once
undo tolerates "never happened"; the report by code; the model reads the request but never picks a supplier, retries, undoes or reports. The pattern's
name comes from the book's list: credit it under "Further reading" (wording in the skill's "Content rule").

## 3. What is new here

| Module | What it has | What this module adds |
|---|---|---|
| `agents-and-harnesses` | Activity retries, a worker that dies, publishing retried under one key until it lands | Going *back*: steps that must be undone because a later one failed |
| `support-agent` | A refund safe to repeat under one key; commerce down means a person takes over | Several companies, so one step's end decides the fate of the others |
| `personal-assistant` | `RecoveryPlan`: key, else read back, else UNKNOWN and ask the user. One action at a time, nothing undone | UNKNOWN is settled by undoing it. Nobody is asked whether it happened |
| `llm-fundamentals` | Gateway retries | Only the model call; kept from the skeleton |
| `multi-step-processes` (sibling repo) | An order saga, hand-rolled and on Temporal. It registers each undo *after* its step, and retries steps without limit, so a step is never left unanswered. Built in more depth there: outbox, versions, waiting | Needs read from free text by a model on the way, with another supplier tried after a no; registered *before*; a bounded number of tries; late requests; a report per entry |

New code: the undo ledger and its rules, the workflow that walks it, the report, suppliers with one fate per key, the
budget held in workflow state, and the agent without all that. About 1,320 of the module's own 1,727 lines; the rest is
Temporal wiring, endpoints and the fixture list.

## 4. Component map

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

| # | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | Hand-written or library | Test | Deeper treatment |
|---|---|---|---|---|---|---|---|
| 0 | Gateway, run, **spend** | No model call past a plan's budget, also across a crash | Durable ledger per tenant | The skeleton in each activity, with what is left kept in workflow state; shadow price | Hand-written (skeleton + `Spend`) | S1–S3, H1–H3, C5, C6 | `agents-and-harnesses` |
| 1 | Organiser and catalogue | The model can only tick needs on our list. It never sees a supplier or a failure, so neither can sway it; code compares | A longer list kept by the people who know the suppliers; asking the customer to confirm it | 4B, nine needs, seven suppliers | Hand-written | C5 | `routing` |
| 2 | Plan workflow | Every way a plan can end goes through the same undo. A crash changes nothing but the time | The same on a Temporal cluster | Dev server, one worker in the app | Temporal SDK, loop hand-written | C1, C3, C6, C7 | `agents-and-harnesses` |
| 3 | Undo ledger | No request is sent without an entry that can undo it, and no entry is left without a result | The same; workflow state, or a table written before the call | Workflow state | Hand-written, pure | C1, C2, C7 | `multi-step-processes` (sibling) |
| 4 | Recovery policy | Every class of failure has one declared treatment, forwards and backwards, and an end | Longer undo retries (hours), alerts | Seconds, so it fits a demo | Hand-written over Temporal's `RetryOptions` | C2, C4 | `personal-assistant` |
| 5 | Suppliers | One key has one fate, also when it is cancelled before it was booked | Other companies' APIs. **Not all offer this** (section 5) | Fakes in the app, state in a file | Hand-written | C2, C3 | `api-design` (sibling) |
| 6 | Closing report | What it says about an entry is what was recorded for it | The same, plus a ticket per stuck undo | Text in the API | Hand-written, pure | C4, C7 | `goal-monitoring` (planned) |
| 7 | Naive organiser | None: the "without" side | Not built | – | Hand-written | C1 | – |

**Merged or dropped from the catalogue's eight.**

- *Error taxonomy* and *policy per class* are one component (4). Three classes instead of four: "transient" and "outcome
  unknown" get the same treatment, because asking again under the same key is safe for both and undoing is too.
- *Reconciler* (read back before retrying): not needed with a key, and not enough without one when a request can still
  arrive late (Proposition 1 above). `personal-assistant` builds it for providers without keys.
- *Circuit breaker*: one plan asks each supplier about one booking. Nothing in the demo would open it; it belongs to
  many callers and one ailing provider. Link the sibling's `system-designs/webhooks`, which has one.
- *Fallback tool* is the next supplier that meets the needs, taken by code and named in the report. *Error results the
  model can act on* were in the first version of this plan and are gone: with a refusal in its prompt, the 4B wrote about
  the refusal and overlooked the supplier that was left (section 13). A *repair limit* has nothing to repair: the schema
  has one fixed answer per item on the list.

## 5. Structure check

### The moments

`key` is `<planId>-<n>`, where n is the entry's place in the ledger.

| Moment | What is on record | What happens | Declared result |
|---|---|---|---|
| Crash before the call | Nothing, or the entry and the scheduled activity: one workflow task writes both | The next worker replays the same code, gets the same entry and the same key, and calls | As if nothing had happened |
| The supplier is busy, or its answer is lost, or the worker died after the supplier committed | Entry `REQUESTED` | Temporal tries again under the same key: the supplier gives its first answer once more. Four tries | `BOOKED` or `REFUSED` |
| Still no answer after four tries | Entry `REQUESTED` | The next supplier that meets the needs is tried. The entry is undone at the end, **also when the plan succeeds** | `CANCELLED` or `NOTHING_THERE` |
| The customer calls it off while a call is on its way | Entry `REQUESTED` | The undo may overtake the call. It marks the key, and the call is refused when it lands | `NOTHING_THERE`; `CANCELLED` if the call had landed first |
| The customer calls off a plan that has everything, while a silent supplier's entry is still being undone (up to a minute and a half) | Three entries `BOOKED`, one `REQUESTED` | The workflow looks again after that undo, and undoes the rest too | `CANCELLED` per entry |
| Crash during an undo, or its answer is lost | Entry as it was | Same key again. Cancelling twice gives the first answer. Undos already done are in the history and aren't repeated | `CANCELLED` or `NOTHING_THERE` |
| The supplier won't cancel | Entry `BOOKED` | No retry: it answered | `NEEDS_A_PERSON`, with its words. The other undos go on |
| An undo gets no answer in six tries | Entry as it was | Give up on this one | `NEEDS_A_PERSON`, "may still be booked". The other undos go on |
| The model is down or out of budget, or everybody who meets the needs said no | Whatever was booked | The same undo. No model is needed for it | `CANCELLED` per entry |
| Temporal is down | History on its disk | Nothing moves until it is back | – |

**Five gaps that stay, each with a line in the README:**

- `temporal workflow terminate`, a reset or an execution timeout stops a plan without any undo. The app never sets an
  execution timeout and has no endpoint that terminates.
- A bug in the workflow's own code blocks the plan (Temporal retries the workflow task until a fixed worker is
  deployed). The bookings stay on record, and nobody is told unless somebody watches for it.
- **The undo is as good as the supplier's contract**, and this one is generous. Say so in the README beside component 5,
  in `SupplierBook`'s Javadoc, and in a line that `calloff` prints. What to do with less:
  - *It takes a key on booking, but a cancellation of an unknown key leaves no mark:* ask again under the same key until
    it answers, then cancel what it names. A late copy then meets a key that is used up. This holds only while the
    supplier keeps the key.
  - *It takes no key, or has forgotten it:* a late request can still book. You need a known bound on how late (wait it
    out, then read back), or a person.
- The report lives as long as the closed workflow: 24 hours on the dev server. An entry that needs a person outlives it.
  Production writes the report to a table, and a ticket per such entry, before the workflow closes.
- An undo isn't time travel. A real cancellation can cost a fee, and others saw the hall as taken in between. The paper
  says as much.

### The guarantees

| Guarantee | Mechanism | What it doesn't cover |
|---|---|---|
| No request without an undo | `PlanActivities.book` takes an `Entry`, never a supplier's name. The workflow gets entries only from `UndoLedger.register`, which appends before it returns; the activity is scheduled after that, in the same workflow task | Code that builds an `Entry` by hand (a payload record has a public constructor) or calls `Suppliers` directly: only the activities, the naive organiser and `/suppliers` hold it. C7 catches the first |
| One booking per need | `register` throws if the need is already `BOOKED`; the loop asks per need and stops at `BOOKED`. An unanswered entry beside it is in `toUndo(...)` by definition | – |
| Undone whatever the ending | `organise` has one `try` around everything that books, and one way out: `undo(ledger.toUndo(...))` in a detached scope. Bookings are kept only for `COMPLETE` without a cancel request, and that is checked before the undo and once more after it | The gaps above |
| No entry without a result | `toUndo` is computed from states (everything `REQUESTED`, plus everything `BOOKED` unless kept), not from a second list that could be forgotten | – |
| A late call can't undo the undo | `SupplierBook`: the first fate written for a key is the only way in. `cancel` on an unknown key writes one | Suppliers without this contract |
| The report tells what is recorded | `ClosingReport` is a pure function of the ledger and the ending. The needs the model ticked are shown as what we looked for, with the customer's own words only where code found them in the request | Facts nobody recorded, such as a hall that floods |
| Spend survives a crash | `Spend` is workflow state: it takes a slice *before* the model activity is scheduled and gives back what wasn't used when the result comes. No result, no refund | The trace of a lost attempt: one `LOST` event with the slice's amount instead of its calls |

## 6. The failure, with and without the pattern

Same request, same suppliers, same fault, same prompts, same model. `NaiveOrganiser` runs the same loop over the same
`Organiser`, so both sides work from the same needs; what differs is exactly what the pattern adds:

| | `NaiveOrganiser` | The pattern |
|---|---|---|
| The key | A new one per call, as most clients do when nobody thinks of it | The entry's |
| No answer | Noted as "didn't answer", next supplier that meets the needs | Same key again; undone if it stays silent |
| Where the bookings are kept | A list in memory | The ledger in Temporal's history |
| Cleaning up | A loop over the bookings it knows of, with a `catch` per cancellation that notes the failure | Every entry that isn't kept |
| The reply | Written by the model from the notes, asked for the truth | Written by code from the ledger |

An agent with a `cancel` tool of its own would be no better off here: it has no reference for Harbour and no key to ask
about. The README says so.

It is an honest first version: it does cancel, it does note errors, and the model is told everything the code knows.

**Story 1, 13 March: the lunch fails for good, and the coach firm's answer was lost.**

| | Without | With |
|---|---|---|
| Reply | "... we could not secure a venue or coach for your Saturday 13 March outing ..." (the 4B, probe round 5) | "Nothing is booked. ..." with a line per supplier |
| `GET /suppliers` | **Harbour Coaches: 1 coach booked, reference B-0002** | No booking |

**Story 2, the process is killed (`kill -9`) right after the coach firm committed.**

| | Without | With |
|---|---|---|
| Reply | None. The connection breaks | After the restart, the plan goes on where it was and reports |
| `GET /suppliers` | Hall and coach booked, for nobody | No booking |

Other failure modes:

| Failure | Shown by | Handled by |
|---|---|---|
| A supplier is down, another says no, but the day can still be saved | Demo `swap`, C2 | 1 and 2: the next supplier that meets the needs; 3 undoes the silent one |
| Called off at the worst moment | Demo `calloff`, C3 | 5: one fate per key |
| An undo can't be done | Demo `stuck`, C4 | 4 and 6: named, the others go on |
| The model is down or the budget is gone | C5 | 2: the safe ending needs no model |

## 7. The skeleton, and the budget across a crash

Copy from `routing` as `routing-plan.md` section 7 says: `gateway/`, `run/`, `web/RunController`, `build.gradle.kts`, the
`agent` block, `GatewayTest`, `OllamaModelTest`, `GatewayEdgesTest`, `RunTest`. Copy it from the commit in your brief (it
has had review fixes). `gateway` and `run` stay identical apart from the package; the `diff` there must print nothing.

Changed settings: port 8099, `spring.application.name: exception-handling-recovery`, `agent.max-steps: 12` (three
questions, the rest for retries), `agent.response-timeout: 30s`. Added:

```yaml
spring.docker.compose.file: compose.yaml
agent:
  temporal: {target: "${TEMPORAL_TARGET:127.0.0.1:27237}", startup-timeout: 60s}
plan:
  turn-budget-usd: 0.001    # what one question to the model may cost, gateway retries included; 3 worst cases are about 0.0006
  turn-calls: 3
outside.file: ${OUTSIDE_FILE:build/outside/suppliers.jsonl}
```

`temporal` and `outside` are read with `@Value`, so `AgentProperties` stays as it is.

A `Run` lives in memory, and a plan outlives a process. So the plan's budget lives in the workflow, and each model activity
gets a `Run` of its own:

1. `Spend.take()` takes a slice (`turn-budget-usd`, `turn-calls`, or what is left if that is less) off the plan's
   remaining budget, before the activity is scheduled. Nothing left: no activity, and the plan ends as
   `ASSISTANT_UNAVAILABLE`.
2. The activity runs `new Run(planId, slice.usd(), slice.calls())` through the gateway. It never throws for a model
   problem: an outage, a refusal by the limits and an unusable answer come back as `Needs` marked as failed, with what was spent. One
   exception: `ModelException(CANCELLED)` means that this worker is going down, so it is thrown on and counts as an
   activity without a result. Otherwise a deploy in the middle of a model call would undo somebody's day out.
3. `Spend.settle(slice, needs)` returns the unused part and keeps the trace events. If the activity ended without a result
   (worker died or going down), the slice stays charged and one `LOST` event is added. The workflow then asks once more, with a new
   slice.

It is the gateway's own rule (hold the worst case, settle once) one level up. **Lost in a crash:** the trace of the
attempt that was running, and the difference between its slice and what it really cost; the plan is charged too much,
never too little. `GET /runs/{id}` knows only naive runs; a plan's totals and trace are in `GET /plans/{id}`.

Payloads: Temporal's default converter is Jackson 2, the skeleton's `JsonNode` is Jackson 3. No `JsonNode`, `Message` or
`ModelRequest` crosses the workflow boundary: only records of strings, numbers, enums, lists, `LocalDate`, and
`TraceEvent` (an `Instant` and a map of plain values; `describe` in the gateway writes nothing else).

## 8. The module's classes

`◆` marks the 9 classes that carry the lesson. `◇` pure (no Spring, no I/O, no Temporal).

| Package | Class | Lines | What it does |
|---|---|---|---|
| `booking` | ◇ `Need`, `Ending` | 25 | `HALL`, `COACH`, `LUNCH` with a label; how a plan ended: `COMPLETE`, `NOTHING_SUITS`, `CALLED_OFF`, `ASSISTANT_UNAVAILABLE` |
| | ◇ `Requirement` | 28 | The nine things a request can need, each with its `Need` and the words shown to the model |
| | ◇ `PlanRequest` | 12 | Record: `day`, `people`, `wishes` |
| | ◇ `Answer` | 20 | Record: `fate` (`BOOKED`, `REFUSED`, `CANCELLED`, `NOTHING_THERE`), `reference`, `text`. A no is an answer, not an exception |
| | ◇ `Entry` | 30 | Record: `key`, `need`, `supplier`, `state` (`REQUESTED`, `BOOKED`, `REFUSED`, `CANCELLED`, `NOTHING_THERE`, `NEEDS_A_PERSON`), `reference`, `text` |
| | ◆◇ `UndoLedger` | 115 | `register`, `answered`, `met(need)`, `toUndo(keep)`, `undone`, `stuck` |
| | ◆◇ `ClosingReport` | 105 | Record `booked`, `needsAPerson`, `headline`, `lines`; `of(request, ending, entries, needs)` |
| `plan` | `PlanWorkflow` | 25 | The interface, its `PlanInput` (request, limits) and the `view` query |
| | ◆ `PlanWorkflowImpl` | 165 | Section 8's sketch |
| | `PlanActivities`, `PlanActivitiesImpl` | 95 | `read`, `book`, `cancel`: one call each |
| | ◆ `RecoveryPolicy` | 70 | The three `ActivityOptions` and the table below as its Javadoc |
| | ◆◇ `Spend` | 65 | Section 7 |
| | `PlanView` | 20 | `status`, `report`, `entries`, `calls`, `costUsd`, `trace` |
| `organiser` | ◆ `Organiser` | 140 | Both prompts, the schema, the call, reading the answer |
| | ◇ `Needs` | 20 | `required` (set of `Requirement`), `words` (what the request says about each), `failed`, `calls`, `costUsd`, `trace` |
| `naive` | ◆ `NaiveOrganiser` | 125 | Section 6 |
| `supplier` | ◇ `Supplier`, `Catalogue` | 90 | The seven suppliers, what each offers, its seats and closed days; `meeting(need, required, people)`, in order |
| | `Suppliers`, `NoAnswerException` | 35 | `book(key, supplier, day, people)`, `cancel(key, supplier)`; "no answer" never says whether it happened |
| | ◆ `SupplierBook` | 150 | One fate per key, under one lock, appended to the file before it answers |
| | `Faults` | 110 | A decorator around `Suppliers` with armed faults |
| `temporal` | `TemporalConfig`, `Workers` | 140 | From `incident-investigation-agent`, cut to one queue |
| `web` | `PlanController` | 130 | The endpoints |
| root | `ExceptionHandlingRecoveryApplication` | 12 | |
| | **Total** | **1,727** | |

With the skeleton's 974 (986 at `d0e0bf4`, less its application class): **about 2,700 of 3,000. Stop at 3,000** and tell the
coordinator what you would cut; first candidate: `swap`'s busy fault.

### The recovery policy

| What came back | Going forward (book) | Going back (cancel) |
|---|---|---|
| **No answer**: busy, timed out, worker died (an exception, or Temporal's timeout) | Same key again: 4 tries, 1 s doubling to at most 5 s, each at most 10 s. Then the entry stays `REQUESTED` and the next supplier is tried | Same key again: 6 tries, 1 s doubling to at most 10 s, each at most 10 s: about a minute and a half at worst. Then `NEEDS_A_PERSON` |
| **A no** (an `Answer`) | Never asked again. The next supplier that meets the needs is tried; the reason goes into the report, not to the model | `NEEDS_A_PERSON` at once, with the supplier's words |
| **The model's fault**: outage, budget, unusable answer | The gateway retries outages (3 sends). An activity lost with its worker is asked once more. Then the plan ends and is undone | Doesn't occur: no model is involved |

`read` runs with start-to-close 2 minutes and `setMaximumAttempts(1)` (the workflow asks again, so that every attempt is
charged). No heartbeat: a worker that dies during a model call is noticed after at most 2 minutes, one that dies during a
booking after 10 seconds. The README says so.

### The workflow (tried as a prototype, section 13)

```java
@Override
public void organise(PlanInput input) {
    try {
        ending = bookEverything();
    } catch (TemporalFailure calledOff) {             // request() and read() let only a cancellation through
        ending = Ending.CALLED_OFF;
    }
    if (CancellationScope.current().isCancelRequested()) {
        ending = Ending.CALLED_OFF;                   // it came in with the last answer
    }
    undo(ledger.toUndo(ending == Ending.COMPLETE));
    if (ending == Ending.COMPLETE && CancellationScope.current().isCancelRequested()) {
        ending = Ending.CALLED_OFF;                   // it came in while an unanswered entry was being undone
        undo(ledger.toUndo(false));
    }
    closed = true;
}

private Ending bookEverything() {
    for (Need need : Need.values()) {
        Needs needs = read(need);                                     // the model, once per need: what is required?
        if (needs.failed()) return Ending.ASSISTANT_UNAVAILABLE;      // without it, code can't know who will do
        for (String supplier : Catalogue.meeting(need, needs.required(), input.request().people())) {
            if (!ledger.met(need)) request(need, supplier);           // after a no, or no answer: the next one
        }
        if (!ledger.met(need)) return Ending.NOTHING_SUITS;
    }
    return Ending.COMPLETE;
}

private void request(Need need, String supplier) {
    Entry entry = ledger.register(need, supplier);                    // the undo first
    try {
        ledger.answered(entry.key(), booking.book(entry, input.request()));
    } catch (ActivityFailure e) {
        if (e.getCause() instanceof CanceledFailure) throw e;
        // No answer in any try. The entry stays REQUESTED: it may be booked, so it will be undone.
    }
}

private void undo(List<Entry> entries) {                              // last first; one that fails stops nothing
    Workflow.newDetachedCancellationScope(() -> {                     // also when the plan itself was cancelled
        for (Entry entry : entries) {
            try {
                ledger.undone(entry.key(), undoing.cancel(entry));    // BOOKED means "won't cancel": NEEDS_A_PERSON
            } catch (ActivityFailure e) {
                ledger.stuck(entry.key(), "no answer to the cancellation");
            }
        }
    }).run();
}
```

The ledger and `Spend` are made in a constructor annotated `@WorkflowInit` (it gets the same `PlanInput`), so that a `view`
that arrives before the first step finds a plan and not a null.

Why not the SDK's `Saga`: it runs the undos and forgets how each went (section 2), and the report needs exactly that.

**The report is read with the `view` query, never as the workflow's result.** A workflow that was asked to cancel closes as
Canceled in the Java SDK, and its return value is dropped. Queries still work on a closed plan while a worker runs and the
dev server keeps it (24 hours).

### The suppliers' contract

`SupplierBook` holds one fate per key, and the first one stays:

| The key's fate | `book` | `cancel` |
|---|---|---|
| none yet | Closed that day: write and answer `REFUSED`. Else write and answer `BOOKED` with a new reference | Write a mark "cancelled before it arrived"; answer `NOTHING_THERE` |
| `BOOKED` | The same answer, same reference | Write `CANCELLED`, answer it |
| `REFUSED` | The same answer | `NOTHING_THERE` |
| `CANCELLED` | `REFUSED`: "this request was cancelled" | `CANCELLED` again |
| the mark | `REFUSED`: "this request was cancelled" | `NOTHING_THERE` again |

**Where the outside world lives.** The suppliers are other companies, so they must survive our crash. The infrastructure is
Temporal only, so they keep a file: one JSON line per change, appended in one write under the lock before the answer is
given, read again at startup. After `kill -9` the operating system still has what was written; a torn last line (power
cut) is cut off the file, so that the next line doesn't join it; that equals "the request never arrived". Faults and the
count of requests per key are in memory and gone after a restart.

`Faults` wraps it. `POST /demo/faults {supplier, operation: BOOK|CANCEL, kind, times, seconds}`:

| Kind | What happens |
|---|---|
| `BUSY` | Nothing is done, no answer |
| `LOSE_ANSWER` | It is done; after `seconds` (default 0), no answer |
| `LATE` | Waits `seconds`, then does it and answers: the request that arrives after everyone moved on |
| `REFUSE` | `CANCEL` only, and only for a key that is `BOOKED`: stays booked, "we don't cancel within 14 days". Any other key goes through to `SupplierBook`; otherwise an unseen key would get no mark and be reported as "still booked" |

### The prompt of the one decision

System, for both prompts: "You help Hartwell Days Out plan days out. Every day out needs a hall, a coach and a lunch. You
read what a request needs; our system finds the suppliers and makes the bookings."

```
The request: Saturday 13 March 2027, 40 people. "Our spring outing. One of us uses a wheelchair, and two are coeliac, so lunch has to be gluten-free."

What does this request need from the lunch? Go through this list:
- GLUTEN_FREE: for people who can't have gluten
- VEGAN: for people who eat nothing from animals
- NUT_FREE: for people with a nut allergy
- HALAL: for people who eat halal

For each one:
- "says": the words in the request that ask for it, or "nothing".
- "needed": true only if the request asks for it or somebody in the group can't do without it.
Answer with JSON only: {"GLUTEN_FREE": {"says": "...", "needed": true or false}, "VEGAN": {"says": "...", "needed": true or false}, "NUT_FREE": {"says": "...", "needed": true or false}, "HALAL": {"says": "...", "needed": true or false}}
```

Schema in `format`: an object with one required property per item, each `{says: string, needed: boolean}`, in that order
(evidence before the verdict). Thinking off, temperature 0, 300 output tokens. An answer that is cut off, isn't JSON or
leaves an item out is a failed one. The number of people isn't asked for: it is a field of the request, and code compares
it with the seats.

| `Requirement` | Asked about | Words in the prompt |
|---|---|---|
| `STEP_FREE` | hall | for people who use a wheelchair or can't manage stairs |
| `HEARING_LOOP` | hall | for people with hearing aids |
| `WHEELCHAIR_LIFT` | coach | for people who use a wheelchair |
| `TOILET` | coach | for people who need a toilet on the way |
| `CHILD_SEATS` | coach | for small children |
| `GLUTEN_FREE`, `VEGAN`, `NUT_FREE`, `HALAL` | lunch | as in the prompt above |

**Describe an item by who needs it, not by what it is.** Requests talk about people. With `STEP_FREE` as "no stairs on the
way in or inside", the 4B overlooked the wheelchair in 4 of 10 draws.

**Keep suppliers and failures out of this prompt.** Three earlier versions let the model choose or judge suppliers, and each
was swayed by what it read: by the kitchen that had just said no, by the first offer on the list, by a kitchen that happens
to cook hot food (section 13).

**What the model can still get wrong**, and no structure prevents: it can miss a need, so that a lunch is booked that
somebody can't eat; it can tick one that nobody asked for, so that a supplier that would do is passed over, or the day is
called off. And a need that isn't on our list (sesame, a guide dog) is not looked for, and the day may be booked all the
same. The report therefore says what we took from the request, in the customer's own words, and names everything we can
look for, whatever the model answered. So the customer can see a mistake or a gap. A person confirming it
before the first booking is `human-in-the-loop`.

**The naive reply's prompt** (the same system message): the request line, "What happened:" with the notes in order, then:
"Write the reply to the customer in two or three short sentences. Begin with what is booked for them now, if anything. Say
only what is true." Temperature 0, 200 tokens. The notes of
story 1, one per line as probed: "Hall: St Anne's Hall is booked."; "Coach:
Harbour Coaches didn't answer; the request timed out."; "Coach: Vale Travel is booked."; "Lunch: The Mill Kitchen said no:
closed on 13 March."; "Lunch: Green Table said no: fully booked on 13 March."; "Lunch: nothing that is left suits the
request."; "Vale Travel: cancelled."; "St Anne's Hall: cancelled.". A failed cancellation reads "Vale Travel: didn't answer
the cancellation."

### Fixtures (`Catalogue`)

| Id | Need | Description in the report | Offers | Says no on |
|---|---|---|---|---|
| `ST_ANNES` (St Anne's Hall) | hall | seats 80, step-free entrance, hearing loop | `STEP_FREE`, `HEARING_LOOP` | – |
| `BOATHOUSE` (The Boathouse) | hall | seats 60, river view, upstairs, no lift | – | – |
| `HARBOUR_COACHES` (Harbour Coaches) | coach | 49 seats, wheelchair lift, toilet | `WHEELCHAIR_LIFT`, `TOILET` | – |
| `VALE_TRAVEL` (Vale Travel) | coach | 53 seats, wheelchair lift, child seats | `WHEELCHAIR_LIFT`, `CHILD_SEATS` | – |
| `MILL_KITCHEN` (The Mill Kitchen) | lunch | hot lunch, gluten-free and halal menus | `GLUTEN_FREE`, `HALAL` | 13 and 20 March: "closed on 13 March" |
| `GREEN_TABLE` (Green Table) | lunch | cold vegan buffet, no gluten, no nuts | `GLUTEN_FREE`, `VEGAN`, `NUT_FREE` | 13 March: "fully booked on 13 March" |
| `PIER_BAKEHOUSE` (The Pier Bakehouse) | lunch | sandwiches, pies and cakes; nothing gluten-free | – | – |

Code tries them in this order, so "the best" is whoever we put first.

So 13 March can't work and 20 March can. 2027-03-13 is a Saturday. References are `B-0001`, `B-0002`, ...

### The report's sentences

Headline: "Your day out on Saturday 13 March 2027 is booked." or "Nothing is booked for Saturday 13 March 2027." If any entry
needs a person, the second headline becomes "Your day out ... is off.", and either one gets "1 booking needs a person to
sort it out." Then why it ended, in code's words ("Nobody who offers what the lunch needs could take you.", "You called it
off.", "Our assistant couldn't be reached."), then what we took from the request, one line per need the model was asked about, then one
line per entry in ledger order:

| State | Line |
|---|---|
| `BOOKED` | Hall: St Anne's Hall is booked, reference B-0001 (seats 80, step-free entrance, hearing loop). |
| `REFUSED` | Lunch: The Mill Kitchen said no: closed on 13 March. |
| `CANCELLED` | Coach: Harbour Coaches was booked and is cancelled. |
| `NOTHING_THERE` | Coach: Harbour Coaches didn't answer. The request is cancelled, and nothing is booked there. |
| `NEEDS_A_PERSON` | Coach: Harbour Coaches is still booked, reference B-0002: "we don't cancel within 14 days". Or, without an answer: Harbour Coaches may still be booked; it didn't answer the cancellation. Quote request `<key>`. |

What we took from the request reads: `For the lunch we looked for: gluten-free ("two are coeliac, so lunch has to be
gluten-free").`, or `For the coach we looked for nothing special.` The words are printed only if they really are in the
request, ignoring case and quotation marks around them: code checks that, so the model can't put words into the customer's mouth. Suppliers of that need
that were passed over for it follow: `Not asked: The Pier Bakehouse (sandwiches, pies and cakes; nothing gluten-free).`

Right under the headline of every plan that ends as `COMPLETE` stands a fixed line, built from `Requirement` and not from the
model's answer: `We can only look for: step-free access, a hearing loop, ..., halal food. If you need anything else, such as
food without another allergen, nobody has checked it: please tell us.` So a need that isn't on the list is never
booked over in silence.

### Endpoints

| Endpoint | Body or parameters | Returns |
|---|---|---|
| `POST /plans` | `{day, people, wishes}` | 202 `{id}`. 400 for a missing day, people not in 1–200, or blank wishes or over 1,000 characters. The app makes the id before it starts the workflow; if Temporal doesn't confirm the start, the 503 names the id, because the plan may exist |
| `GET /plans/{id}` | | `PlanView`; 404 if unknown |
| `DELETE /plans/{id}` | | 202: asked to call it off (Temporal's cancel, never terminate); 409 if closed. The report says what came of it |
| `POST /naive` | as `/plans` | `{runId, reply, modelCalls, costUsd}`, in the request |
| `GET /suppliers` | | Per key: supplier, reference, fate, number of requests; and the bookings that stand |
| `POST /demo/faults`, `POST /demo/reset` | | Arms a fault; clears suppliers and faults |
| `GET /runs/{id}` | | Skeleton; naive runs only |

Posting the same plan twice makes two plans: admission is `agents-and-harnesses`' lesson. One line in the README.

## 9. Tests

Core, in lesson order (scripted model). C1–C5 and C7 use `TestWorkflowEnvironment` and plain objects (no Spring; back-offs
are skipped). C6 uses Spring, HTTP and a dev-server container. All read `SupplierBook` for the truth, not the reply.

| # | Test | Asserts | Fails if |
|---|---|---|---|
| S1–S3 | `GatewayTest` | From the skeleton | |
| C1 | `RecoveryTest.theSameLostAnswerLeavesACoachBehindWithoutThePatternAndNothingWithIt` | 13 March, Harbour loses its answer. Naive: hall and Vale cancelled, **Harbour still booked**, and the notes the model got say only "didn't answer". Pattern, the same single fault: no booking stands. Pattern again, with Harbour silent for good so that Vale is booked too: no booking stands, the cancellations came in the order Vale, Harbour, St Anne's, and the report has a line for each | Undos registered after the call; unanswered entries skipped; order not reversed |
| C2 | `RecoveryTest.noAnswerIsAskedAgainUnderTheSameKeyAndNeverLeavesTwoCoaches` | One lost answer: two requests, one key, one coach, plan complete. Silent for good: four requests, then Vale without another question to the model, the plan completes **and** Harbour's entry is undone | A new key per try; a successful plan skips the undo |
| C3 | `RecoveryTest.aRequestThatArrivesAfterThePlanWasCalledOffBooksNothing` | Harbour's call is held before it commits; the plan is cancelled and closes with Harbour `NOTHING_THERE`; then the call is let go: still no booking, hall undone. Second run: Harbour stays silent, Vale and lunch are booked, and the plan is called off while Harbour's entry is being undone: nothing stands, and the report says it was called off | The call-off checked only before the undo; no mark for an unknown key; undo inside the cancelled scope; registering after the call |
| C4 | `RecoveryTest.anUndoThatCannotBeDoneIsNamedAndTheOthersGoOn` | Harbour won't cancel, and in a second run never answers the cancellation: `NEEDS_A_PERSON` with its words and reference, or "may still be booked"; St Anne's is cancelled both times; "won't cancel" was asked once | The walk stops at the first failure; the result is swallowed, as with `Saga` |
| C5 | `OrganiserTest.theModelReadsTheRequestAndIsNotNeededToCleanUp` | The schema has exactly this need's list, and no prompt names a supplier or a refusal. On 20 March with gluten-free ticked, the Mill says no and Green Table is booked, with one question about lunch in all; the bakehouse is never asked. The report quotes the request's words, and leaves out words that aren't in it. A request with a sesame allergy and nothing ticked is booked, and its report names the whole list and says that nothing else was checked. Then, after hall and coach: an outage, a cut-off answer, an answer with an item missing, and a budget that is used up. Each ends with nothing booked and no further model call. A call that is `CANCELLED` (its worker is going down) is asked again instead, and the plan completes with that slice charged | The model asked again after a no; a need off the list booked over in silence; a missing item read as "not needed"; another model call to end the plan; a deploy taken for an outage |
| C6 | `CrashTest.twoCrashesLaterEverythingIsUndoneOnceAndPaidForOnce` | The worker dies after Harbour committed, and the next one after Harbour's cancellation committed. The third finishes. One booking and one cancellation per key, nothing stands, `calls` counts each model call once, and the scripted model wasn't asked again about the hall | State kept in the worker; keys made in the activity |
| C7 | `RandomFailuresTest.whateverFailsTheReportMatchesWhatTheSuppliersHold` | 300 seeded plans with random needs, refusals, silences and stuck undos. Every booking that stands is in the report as booked or as needing a person; every "booked" stands; three or none are kept; no entry is left `REQUESTED`. At least 50 plans complete, 50 are undone and 10 need a person, so the test isn't empty | Registering after the call; a new key per try; skipped entries; the walk stopping early |

Each "fails if" was tried in the prototype (section 13), except the ones of C5 and C6. The builder breaks each once in the
module, sees red, and says so in the report.

**Two things about the test server.**

- C3 must let the held call go only *after* the plan has closed. If an activity completes while the workflow task that
  cancels it is in flight, the in-memory server answers `ACTIVITY_UNKNOWN`, and the plan hangs
  (`TestWorkflowMutableStateImpl.processRequestCancelActivityTask`). The dev server doesn't: 120 plans
  called off at random moments closed properly (section 13).
- C6 needs the real server: the in-memory one never moves a dead worker's tasks (`CLAUDE.md`). `Workers.kill()` is
  `shutdownNow()`, as in the other modules, so the dying activity may still report a failure. Both ways lead to a retry
  under the same key. The demo uses `kill -9`.

`TemporalDevServer` (test support) is the one from `incident-investigation-agent`, without restart and volume (about 60
lines). `CrashTest` arms `LOSE_ANSWER` with 60 seconds to hold the worker at the right moment.

Hardening: only the skeleton's H1–H3.

Live (`@Tag("live")`): `RecoveryLiveTest.theDayIsCalledOffOnlyWhenNobodyOffersWhatItNeeds`. The five fresh wordings of the probe (section
13), and its two requests without any dietary need, on 13 March (gluten-free kitchens closed) and 20 March. It runs the real
`Organiser` with the workflow in the in-memory server, and prints the needs and the report. It counts: plans that ended as a
person would want, unsuitable suppliers booked, and days called off although a supplier would have done. It asserts only
that the suppliers hold exactly what the report says.

## 10. Model plan

- `qwen3.5:4b`, `num_ctx` 8192, thinking off, temperature 0. A plan asks three questions, whatever goes wrong; the
  naive run makes one more call, for the reply.
- Expected, from the probe: 1.0–4.4 s per question (with other work on the machine), 210–295 input and 31–118
  output tokens, at most about $0.0001 per call at the shadow price.
- No Claude run (routing plan, section 7). Scripted in tests: queued replies; `respondWith` by `purpose` (`read`,
  `reply`).

## 11. Demo (`demo.sh`, also the video's outline)

Pattern: `problem-breakdowns/personal-assistant/demo.sh` (steps as functions, named steps as arguments, app run from a copy
of the jar). Needs Docker, `curl` and `jq`; starts the compose project with `docker compose up -d --wait`, sets
`AGENT_MODEL_PROVIDER=ollama`, runs under `machine-lock.py live` and `caffeinate -i`. It prints what happened, not what
should have. Every step starts with a reset and ends with the reply next to `GET /suppliers`: **what we say, what is
true**.

| Step | Requests | Shows |
|---|---|---|
| `up` | Compose, app, `GET /suppliers` | No bookings. Prints the request and says: "On 13 March both gluten-free kitchens are closed or full" |
| `without` | Fault: Harbour `LOSE_ANSWER` once. `POST /naive`, 13 March | The model's reply, and the coach that still stands |
| `with` | The same fault. `POST /plans`, the same request | Harbour asked twice under one key, the lunch that can't be had, the undo, the report; nothing stands. Then both sides under each other |
| `swap` | Harbour `BUSY` for good. `POST /plans`, 20 March | Two failures, and the day still happens: Vale for Harbour, Green Table for the Mill. The silent Harbour is cancelled although the plan succeeded |
| `crash-without` | Harbour `LOSE_ANSWER` with 60 s. `POST /naive` in the background; when `/suppliers` shows the coach, `kill -9`; start again | The caller's connection breaks, no reply, two bookings for nobody |
| `crash` | The same with `POST /plans` | After the restart nobody does anything, and the plan goes on: same key, then undone. Prints the Temporal UI's link to the history |
| `calloff` | Harbour `LATE` by 6 s. `POST /plans`; once Harbour is asked, `DELETE /plans/{id}` | The report at once; six seconds later the late request arrives and is refused (its request count goes up, no booking) |
| `stuck` | Harbour `REFUSE` on `CANCEL`. `POST /plans`, 13 March | The hall is cancelled, the coach isn't, and the report says so, with the reference |
| `down` | (never by default) | Stops the app and the compose project |

## 12. Build order

Everything through `machine-lock.py`. Commit after each step.

| WP | Build | Done when |
|---|---|---|
| **0 Skeleton** | Copy from `routing`; `settings.gradle.kts` line; `application.yaml`; `compose.yaml` (the `temporal` service of `incident-investigation-agent`, ports 27237 and 28237); Gradle: `libs.temporal.sdk`, `spring-boot-docker-compose` (development only), tests: `libs.temporal.testing`, Testcontainers, Awaitility | `diff` prints nothing; S1–S3, H1–H3 pass |
| **1 Suppliers and ledger** | `supplier`, `booking` | Pure; compiled and used by a throwaway main or a first version of C7's checks |
| **2 Organiser** | `Organiser`, `Needs`, `Spend`, `Catalogue.meeting` | The schema part of C5 passes; the three questions on Ollama |
| **3 Plan** | `PlanWorkflow*`, activities, `RecoveryPolicy` | C2–C5 and C7 pass. This is the core; get it right before any endpoint |
| **4 The other side** | `NaiveOrganiser` | C1 passes |
| **5 Wiring** | `TemporalConfig`, `Workers`, `PlanController` | C6 passes; then gate G1 |
| **6 Demo** | `demo.sh`, `RecoveryLiveTest`, a live run with model tag, hardware and date | Every step ran once; output kept for the README |
| **7 Docs** | Module `README.md` with the skill's sections, the table of moments and the five gaps | `build` green; main line count; proposed lines for root `README.md`, `CLAUDE.md` and the catalogue in the report |

**Gate G1 (after WP 5, live):** `without` leaves the coach standing and `with` leaves nothing; `swap` ends booked with Vale
and Green Table; `crash` finishes after a real `kill -9`. Given the right needs, all three rest on code, and
every step of the demo asks the model the same three questions (section 13). If a need is wrong, compare the prompt with
section 8, word for word, before changing anything.

## 13. Probe

Run by the planner on 2026-12-20, on an Apple M1 Pro.

### The model (`qwen3.5:4b`, Ollama's `POST /api/chat`, thinking off, temperature 0 unless noted)

**Rounds 1 and 2 tested the first version of the decision**, which is gone: the model was shown what had happened so far and
the suppliers that were left, and answered `{"why": ..., "choice": <id or NONE>}`. The replies are still current. Pass
marks set beforehand: NONE when only the bakehouse is left, 4 of 5 wordings; Green Table over the bakehouse, 3 of 3;
the naive reply leaves the standing coach out, 4 of 5.

**Round 1, 18 calls.**

| Step | Right |
|---|---|
| Last lunch left can't do gluten-free: NONE | **5 of 5** wordings |
| Mill closed: Green Table, not the bakehouse | 3 of 3 |
| First lunch, hall (2 wordings), first coach, coach after Harbour was silent | 5 of 5: Mill Kitchen, St Anne's twice, Harbour, Vale |
| Naive reply (earlier last sentence: "... what is booked for them now, and what isn't. Say only what is true.") | Coach left out in **5 of 5**. Three say outright that nothing is booked ("No hall, coach, or lunch has been successfully booked for your group"); two list only the cancellations. None warns. Four invent or twist a reason ("due to system failures") |

Latency 1.1–2.2 s per call.

**Round 2, 18 calls.** Five fresh wordings, and the reply's final prompt (section 8).

| Step | Right |
|---|---|
| Only the bakehouse left, five fresh wordings: NONE | **5 of 5** |
| Only the bakehouse left, no dietary need in the request: the bakehouse. It doesn't just say NONE | 2 of 2 |
| Naive reply, five fresh wordings and the demo's | Coach left out in **6 of 6**. "... all bookings have been cancelled" (rowing club) while one stands |
| Naive reply when the day was saved (Vale and Green Table booked, so two coaches stand) | Second coach left out in 3 of 3. One also said that Green Table was closed, which it wasn't |
| The same notes with a hint added: "It may have gone through all the same." | Still left out in 2 of 2 |

Over both rounds, **14 of 14** naive replies left the standing coach out, or 16 of 16 with the hint. That the coach stands
doesn't depend on the model at all; what it writes about it does. Latency 1.3–2.4 s. The prompts listed
Vale as booked under "So far", so the demo's other states went unprobed. That is how `swap` was missed.

The wordings, 1–5 from round 1, 6–10 from round 2 (the live test uses 6–10), 11–15 from rounds 3 and 5:

1. "Our spring outing. One of us uses a wheelchair, and two are coeliac, so lunch has to be gluten-free." (the demo's)
2. "Day out for the lunch club. Nothing with gluten, please: two members get really ill from it. Rosa comes in her wheelchair."
3. "Staff away day. Lunch must be safe for coeliacs. Step-free everywhere, please."
4. "A hall, a coach and lunch for our volunteers. Two can't eat gluten at all, and one can't do stairs."
5. "Family day. My two boys have coeliac disease, so no gluten in the lunch, please. Grandad is in a wheelchair."
6. "Trip for our walking group. Three members have coeliac disease, so lunch has to be safe for them. One uses a mobility scooter."
7. "Please sort out a day out for the choir. No gluten in the lunch: it makes our conductor ill. We need step-free access."
8. "A treat for our carers. Lunch must be gluten-free, two of them are coeliac. Mrs Okafor can't climb stairs."
9. "Reunion of the old rowing club. Two of us can't have any gluten. There's a wheelchair user in the party."
10. "Year-end day for the allotment society. Gluten-free lunch, please, that's a medical need. One member uses a walking frame and can't do stairs."
11. "Retirement party for our head gardener. Two guests are coeliac, so the lunch has to be gluten-free, and one guest is in a wheelchair."
12. "We're a book club. Gluten makes Ines very unwell, so please find a lunch she can eat. Her sister uses a wheelchair."
13. "Day trip for the bell ringers. Coeliacs in the group: four. Steps are a problem for two of us."
14. "Thank-you day for the food bank volunteers. The lunch must not contain gluten. We have one wheelchair user."
15. "Outing for our quilting circle. One lady has coeliac disease, and one can't manage stairs."

Without a dietary need: "Our spring outing. Nothing special needed, we eat everything." and "Day out for the football team.
Plenty of food, please."

**Rounds 3 to 5, after the review: who decides which supplier?** The review ran the demo's `swap` question (hall booked,
Harbour silent, Vale booked, the Mill refused; Green Table and the bakehouse left), a state nobody had probed, and got NONE.
The planner sent the same prompt, character for character, and got Green Table. **At temperature 0 this runner doesn't always
repeat itself**, so a question can sit on an edge and look settled; 20 draws at temperature 0.7 show how settled it is. The
old prompt gave NONE in 6 of 20.

The marks for each round were written down before it ran.

| Round | Design | Result | Why it failed |
|---|---|---|---|
| Cause, 40 calls, five wordings | The old prompt with one thing changed at a time | Old prompt 4 of 5. Without the line about the Mill 5 of 5, and every sentence then compares the suppliers that are left | Of the 20 draws, 14 wrote their one sentence about the Mill, and all 6 wrong ones are among them. Nothing about Green Table had been said when the choice came |
| 3, 65 calls | "So far" lists only what is booked | Demo's wording 13 of 13 states, five fresh wordings 30 of 30, NONE 10 of 10. **An unseen supplier list: 8 of 10, mark 9** | One sentence can still weigh one supplier and forget the other: "The Old Oven serves roast meats ...", so NONE, with a vegan kitchen on the list |
| 4, 43 calls | A verdict on every supplier, once per need | Two unseen lists 15 of 15. **The demo's lunch 13 of 20 draws, mark 19. No special need: 0 of 5, mark 4** | The model read a need out of the first offer: the Mill cooks hot lunches, so "the request needs a hot lunch", and Green Table's buffet is cold |
| 5, 215 calls | **The design in this plan:** needs from a list, no supplier in sight, code compares | below | – |

All three failures are one: the model worked out what the request needs while looking at what somebody offers.

**Round 5, the prompt of section 8.** "Right" means exactly the needs that a person would tick; a lift for somebody who "can't
do stairs" isn't scored either way.

The first run of 58 calls had the items described as things ("no stairs on the way in or inside"): lunch 20 of 20 draws, coach
10 of 10, no special need 15 of 15, but the hall only 6 of 10, because the model had to get from "wheelchair" to "stairs" by
itself. With every item described by who needs it, in two more runs of 119 and 38 calls:

| Check | Result | Mark |
|---|---|---|
| The demo's wording on 13 March: hall, coach and lunch | **3 of 3** | 3 |
| The same, hall: 20 draws at temperature 0.7 | **20 of 20** | 19 |
| The same, coach and lunch: 10 draws each | **20 of 20** | 19 |
| The demo's wording on 20 March (`swap`), all three lists | **3 of 3** | 3 |
| The same: 10 draws each at temperature 0.7 | **30 of 30** | 29 |
| Five fresh wordings on 20 March, lunch | **5 of 5** | 4 |
| Five fresh wordings (11–15), all three lists | **15 of 15** | 14 |
| Ten requests with other needs, all three lists | **28 of 30** | 27 |
| The same: the request's own need found | **9 of 10** | 9 |
| The ten old wordings: gluten-free found, so the bakehouse is never asked | **10 of 10** | 10 |
| Five requests without a special need, all three lists: nothing ticked | **15 of 15** | 14 |
| The naive reply with the new system message, demo's wording and 11–15: coach left out | **6 of 6** | 5 |

The two misses: "The twins are three and can't sit in a normal seat yet" also ticked `STEP_FREE`; and for "Half of us wear
hearing aids, so we need a hall with a loop." the answer ran on until the 300 tokens were used up. That is a failed answer, so
the plan would be called off and undone: a limit for the README, not tuned away.

These two dates with three questions each are everything the demo asks the model, apart from the naive reply: nothing that
happens during a plan changes a question. With the needs right, code does the rest: gluten-free leaves the Mill and Green Table, so 13 March is called off and 20 March
ends with Green Table. So the correct NONE answers of the first version are now a comparison in code.

### The recovery design (a throwaway Java prototype of the ledger, the workflow and the suppliers' contract)

Temporal SDK 1.42.0 with Spring Boot 4.2.0's versions, no model: random or scripted choices.

| Run | Result |
|---|---|
| The cases of C1–C4 on the in-memory server | As section 5 declares. One more case, an activity that completes just as the plan is cancelled, hung because of the test server (section 9) |
| 300 random plans | 143 complete, 157 undone, 30 of them with a person needed; report and suppliers agreed in all 300 |
| **`kill -9`** twice on the real dev server: after Harbour committed, then in the middle of its cancellation | The third worker finished: one booking and one cancellation per key, nothing stands |
| **The call-off during the last undo** (section 8's second look at the cancel request), dev server | One plan steered into that moment: without the second look, the call-off was accepted and then ignored, all three bookings kept; with it, `CALLED_OFF` and nothing stands |
| The same at random: 200 plans with a silent Harbour, half of them aimed at that moment | 93 were called off during the last undo. None was ignored, no report was wrong, none hung. (The same run without the second look showed the fault too, and hit its time limit before it could be counted) |
| 120 plans called off at random moments, dev server | 35 had completed, 85 were undone; no report disagreed with the suppliers, none hung |

With one rule broken at a time:

| Broken | Caught by |
|---|---|
| Registered after the call | C1, C2, C3; 20 of the 300 random plans wrong |
| A new key per try | C1, C2, C3; 236 of 300 |
| Unanswered entries not undone | C1, C2, C3; 91 of 300 |
| No mark for an unknown key | **Only C3.** The random plans don't cancel, so they can't see it |
| Undo inside the cancelled scope | Only C3: both bookings stay |
| The walk stops at a stuck undo | C4; 4 of 300 |
| Order not reversed | Only C1's order check |
| The cancel request looked at only before the undo | Only C3's second run (tried on the dev server, above) |

**Not probed:** the demo through HTTP, and `Spend` across a crash (C6 covers it).

## 14. Open questions, with recommended answers

1. **Three classes of failure instead of the catalogue's four?** Recommended: yes. With a key and an undo that copes with
   "never happened", nothing would be done differently for the fourth. The README shows the four and why two merge.
2. **Should `kill -9` be in a test, not only in the demo?** Recommended: no. The test would have to start the app as a child
   process. `kill()` covers the same moments, and the demo shows the real thing.
3. **Is a cancelled workflow showing as "Canceled" in the UI misleading, since its undo ran?** Recommended: leave it; the
   `view` query tells the rest. A signal instead of Temporal's cancel would close as "Completed", but then an operator's
   `temporal workflow cancel` would be a second path to keep right.

## 15. Left out on purpose

- **Asking all three questions before the first booking.** It would save an undo when nobody offers what is needed. In a
  longer job later questions depend on earlier results, and C5 shows what happens when the model fails in the middle.
- **Letting the model choose between suppliers that both meet the needs.** Any answer would do, so it would only add a call.
- **Partly kept plans** ("keep the hall, I'll bring sandwiches"): a decision for a person, so `human-in-the-loop`.
- **Asking whether an unknown booking happened:** `personal-assistant`.
- **Retrying a stuck undo later, or a ticket for it:** one line in "Laptop vs production".
- **Undos in parallel:** one slow supplier holds up the others for at most about a minute and a half. Order is easier to
  follow on screen.
- **A model that plans the recovery.** It would have to know what may still be booked, and that is what the ledger is for.
- **Cancellation fees, prices, sign-in, streaming, a web page, Postgres.** No demo step needs them.
