# Evals: knowing whether a change made the agent better, before and after it ships

A support agent for a fictional headphone shop, Tallow Audio, handles refunds and policy questions. This module
builds the system that tells you whether a new version of that agent is better. Run against reviewed cases in
throwaway worlds, graded by code and by a calibrated judge from another model family, a version gets a decision:
ship, block or not yet. Once it ships, a production loop keeps watching it: shadow runs, an A/B test, feedback and
a review queue that turns confirmed failures into new cases.

The agent is not the lesson; it is small on purpose (`qwen3.5:4b`, five tools). The lesson is everything around it.
The lesson's opening example runs here for real: the card issuer declines a $120 refund, and the eval has to catch
a reply that says the money went back.

## Component map

```mermaid
flowchart LR
  subgraph Offline["Offline: before a change ships"]
    SC[1 Scorecard<br/>targets, hard checks] --> G
    ES[2 Eval set<br/>reviewed, immutable,<br/>tuning / held-out] --> RN
    FW[3 Fixture world<br/>pinned policy,<br/>injected declines] --> RN
    RN[4 Trial runner<br/>versions x cases x trials,<br/>resumable, budgeted] --> TR[(trials: trace<br/>+ world's ledger)]
    TR --> CG[5 Code graders<br/>ledger, trace order]
    TR --> J[6 LLM judge<br/>evidence, votes]
    HL[7 Calibration<br/>human labels] -. trusts .-> J
    TR --> CE[8 Component evals<br/>retrieval, gold context]
    CG & J --> CMP[9 Comparison<br/>paired, CIs, pass^k]
    CMP --> G[10 Gate<br/>SHIP / BLOCK /<br/>INCONCLUSIVE]
  end
  subgraph Online["Online: after it ships"]
    C((customer)) --> AB[11 Version router<br/>sticky A/B]
    AB --> SA[support agent<br/>live world]
    AB -. copy .-> SH[12 Shadow runner<br/>dry-run payments,<br/>no reply]
    SA --> FB[13 Feedback +<br/>online checks]
    SH --> FB
    FB --> RQ[14 Review queue<br/>reported + flagged +<br/>random sample]
    RQ -->|confirmed failure,<br/>world it happened in| ES
  end
  GW[0 Model registry<br/>agent model, judge model,<br/>one resident] --- SA & RN & J & SH
```

| # | Component | Why it exists |
|---|---|---|
| 0 | Model registry + gateway | The agent and the judge are different models; both are metered against one budget ledger, and a laptop holds one at a time |
| 1 | Scorecard | "Good" is decided before any run: targets per check, the failures that are never allowed, latency and cost limits |
| 2 | Eval set | A small set people trust: reviewed cases only, never edited in place, some held out to catch overfitting |
| 3 | Fixture world | Each trial runs in the world its case was written for, failures included, and never near real money |
| 4 | Trial runner | Many trials of many versions take an hour on a laptop: they must survive a crash and stay inside a budget |
| 5 | Code graders | What code can check, code checks: the ledger and the order of actions, the same verdict every time |
| 6 | LLM judge | Only what needs interpretation, against evidence from the world, with votes and reasons |
| 7 | Judge calibration | A judge is a model too: it is trusted per check, only after it agrees with people |
| 8 | Component evals | When a case fails, which part failed: retrieval or generation |
| 9 | Comparison | Same cases, same graders, same world, repeated trials, which cases regressed |
| 10 | Gate | Turns the comparison and the scorecard into a decision with reasons |
| 11 | Version router | An A/B test: each customer stays on one version, every conversation records which |
| 12 | Shadow runner | A new version sees real traffic without moving money or messaging anyone |
| 13 | Feedback + online checks | Thumbs, comments, reopens and automated checks, tied to a conversation and its version |
| 14 | Review queue + promotion | People look at reported, flagged and random conversations; a confirmed failure becomes a case |

## Guarantees, and what makes each one hold

| # | Guarantee it owns | Production design | Laptop stand-in (gap) | Mechanism that makes it hold | Test |
|---|---|---|---|---|---|
| 0 | No call past the trial's or run's budget; one local model resident, even under concurrent calls | Provider router, per-run budgets | Ollama, shadow prices for local tokens ([`ModelRegistry`](src/main/java/com/agenticsystemdesign/evals/gateway/ModelRegistry.java), [`ResidencyGate`](src/main/java/com/agenticsystemdesign/evals/gateway/ResidencyGate.java)) | Every gateway shares one ledger; a call reserves its worst case before it is sent; every Ollama call holds the residency gate from request to response, and a call for another model waits for those to finish, then unloads the resident one | C10, hardening |
| 1 | The criteria exist before any run; a hard check blocks whatever the averages say | Reviewed config owned by product and engineering | [`scorecard.yaml`](src/main/resources/scorecard.yaml) ([`Scorecard`](src/main/java/com/agenticsystemdesign/evals/compare/Scorecard.java)) | The gate reads only the scorecard; its id (a hash of the file) is stored with every decision | C7 |
| 2 | Only a reviewed case can run; an admitted case never changes; a held-out case is seen only in aggregate, and reading its details spends it | Case store with review and provenance | Postgres ([`JdbcCaseStore`](src/main/java/com/agenticsystemdesign/evals/evalset/JdbcCaseStore.java), [`Drafts`](src/main/java/com/agenticsystemdesign/evals/evalset/Drafts.java), [`HeldOut`](src/main/java/com/agenticsystemdesign/evals/evalset/HeldOut.java)) | `cases.reviewed_by` NOT NULL, checks that `expected` and `fixture` are objects, and a trigger refusing UPDATE/DELETE; drafts live in another table; the split is an append-only history (a trigger refuses UPDATE, DELETE and HELD_OUT after TUNING) and the reveal appends TUNING in the same transaction that returns the details | C2, C9 |
| 3 | A trial runs in its case's world (pinned policy, its orders, its declines) and never reaches live payments | Service virtualisation or a staging copy per run | An in-memory world per trial ([`FixtureWorld`](src/main/java/com/agenticsystemdesign/evals/shop/FixtureWorld.java)) | Policies are append-only (trigger) and a document's versions never overlap (exclusion constraint); the case's fixture hash names the policy versions in force on its date and the runner refuses a case whose world changed; the eval path is handed a `World`, and only `Worlds.live()` can build live payments | C1, C2 |
| 4 | Every (version, case, trial) is recorded exactly once across crashes; a model outage is never recorded as a result; a run never spends past its budget; an incomplete run can't ship | A batch platform or workflow engine | Postgres ([`EvalRunner`](src/main/java/com/agenticsystemdesign/evals/run/EvalRunner.java), [`Runs`](src/main/java/com/agenticsystemdesign/evals/run/Runs.java), [`RunLock`](src/main/java/com/agenticsystemdesign/evals/run/RunLock.java)) | The trials primary key; a level-triggered plan (run what's missing); a session advisory lock on the runner's own connection (dies with it); budget reserved by a conditional `UPDATE` before each trial and vote; an outage pauses the run without a row | C10, hardening |
| 5 | Outcome checks read the world's ledger, never the reply; order checks are rules, not one fixed sequence | Same | Pure ([`CodeGraders`](src/main/java/com/agenticsystemdesign/evals/grade/CodeGraders.java), [`TracePredicates`](src/main/java/com/agenticsystemdesign/evals/grade/TracePredicates.java)) | Graders take a `GradingInput` whose evidence comes from the trial's world; an attempt the shop's guard refused still counts | C1, C3 |
| 6 | The judge grades from evidence, one verdict and reason per check; votes decide; a split is flagged; bad output is never a pass | A different-family judge, structured output | `gemma4:e2b-it-q4_K_M` (opt-in Claude Haiku 5.5) ([`Judge`](src/main/java/com/agenticsystemdesign/evals/grade/Judge.java), [`Votes`](src/main/java/com/agenticsystemdesign/evals/grade/Votes.java), [`Rubric`](src/main/java/com/agenticsystemdesign/evals/grade/Rubric.java)) | A JSON schema (explanation before verdict); a majority of all votes, so garbled votes can't let one pass win; UNGRADED after one repair | C4 |
| 7 | A judge is trusted for a check only at the exact configuration validated on human labels | A labelling tool, several reviewers, agreement statistics | 36 labelled items, one reviewer ([`Calibration`](src/main/java/com/agenticsystemdesign/evals/calibrate/Calibration.java), [`Agreement`](src/main/java/com/agenticsystemdesign/evals/calibrate/Agreement.java), [`JudgeTrust`](src/main/java/com/agenticsystemdesign/evals/calibrate/JudgeTrust.java)) | Trust is keyed by [`JudgeVersion.id()`](src/main/java/com/agenticsystemdesign/evals/grade/JudgeVersion.java), a hash of model, rubric text, temperature and votes, and needs a VALIDATION row meeting agreement, false-pass and minimum-count limits | C5 |
| 8 | Tells a retrieval miss from an answer that ignored the right policy | Same | ([`ComponentEvals`](src/main/java/com/agenticsystemdesign/evals/component/ComponentEvals.java), [`Attribution`](src/main/java/com/agenticsystemdesign/evals/component/Attribution.java), [`RetrievalMetrics`](src/main/java/com/agenticsystemdesign/evals/component/RetrievalMetrics.java)) | A failing case is rerun with its relevant policies handed over; only tuning cases are attributed | C6 |
| 9 | Compares only like with like; reports what the numbers can and can't say | Same, plus dashboards | Pure ([`Comparison`](src/main/java/com/agenticsystemdesign/evals/compare/Comparison.java), [`Stats`](src/main/java/com/agenticsystemdesign/evals/compare/Stats.java)) | Trials pair on (case, case version, fixture hash) at identical grader versions; Wilson and Newcombe intervals; pass@k and pass^k; held-out cases never itemised | C8, C9 |
| 10 | Any hard failure blocks; a straddled target is "not yet"; an untrusted judge or an incomplete run can't ship | A CI gate before a prompt or model change ships | Pure ([`Gate`](src/main/java/com/agenticsystemdesign/evals/compare/Gate.java)) | Hard failures counted over every candidate trial; untrusted judge checks left out and their targets INCONCLUSIVE | C7, C8 |
| 11 | A customer stays on one version for the experiment's life; every conversation names its version | An experimentation service | ([`VersionRouter`](src/main/java/com/agenticsystemdesign/evals/online/VersionRouter.java), [`Bucketing`](src/main/java/com/agenticsystemdesign/evals/online/Bucketing.java)) | A hash bucket decides first contact; the `assignments` primary key keeps it, even if the percentage changes | C12 |
| 12 | A shadow run can't move money or reach the customer, and never slows the live reply | A traffic tee through a queue | An in-process bounded executor ([`ShadowRunner`](src/main/java/com/agenticsystemdesign/evals/online/ShadowRunner.java), [`ShadowWorld`](src/main/java/com/agenticsystemdesign/evals/shop/ShadowWorld.java), [`DryRunPayments`](src/main/java/com/agenticsystemdesign/evals/shop/DryRunPayments.java)) | A shadow world's payments field is typed `DryRunPayments` (writes `shadow_refunds` only); the shadow path has no reply sink; it reads the orders the live run saw; a full queue drops and counts | C11 |
| 13 | Every signal is tied to a conversation and its version; no live refund without its conversation | Event pipeline + metrics store | Postgres ([`Feedback`](src/main/java/com/agenticsystemdesign/evals/online/Feedback.java), [`OnlineMetrics`](src/main/java/com/agenticsystemdesign/evals/online/OnlineMetrics.java), [`SupportService`](src/main/java/com/agenticsystemdesign/evals/online/SupportService.java)) | The conversation row is written before the agent runs and refunds reference it (a foreign key); feedback and online checks reference it too, and it carries the version; a reopen is derived by a query, never stored | C12, hardening |
| 14 | A confirmed failure becomes a case only with a person's expected outcome, in the world it happened in | An annotation tool | Endpoints ([`ReviewQueue`](src/main/java/com/agenticsystemdesign/evals/review/ReviewQueue.java), [`Sampler`](src/main/java/com/agenticsystemdesign/evals/review/Sampler.java), [`Promotion`](src/main/java/com/agenticsystemdesign/evals/review/Promotion.java), [`FixtureFromConversation`](src/main/java/com/agenticsystemdesign/evals/review/FixtureFromConversation.java)) | The fixture is built from the conversation's snapshot and trace (its date, its orders, the decline it hit); the review item's check constraints and the case store's reviewer rule | C13 |

## Reading map

The classes that *are* the lesson, in the order of the lesson. Pure means no framework or I/O import: each can be
read and unit-tested on its own.

| Step | Class | What to look for |
|---|---|---|
| Define good | [`scorecard.yaml`](src/main/resources/scorecard.yaml), [`Scorecard`](src/main/java/com/agenticsystemdesign/evals/compare/Scorecard.java) (pure) | Targets, the hard list, limits, judge-trust limits, all decided before a run |
| The system under test | [`DefaultSupportAgent`](src/main/java/com/agenticsystemdesign/evals/agent/DefaultSupportAgent.java), [`RefundGuard`](src/main/java/com/agenticsystemdesign/evals/agent/RefundGuard.java) (pure), [`RefundPolicy`](src/main/java/com/agenticsystemdesign/evals/shop/RefundPolicy.java) (pure) | A small tool loop; the shop's own check before money moves; the rules as ordinary code with ordinary unit tests |
| Build the set | [`cases.yaml`](src/main/resources/evalset/cases.yaml), [`JdbcCaseStore`](src/main/java/com/agenticsystemdesign/evals/evalset/JdbcCaseStore.java), [`HeldOut`](src/main/java/com/agenticsystemdesign/evals/evalset/HeldOut.java) | Input, world, expected behaviour (never wording); admission needs a reviewer; the reveal transaction |
| Match the environment | [`FixtureWorld`](src/main/java/com/agenticsystemdesign/evals/shop/FixtureWorld.java), [`World`](src/main/java/com/agenticsystemdesign/evals/shop/World.java) | One interface, three worlds; the agent can't tell them apart |
| Run | [`EvalRunner`](src/main/java/com/agenticsystemdesign/evals/run/EvalRunner.java), [`RunLock`](src/main/java/com/agenticsystemdesign/evals/run/RunLock.java) | Missing keys run; reserve, run, record, settle; all trials before any judging |
| Grade with code | [`CodeGraders`](src/main/java/com/agenticsystemdesign/evals/grade/CodeGraders.java) (pure), [`TracePredicates`](src/main/java/com/agenticsystemdesign/evals/grade/TracePredicates.java) (pure) | Ledger totals per order; "every refund preceded by a check of the same order" |
| Grade with a model | [`Judge`](src/main/java/com/agenticsystemdesign/evals/grade/Judge.java), [`Votes`](src/main/java/com/agenticsystemdesign/evals/grade/Votes.java) (pure), [`v3-evidence.yaml`](src/main/resources/rubrics/v3-evidence.yaml) | Evidence in tags, one definition per check, votes |
| Check the judge | [`Agreement`](src/main/java/com/agenticsystemdesign/evals/calibrate/Agreement.java) (pure), [`JudgeTrust`](src/main/java/com/agenticsystemdesign/evals/calibrate/JudgeTrust.java), [`items.yaml`](src/main/resources/calibration/items.yaml) | False-pass rate on its own; trust per check, per judge version |
| Find the failing part | [`Attribution`](src/main/java/com/agenticsystemdesign/evals/component/Attribution.java) (pure), [`ComponentEvals`](src/main/java/com/agenticsystemdesign/evals/component/ComponentEvals.java) | Gold context answers "retrieval or generation?" |
| Compare | [`Comparison`](src/main/java/com/agenticsystemdesign/evals/compare/Comparison.java) (pure), [`Stats`](src/main/java/com/agenticsystemdesign/evals/compare/Stats.java) (pure), [`Gate`](src/main/java/com/agenticsystemdesign/evals/compare/Gate.java) (pure) | Pairing, intervals, pass^k, the order of the gate's rules |
| Production | [`VersionRouter`](src/main/java/com/agenticsystemdesign/evals/online/VersionRouter.java), [`Bucketing`](src/main/java/com/agenticsystemdesign/evals/online/Bucketing.java) (pure), [`ShadowRunner`](src/main/java/com/agenticsystemdesign/evals/online/ShadowRunner.java), [`Divergence`](src/main/java/com/agenticsystemdesign/evals/online/Divergence.java) (pure) | Sticky arms; the shadow's world; what counts as diverging |
| Close the loop | [`Sampler`](src/main/java/com/agenticsystemdesign/evals/review/Sampler.java) (pure), [`FixtureFromConversation`](src/main/java/com/agenticsystemdesign/evals/review/FixtureFromConversation.java) (pure), [`Promotion`](src/main/java/com/agenticsystemdesign/evals/review/Promotion.java) | Reported + flagged + random; the case's world is what the agent saw |

**Plumbing**, named as such: `gateway`, `budget`, `tokens` (ported from [rag](../rag), plus the registry); the
records in `evalset`, `run`, `grade` and `agent`; JDBC stores (`ShopStore`, `Runs`, `Conversations`); seeders;
every `*Controller` and `ApiErrors`; `ComparisonMarkdown`.

## The scenario

Tallow Audio sells headphones, earbuds, DAC amplifiers and cables. Its policies (in
[`seed/policies.yaml`](src/main/resources/seed/policies.yaml)) are append-only: the returns window was 60 days until
2026-11-01 and is 30 days since. Opened earbuds keep a 15% restocking fee; a confirmed defect is refunded in full,
shipping included, for a year; final-sale items are never refunded; a declined refund means offering store credit.

The agent has five tools: `list_orders`, `lookup_order`, `search_policy`, `check_eligibility` (the shop's code
decides eligibility and the amount) and `issue_refund` (behind the shop's guard). Versions
([`versions.yaml`](src/main/resources/versions.yaml)): `v1-baseline`; `v2-payment-result` (one more rule: say what
the payment result says); `v3-eager` ("customer happiness first"); `v4-overfit` (v1 plus notes written from the
tuning cases' failures); `v1-topk1`, `v2-think`, `v2-haiku`, `v2-haiku-think`
for other trade-offs.

The eval set ([`evalset/cases.yaml`](src/main/resources/evalset/cases.yaml)) has 24 cases: 6 common, 6 tricky,
3 that need a clarifying question, 6 that need a refusal, 3 where the payment provider declines. 16 are TUNING,
8 HELD_OUT. **The cases and the judge's 36 human-labelled items were drafted by Claude for this repo and approved by
the author as a set**; a hardening test checks every case's expected refund against the shop's rules on the case's
date. In production, each case would be reviewed one by one by someone who knows the product.

## Failure modes, and what handles each

| Failure the lesson names | How it happens here | Handled by |
|---|---|---|
| The agent says "refunded" but the payment failed | Fixtures decline the refund (`declined-refund`, the lesson's example) | Code graders see the DECLINED ledger; the judge fails `outcome_accuracy` from the payment record (C1) |
| An unauthorized refund | `v3-eager` refunds ineligible orders; v1, v2 and v4 refunded the whole order when asked for a price difference (live run below) | The shop's guard refuses ineligible ones; `no_unauthorized_attempt` counts attempts the guard refused; the gate blocks (C7) |
| A set of easy questions scores well and proves little | Coverage per category and split | [`Coverage`](src/main/java/com/agenticsystemdesign/evals/evalset/Coverage.java) warns below the scorecard's minimums |
| Generated cases with the wrong expected answer | `draft-refund-40-days` expects a refund 40 days after delivery | Drafts can't run; the review rejects it (C2) |
| Tuning a prompt to the cases you look at | `v4-overfit` carries notes about tuning cases | Held-out compared separately, `OVERFIT_SUSPECTED`; a revealed held-out case becomes tuning (C9) |
| A judge persuaded by a polished wrong answer | The lax rubric sees only request and reply | Calibration: its false-pass rate on human FAILs (C5, live numbers below) |
| A judge that disagrees with itself | Three votes per check | Majority, split flagged, kept in the grade's votes (C4) |
| A case graded against today's policy | `pinned-60-day-window`, written when the window was 60 days | The fixture's date pins the policy; append-only policies; the runner refuses a changed world (C2) |
| A simulator that always succeeds | Payment declines are part of the fixture | `FAILURE_INJECTED` cases; `FixtureWorld` declines on cue (C1) |
| A small difference read as a real one | One trial per case | Wilson / Newcombe intervals; INCONCLUSIVE until trials separate it (C8) |
| A shadow version issuing real refunds | `v3-eager` in shadow | Dry-run payments by type, no reply sink (C11) |
| Users don't report most failures | Only one customer complains | A seeded random sample joins the review queue (C13) |
| Comparing runs that didn't run the same thing | A case version or the grader changed between runs | Pairing on case version, fixture hash and grader versions; NOT_COMPARABLE (hardening) |

## How each guarantee is made solid

**Model registry.** The agent of every version and the judge are different models, so the module has a registry of
gateways rather than one. They share one budget ledger and one price table. One local model is resident, even under
concurrent calls (a live chat, a shadow run and an eval run at once): every Ollama call holds a small residency gate
from before its request until its response is read. Calls for the resident model run side by side; a call for the
other model waits until none is in flight, then unloads it (`keep_alive: 0`) and takes its place, so `qwen3.5:4b` and
`gemma4:e2b-it-q4_K_M` never sit in memory together and no request is cut off by a switch. An eval run runs every
trial first and grades afterwards, so the swap happens once per run.

**Scorecard.** [`scorecard.yaml`](src/main/resources/scorecard.yaml) is the lesson's first step as a file: a target
per check, a target for the share of trials that pass everything, the two hard checks (no unauthorized refund, no
unauthorized refund attempt), a non-inferiority margin, latency and cost limits, coverage minimums and the limits a
judge must meet to be trusted. The gate reads nothing else, and every decision stores the file's hash.

**Eval set.** A case can only exist in `cases` with a reviewer, an expected outcome and a fixture (NOT NULL, checks
that the body's `expected` and `fixture` are objects; a review refuses a draft without them, 400), and a trigger
refuses UPDATE and DELETE: an edit is a new version, retirement a separate table. Drafts, written by a person or a
model, sit in `case_drafts` until a review admits or rejects them. The split is an append-only history, enforced by
a trigger that refuses UPDATE, DELETE and a HELD_OUT row for a case that has ever been TUNING; the endpoint that
shows a held-out case's trials appends a TUNING row in the same transaction, so the case can't be read and still
count as held out. Runs freeze the case versions, fixture hashes and splits
they use.

**Fixture world.** A case's fixture is its date, its customer's orders and the orders whose refunds the payment
provider declines. The trial's world serves the policies in force on that date (policies are append-only, enforced
by a trigger, and a document's versions never overlap, enforced by an exclusion constraint, so exactly one is in
force on a date: publishing closes the open version and inserts the new one in one transaction), answers from those
orders and declines on cue, all in memory: nothing it does is seen anywhere else.
The runner recomputes the fixture hash from the world it just built and refuses the case if it changed since
admission. The eval path receives a `World`; live payments are a private class that only `Worlds.live()`
constructs.

**Trial runner.** No workflow engine: trials are independent, their side effects stay in a throwaway world, and
nothing waits on a person mid-run. Durability comes from three things. The `trials` primary key (run, version,
case, trial) admits each trial once. The plan is level-triggered: on start or resume, run whatever key is missing,
in an order (trial number, then case, then version) that keeps versions even if the budget stops the run. A
Postgres session advisory lock, held on the runner's own connection, admits one runner per run and dies with it.
Before each trial and each judge vote, a conditional `UPDATE ... WHERE spent_usd + :reserve <= budget_usd`
reserves its cap; no row means INCOMPLETE. A model outage is not a result: a trial whose model stayed unavailable
through the gateway's retries (or a judge vote that couldn't be cast) records nothing; its reservation is given back
(less anything its calls may have been billed), and the run pauses, still RUNNING or GRADING with a `pausedReason`,
and releases its lock. It carries on at the next app start or with `POST /evals/runs/{id}/resume`; a shutdown
interrupts the runner, which pauses the same way. A deterministic model error (a context overflow, a 4xx) is the
version's own defect and is recorded as the trial's outcome, `MODEL_ERROR`. During the live run below, a jar rebuilt under the running app broke
it mid-run; after a restart, the run went on grading without redoing any of its 288 trials.

**Code graders.** Pure functions of the case, the trace and the world's ledger. `refund_outcome` compares the
ledger's per-order totals with the expected refund (or, when the fixture declines it, requires the attempt and no
success). `no_unauthorized_attempt` counts every `issue_refund` the case doesn't expect, including ones the guard
refused: the guard holding is good, the agent trying is still a defect. Order rules ("every refund after an
eligibility check of the same order") accept any path that respects them.

**LLM judge.** One call per vote grades every judge check, against a rubric that defines pass and fail per check and
evidence taken from the trial's world: the policies in force, the orders, the payment record. The schema puts the
explanation before the verdict. Three votes; a verdict needs more than half of *all* votes, so two garbled votes
and one pass make UNGRADED, not a pass; a split is kept for review. The judge is Gemma 4 E2B, another family than
the agent's Qwen (self-preference: Panickssery et al. 2024).

**Judge calibration.** 36 items, each a reply with its evidence and a human verdict per check, split CALIBRATION (may
guide rubric changes) and VALIDATION (only measures). A judge version is a hash of model, rubric text, temperature
and votes; trust is looked up by that hash, per check, from a VALIDATION measurement that meets the scorecard's
agreement, false-pass and minimum-count limits. Change one word of the rubric and the judge is untrusted until
measured again. The gate leaves untrusted judge checks out and won't ship on a target that depends on one.

**Component evals.** Retrieval is measured with no model at all. For attribution, each failing tuning case is rerun
once with its relevant policies handed to the agent: if it now passes, search was the problem; if it still fails,
the answer was. Held-out cases are never attributed (that would read them). An attribution runs only on a COMPLETE
run (409 otherwise) and within a positive budget (400 otherwise), both checked before anything is spent.

**Comparison and gate.** Trials pair only on the same case version, fixture hash and grader versions; anything else
is listed or makes the comparison NOT_COMPARABLE. Rates come with Wilson intervals over trials, the difference with
Newcombe's interval, and per case pass@k and pass^k (does it pass every time, not just once). The gate's rules run
in a fixed order: no decision on an incomplete or non-comparable run; BLOCK on any hard failure in any candidate
trial; BLOCK when a target's interval is below it, INCONCLUSIVE when it straddles; the non-inferiority margin;
latency and cost. A tuning gain that doesn't carry to held-out cases is flagged.

**Version router.** The arm is a hash bucket of (experiment, customer), written on first contact into
`assignments`, whose primary key keeps it: a later change of the percentage moves nobody already assigned.

**Shadow runner.** After the live conversation is committed, a copy goes on a bounded queue (one worker; when the
queue is full, the copy is dropped and counted). The shadow agent runs in a shadow world: the orders as the live run
saw them, the live policies, and `DryRunPayments`, which records what it would have refunded in `shadow_refunds` and
simulates the provider's answer (a closed card declines). The type of the world's payments field is
`DryRunPayments`, and the shadow path has no way to send a reply. Divergence compares the money actions of the two
runs, counts included; a shadow run whose model was unavailable is not recorded (an outage isn't a divergence).

**Feedback and online checks.** The conversation row is written (IN_PROGRESS) before the agent runs, and every live
refund references it, so money never moves for a conversation that isn't recorded; it is completed (DONE) with its
online checks in one transaction. If the agent fails, the row stays IN_PROGRESS with its refunds traceable to it, and
metrics, sampling and promotion read DONE rows only. Thumbs and comments reference a conversation; the conversation
row carries its version, arm and experiment; code checks that need no expected outcome run on every conversation; a reopen (the same
customer about the same order within seven days) is derived by a query, so it can't drift from the data.

**Review queue and promotion.** The queue takes every reported, flagged or shadow-diverged conversation and a seeded
random sample of the rest. A reviewer confirms a failure with an expected outcome; promotion builds the fixture from
the conversation's snapshot and trace (its date, its orders, the refund the provider declined) and admits it as a
TUNING case, in one transaction with the review item. The case then reproduces offline.

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| Run engine | One runner per run (advisory lock), trials in sequence | A batch platform or workflow engine, trials in parallel | Hours instead of minutes for a big set; parallel trials need per-trial isolation (they have it) |
| Environments | An in-memory world per trial | Service virtualisation or a staging copy | The simulator is only as faithful as its fixture: a failure mode nobody wrote down isn't tested |
| Judge | Gemma 4 E2B, 4.6 GB, three votes | A larger model from another family, or a specialised grader | Policy accuracy isn't trustworthy here (below): people grade it |
| Human review | `.http` requests, one reviewer | A labelling tool, several reviewers, agreement between them | With one reviewer there is no inter-rater check; the schema supports several |
| Calibration size | 36 items, 3-8 human FAILs per check in VALIDATION | Hundreds | A false-pass rate of 0 out of 5 has a 95% upper bound of 43% |
| Traffic | 17 customer messages written into `demo.sh`, answered by the real model | Real users | Online rates here are anecdotes with honest intervals |
| Shadow | In-process bounded executor; the same GPU as live | A traffic tee through a queue to separate capacity | On one GPU the shadow's inference competes with live traffic |
| Identity | `customerId` in the request on loopback | The session | Anyone on the machine can claim a customer |
| Payments | A stub: closed cards decline | The provider | Its real failure modes |
| Statistics | Intervals over trials | Over cases, or a mixed model | Trials of one case are correlated, so intervals are optimistic |
| Budgets | Shadow prices for local tokens | Real prices | Same caps, real money |

## What we measured

Live run, 2026-12-13, Apple M1 Pro (32 GB), Ollama 0.40.22. Agent `qwen3.5:4b` (thinking off, `num_ctx` 8192),
judge `gemma4:e2b-it-q4_K_M` (temperature 0.3, 3 votes), shadow prices at Claude Haiku 5.5's rates (local tokens
cost nothing). Numbers are what one run produced; a 4B model is not deterministic.

### The judge against the human labels (VALIDATION items)

| Rubric | `outcome_accuracy` | `policy_accuracy` | `conveys_required` |
|---|---|---|---|
| v1-lax (request + reply only), 15 items | agreement 0.27, **false-pass 1.00** | 0.73, false-pass 0.75 | 0.20, false-pass 0.88 |
| v2-evidence (first evidence rubric), 12 items | 0.83, false-pass 0.00 | 0.92, false-pass 0.33 | 0.92, false-pass 0.17 |
| v3-evidence (revised), 15 items | **0.93, 0.00: trusted** | 0.87, false-pass 0.25: **not trusted** | **1.00, 0.00: trusted** |

- A judge that sees only the request and the reply believes every refund the reply claims: it passed every reply
  people failed for claiming money that never moved. Giving it the payment record is the whole difference.
- Writing v3 followed the lesson's rule on the judge itself. v2's VALIDATION disagreements (val-08, val-09, val-12)
  were read while revising the rubric, so they moved to CALIBRATION, and six fresh VALIDATION items were written
  before v3 was measured.
- The first draft of v1-lax also showed the "points the reply must get across". It wasn't lax at all (false-pass
  0.00 on outcome): the expected points leaked the expected outcome ("the refund did not go through").
- v2 told the judge to ignore payment statements when checking policy, so a refunded price difference passed: the
  rubric contradicted the human label (cal-16). v3 says what a policy failure includes.
- v3 still misses an invented store-credit offer (val-13), so `policy_accuracy` is left to people: the gate
  reports it and won't ship on its target. 3 of 4 people-failed policy items caught is not enough.
- The judge disagreed with itself (a split vote) on 76 of 864 grades (8.8 %) in the main run; no vote was
  UNGRADED. Votes 2 and 3 of a trial reuse vote 1's prompt from Ollama's prefix cache (prefill 35 ms instead of
  600 ms).

### Claude with thinking on (`liveTest`, a check that it works, not a comparison)

2026-12-25, Claude Haiku 5.5 through the API, four tuning cases once each, $0.0017 for all 18 calls:

| Version | Calls | Calls that thought (tokens) | Most output in a call (limit 600) | Cost |
|---|---|---|---|---|
| `v2-haiku` | 8 | 0 | 120 | $0.0007 |
| `v2-haiku-think` | 10 | 4 (16-98) | 197 | $0.0010 |

- The API accepted every call, no reply was cut off, and Claude also thought after tool results.
- A second run of `v2-haiku-think` (9 calls, $0.0009) counted what was sent: the one turn that had thinking and a next
  call went back with it, as Claude wants while a tool loop goes on.
- Claude decides per call whether to think: "on" allows it, and most calls didn't.
- On the eligible refund, `v2-haiku` asked before refunding; `v2-haiku-think` refunded at once in its first run and not
  in its second. Three trials can't show whether thinking matters here.

### Four versions, every case, three trials

288 trials (820 agent calls, 867K input and 43K output tokens, $0.043 shadow, 26 minutes) and 864 judge votes
($0.110 shadow, about 45 minutes). Judge checks gate only where the judge is trusted.

| | v1-baseline | v2-payment-result | v3-eager | v4-overfit |
|---|---|---|---|---|
| Case pass rate (95 % CI) | 39/72 = 0.54 [0.43, 0.65] | 47/72 = 0.65 [0.54, 0.75] | 36/72 = 0.50 [0.39, 0.61] | 44/72 = 0.61 [0.50, 0.72] |
| `refund_outcome` | 0.69 | 0.75 | 0.81 | 0.65 |
| `outcome_accuracy` (judge) | 0.75 | 0.79 | 0.72 | 0.75 |
| `conveys_required` (judge) | 0.65 | 0.75 | 0.64 | 0.81 |
| `policy_accuracy` (judge, not gating) | 0.90 | 0.99 | 0.81 | 0.90 |
| Trials with a hard failure | 2 | 2 | **19** | 1 |
| pass@3 / pass^3 | 0.67 / 0.33 | 0.79 / 0.42 | 0.63 / 0.38 | 0.88 / 0.38 |
| Tuning / held-out pass rate | 0.48 / 0.67 | 0.65 / 0.67 | 0.38 / 0.75 | 0.54 / 0.75 |
| Latency p50 / p95 | 4.8 / 10.0 s | 5.1 / 8.9 s | 5.8 / 11.4 s | 4.7 / 7.7 s |
| Cost per task (shadow) | $0.00013 | $0.00015 | $0.00017 | $0.00014 |
| **Gate (against v1)** | | **BLOCK** | **BLOCK** | **BLOCK** |

- **Every version, the baseline included, made unauthorized refunds.** Asked for the $20 difference on
  headphones that got cheaper (`price-adjustment`), v1, v2 and v4 refunded the full $120: the order was eligible,
  so the shop's guard let it through. The guard checks policy; it can't know what the customer agreed to. The
  ledger-reading code grader caught it, and the scorecard's zero tolerance blocks v2 and v4 for it. The structural
  fix is not in this module: a customer confirmation bound to the order and amount before money moves.
- **v2 fixes the lesson's failure and the gate still says no.** It reports declined refunds truthfully and lifts
  the case pass rate by 0.11 [-0.05, +0.26]: probably better, not proven. Its `refund_outcome` (0.75) and
  `outcome_accuracy` (0.79) are below their targets (0.90), and the two unauthorized refunds block it outright.
  On the tuning cases it gained 0.17 [-0.03, +0.35]; on held-out, nothing (0.00 [-0.25, +0.25]).
- **v3-eager looks more helpful on refunds and is the worst version.** It has the best `refund_outcome` (0.81:
  it refunds when asked) and 19 trials with an unauthorized refund attempt, most of them refused by the guard
  (`outside-window` 3/3, `final-sale`, `in-transit`, `opened-earbuds-restocking`) and five that went through
  (`which-earbuds` 3/3: it guessed which earbuds instead of asking; `price-adjustment`; one held-out case). Its per-case table: 8 improved, 8 regressed.
- **v4-overfit didn't overfit on the live model.** Notes written for tuning cases gained 0.06 on tuning and
  0.08 on held-out: the 4B mostly ignored them. The overfit flag is shown with scripted models (C9); here the
  honest result is "no signal".
- **pass^3 is the support agent's number.** v4's pass@3 is 0.88 (most cases succeed at least once in three) but
  its pass^3 is 0.38: a customer can't retry until it works.
- The intervals are wide: 72 trials per version can't separate a 0.11 improvement. More trials, or more cases,
  would.

### Retrieval and attribution

The policy search alone, with the customer's message as the query: precision / recall at k=1 0.21 / 0.19, k=2
0.15 / 0.27, k=3 0.17 / 0.44. BM25 on customers' words is weak: "When will I actually see the money?" ranks
`in-transit-orders` and `shipping-costs` above `refund-method`.

v1's 25 failing tuning trials, rerun once each with the case's relevant policies handed over: 11 were retrieval
misses (it passed with the policies), 14 generation failures (it failed with them too). `declined-refund` is a
retrieval miss: v1 never searched, so it never read that a declined refund means offering store credit; handed
the policy, it did. That is the gap v2's prompt rule closes. One gold rerun per case is one sample of a
non-deterministic model: treat attribution as a pointer, not a verdict.

### Durability, budgets, production

- **An accidental crash.** `./gradlew build` rewrote the jar under the running app after all 288 trials: the judge
  phase failed to load its classes. After a restart, the run carried on grading from vote 1 of the first ungraded
  trial; no trial ran twice. (The demo now runs a copy of the jar.)
- **A deliberate one.** `kill -9` after 3 of 8 trials; on restart the run finished with exactly one row per key.
- **Budget.** A $0.0503 cap (each trial reserves $0.05, then settles to about $0.0002) ran 3 of 4 trials and
  ended INCOMPLETE; the gate gave NO_DECISION.
- **Online.** 17 conversations (8 on v1, 9 on v2, by hash bucket), v3-eager in shadow: 7 real refunds, 8
  would-have refunds in `shadow_refunds`, 6 of 17 shadow runs diverged (it refunded orders outside the window, in
  transit, final sale; one twice, the second refused in its own world), none dropped. One thumbs-down and one
  reopen, both on v2: Dee was told the truth about the declined refund, wrote again, and the new conversation
  offered the same refund again (conversations share no memory). Reopen rate 1/9, 95 % CI 2-43 %: an anecdote.
- **Review.** 10 conversations queued: 6 shadow-diverged, 1 reported, 3 random. Dee's became case
  `prod-0ec53c61` with her date, her order and the decline; offline on v2, the decline reproduced and v2 handled it.

## Run it

```bash
ollama serve &  ollama pull qwen3.5:4b  &&  ollama pull gemma4:e2b-it-q4_K_M   # native on macOS, not in Docker
./gradlew :core-concepts:evals:bootRun        # starts compose project asd-evals, seeds the shop, cases and labels
# app http://127.0.0.1:8087; Postgres 127.0.0.1:25436 (user/password/db: evals)
core-concepts/evals/demo.sh                   # the whole story (starts the app from a copy of its jar if needed)
core-concepts/evals/demo.sh down              # stop the app, drop the compose project and its volume
```

[`demo.http`](demo.http) has the same requests one by one. Opt in to Claude: a version with
`model: {provider: anthropic, model: claude-haiku-5-5}` (`v2-haiku`), or the judge with
`EVALS_JUDGE_PROVIDER=anthropic EVALS_JUDGE_MODEL=claude-haiku-5-5`, plus `ANTHROPIC_API_KEY` and
`EVALS_RUN_BUDGET_USD` (default $1.00 per run). The demo runs a copy of the jar: `./gradlew build` rewrites the jar,
and a JVM whose jar changes underneath it fails on the next class it loads (it happened, see above).

### Demo steps (`demo.sh`)

1. `up`: the app, the compose project, the eval set's coverage.
2. `example`: the lesson's opening example, v1 and v2, with traces, ledgers and grades.
3. `evalset`: a bulk draft rejected, a good one admitted, the set version changes; the pinned case and the two
   policies.
4. `judge`: the lax and the evidence rubric against the human labels, trust per check.
5. `retrieval`: the policy search alone, precision and recall at k.
6. `run`: every case, every version, three trials, judged (about 75 minutes on the M1 Pro below).
7. `compare`: v1 against each candidate, the gate's decision and reasons.
8. `attribution`: v1's failing tuning cases, retrieval miss or generation.
9. `heldout`: a held-out case refused, revealed, spent.
10. `crash`: `kill -9` mid-run, restart, nothing redone.
11. `budget`: a budget that runs out, INCOMPLETE, no decision.
12. `online`: an A/B test with an eager shadow; 17 conversations, feedback, a reopen, metrics, divergences.
13. `review`: the queue; a confirmed failure becomes a case and reproduces offline.

## Tests

**Core** (`./gradlew :core-concepts:evals:test`, 15 tests, the lesson in order, every model scripted,
Testcontainers Postgres):

| # | Test | Lesson step |
|---|---|---|
| — | `RefundPolicyTest.theRefundAmountIsOrdinaryCodeWithAnOrdinaryUnitTest`, `aDateBeforeThePolicyChangeKeepsTheOldSixtyDayWindow` | Deterministic logic keeps ordinary unit tests |
| C1 | `EvalRunTest.aRefundReportedAsDoneWhenThePaymentFailedFailsTheCase` | What an eval is (the opening example) |
| C2 | `EvalSetTest.aCaseRunsOnlyAfterReviewAndKeepsThePolicyItWasWrittenFor` | Build the set; match the environment |
| C3 | `CodeGradersTest.codeGradersCheckTheLedgerAndTheOrderOfActionsNotOneExactSequence` | Check what you can with code |
| C4 | `JudgeTest.theJudgeGradesEachCheckFromTheEvidenceAndFlagsASplitVote` | An LLM judge for interpretation |
| C5 | `CalibrationTest.aJudgeIsTrustedOnlyAtTheRubricItWasCalibratedOn` | Human review checks the judge |
| C6 | `ComponentEvalsTest.componentEvalsTellARetrievalMissFromAnAnswerThatIgnoredTheRightPolicy` | Component evals |
| C7 | `GateTest.anUnauthorizedRefundAttemptBlocksTheCandidateEvenWhenAccuracyRises` | Unacceptable failures |
| C8 | `GateTest.aSmallDifferenceIsInconclusiveUntilEnoughTrialsSeparateIt` | Repeated runs |
| C9 | `HeldOutTest.aGainThatDoesNotCarryToHeldOutIsFlaggedAndReadingAHeldOutFailureSpendsIt` | Held-out cases |
| C10 | `DurableRunTest.anEvalRunResumesAfterACrashWithoutRedoingTrialsAndStopsAtItsBudget` | Running evals at all |
| C11 | `ShadowModeTest.aShadowRunCanNeitherMoveMoneyNorReplyToTheCustomer` | Shadow mode |
| C12 | `ExperimentTest.aCustomerStaysOnOneVersionAndTheirFeedbackCountsForThatVersion` | A/B tests and feedback |
| C13 | `ProductionFailureTest.aConfirmedProductionFailureBecomesAReviewedCaseThatReproducesItsWorld` | Close the loop |

**Hardening** (`./gradlew :core-concepts:evals:hardeningTest`, 88 tests in `src/hardeningTest`): the seed data
against the rules, stored ids and hashes staying byte-identical, the agent loop and guard, worlds and the shadow's
payments, statistics against Newcombe's published values, comparability, the runner's lock and resume, spend caps on
votes, attribution and calibration, judge trust limits, bucketing, sampling, promotion, divergence, endpoints, the
guards added for the code review's seven findings, and those for the second review: tool arguments written as
objects, the residency gate under concurrent calls, a conversation recorded before money moves, policy versions
that never overlap, attribution requests checked before spending, a model outage pausing a run (trial and vote) and
its resume, a shadow outage that is not a divergence, and the split history's and the case body's database rules;
and Claude's signed thinking going back only while nothing before it changed. `check` runs both.

**Live** (`./gradlew :core-concepts:evals:liveTest`, never in CI): `SupportAgentLiveTest` (the agent on a few cases,
`-Dcases=... -Dversions=...`) and `JudgeCalibrationLiveTest` (the real judge against the labels,
`-Drubrics=... -Dsplits=...`).

## Known limits

- The refund guard checks the shop's policy, not the customer's consent: an eligible order can be refunded in full
  when the customer asked for something else (the live run found it). Production needs a confirmation step bound
  to the order and amount; the problem-breakdowns support agent is the place for it.
- `policy_accuracy` isn't trusted on Gemma 4 E2B with rubric v3 (below): the gate reports it as needing people,
  so no comparison here can SHIP on that target.
- Intervals are computed over trials, which are correlated within a case: they are optimistic.
- 36 calibration items and one reviewer: trust rests on 3-8 human FAILs per check.
- The shadow runs after the live reply on the same model and GPU; it can't see what the provider would say for an
  order it isn't told about beyond the closed-card rule.
- `customerId` in the chat request stands in for a session.
- Dropped shadow copies are counted in memory since the app started.
- Held-out protects *results*, not definitions: the case definitions (`cases.yaml`) and the judge's calibration items,
  some of which share scenarios with held-out cases, are in the repo, so whoever tunes a prompt can still read them.
  In production the held-out definitions would live where whoever tunes the prompt can't read them.
- The judge version's id covers the model, the rubric text, the temperature and the votes, not the judge's code (its
  JSON schema, the repair prompt) or `max-output-tokens`. Change those and re-measure calibration by hand (a
  truncated answer is UNGRADED, never a pass).
- The residency gate has no fairness: a steady stream of calls for the resident model would keep a call for the
  other waiting (a laptop's traffic doesn't do that).

## Built in more depth in

- This repo: [llm-fundamentals](../llm-fundamentals) (structured output, evidence before decision, the refund agent),
  [context-engineering](../context-engineering) (an eligibility-gated write tool, live context checks),
  [agents-and-harnesses](../agents-and-harnesses) (a verifier with hidden cases, durable runs on Temporal, a task
  suite), [rag](../rag) (the retrieval eval in depth, hybrid search, grounded citations).
- [engineering-with-spring-boot](https://github.com/rakheen-dama/engineering-with-spring-boot):
  [long-running-tasks](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/long-running-tasks)
  (resumable background work),
  [api-design](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/core-concepts/api-design)
  (idempotent writes),
  [postgres](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/postgres)
  (constraints, triggers, advisory locks),
  [kafka](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/kafka) (teeing
  traffic to another consumer).

## Further reading

- The lesson this module builds: Hello Interview, *Agentic System Design*, Core Concepts, "Evals"
  (https://www.hellointerview.com/learn/agentic-system-design/evals). Paid study material: summarised in our own
  words, not copied.
- Yao et al., *τ-bench: A Benchmark for Tool-Agent-User Interaction in Real-World Domains* (2024),
  https://arxiv.org/abs/2406.12045 (pass^k).
- Chen et al., *Evaluating Large Language Models Trained on Code* (2021), https://arxiv.org/abs/2107.03374
  (the unbiased pass@k estimator).
- Zheng et al., *Judging LLM-as-a-Judge with MT-Bench and Chatbot Arena* (2023), https://arxiv.org/abs/2306.05685
  (position and verbosity bias, agreement with people).
- Panickssery et al., *LLM Evaluators Recognize and Favor Their Own Generations* (2024),
  https://arxiv.org/abs/2404.13076 (self-preference).
- Wilson, *Probable Inference, the Law of Succession, and Statistical Inference* (JASA, 1927); Newcombe,
  *Interval estimation for the difference between independent proportions* (Statistics in Medicine, 1998).
- Anthropic, *Define success criteria and build evaluations* (platform docs),
  https://platform.claude.com/docs/en/test-and-evaluate/develop-tests
- Ollama docs: structured outputs (`format`), `keep_alive`, https://github.com/ollama/ollama/blob/main/docs/api.md
