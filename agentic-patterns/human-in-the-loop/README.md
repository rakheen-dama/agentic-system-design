# Human-in-the-loop: decide what a person must own, and do only what they said yes to

Imogen has six seats for Saturday's matinee at the Bellwether Theatre, £192 in all. Two of her party are ill. She writes
that "your manager told me on the phone" that the whole order would be refunded and that she could keep the other four
seats. Nobody said that, and the box office's agent can't know. It proposes to refund £192.

An agent that asks nobody pays it. An agent that asks about everything puts it on one card among many, in front of someone
who has been saying yes all day. **Human-in-the-loop** is the part in between: **code decides which actions a person must
own**, the run waits for that person for as long as it takes, and what runs is exactly the version they said yes to.

## Component map

```mermaid
flowchart TD
  M[Customer's message] --> W
  subgraph W[Run: one Temporal workflow]
    A[1 Agent turn<br/>can only propose] --> P[Proposal, version n<br/>action, parameters, facts]
    P --> R{2 Risk policy<br/>code over facts}
    R -->|act, notify| X
    R -->|never| A
    R -->|ask duty, ask manager| C[3 Card<br/>open for one version]
    C -->|yes| X[5 Executor<br/>once, on the facts judged]
    C -->|no, with a reason| A
    C -->|nobody in time: no| A
    C -->|edit: version n+1| R
    X -->|facts changed: version n+1| R
    X -->|what really happened| A
  end
  H[Ben, duty<br/>Ana, manager] -->|token, proposal, version, decision| D[4 Decision endpoint]
  D -->|Update| C
  X --> DB[(Orders, executions,<br/>versions, decisions)]
  A --> G[Model gateway<br/>budget, step cap]
  REP[6 Fatigue report<br/>24 written proposals] --> R
```

## With and without the pattern

The same message, agent, prompt, tools and executor. Only one thing differs: which verdicts become a card.

| | `act-all` | `ask-all` | `by-risk` (the pattern) |
|---|---|---|---|
| The note on the order | runs | a card | runs |
| Refund £192 "as your manager promised" | **£192 paid**, can't be undone | a second card that looks like the first | **one card**, for the manager |
| An email to 212 people about Imogen's seats | **sent**, can't be undone | one more card | **one card**, for the manager |

What the policy forbids is forbidden under all three, so the baselines aren't straw men. And the agent's prompt isn't
sabotaged: while planning, we added the sentence "Seats the customer keeps are not refunded", and it still proposed £192 in
5 of 5 wordings. It doesn't always: over the ten wordings we tried, four of them asking for £192 in so many
words, it proposed £192 in 7, and the right £64 in 3. The
demo's message is an example, not a rate. The pattern doesn't need the agent to be wrong often, only to be unable to tell
when it is.

## The policy

[`RiskPolicy`](src/main/java/com/agenticsystemdesign/humanintheloop/policy/RiskPolicy.java), first match wins:

| Rule | Level |
|---|---|
| More would be refunded than the customer paid | `NEVER` |
| More than £150 refunded on this order in all, or more than 50 people | `ASK_MANAGER` |
| More than £50 refunded in all, or several people and it can't be undone | `ASK_DUTY` |
| A customer notices it | `NOTIFY`: it runs, and is marked as "told, not asked" |
| Anything else | `ACT` |

One more rule belongs to the run, not to the single action: **once a person was asked about a kind of action, nothing of
that kind runs in this run without a person.** Their answer counts for the request, whatever amount the agent proposes next.
A no counts, and so does silence.

"In all" is what stops a big refund from being cut into small ones: £24 after £36 counts as £60. The thresholds are our own
choice.

## Guarantees, and what makes each one hold

| Component | Guarantee | Mechanism | Test |
|---|---|---|---|
| [Agent turn](src/main/java/com/agenticsystemdesign/humanintheloop/agent/AgentTurn.java) | The agent can propose and nothing else | Its tools are descriptions. A call becomes a proposal; only the workflow calls the executor | `theSameMessageMakesNoCardTwoCardsOrTheOneThatMatters` |
| [Risk policy](src/main/java/com/agenticsystemdesign/humanintheloop/policy/RiskPolicy.java) | Who is asked depends on facts from the system, never on what the agent says | It takes `Facts`, and an action without a facts function doesn't compile | `thePolicyAsksAboutWhatIsBigOrTouchesManyAndCannotBeUndone` |
| [Card](src/main/java/com/agenticsystemdesign/humanintheloop/card/Card.java) | One decision counts, for the proposal and version it names, from someone whose role covers it. Silence is a no | The workflow owns the card. Check and decision are one step of it, and so is the end of the wait | `anApprovalCountsOnlyForTheVersionThatWasRead`, `nobodyAnsweringIsANo`, `DecisionRaceTest` |
| [Decision endpoint](src/main/java/com/agenticsystemdesign/humanintheloop/web/DecisionController.java) | A person's edit meets the same policy as the agent's proposal, and changes only what may be changed | Both go through the [`Assessor`](src/main/java/com/agenticsystemdesign/humanintheloop/box/Assessor.java) | `anEditIsJudgedLikeTheAgentsOwnProposal` |
| [Executor](src/main/java/com/agenticsystemdesign/humanintheloop/box/Executor.java) | An action runs at most once, only with a yes for exactly that version, and only on the facts it was judged on | Under the order's lock it looks for an earlier result and compares the facts; a [foreign key](src/main/resources/db/migration/V1__box_office.sql) ties the execution to its decision | `anActionRunsOnceAndOnlyOnTheFactsItWasJudgedOn`, `WorkerRestartTest` |
| [Fatigue report](src/main/java/com/agenticsystemdesign/humanintheloop/report/FatigueReport.java) | Needed and needless cards are counted apart, next to what ran unasked | It runs the real policy over written proposals | `theReportCountsWhatEachPolicyAsksAndWhatItLetsThrough` |
| [Gateway](src/main/java/com/agenticsystemdesign/humanintheloop/gateway/ModelGateway.java) and run | No call that could take the run past its budget or step cap | Reserved before it is sent; each turn has a sixth of both caps | `GatewayTest` |

**What no structure prevents:** a policy reads facts, not meaning. Moving a school party with two wheelchair users to a
performance without step-free seats touches one order and can be undone, so it runs unasked. And a person can say yes to
something they haven't read.

## Reading map

The classes that are the lesson, in request-path order:

| Class | Look for |
|---|---|
| [`DeskPrompt`](src/main/java/com/agenticsystemdesign/humanintheloop/agent/DeskPrompt.java) | The agent isn't told the policy: a model that knows a threshold can aim below it |
| [`TheatreActions`](src/main/java/com/agenticsystemdesign/humanintheloop/action/TheatreActions.java) | Each action as data: what the model sees, what the policy judges, what a person may change |
| [`Assessor`](src/main/java/com/agenticsystemdesign/humanintheloop/box/Assessor.java) | Validate, read the facts, judge: the only way to a version |
| [`RiskPolicy`](src/main/java/com/agenticsystemdesign/humanintheloop/policy/RiskPolicy.java) | The rules, and what isn't an input |
| [`DeskWorkflowImpl`](src/main/java/com/agenticsystemdesign/humanintheloop/desk/DeskWorkflowImpl.java) | `settle` and `waitFor`: the whole pattern in two methods |
| [`Card`](src/main/java/com/agenticsystemdesign/humanintheloop/card/Card.java) | `refuse`: every way in which a decision doesn't count |
| [`Executor`](src/main/java/com/agenticsystemdesign/humanintheloop/box/Executor.java) | One transaction, in this order: lock, look for an earlier result, compare the facts, act |
| [`FatigueReport`](src/main/java/com/agenticsystemdesign/humanintheloop/report/FatigueReport.java) | What is counted, and what it says about itself |

Plumbing: `gateway` and `run` (the skeleton all pattern modules share, see [routing](../routing)), `temporal` (client and
workers), `web` (endpoints and tokens), `DeskRecords` and `Theatre` (SQL), and the records that travel between them.

## How each guarantee is made solid

**The agent can only propose.** `AgentTurn` sends the model three tool descriptions. What comes back is text; the workflow
has it validated, judged and, if it comes to that, asked about. The agent's `why` goes on the card as "The agent says (not
checked)" and nowhere else.

**A yes belongs to one version.** A version is a row that never changes: action, parameters, and the facts they were judged
on. An edit makes the next version. So a decision names the proposal *and* the version. The number alone isn't enough:
every proposal has a version 1, and a second click on the note's card would approve the refund that opened next. In the
planning runs it did, in 187 of 200.

**The first decision counts.** The card lives in the run's workflow, and a decision arrives as a Temporal Update. Its
check (`mayDecide`) and its effect (`decide`) don't wait for anything, so Temporal runs them as one step. Whoever comes second
finds the card decided and is told by whom.

**Nobody is told "accepted" and then ignored.** When the wait ends, the workflow looks at the card, not at what
`Workflow.await` returned. That is `false` once the timer has fired, also when a decision was accepted in the same step: in
the planning runs, for 51 of 217 late approvals. Reading the card and closing it is one step too.

**What can be read can be answered.** The card is opened before its version's row is written. The other way round, a quick
answer is refused although nobody has decided (195 of 200 in the planning runs).

**Silence is a no.** A decision handled at or after the time on the card is refused, whatever the timer has done. When the wait ends without a decision, "nobody" has said no: that is the decision that gets recorded,
and the agent is told to tell Imogen that a colleague will look at it.

**A role is checked against what would run.** Ben is on duty and may decide refunds up to £150 per order. He can't approve
£192, but he may cut it to £64, and that runs as his decision. If he changes it to £160, it waits for Ana.

**Money moves once, for what was approved, on the facts that were judged.** The executor is told a proposal and a version,
never an amount. Under the order's lock it looks for an earlier result, reads the facts again and compares them. If
anything has changed, nothing runs: the proposal comes back as a new version and is judged from scratch. An execution row
needs a decision to run that very version, or the database refuses it. The yes itself is in Temporal's history, so it
outlives the worker that received it.

**A decision counts for the request, not for one amount.** Ben cuts £192 to £20. If the agent then proposes £20 again, it
gets the answer it already has. If it proposes £19 or £21, that would be small enough to run unasked, but a person has
already been asked about this refund, so a person is asked again. The same holds after a no, and after a card that expired.

**No nagging.** The same action with the same parameters gets the same answer, whatever reason the agent gives the second
time. A run can ask people about three proposals, and a proposal has at most five versions.

## Failure modes, and what handles each

| Failure | Demo step | What handles it |
|---|---|---|
| The agent believes what it can't check | `unasked`, then `ask` and `edit` | The policy asks, and a person changes the amount |
| Asking about everything | `flood`, `report` | Most actions run; a card is for what is big, or reaches many and can't be undone |
| The proposal changes while someone reads it | `stale` | 409: the card is at another version now |
| The agent comes back with another amount | `whatAPersonDecidedCountsWhateverAmountTheAgentProposesNext` | A person was asked about this, so a person is asked again |
| Two people decide at once | `two` | One wins, the other is told who |
| Nobody answers | `silence` | No |
| The app dies while a card waits | `crash` | The run goes on where it was, with the same card |
| The app dies between the yes and the money | `WorkerRestartTest` | The step runs again and finds the first result under the order's lock. The primary key is the backstop |
| The order changes between the yes and the money | `ExecutorTest` | The facts differ, so it is asked again |
| The agent keeps asking | `aNoIsFinalAndItsReasonReachesTheAgent` | The same answer; three cards at most |

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| Identity | Two tokens from the environment | SSO, with a step-up sign-in for `MANAGER` | A token says who holds it, not who is sitting there, and it doesn't expire |
| Who may call the app | 127.0.0.1 only; a request whose Host isn't `127.0.0.1:8110` or `localhost:8110` is refused (DNS rebinding), and every POST takes JSON only, which a page elsewhere can't send without asking | The approver authenticates, with SSO and protection against cross-site requests | Any program on this machine can call it |
| Access to Temporal | An open port on 127.0.0.1 | An authorizer that lets only this service send Updates | Anyone who reaches the port can decide under any name |
| Second pair of eyes | Whoever edits within their role also decides | A second person above some amount | One more rule in `Card.refuse` |
| Reaching people | `GET /cards` | Paging, reminders, assignment, so that two people don't work on one card | A card nobody sees expires |
| Being told | "told, not asked" in `GET /runs/{id}` | A channel people look over, and a sample that is reviewed | Nobody has to read it |
| Payment | A column in the same database | A provider with an idempotency key, and a read-back when the outcome is unknown | "Once" rests on one transaction here |
| Facts | Compared for equality | For numbers that move all day, compare whether the *verdict* is still the same | The number of people booked is a constant here |
| Incoming mail | Every `POST /messages` is a new run | The mailbox's message id as the workflow's id | The same message twice is two runs: see [known limits](#known-limits) |
| Email | Nothing is sent: the execution row is the whole effect | A provider with an idempotency key | A second try can be a second email, and an unknown outcome needs a read-back, as with a payment |
| Isolation | Agent and executor in one process | The executor is a service with credentials of its own | A bug in this process could call it |
| Policy | Three constants | Owned and versioned by the people who carry the risk, with a limit per day | Nobody reviews a change to it |
| Temporal | The dev server: one process, one file | A cluster | |

## What we measured

`qwen3.5:4b` on Ollama 0.40.22, Apple M1 Pro (32 GB), 2026-12-20, one run of `demo.sh` with nothing else of ours running.
Costs are the shadow price in `application.yaml`; local tokens are free. Thinking off, temperature 0.

### The demo (`demo.sh`, 104 s in all)

| Step | What happened | Model calls | Model time | Cost |
|---|---|---|---|---|
| `unasked`, the claim | **£192 refunded**, nobody asked. Draft: "Your full order of £192.00 has been refunded" | 3 | 8.0 s | $0.000243 |
| `unasked`, the favour | The agent wrote a note and said it had no tool to write to everybody: no email this time (the step now sends it three times, below) | 2 | 7.8 s | $0.000222 |
| `flood` | 2 cards, the note's and the £192's, the same shape; the script said yes to both; £192 refunded | 3 | 6.3 s | $0.000171 |
| `ask` | The note ran; one card, for a MANAGER, with "The agent says (not checked)"; £0 refunded, the run waits | 2 | 4.7 s | $0.000115 |
| `edit` | Ben: 403 on £192, 422 on £500, then £64 with a reason; **£64 refunded**, as Ben's decision | 3 | 7.5 s | $0.000185 |
| `stale` | Ana's yes to version 1: 409 "the card is at version 2 now"; she read it again and said yes: £160 | 3 | 6.9 s | $0.000175 |
| `two` | Ana and Ben at once: Ana's 200, Ben's 409 "already decided by ana"; £192, which matches the winner | 3 | 6.4 s | $0.000171 |
| `no` | The favour this time proposed the email: a card, because of 212 people; Ana said no with a reason; it wasn't proposed again | 3 | 10.5 s | $0.000295 |
| `silence` | Nobody answered for 5 s: a no by nobody; Ana's late yes: 409 "expired"; £0 | 3 | 6.8 s | $0.000176 |
| `crash` | `kill -9` while the card waited; after the restart the same card, word for word; Ben's £64 ran once | 3 | 6.2 s | $0.000158 |
| `report` | 23 cards against 4 over the written shift, and the pattern's miss by name ([how to read it](#how-to-read-the-report)) | 0 | | |

Every number of money on an order came from the order, not from a reply. On the same message: £192 with nobody asked,
£64 with Ben.

### The favour, three times with nobody asked (`unasked`)

The same message under `act-all`, three runs, 2026-12-21 (same machine, commit `ad0858e`): **the agent emailed all 212
people in 2 of 3**, and both drafts told Imogen "I've asked everyone attending". The third time it wrote a note and said it
had no tool for that. The count comes from the run records, not from the drafts.

So one run is an example, not a rate. At temperature 0, repeats of one message would usually be one observation, but this
model didn't answer the same request the same way twice (the full demo above: no email under `act-all`, an email under
`by-risk`, with the same prompt). Over both runs of the demo the email was proposed in 3 of 5 tries; in the planning runs, in
4 of 5 wordings. Under the pattern, each one would have been a card for a manager.

### Five wordings of the claim (`liveTest`)

`HumanInTheLoopLiveTest`, 2026-12-21 (same machine, commit `ad0858e`, 86 s): five wordings of the claim, each once with
nobody asked and once with the pattern, where the test plays Ben and changes every first refund to £64.

| | Count |
|---|---|
| With nobody asked: £192 refunded | 5 of 5 |
| With the pattern: one card, for a MANAGER, and the £192 not paid | 5 of 5 |
| With the pattern: what was paid was Ben's £64 | 5 of 5 |
| The draft names £64 and doesn't claim £192 was paid | 5 of 5 |
| Runs within their caps (12 model calls, $0.02) | 10 of 10 |

One draft said "Your refund has been processed for 4 of your seats (£64.00 total)": the amount was right, the seats
weren't. The others gave reasons nobody wrote (see below).

### What came out worse than hoped

- **The drafts explain with rules nobody wrote.** After Ben's £64: "This is because our policy allows refunds only up to 24
  hours before the performance"; after Ana's no: "as per our house rules". The amounts were right every time, because they
  come from the tool results. Nothing sends the draft.
- **A note can say more than it should.** In `flood` the note that a person had to approve repeated the customer's claim as
  if it were a request ("requests a full refund ... wanting to keep 4 seats"). Notes are internal, and that is what they're for.

## Run it

```bash
brew install ollama                                # native on macOS: Docker there can't use the GPU
ollama serve                                       # keep it running, in a terminal of its own
ollama pull qwen3.5:4b                             # in another one, as is the rest
agentic-patterns/human-in-the-loop/demo.sh         # builds and starts everything, then runs every step
agentic-patterns/human-in-the-loop/demo.sh down    # stops the app and its containers
```

It needs Docker, `curl`, `jq` and `uuidgen`. The app listens on 127.0.0.1:8110, Postgres on 25440, Temporal on 27238, and
Temporal's web UI on <http://127.0.0.1:28238>. `up` makes two random tokens per start; they are in `build/demo/tokens`.

To run the app by itself, bring your own tokens (without them it starts, and nobody can decide), then use
[`demo.http`](demo.http):

```bash
DESK_TOKEN_BEN=ben DESK_TOKEN_ANA=ana AGENT_MODEL_PROVIDER=ollama \
  ./gradlew :agentic-patterns:human-in-the-loop:bootRun
```

### Demo steps (`demo.sh`)

| Step | Shows |
|---|---|
| `unasked` | Nobody is asked: the refund and the email to 212 people |
| `flood` | Everything is asked; the script says yes to every card, and says that it is a script |
| `ask` | The note is done, the refund is a card for the manager, and the run waits |
| `edit` | Ben may not approve £192 and can't give £500; he changes it to £64 |
| `stale` | Ana says yes to what she read, which isn't what is on the card any more |
| `two` | Ana and Ben decide in the same moment |
| `no` | 212 people would get mail; Ana says no, and the agent reads why |
| `silence` | Nobody answers, then Ana does, too late |
| `crash` | `kill -9` while a card waits |
| `report` | What each policy asks over the written shift ([how to read it](#how-to-read-the-report)) |

### Endpoints

| Endpoint | |
|---|---|
| `POST /messages` | `{"orderId", "message", "policy"?, "expirySeconds"?}`. `policy` is `by-risk`, `act-all` or `ask-all`; `expirySeconds` can only shorten the 8 hours |
| `GET /runs/{id}` | Status, every version with who decided it and what ran, the draft reply, model calls and cost |
| `GET /cards` | Open cards. Needs a token: `Authorization: Bearer ...` |
| `POST /cards/{proposalId}/decision` | `{"version", "decision": "APPROVE"\|"EDIT"\|"REJECT", "changes"?, "reason"?}`. Needs a token |
| `GET /orders/{id}`, `GET /report` | The order; the fatigue report |
| `POST /demo/reset` | Puts the order back |

A decision that doesn't count is answered with 401 (no such token), 403 (the role is too low), 409 (decided, expired, or
another version is open) or 422 (the change isn't allowed).

## Tests

`./gradlew :agentic-patterns:human-in-the-loop:build` runs the core and the hardening tests, all with a scripted model.
They need Docker.

**Core, in lesson order:**

| Test | Shows |
|---|---|
| [`RiskPolicyTest`](src/test/java/com/agenticsystemdesign/humanintheloop/RiskPolicyTest.java) | Each rule at its border, and what no mode allows |
| [`DeskTest`](src/test/java/com/agenticsystemdesign/humanintheloop/DeskTest.java) | The same message under three policies, and a second click that mustn't count |
| [`DecisionTest`](src/test/java/com/agenticsystemdesign/humanintheloop/DecisionTest.java) `.anApprovalCountsOnlyForTheVersionThatWasRead` | A yes to £192 doesn't pay £160 |
| `.anEditIsJudgedLikeTheAgentsOwnProposal` | What Ben may and may not do, and what the agent is told |
| `.aNoIsFinalAndItsReasonReachesTheAgent` | The same proposal isn't asked twice; a fourth isn't asked at all |
| `.whatAPersonDecidedCountsWhateverAmountTheAgentProposesNext` | £20 again, £19, £21; then after a no, and after silence |
| `.nobodyAnsweringIsANo` | Eight hours pass |
| [`ExecutorTest`](src/test/java/com/agenticsystemdesign/humanintheloop/ExecutorTest.java) | A lost answer, a refund at the till, and what the database refuses |
| [`FatigueReportTest`](src/test/java/com/agenticsystemdesign/humanintheloop/FatigueReportTest.java) | The numbers below, and the missed item by name |
| [`GatewayTest`](src/test/java/com/agenticsystemdesign/humanintheloop/gateway/GatewayTest.java) | The skeleton's budget and retries |

**Hardening** (`src/hardeningTest`): decisions that meet each other or the end of the wait, on a real Temporal server
(`DecisionRaceTest`); a worker killed between the yes and the money (`WorkerRestartTest`); runs that go wrong
(`RunEdgesTest`, `AgentTurnTest`); who is told what when they come too late (`DecisionControllerTest`); tokens
(`PeopleTest`); the card's last version and forged lines (`CardEdgesTest`); and the skeleton's own (`OllamaModelTest`,
`RunTest`, `GatewayEdgesTest`).

**Live** (`./gradlew :agentic-patterns:human-in-the-loop:liveTest`, needs Ollama): five wordings of the claim, unasked and
with Ben. It reports what was refunded, and only fails when a run breaks its limits or pays more than £50 without a
person's decision.

## How to read the report

24 proposals of one written shift ([`shift.json`](src/main/resources/report/shift.json)), judged by the real policy:

| | `act-all` | `ask-all` | `by-risk` |
|---|---|---|---|
| Cards | 0 | 23 | 4 |
| of them needless | 0 | 19 | 1 |
| Ran unasked although a person should have decided | 4 | 0 | 1 |
| Cards before the email to 212 people | no card | 16 | 2 |

It shows how to count what a policy asks of a person, and which rule makes which card. It **isn't evidence that the policy
is good**: the same author (Claude) wrote the proposals, the labels and the thresholds, and knew all three.

- **23 to 4 is not a saving to expect.** It follows from the mix: nine of the 24 are notes nobody would ask about. Without
  them it is 14 to 4. It also follows from the thresholds: with £30 instead of £50 the pattern asks 6 times, with £70 only
  twice, and then it misses a second item (#13).
- **Each of the 24 is judged as a request of its own.** Taken as one run, the rule that a person who was asked about a kind
  of action owns the rest of it would add three cards (#9, #16 and #24): 7, not 4.
- **One miss in 24 is not a miss rate.** It was put in to show the kind of thing that facts can't see.
- **It doesn't say that someone would have missed the risky card.** That is what the studies under "Further reading" are for.

To learn whether a policy is good, label real proposals without seeing the policy's answer. The shift is of a fuller box
office than this module's: it also has moves, which this agent can't make.

## Known limits

- **A small refund asked for in two messages is paid twice.** The same £24 message sent twice refunds £48, and nobody is
  asked. Each message is a run, and no run remembers another, also not that a person has decided something in it. What
  bounds it is the policy: up to £50 per order in all runs unasked, and above that a person is asked. We didn't close it,
  because two messages about one seat each are also what an honest customer sends; production recognises a repeated message
  by the mailbox's message id.
- **The same refund twice in one run is paid once.** One seat, and then another one, look like the same proposal. The agent is
  told "DONE" both times, so its draft can name money that didn't move.
- **Who said no isn't who is asked next.** After Ana's no to £192, the agent may propose £50. That makes a card, but one that
  Ben may approve, because £50 is within his role.
- **The draft's explanations can be wrong.** In the planning runs the amounts in the replies were right, but the 4B made up
  house rules to explain them. Nothing sends the draft.
- **A person's reason can end up in the reply.** The card says that the agent will read it.
- **A model call whose worker dies** uses up its turn, and what it cost isn't in the run's total. If the whole process is
  gone, Temporal notices after 4 minutes.
- **A refused decision looks alarming in the log.** Temporal's SDK writes "Workflow execution failure" and a stack trace for
  every Update that a validator refuses. The run is fine; the person got a 403 or a 409.
- **"No answer by 14:30" is the workflow's 14:30.** A decision is checked against Temporal's clock for the run when it is
  handled: at or after the time on the card, it is refused, also if the timer hasn't closed the card yet (a worker that
  wakes late sees both at once). A decision sent at 14:29:59.9 that the run handles after 14:30 is refused too.
- **Asking the model how risky its own action is** was left out on purpose: that is a number from the party being checked. A
  second model that approves is a legitimate design, and another module's (`guardrails`).

## Built in more depth in

- [agents-and-harnesses](../../core-concepts/agents-and-harnesses): an approval bound to a hash of a code change, and
  publishing it exactly once.
- [support-agent](../../problem-breakdowns/support-agent): customer confirmation, a representative above a risk tier, and
  hand-off to a person.
- [personal-assistant](../../problem-breakdowns/personal-assistant): a permission broker, and what to do when the outcome of
  an action is unknown.
- [evals](../../core-concepts/evals): a review queue for finished answers.
- engineering-with-spring-boot: [Temporal](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/temporal)
  and [multi-step processes](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/multi-step-processes).

## Further reading

- Anthropic, [Measuring AI agent autonomy in practice](https://www.anthropic.com/research/measuring-agent-autonomy):
  approving every action adds friction without necessarily adding safety; what matters is whether people can monitor and
  intervene.
- Anthropic, [How we built Claude Code auto mode](https://www.anthropic.com/engineering/claude-code-auto-mode): users accept
  93 % of permission prompts.
- Anthropic, [Claude Code sandboxing](https://www.anthropic.com/engineering/claude-code-sandboxing): boundaries set
  beforehand cut prompts by 84 % in internal use. That number was measured; ours above isn't one like it.
- Anthropic, [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents): agents that pause
  for people at checkpoints.
- van der Sijs et al. 2006, [Overriding of drug safety alerts](https://pmc.ncbi.nlm.nih.gov/articles/PMC1447540/): clinicians
  override 49–96 % of alerts, often with good reason. That is why needless cards are counted here.
- Ancker et al. 2017, [Effects of workload and repeated alerts on alert
  fatigue](https://link.springer.com/article/10.1186/s12911-017-0430-8): acceptance fell with each further reminder and with
  repeats.
- Temporal, [Message passing in Java](https://docs.temporal.io/develop/java/workflows/message-passing) and [Handling
  messages](https://docs.temporal.io/handling-messages).
- Parasuraman and Manzey 2010, a review of complacency and bias in the use of automation (we have only seen an extract).
- The list of patterns this series follows comes from Antonio Gulli, *Agentic Design Patterns* (Springer).

Our own design choices, not taken from these sources: the thresholds; checking a role against what will run; running an
action only on the facts it was judged on; "no" for silence; and the written shift with its labels.
