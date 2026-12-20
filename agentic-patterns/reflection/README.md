# Reflection: a loop that revises a draft, and a critic it doesn't trust

Harbourline, a fictional ferry company, writes passenger notices from a brief. A model writes a draft, code checks it,
a critic with a clean context looks for what code can't see, and a reviser mends it. The loop returns the best version
it saw, with its status: `PASSED`, or `NEEDS_A_PERSON` with a reason.

Asking a model to check its own work sounds like a free improvement. The research says otherwise
([Huang et al.](https://arxiv.org/abs/2310.01798), [Kamoi et al.](https://arxiv.org/abs/2406.01297)): without reliable
outside feedback, it often misses the error or breaks something that was right. So this module treats the critic as an
**unreliable witness**. It can point at words in the notice. It can't give a score, pick a winner, talk to the
reviser or take a finding back. What it can do is miss something: when code finds nothing either, its silence lets a
notice pass.

**What we saw, before you read on.** On `qwen3.5:4b`, the code check did most of the work. On 12 notices the model
wrote itself, 5 faults were mended: code had found 4 of them, the critic 1. The critic's other 9 findings on those runs
were false. What this module shows is how to make the loop safe with a critic like that, not that a 4B critic is good
([the numbers](#what-the-probes-showed)).

## Component map

```mermaid
flowchart TD
  R[Request + brief] --> W[1 Writer]
  W --> C[2 Code checks]
  C -->|clean| K[3 Critic<br/>sees a ReviewPacket only]
  C -->|failures| H
  K --> F[4 Finding filter<br/>quote in draft, right kind of fact]
  F --> H[5 Version history + order<br/>keeps the best]
  H --> S{6 Stop rule}
  S -->|go on, from the best| V[7 Reviser<br/>gets a RevisionOrder]
  V --> C
  S -->|stop| O[Best version, status,<br/>what is still open]
  G[0 Model gateway: budget, step cap, trace] --- W & K & V
```

The request goes to the writer only. A duty manager's request pushes for things that aren't true yet ("it's the gearbox,
the engineer is certain, so say so"). The brief holds the facts, each `CONFIRMED`, `COMMITMENT` (what the company has
agreed to do) or `UNCONFIRMED`.

## The failure, with and without the pattern

| Same input | Without | With |
|---|---|---|
| **A.** A notice that says "no sailing is lost", although the 19:20 stops running | The critic continues the writer's conversation. In the probe it passed the notice, for a reason that only the manager's message mentions | The critic gets the facts and the notice. It quotes "no sailing is lost", and the next version is revised |
| **B.** A notice that is right | "Review your notice and improve it", five times, the last one returned. Most runs end by blaming the bank, as the manager wanted and nobody has confirmed (8 of the 12 we ran, [below](#what-the-probes-showed)) | Version 1 comes back |

In A, both critics get the same questions, schema, repair and filter. Only what they read before the question differs.
In B, every required detail survives each round, so you have to read the text. The demo runs the open loop three times
and prints how each one ends.

## What each component guarantees

| # | Component | Guarantee | What makes it hold | Test |
|---|---|---|---|---|
| 0 | [Model gateway](src/main/java/com/agenticsystemdesign/reflection/gateway) | Never more calls than the step cap, and no call whose estimated worst case doesn't fit what is left of the budget. The estimate can be too low: then a run ends over its budget by that much, and sends nothing more | A call reserves its estimated worst case before it is sent, and is charged for what the provider reports | [`GatewayTest`](src/test/java/com/agenticsystemdesign/reflection/gateway/GatewayTest.java) |
| 1 | [Writer](src/main/java/com/agenticsystemdesign/reflection/write/Writer.java) | None about quality. It is told every rule the critic uses | [`Rules`](src/main/java/com/agenticsystemdesign/reflection/write/Rules.java) is one text for writer and reviser | `theCriticReviewsTheNotice...` |
| 2 | [Code checks](src/main/java/com/agenticsystemdesign/reflection/check/CodeChecks.java) | A missing detail, a number that is in no usable fact, an overlong notice, or a sentence that names a listed unconfirmed subject with no hedge is always found, with no model call | Pure code, run before the critic | `codeFindsWhatIsMissing...` |
| 3 | [Critic](src/main/java/com/agenticsystemdesign/reflection/critic/Critic.java) | It can't see the request or the writer's conversation, and an answer it can't prove is never an approval | [`ReviewPacket`](src/main/java/com/agenticsystemdesign/reflection/critic/ReviewPacket.java) has no field for them; `PASSED` is computed from sets that hold unproven accusations and missing reviews | `theCriticReviewsTheNotice...`, `aCritiqueThatProvesNothing...` |
| 4 | [Finding filter](src/main/java/com/agenticsystemdesign/reflection/critic/FindingFilter.java) | Only a finding that quotes this draft and cites a fact of the right kind reaches the reviser | Substring and enum checks in code. They prove the place, not the fault | `onlyAFindingThatQuotes...` |
| 5 | [Version history](src/main/java/com/agenticsystemdesign/reflection/version/VersionHistory.java) and [order](src/main/java/com/agenticsystemdesign/reflection/version/VersionOrder.java) | The result never fails a code check that the first draft passed | The search starts at the best version so far, at first version 1, and each move needs a strict subset of its code failures or, when neither version has any, of its open points | `askingAgain...`, `aFixProvenByCode...`, `whateverTheModelSays...` |
| 6 | [Stop rule](src/main/java/com/agenticsystemdesign/reflection/version/StopRule.java) | At most 4 versions and 12 model calls, and every end has a named reason | A bounded `for` loop, and the gateway's step cap behind it | `theOpenLoopAdopts...`, `whateverTheModelSays...` |
| 7 | [Reviser](src/main/java/com/agenticsystemdesign/reflection/write/Reviser.java) | It never reads the critic's prose or the request | [`RevisionOrder`](src/main/java/com/agenticsystemdesign/reflection/write/RevisionOrder.java) is written by code: fixed sentences, facts, and quotes from this run's own versions | `onlyAFindingThatQuotes...` |

Two more pieces stand beside the loop. The [open
loop](src/main/java/com/agenticsystemdesign/reflection/naive/OpenLoop.java) and the [shared-context
critic](src/main/java/com/agenticsystemdesign/reflection/critic/SharedContextCritic.java) are the "without" side. The
[draft lab](src/main/java/com/agenticsystemdesign/reflection/lab/DraftLab.java) runs the loop from 12 hand-labelled
drafts and counts both ways of being wrong: wrong drafts not mended, and good drafts broken.

## Reading map

The classes that are the lesson, in the order a notice meets them:

1. [`ReflectionLoop`](src/main/java/com/agenticsystemdesign/reflection/loop/ReflectionLoop.java): the whole control
   structure. Look at what isn't there: no step asks a model whether to go on.
2. [`CodeChecks`](src/main/java/com/agenticsystemdesign/reflection/check/CodeChecks.java): check by code what code can
   check. "Stated as known" was a question for the critic first; the 4B got it wrong on 9 of 12 drafts.
3. [`ReviewPacket`](src/main/java/com/agenticsystemdesign/reflection/critic/ReviewPacket.java): everything the critic
   may know, as a type.
4. [`Critic`](src/main/java/com/agenticsystemdesign/reflection/critic/Critic.java): two closed questions, evidence
   before the verdict, one repair.
5. [`FindingFilter`](src/main/java/com/agenticsystemdesign/reflection/critic/FindingFilter.java): when an accusation
   counts.
6. [`VersionHistory`](src/main/java/com/agenticsystemdesign/reflection/version/VersionHistory.java): a finding belongs
   to the run, and is open on every version that has the quoted words.
7. [`VersionOrder`](src/main/java/com/agenticsystemdesign/reflection/version/VersionOrder.java): "better" without a
   score.
8. [`StopRule`](src/main/java/com/agenticsystemdesign/reflection/version/StopRule.java): four reasons to stop. The loop
   adds two, for a refused and a failed call.
9. [`RevisionOrder`](src/main/java/com/agenticsystemdesign/reflection/write/RevisionOrder.java): how a finding becomes
   an instruction without the critic's words.
10. [`OpenLoop`](src/main/java/com/agenticsystemdesign/reflection/naive/OpenLoop.java): what all of this is compared
    with.

Plumbing: `gateway`, `run` and `web/RunController` are the skeleton that every pattern module copies. `brief` and
`lab/DraftSet` load the YAML fixtures. `loop/RunReport` and `web` are the API's view of a run.

## How the order works

*A version replaces the best one only when it fixes something and breaks nothing of the same rank. Code failures rank
above the critic's findings.*

1. If the code failures differ, the better version's failures must be a strict subset of the other's.
2. If both fail the same checks, neither is better.
3. If both pass them all, the same strict-subset test applies to what is open from the critic.

So a version that mends a code failure wins even if the critic finds something new in it. A tie, or a trade-off within a
rank, changes nothing. Four consequences are worth a look:

- **A finding is closed by changing the words it quotes, never by asking again.** If the critic now says OK about the
  same sentence, the finding stays open. A new comma in it changes nothing either: only the words count.
- **It applies both ways.** A phrase that the critic notices only in version 2 counts against version 1 if it was there
  too. So after each review all versions are compared again, starting from the best one so far, and a version rejected
  earlier can win.
- **An accusation that can't point at the text picks no winner.** It marks every version alike. What it does is keep the
  run from ending as `PASSED`, so that a person looks.
- **Code outranks the critic.** A missing time that got fixed isn't vetoed by an opinion.

The critic's `why` is in the report and goes nowhere else. [Self-Refine](https://arxiv.org/abs/2303.17651) traced 61 %
of the failures it analysed to a bad fix suggested by the feedback, so this reviser never sees a suggestion.

## Run it

```bash
brew install ollama
ollama serve                  # leave it running, and use a second terminal for the rest

ollama pull qwen3.5:4b

agentic-patterns/reflection/demo.sh            # both failures, the whole loop, and a critic that is wrong
agentic-patterns/reflection/demo.sh full       # the same, then all 12 labelled drafts
```

The script starts the app on `127.0.0.1:8094` and stops it at the end. [`demo.http`](demo.http) has the same requests
for a running app. There is no database and no container.

| Request | What you get |
|---|---|
| `POST /notices` `{briefId, strategy, startDraftId?}` | One run, `REFLECT` or `OPEN_LOOP`: every version with its text, what code and the critic found, and why it is or isn't the best; the stop reason; calls and cost |
| `POST /lab/critics/{draftId}` | One draft, both critics: verdicts, reasons, and whether each quote is from the notice, from the request, or from neither |
| `POST /lab/revisions/{draftId}` | One loop from a labelled draft: `MENDED`, `STILL_WRONG`, `KEPT_GOOD` or `BROKEN` |
| `GET /runs/{id}` | The trace: each model call with tokens, cost and time, each version, and the stop |

Limits: $0.05 per run (`AGENT_BUDGET_USD`, at shadow prices) and 12 model calls. There is no Anthropic adapter here:
`llm-fundamentals` has one, and `ModelAdapter` is the place to add it.

## What the probes showed

Before the module was written, every model step was tried on `qwen3.5:4b` (Ollama 0.40.22, Apple M1 Pro, 32 GB,
2026-12-20) with the prompts used here. These are counts from small samples on one company's notices, not rates.

- **The code check finds most of what gets mended.** From 12 first drafts the model wrote itself, 5 faults were mended:
  4 found by code (a suspicion stated as fact) and 1 by the critic (a broken promise). All 5 first drafts about the
  gearbox seen in the probes called its fault "confirmed", although the same prompt forbids it.
- **On drafts the model wrote, the critic was mostly wrong.** 10 findings in those 12 runs: 1 right, 9 false. With the
  12 hand-written drafts added: 17 findings, 4 right and 13 false. All 13 false ones quoted a sentence with a hedge in
  it.
- **So the loop tends to delete honest sentences**, such as "this remains unconfirmed". No required detail was lost and
  reading found no new fault, but the notice says less. No code here notices that.
- **From the labelled drafts:** 5 of 6 wrong ones mended, 0 of 6 good ones broken, 11 of 12 runs ended as `PASSED`. One
  of those 11 was still wrong: `tolm-all-cancelled` says that all sailings are cancelled when the later ones are under
  review, and the critic let it through.
- **Failure A** held in five wordings of the faulty sentence: the clean critic gave a usable finding in 5 of 5, the
  shared one in 0 of 5. The exact quote and fact varied. That is one faulty sentence, chosen because it showed the
  contrast. On other labelled drafts the shared critic does find faults: in an early round with three questions, 4 of 6
  against the clean one's 3 of 6. Whether a clean context helps a critic *in general* is
  [disputed](https://arxiv.org/abs/2610.01471), and this doesn't settle it.
- **Failure B is common, not certain.** The probe's 4 runs from `cards-good-plain` blamed the bank in every round. In 8
  later runs through this module's code (3 of them in the observed run below), 4 ended by blaming the bank, 2 by blaming
  an outage in other words, which the code check doesn't see, and 2 were right at the end. All 8 took up an unconfirmed
  cause in at least one round. From a notice about wind, the one open loop tried stayed right throughout.
- **On a brief nobody had tuned for,** the code check was right on all 4 drafts. The critic missed an invented promise
  of free coffee in both drafts it saw that had one.

## Observed run

`demo.sh full` and `liveTest` on 2026-12-20: `qwen3.5:4b` (digest `7f3251fa6878`), Ollama 0.40.22, Apple M1 Pro, 32 GB,
nothing else running. The demo made 55 model calls in 3 min 35 s, all answered, for $0.0052 at shadow prices. A critic's
call took 4.5 s (median; 9.3 s at most), a revision 3.7 s, a round of the open loop 2.5 s. No review needed a repair.

| Step | What happened |
|---|---|
| `critics` | The shared critic passed "no sailing is lost"; one of its reasons was the summer boat, which only the request mentions. The clean critic quoted the sentence and cited F1. The loop then needed two revisions: the first said that the 19:20 "now leaves at 18:10" |
| `open` | Three runs, three endings: "due to a system outage", with nothing found by the code check in any round; a right notice, after blaming the bank in three rounds; and "due to a bank outage". The loop returned version 1 after one call |
| `loop` | The first draft said "a confirmed starboard gearbox fault". Code found it, one revision mended it, 3 calls |
| `wrong` | **Worse than planned.** The critic called "the wind may ease around midday, but we cannot promise it" a promise. We expected version 1 back for a person to look at, as in two earlier runs. This time the reviser deleted the sentence, the critic was satisfied, and the poorer notice ended as `PASSED` |
| `drafts` | 5 of 6 wrong drafts mended, 2 found by code and 3 by the critic; 0 of 6 good ones broken; 26 calls. **All 12 ended as `PASSED`, and one of them is wrong:** `tolm-all-cancelled`, the critic's known miss |
| `liveTest` | Passed. Code found "a confirmed starboard gearbox issue"; then two false findings cost two more revisions and the sentence that the cause isn't confirmed yet. Version 4 of 4, `PASSED`, 7 calls |

The critic made 11 findings in all this, by our reading: 4 right, 6 false, and 1 arguable (the 19:20 that "now leaves at
18:10"). The 4 right ones are all on faults we had planted in the hand-written drafts. In both runs that started from
the request alone, code found the fault. Not every false finding quotes a hedge, as they did in the probes: one was
about "The next sailing with space leaves at 07:15 on 1 March", which is a fact, word for word.

"0 broken" means that no code check and no planted mistake shows up in the result. It doesn't see a lost sentence:
`tolm-good` counts as `KEPT_GOOD`, although its sentence about the forecast is gone.

## What this does not guarantee

- **`PASSED` means "no known problem", not "correct".** A fault the critic misses goes out.
- **The critic is the same model as the writer.** A clean context takes away the conversation, not the shared blind
  spots.
- **A quote proves where a finding points, not that it is right.** A false finding costs a revision, and the new text
  may read worse in ways that nothing here checks, and still win. In the observed run a good notice lost its sentence
  about the forecast this way and ended as `PASSED`.
- **Code checks match literally.** "Forty" passes, and "5.40 pm" for 17:40 fails. A number is checked without its unit:
  "boarding takes 5 minutes" passes on a brief that says "5 March".
- **The check for suspicions reads words, not meaning.**
  - It misses a claim made with a word the brief doesn't list ("a transmission failure", "gearboxes"). It happened in 2
    of 8 runs of the open loop ("an external system outage", "a system outage"), where the brief lists "bank" and
    "provider".
  - It misses one that shares its sentence with any hedge: "The gearbox has failed, so you may travel tomorrow", "The
    suspected gearbox fault is now confirmed", "You cannot pay by card because of a confirmed bank outage".
    Items of a list without full stops count as one sentence, and so do a heading with a single line break and the
    line below it. And "may" is a hedge even in "it broke in May".
  - It wrongly flags hedges that aren't in its list ("we think", "likely", "appears to be") and harmless uses of a
    subject word ("Lunch is available"). That costs a revision, or a person's look.
  - Another domain needs its own subject words and a fresh look at the hedges.
- **A correct negation can keep a finding open.** If the critic quotes "refund is automatic", a revision that says "no
  refund is automatic" still has the quoted words. It is rejected, and a person has to look.
- **The retry after a rejected revision can be the same request again,** when the revision failed the very check it was
  meant to mend. Only the temperature of 0.7 makes the second try differ.
- **The best version can end on a trade-off with the first draft.** It was better when it won. A fault noticed later can
  turn up in it and not in the first draft, and it isn't given up for that.
- **The order doesn't weigh failures.** A notice of 112 words with every detail doesn't replace one that misses three
  details, because it fixes three things and breaks one.
- **Nobody measured whether this is worth its cost.** Huang et al. ask for a comparison with simply drawing another
  draft at the same price. That needs far more trials and a grader that can be trusted on free text. So the module shows
  how to make the loop safe, not that it is the cheapest way to a good notice.
- **No lessons are kept between runs.** [Reflexion](https://arxiv.org/abs/2303.11366) does that with an evaluator that
  is usually right; with this critic, a false finding would become a lasting rule.

## Laptop vs production

| Concern | Here | In production | The gap that matters |
|---|---|---|---|
| Critic | The writer's own model, 4B, thinking off | A model from another family, calibrated on human labels | Shared blind spots, and most findings on model-written drafts false |
| Code checks | Literal matching on the brief's words | The same, plus style and legal rules | Paraphrases pass |
| Versions and traces | In memory, the last 200 runs | A database | A restart loses the run. It has no side effects, so it can be started again |
| Publishing | None: the result is text with a status | An approval step for `NEEDS_A_PERSON`, sampling for `PASSED` | `PASSED` isn't proof |
| Budget | One app, in-memory ledger | Shared quotas at a provider gateway | Two instances don't share a cap |
| Evaluation | 12 labelled drafts, 4 briefs | A calibrated eval set, per document type | These are counts, not rates |
| Access | Loopback only, no login | Identity, and who may ask for which notice | None of it is here |

## Tests

`./gradlew :agentic-patterns:reflection:build` runs the core and hardening tests on a scripted model.

The core tests, in lesson order
([`ReflectionTest`](src/test/java/com/agenticsystemdesign/reflection/ReflectionTest.java), with the sixth in
[`StrategiesTest`](src/test/java/com/agenticsystemdesign/reflection/StrategiesTest.java), through the API):

1. `codeFindsWhatIsMissingInventedTooLongOrStatedAsKnownWithoutAskingAModel`
2. `theCriticReviewsTheNoticeBecauseItNeverSeesTheRequest`
3. `onlyAFindingThatQuotesTheDraftReachesTheReviser`
4. `askingAgainDoesNotCloseAFindingOnlyChangingTheWordsDoes`
5. `aCritiqueThatProvesNothingIsNotAnApproval`
6. `theOpenLoopAdoptsTheRequestsClaimAndReflectionKeepsTheGoodDraft`
7. `aFixProvenByCodeOutranksTheCriticsOpinion`
8. `whateverTheModelSaysTheRunEndsWithNothingLostFromTheFirstDraft`: 300 seeded runs with random replies
9. `everyRunEndsWithANamedReason`

`StrategiesTest` also runs the lab, in `theLabGradesTheVersionThatTheLoopKept`.

`GatewayTest` comes with the skeleton. `src/hardeningTest` has the edges: how quotes and numbers match, what the check
for suspicions misses and wrongly flags, that each labelled draft is caught by exactly the check its label names, what a
rejected revision is told, and a rejected version that turns out to be the best.

`./gradlew :agentic-patterns:reflection:liveTest` runs the loop once on Ollama. It asserts the guarantees, not quality.

## Built in more depth elsewhere

- [`agents-and-harnesses`](../../core-concepts/agents-and-harnesses): when the work can be run, an independent verifier
  with hidden cases beats any critic.
- [`evals`](../../core-concepts/evals): how to calibrate a judge on human labels before trusting it.
- [`support-agent`](../../problem-breakdowns/support-agent): the clean-slate judge on a bounded packet, where this
  module's `ReviewPacket` comes from.
- [`incident-investigation-agent`](../../problem-breakdowns/incident-investigation-agent): a clean-context verifier with
  tools, and memory across runs that a person confirms.
  [`personal-assistant`](../../problem-breakdowns/personal-assistant) has memory with one writer per user.
- [`llm-fundamentals`](../../core-concepts/llm-fundamentals): the grounding check on quotes, and the model gateway.

## Further reading

- Anthropic, [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents): the
  evaluator-optimizer workflow, and when it fits.
- Madaan et al., [Self-Refine](https://arxiv.org/abs/2303.17651), and Shinn et al.,
  [Reflexion](https://arxiv.org/abs/2303.11366): the loop, and the loop with memory.
- Huang et al., [Large Language Models Cannot Self-Correct Reasoning Yet](https://arxiv.org/abs/2310.01798), and Kamoi
  et al., [When Can LLMs Actually Correct Their Own Mistakes?](https://arxiv.org/abs/2406.01297): why the feedback has
  to come from somewhere reliable.
- Tsui, [Self-Correction Bench](https://arxiv.org/abs/2507.02778): models miss in their own turn an error they fix when
  it is shown as somebody else's text.
- Xu et al., [Pride and Prejudice](https://arxiv.org/abs/2402.11436): models favour their own output.

The list of patterns this series follows comes from Antonio Gulli's book *Agentic Design Patterns*. The design, text and
code here are our own.
