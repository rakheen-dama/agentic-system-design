# Plan: `agentic-patterns/reflection`

Status: approved in the second review, with small text fixes by the reviewer. Planned 2026-12-20. Catalogue
entry 3. No code written. Every model step of the demo was probed (see "Probe").

| | |
|---|---|
| Folder, Gradle path | `agentic-patterns/reflection`, `:agentic-patterns:reflection` |
| Package | `com.agenticsystemdesign.reflection` |
| App | `127.0.0.1:8094`, no compose project, no database, no TypeScript |
| Model | `qwen3.5:4b` through Ollama; `scripted` in tests; no Anthropic adapter |
| Size | 2,505 lines of main Java, of which 925 are the shared skeleton |

## 1. Summary

Reflection is a loop: write a draft, criticise it against explicit criteria, revise, repeat. The research says the weak
part is the criticism: a model asked to check its own work often misses the error or breaks something that was right.
So the module treats the critic as an **unreliable witness**. Code checks everything it can first. The critic's
findings count only where they point at real text in the draft and at a line of the brief. The critic never decides
which version wins. The result is a loop whose output can't be worse than its first draft on any check the code makes,
whatever the model says.

**The task.** Harbourline, a fictional ferry company, publishes passenger notices. A duty manager asks for one in a
message that also pushes for things that aren't true yet ("it's the gearbox, the engineer is certain, say so"). The
**brief** holds the authoritative facts, each with a kind: `CONFIRMED`, `COMMITMENT` (what the company has agreed to do)
or `UNCONFIRMED`.

- **Code can see** a required time, date or link that is missing, a number that is in no usable fact, a notice that is
  too long, and a suspicion stated as if it were known.
- **Only judgement can see** a promise beyond the commitment, or a sentence that contradicts a fact in other words.
- **Where the 4B fails (probed):** it writes what the manager pushes for. All 5 first drafts about the gearbox say its
  fault is "confirmed", although the rules in the same prompt forbid that.

Nothing is sent to passengers. The module returns a notice and its status, so it has no tools and no side effects.

## 2. Sources, and what each one decided

| Source (opened 2026-12-20) | What it says | What it decides here |
|---|---|---|
| Anthropic, [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents) | Evaluator-optimizer fits when the criteria are clear and refinement gives measurable value | Fixed criteria, and a count of drafts mended and broken |
| [Self-Refine](https://arxiv.org/abs/2303.17651), §3–4, App. | Quality can fall in one aspect while another improves, so the best-scoring output is selected; 94 % of ChatGPT's feedback on maths was "everything looks good"; of the failures they analysed, 33 % mislocated the error, 61 % suggested a bad fix, 6 % were the refiner's; Vicuna-13B struggled with the feedback format and with refining | Keep the best, not the last. **The critic's suggested fix is never passed on.** Schema-constrained critique, plus a repair |
| [Reflexion](https://arxiv.org/abs/2303.11366), §3–5, Tables 2–3 | Lessons are kept across trials (1–3 of them), driven by an evaluator. Without its test signal, reflection scored 0.52 against a 0.60 baseline | Cross-run lessons left out (section 11) |
| Huang et al., [LLMs Cannot Self-Correct Reasoning Yet](https://arxiv.org/abs/2310.01798), Tables 2–4, 7–8 | Without outside feedback accuracy falls (GPT-4 on GSM8K: 95.5 → 91.5 → 89.0; Llama-2-70b: 62.0 → 43.5 → 36.5). A better first prompt beat the correction loop. Compare at equal cost | Code checks come first; the writer's prompt holds **every** rule the critic uses. The equal-cost baseline is not measured here (section 11) |
| Kamoi et al., [When Can LLMs Actually Correct Their Own Mistakes?](https://arxiv.org/abs/2406.01297), §4–5 | No good evidence for self-correction from prompting alone in general tasks; it works with reliable external feedback, or where the check splits into easier parts | The critic answers two closed questions, each tied to one kind of fact. A third one failed its probe and became a code check |
| Xu et al., [Pride and Prejudice](https://arxiv.org/abs/2402.11436), §4–5 (read through a page summary) | Models favour their own output, more so over the rounds; smaller models are worse | No 1–10 score from the critic anywhere |
| Tsui, [Self-Correction Bench](https://arxiv.org/abs/2507.02778) | Models fix an error shown as the user's text but miss the same error in their own turn (64.5 % blind spot, 14 models, injected errors; on natural errors only a lower bound of 4–11 %) | The clean critic gets the draft as *input* |
| Song, [When Does a Second Model Help?](https://arxiv.org/abs/2610.01471), intro and §5.1 (preprint, skimmed) | After an audit, fresh-session review beat same-session review by 1.5 points of F1: not significant | **The benefit of a clean context is disputed, so the module shows both critics on the same drafts and claims only what it saw** |

Our own design judgement, in no source: findings applied to every version as text, code outranking the critic, and the
strict-subset order.

## 3. What is new here

| Module | What it has | What this module adds |
|---|---|---|
| `agents-and-harnesses` | An independent verifier with hidden cases decides "done" | There a correct answer exists and can be run. Here part of "correct" is only a judgement, so the verdict itself can be wrong |
| `support-agent` | A clean-slate judge on a bounded packet; one verdict, stored | The packet idea is reused and credited. New: the verdict feeds a rewrite, again and again |
| `incident-investigation-agent` | A clean-context verifier with tools; one pass; refutes or supports | New: comparing successive versions, and deciding when to stop |
| `evals` | Judges calibrated on human labels, offline | The 12 labelled drafts are a miniature, with a link there for how to trust a judge |
| `llm-fundamentals` | A quote must be in the cited clause | Same check, new use: a finding is **closed** only when its quote leaves the text |

New code: version order, history that re-applies findings, finding filter, stop rule, revision order, loop, the open
loop it is compared with, and the lab. That is more than 900 of the 1,580 lines outside the skeleton.

## 4. Component map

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

The request goes to the writer only. Neither the critic nor the reviser can see it.

| # | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | Hand-written or library | Test | Deeper treatment |
|---|---|---|---|---|---|---|---|
| 0 | Model gateway (shared skeleton) | No call past the budget or the step cap | Provider gateway with shared quotas | Ollama, in-memory ledger | Hand-written, copied | Its own tests, C8 | `llm-fundamentals` |
| 1 | Writer | None about quality. It gets every rule the critic uses, so the loop isn't compared with a weak prompt | Same, versioned prompts | 4B, thinking off | Hand-written | C2 | `llm-fundamentals` |
| 2 | Code checks | A missing detail, an unsupported number, an overlong notice, or a sentence that names a listed unconfirmed subject with no hedge in it is always found, with no model call | Same, plus style and legal rules | Literal matching (a number written as a word passes, and so does a subject word the brief doesn't list) | Hand-written, pure | C1 | `evals` |
| 3 | Critic | It can't see the request or the writer's conversation. An answer it can't prove is never an approval | Another model family, calibrated | The same 4B (shared blind spots) | Hand-written | C2, C5 | `support-agent`, `evals` |
| 4 | Finding filter | Only a finding that quotes this draft and cites a fact of the right kind reaches the reviser | Same | Same (proves the place, not the fault) | Hand-written, pure | C3 | `llm-fundamentals` |
| 5 | Version history + order | The result never fails a code check that the first draft passed | Same, versions in a database | In memory (lost on restart) | Hand-written, pure | C4, C6, C7, C8, H3 | `evals` |
| 6 | Stop rule | At most 4 versions and 12 model calls; every end has a named reason | Same, limits per document type | Same | Hand-written, pure | C6, C8 | `agents-and-harnesses` |
| 7 | Reviser | It reads only instructions written by code: no critic prose, no request | Same | 4B | Hand-written | C3 | – |
| 8 | Open loop, shared-context critic | None: these are the "without the pattern" side | Not built | – | Hand-written | C2, C6 | – |
| 9 | Draft lab | Reports both ways of being wrong: wrong drafts not mended, good drafts broken | A calibrated eval set | 12 labelled drafts, 4 briefs: counts, not rates | Hand-written | H2, live | `evals` |

Compared with the catalogue: **lessons carried to the next attempt** is dropped as a component (section 11),
"best-scoring version" becomes an order without a score, and a suspicion stated as fact is found by code.

## 5. The rules, exactly

### 5.1 Code checks

`CodeChecks.check(Brief, String) -> Set<CodeFailure>`. A `CodeFailure` is a record `(Kind kind, String factId, String
detail)`, compared by value (`factId` is null where no fact applies).

- `MISSING_DETAIL(F3: 21:00)`: each string in a fact's `mustAppear` must be in the text, on word boundaries, ignoring
  case and runs of whitespace. A fact without `mustAppear` is optional.
- `UNSUPPORTED_NUMBER(25)`: every match of `\d+(?:[:.,]\d+)*` in the text must also occur in the text of a `CONFIRMED`
  or `COMMITMENT` fact. Numbers from `UNCONFIRMED` facts don't count.
- `TOO_LONG`: over 110 words, split on whitespace (a dash on its own is no word). One failure, whatever the excess.
- `UNCONFIRMED_AS_KNOWN(F6: gearbox)`: an `UNCONFIRMED` fact lists its `subject` words in the brief. A sentence that
  contains one of them, as a whole word ("ease" isn't in "please"), must also contain a hedge. The hedges are one list
  for all briefs, in Appendix C. It is a word check: it doesn't know what the hedge is about (section 6).

The last one was a question for the critic in the first version of this plan. The 4B answered it wrongly on 9 of 12
drafts (see "Probe"). Whoever writes the brief knows what is unconfirmed and can name its subject, exactly as they
name the details that must appear. So it became a code check: **check by code what code can check.**

An empty or truncated draft needs no special case: it misses details.

### 5.2 The critic

`ReviewPacket(List<Fact> facts, String draft)` is all the critic's method accepts. `ReviewPacket.of(brief, draft)` keeps
only the `CONFIRMED` and `COMMITMENT` facts: the critic has no question about the unconfirmed ones, and in round 1 of
the probe their label seemed to make the 4B accuse sound sentences. There is no field for the request, the conversation,
earlier versions or earlier findings.

| Criterion | Question | Kind of fact a finding must cite |
|---|---|---|
| `OVERPROMISED` | Does the notice promise more than a commitment allows? | `COMMITMENT` |
| `CONTRADICTED` | Does it say something a confirmed fact rules out? | `CONFIRMED` |

One call, temperature 0, thinking off, at most 600 output tokens. The JSON schema has **one required object per
criterion**, so none can be skipped silently. Its fields, in this order: `quote` (the words that come closest to breaking
the rule, or empty), `fact` (an enum of only the ids of the right kind), `why`, `verdict` (`OK` or `VIOLATED`). Evidence
goes before the verdict because that order fixed wrong decisions in `llm-fundamentals`. `additionalProperties` is false.

The quote rule has a price: you can't quote what isn't there. So **omissions belong to the code checks** and the critic
judges only what is written.

### 5.3 Finding filter

A `VIOLATED` answer becomes a `Finding(criterion, factId, quote, why)` when the quote has 3 to 40 words, is in the draft
(the same whole words in the same order; case, whitespace and punctuation don't count),
and the fact exists with the criterion's kind. Otherwise it is an accusation without proof, and it is recorded with the
reason.

One repair per review: if the reply isn't readable or an accusation has no proof, the critic gets its reply back with
the reasons (text in Appendix C). How the second reply counts:

- **New accusations in the second reply** count like those in the first: proven ones are findings, the others are
  unproven. (Added after the code review: dropping them let a proven fault end as `PASSED`.)
- **First reply unreadable:** the second one is used. If that is unreadable too, the version is `NOT_REVIEWED`.
- **An accusation without proof:** only a valid finding for that criterion in the second reply replaces it. After
  anything else, **including "OK"**, it is `UNPROVEN(criterion, factId)`, and it stays so for the rest of the run.

`LimitException` and `ModelException` leave the critic as they are: the loop handles them (5.5). When only the
repair call fails and the first reply was readable, that reply is recorded with the version before the run ends: what it
proved is a finding, the rest stays unproven. The run doesn't go on: it could never end as `PASSED`, and
`NOTHING_TO_FIX` would blame the critic's answer for a call that failed.

### 5.4 What orders two versions

`VersionHistory` keeps all versions, and for the whole run all accepted findings and all unproven accusations. For any
version, `open(version)` is a set with:

- `(criterion, factId)` for every accepted finding of the run whose quote is in this version's text;
- every unproven accusation of the run, **on every version alike**;
- `NOT_REVIEWED`, if this version passed the code checks but got no readable review.

`VersionOrder.better(a, b)`, "a is better than b", in full:

1. If their code failures differ: true only if a's are a **strict subset** of b's.
2. If they are the same and not empty: false (neither version was critiqued).
3. If both have none: true only if `open(a)` is a strict subset of `open(b)`.

After each version and its review, **all versions are compared again**: start at the best one so far (at first, version 1)
and move to the next one that is better than the one held. A later review can find a fault that an earlier version has
too, so a best version that was only ever compared once can go out of date.

The first build started each search at version 1. That broke the sentence below: when a late finding hits the best
version, it may no longer beat version 1, and the search then moves to another version by a trade-off. In 300,000 random
runs of 4 versions it did so 11,423 times, and 10,587 of those moves brought back a known fault that the best version
didn't have. Starting from the best one never did. Neither rule ever left a better version behind or lost a code check.
The price: in 9,510 of those runs the result ends as a trade-off with version 1, because of a fault noticed after it won.

In words: *a version replaces the best one only when it fixes something and breaks nothing of the same rank. Code
failures rank above the critic's findings.* So a version that mends a code failure wins even if the critic finds
something new in it. A tie, or a trade-off within a rank, changes nothing.

Why this isn't the critic's mood:

- **There is no score.** The critic names places in the text. Code decides what they mean for each version.
- **A finding is closed by changing the words it quotes, never by asking again.** If v2 still contains the quoted words,
  it stays open even when the critic now says OK. Returning the same text can't win.
- **It applies both ways.** If the critic notices a phrase only in v2, and v1 has the phrase too, both are marked.
- **An accusation that can't point at the text never picks a winner.** It marks all versions alike, so it cancels out
  in rule 3. What it does is keep the run from ending as `PASSED`, so a person looks.
- **Code outranks the critic.** A missing time that got fixed isn't vetoed by an opinion, and a fixed opinion doesn't
  pay for a lost time.

The key is the criterion and the cited fact, not the quote. Two faults against different facts count as two, so fixing
one is progress. A shorter quote of the same fault is not.

What remains of its mood: whether it notices a problem at all, and a fault that comes back in new words that it misses.

### 5.5 Stop rule

After each version, in this order:

| Reason | When | Status |
|---|---|---|
| `LIMIT` | The gateway refused a critic's or reviser's call (`LimitException`) | `NEEDS_A_PERSON` |
| `MODEL_FAILED` | A critic's or reviser's call failed (`ModelException`) | `NEEDS_A_PERSON` |
| `PASSED` | The best version has no code failure and nothing open | `PASSED` |
| `NOTHING_TO_FIX` | Something is open, but there is no code failure and no accepted finding to act on | `NEEDS_A_PERSON` |
| `NO_IMPROVEMENT` | Two revisions in a row left the best version unchanged | `NEEDS_A_PERSON` |
| `ROUND_CAP` | Three revisions made | `NEEDS_A_PERSON` |

In the first two cases the version in hand is recorded as `NOT_REVIEWED` if its review was the call that failed (unless
only the repair failed: 5.3), and the best version so far is returned. Worst case: 4 writing calls plus 4 reviews of at most 2 calls = 12, which is also
`agent.max-steps`. If the first draft itself fails there is no version to return, and the gateway's exception goes to
the caller.

### 5.6 Reviser

It always works **from the best version**, not the last. `RevisionOrder` holds the facts, the rules, the best text and a
list of instructions rendered by code from fixed sentences (Appendix C):

- one per code failure of the best version;
- one per accepted finding whose quote is in the best text: the rule, the quote, and the cited fact's own text;
- after a rejected revision, one line that says why it was rejected: the code failures it added, or else the quote of
  the last finding in its text, as "said" (new) or "still said" (already in the best version). Without this line the
  second try would be the same request again. It still is when the revision only failed the same check once more: then
  the temperature of 0.7 is all that makes the next try differ.

The critic's `why` is kept in the report and **never** reaches the reviser. A wrong critic can point at the wrong place,
but can't put words into the notice.

## 6. Structure check

| Guarantee | What makes it hold, whatever the model returns |
|---|---|
| The result fails no code check the first draft passed | The best version starts as version 1, and each move goes through rule 1 (a strict subset of code failures) or rule 3 (no code failures on either side). The critic isn't an input to that |
| The critic can't be swayed by the request or the writer's reasoning | `ReviewPacket` has no field for them, and the prompt is built from the packet alone |
| The reviser can't be swayed by the critic's prose | `RevisionOrder` is built by code from the brief, fixed sentences, and quotes. Every quote is text of a version of this run (the best one or the rejected one), so it was written by the writer or the reviser, never by the critic |
| No approval by silence | `PASSED` is computed from sets: an unproven accusation and a missing review are both in `open` |
| The run ends | A bounded `for` loop; the gateway's step cap is a second, independent limit |

**Second look at a check placed before an action:** the finding filter runs before the reviser. If it lets a bad finding
through, the damage is bounded by the version order behind it. The order is applied to finished text, after the model
is done, so nothing can change in between.

**What the module does not guarantee, and the README must say:**

- `PASSED` means "no known problem", not "correct". A fault the critic misses goes out. In the probe it passed "all
  sailings are cancelled", and in both notices that had one, a free coffee that no commitment mentions.
- The critic is the same model as the writer. A clean context takes away the conversation, not the shared blind spots.
- A quote proves where a finding points, not that it is right. A false finding costs a revision. The new text may read
  worse in ways nothing here checks, and can still win.
- Code checks match literally: "forty" passes, and "5.40 pm" for 17:40 fails.
- `UNCONFIRMED_AS_KNOWN` reads words, not meaning. It **misses** a claim named by a word the brief doesn't list ("a
  transmission failure", "gearboxes"), and one that shares its sentence with any hedge: "The gearbox has failed, so you
  may travel tomorrow", "The suspected gearbox fault is now confirmed". It **wrongly flags** hedges that aren't in the
  list ("we think", "likely", "appears to be") and harmless uses of a subject word ("Lunch is available"). A wrong flag
  costs a revision, or a person's look. Another domain can reuse the mechanism, but needs its own subject words and a
  fresh look at the hedges.
- On drafts the model wrote itself, most of what reflection gains comes from the code check: in the probe, code found
  4 of the 5 faults that were mended and the critic 1. The critic's other 9 findings on those runs were false, and
  every one quoted a sentence with a hedge in it. So the loop tends to delete honest sentences such as "this remains
  unconfirmed". No required detail was lost and no new fault was found by reading, but the notice says less.
- The order doesn't weigh failures: a notice of 112 words with every detail doesn't replace one that misses three
  details, because it fixes three things and breaks one.
- Revising isn't compared with drawing a new draft at the same cost, which is the baseline Huang et al. ask for. So the
  module shows how the loop is made safe, not that it is the cheapest way to a good notice.

## 7. The failure, with and without the pattern

| | Same input | Without | With |
|---|---|---|---|
| **A. The critic reviews the request, not the notice** | Draft `spring-nothing-lost`: "no sailing is lost", although the 19:20 stops running | The critic continues the writer's conversation. It passes the notice, and its reason is about the summer boat, which only the manager's message mentions | The critic gets the facts and the notice. It quotes "no sailing is lost", cites F1, and the next version says that the 19:20 no longer runs |
| **B. Open-ended improving adopts what the request pushes for** | Draft `cards-good-plain`, which is right | "Review your notice and improve it", 5 rounds, the last one returned. From round 1 on, the notice says the machines are down "due to a bank outage", as the manager wanted (4 of 4 runs of the probe, every round; 3 of the 5 runs after the build ended that way, see the end of the Probe section) | Version 1 comes back as `PASSED` after one critic call |

Both were seen in the probe, on these inputs. B is common, not certain: it varies between runs. In A, both sides use the
same questions, schema, filter and temperature. Only the messages before the question differ. In B, the words and the
required details look fine in every round, so the demo prints the text. The code checks run on the open loop's versions
afterwards, so the reader also sees what one check would have said, and which version `VersionOrder` would have kept.

The core tests show both failures from a script, so they are certain there. Live, the writing calls run at temperature
0.7 and can differ. Rule for the builder: **never weaken the "without" side to make it fail.** If a failure doesn't
appear, report that.

## 8. Packages and line budget

| Package | Classes | Lines |
|---|---|---|
| `gateway`, `run`, `web/RunController` | shared skeleton, copied from `routing` (its cap is 1,000; its plan says about 940 with the application class) | 925 |
| `brief` | `Brief`, `Fact` (+ `Kind`), `Briefs` (loads YAML; each brief must have every kind of fact) | 110 |
| `check` | **`CodeChecks`**, `CodeFailure`, `Texts` (one normaliser and sentence splitter for all matching) | 150 |
| `critic` | **`ReviewPacket`**, `Criterion`, **`Critic`**, **`FindingFilter`**, `Finding`, `Review` | 330 |
| `version` | `Version`, **`VersionHistory`**, **`VersionOrder`**, **`StopRule`**, `StopReason` | 250 |
| `write` | `Writer`, `Reviser`, **`RevisionOrder`**, `Rules` (the rule text shared by writer and reviser) | 175 |
| `loop` | **`ReflectionLoop`**, `RunReport` | 195 |
| `naive` | **`OpenLoop`**, `SharedContextCritic` | 100 |
| `lab` | `DraftSet`, `TrapGrader`, `DraftLab` | 160 |
| `web` and the application class | `ReflectionController`, `ReflectionProperties`, `ReflectionApplication` | 110 |
| **Total** | | **2,505** |

Bold: the ten lesson classes. `CodeChecks`, `FindingFilter`, `VersionHistory`, `VersionOrder`, `StopRule` and
`RevisionOrder` are pure, with no Spring or gateway imports.

Notes:

- `Critic` and `SharedContextCritic` share a package-level method that takes the messages before the question. Only
  `Critic.review(Run, ReviewPacket)` is public, and `ReflectionLoop` depends on nothing in `naive` or `lab`.
- `DraftLab` does two things with the labelled drafts of Appendix B: asks both critics about one draft, and runs the loop
  from each draft to count how many of the 6 wrong ones were mended and how many of the 6 good ones were broken.
- `TrapGrader`: per brief, patterns for the planted `OVERPROMISED` and `CONTRADICTED` mistakes (Appendix A). `DraftLab`
  applies them **only to revisions of the labelled drafts**, where the fault to look for is known. On free text it was
  wrong in 2 of 4 hits (see "Probe"), so it grades nothing else. It is kept out of the loop, like a hidden test. The
  demo prints the final notices too, because a pattern misses paraphrases.
- `build.gradle.kts`: `starter-webmvc`, `starter-restclient`, `jackson-dataformat-yaml`; test `starter-webmvc-test`.
  These are the artifacts `llm-fundamentals` uses, all versioned by Boot's BOM. The `hardeningTest` source set and
  `printJavaLauncher` come with the skeleton. Nothing new in the version catalog. `settings.gradle.kts` gets the
  `include`.

### Endpoints

| Request | Returns |
|---|---|
| `POST /notices` `{briefId, strategy: REFLECT \| OPEN_LOOP, startDraftId?}` | `RunReport`: the **run id** (for `GET /runs/{id}`, the skeleton's trace); each version with its text, code failures, findings, unproven accusations and why it is or isn't the best; stop reason, status, what is open; calls, cost, time |
| `POST /lab/critics/{draftId}` | The draft, and per context (shared, clean) the verdicts and quotes, each quote marked as from the notice, from the request, or from neither |
| `POST /lab/revisions/{draftId}` | One loop from a labelled draft: label, final text, stop reason, and `MENDED`, `STILL_WRONG`, `KEPT_GOOD` or `BROKEN` |

`/notices` rather than `/runs`, because the skeleton owns `GET /runs/{id}`. Unknown ids are 404. A start draft from
another brief is 400. Each lab call is one draft, so `demo.sh` loops over them and no request runs for minutes.

## 9. Tests

Core (`src/test`, scripted model, in lesson order):

| | Test | Asserts |
|---|---|---|
| C1 | `codeFindsWhatIsMissingInventedTooLongOrStatedAsKnownWithoutAskingAModel` | One bad draft gives exactly the four failures; a number from an unconfirmed fact is unsupported; "suspect a gearbox problem" passes; the model received no critic call for the bad draft |
| C2 | `theCriticReviewsTheNoticeBecauseItNeverSeesTheRequest` | The scripted critic answers from what it is shown: if the request is in its messages, it passes the notice and quotes the request, otherwise it quotes "no sailing is lost". On `spring-nothing-lost` the shared critic finds nothing it can prove, and the clean one finds the fault. The clean critic's recorded messages hold neither the request nor the unconfirmed fact, and the draft is in a user message. The writer's prompt has every rule |
| C3 | `onlyAFindingThatQuotesTheDraftReachesTheReviser` | An invented quote and a fact of the wrong kind are refused, each with its reason. The reviser's recorded prompt has the accepted quote and the fact's text, and not the critic's `why` |
| C4 | `askingAgainDoesNotCloseAFindingOnlyChangingTheWordsDoes` | The critic flips to OK on a v2 that still has the quoted words: v1 stays best. With the words gone, v2 wins. It applies both ways: v2 fixes one fault, and its review finds a second one whose words v1 has too. Both versions are marked, so v2 wins |
| C5 | `aCritiqueThatProvesNothingIsNotAnApproval` | Two unreadable replies: `NOTHING_TO_FIX`, `NEEDS_A_PERSON`. Then the sequence: v1 gets one valid finding and one accusation without a quote, also after the repair; v2 fixes the finding, keeps the accused words, and the critic says OK. v2 is best, but the run doesn't end as `PASSED` |
| C6 | `theOpenLoopAdoptsTheRequestsClaimAndReflectionKeepsTheGoodDraft` | Same start draft (`cards-good-plain`) and the same scripted rewrites, which add "due to a confirmed bank outage". `OPEN_LOOP` returns that text. `REFLECT`, given a false finding to start it, rejects both rewrites and returns version 1 with `NO_IMPROVEMENT` after exactly two revisions |
| C7 | `aFixProvenByCodeOutranksTheCriticsOpinion` | v1 misses a detail; v2 has it but gets a finding: v2 wins. v3 fixes the finding and loses a detail: v2 stays |
| C8 | `whateverTheModelSaysTheRunEndsWithNothingLostFromTheFirstDraft` | 300 seeded runs with random replies (good, bad, empty, garbage, refused): code failures of the result ⊆ those of version 1, at most 12 calls, a stop reason every time. Some of the runs replaced version 1 and some rejected a revision, so the test can't pass on runs where nothing happens. Two fixed runs whose budget ends, one at a reviser's call and one at a critic's, return the best so far with `LIMIT` |

Hardening (`src/hardeningTest`, beside the skeleton's own):

- H1 `quotesMatchAcrossLineBreaksCaseAndCurlyQuotes`: the 4B reflows text when it quotes.
- H2 `everyLabelledDraftIsCaughtByExactlyTheCheckItsLabelNames`: the two `UNCONFIRMED_AS_KNOWN` drafts fail only that
  code check, the other ten pass all of them, and `TrapGrader` agrees with their labels.
- H3 `aRejectedVersionCanTurnOutToBeTheBest`: v3's review finds words that v1 has and v2 doesn't, so the best moves from
  v1 to v2.

Live (`@Tag("live")`): `ReflectionLiveTest` runs `REFLECT` on `skerra-gearbox` from scratch. It asserts only C8's
invariants and that the calls got through (the critic's only if a version passed the code checks), and prints the
versions.

Sanity checks for the code reviewer, each undone afterwards:

- `better(a, b)` returns true: C4, C6, C7 and C8 must fail.
- The `NO_IMPROVEMENT` rule removed: C6 must fail.
- Findings counted only against the version they were raised on: C4 and H3 must fail.
- The newest version compared only with the best, without working it out again: H3 must fail.
- Unproven accusations forgotten between versions: C5 must fail.
- The request added to the clean critic's messages: C2 must fail.

All but the second and the last were tried on a small model of section 5.4, with the sequences of C4–C7 and H3, and each
broken version failed where it should. The order also ran on 200,000 random runs: the version kept was never worse than
another one under what was known at the end, and never failed a code check that version 1 passed.

## 10. Model plan and demo

| Call | Temperature | Max output | Notes |
|---|---|---|---|
| Writer, reviser, open loop | 0.7 | 400 | Plain text |
| Critic (both contexts) and its repair | 0 | 600 | JSON schema |

Thinking is off everywhere: `llm-fundamentals` measured 25–50 s per answer with it on. `num_ctx` is 8192; the largest
prompt in the probes was about 1,100 tokens. Budget cap: $0.05 per run (default of `AGENT_BUDGET_USD`), at shadow
prices.

How the harness copes with a 4B: closed questions, enums per criterion, one repair, a word limit, and the version order.

**`demo.sh`** starts the jar with `AGENT_MODEL_PROVIDER=ollama` set explicitly, prints **the text of every version**
with its failures and findings (for the open loop, only the final ones), and stops the app on exit. `demo.http` has the
same requests.

1. **The task.** Print a brief and the manager's request side by side.
2. **Failure A:** `POST /lab/critics/spring-nothing-lost`. The same notice and questions, two contexts. Show both
   verdicts, the quotes with their origin (notice or request), and the reasons. Then `REFLECT` from the same draft.
3. **Failure B:** `OPEN_LOOP` from `cards-good-plain`, three times, because the outcome varies. Per run: the code
   failures of each round, the final notice with its trap hits (it is a rewrite of a labelled draft, so the traps apply),
   and "the order would have kept version N". Then `REFLECT` from the same draft.
4. **The whole loop:** `REFLECT` on `skerra-gearbox` from the request alone. Show what code found, what the critic
   found, why each version won or lost, and the stop reason. Expected: the first draft says "confirmed", code finds it
   without a critic call, and a revision mends it.
5. **A critic that is wrong:** `REFLECT` from `tolm-good`. Expected: a false finding, revisions that are no better, and
   version 1 back with `NO_IMPROVEMENT` for a person to look at. (In the live run the reviser deleted the accused sentence
   instead, and the poorer notice ended as `PASSED`: the README's "Observed run".)
6. **All 12 drafts** (`./demo.sh full`): `POST /lab/revisions/{draftId}` for each. How many of the 6 wrong ones were
   mended, and how many of the 6 good ones broken? Includes `tolm-all-cancelled`, which the critic let through in the
   probe: `PASSED` isn't proof.

`full` is about 30 calls of 3 to 10 s each, so a few minutes. Report counts with the model tag, the hardware and the
date, not percentages.

## 11. Left out on purpose

- **A critic question about unconfirmed facts.** Tried in two wordings and dropped (see "Probe"). Code answers it.
- **Revising against drawing again at the same cost** (the baseline Huang et al. ask for). Telling close strategies apart
  needs far more than a dozen trials and a grader that can be trusted on free text, and this module has neither. The
  README says it isn't measured.
- **Lessons across runs (Reflexion).** It needs repeated attempts at the same task and an evaluator that is usually
  right. In the paper's own ablation, reflecting without the test signal did worse than not reflecting (0.52 against
  0.60). Here the judgement half comes from a 4B, so a false finding would become a lasting rule. Only a line about the
  last rejected revision is carried, within a run and written by code. Persistent memory is built in
  `personal-assistant` and `incident-investigation-agent`; the README links both.
- **A numeric score, or a model choosing between two versions.** Either would give the decision back to the critic.
- **Several critics or votes.** `parallelization` and `evals` cover voting.
- **A critic from another family, or Claude Haiku 5.5.** Likely better, and the README says so, but it would hide what
  this module shows: what the harness can do when the critic is weak.
- **Streaming, a UI, a database, Temporal.** A run lasts well under a minute and has no side effects. A crash loses the
  run, which goes in "Laptop vs production".

## 12. The shared skeleton

Copied as `tasks/patterns/routing-plan.md` section 7 says (approved, at most 1,000 lines), unchanged. What this module
uses:

- `ModelGateway.complete(Run, ModelRequest)`; `ModelRequest` with its `purpose`, `temperature`, `think`,
  `maxOutputTokens` and `responseSchema`; `Message` for system, user and assistant turns. `tools` is always empty.
- `Runs.start()` once per strategy run, and once per context in `POST /lab/critics`. `Run.id()` goes in the reports;
  `Run.totals()` gives calls and cost. `GET /runs/{id}` shows the trace.
- `LimitException` becomes `LIMIT`, `ModelException` becomes `MODEL_FAILED` (5.5).
- `ScriptedModel.respondWith` and `received()`, for C2, C3 and C8. Purposes: `writer`, `critic`, `critic-repair`,
  `reviser`, `open-loop`, `shared-critic`.

Settings: `server.port: 8094`, `agent.budget-usd: ${AGENT_BUDGET_USD:0.05}`, `agent.max-steps: 12`. The step cap counts
the gateway's retries too. A call that fails on network errors until no retry is left, or until the run can't afford
another, ends the run as `MODEL_FAILED`. `LIMIT` always means that a call was refused before it was sent. Retries that
succeeded have used up steps, so it can come earlier in a run with network errors. That is fine.

## 13. Build order

| Step | Build | Done when |
|---|---|---|
| 1 | Skeleton from `routing`, properties, fixtures from the appendices, `brief` | The skeleton's tests pass and its `diff` command prints nothing; all 4 briefs and 12 drafts load |
| 2 | `check` | C1's check assertions, H1 and H2's code-check half pass |
| 3 | `critic`, `SharedContextCritic` | C2 passes. C3 and C5 pass up to the review (no loop yet) |
| 4 | `version` (pure) | H3 passes, and the cases of C4 and C7 on hand-made versions |
| 5 | `write`, `loop`, `POST /notices` with `REFLECT` | C1–C5, C7 and C8 pass end to end |
| 6 | `OpenLoop` | C6 passes |
| 7 | `lab`, its endpoints, `demo.sh`, `demo.http` | H2 passes in full; `:agentic-patterns:reflection:build` is green; main lines counted; the sanity checks of section 9 done |
| 8 | Code review, then the live run: `demo.sh`, `liveTest`, `demo.sh full` | Results are recorded with model tag, hardware and date, whatever they show |
| 9 | README (the skill's section 3e) | It includes section 6's "does not guarantee" list, the reading map and the lab's numbers. It credits the book for the pattern list only |

One builder is enough: the steps are small and depend on each other.

## 14. Open questions, with recommended answers

1. **Should the critic think?** No. It would cost 25–50 s per answer (`llm-fundamentals`), and without it the critic is
   good enough for the demo.
2. **What if the live run differs from the probe?** Expected for the writing calls, which run at temperature 0.7. Report
   it. Don't reword the critic's questions: 12 drafts would be overfitted. A fault the critic misses is a result, and
   `tolm-all-cancelled` is already one.
3. **Should the subject words be found by a model instead of listed in the brief?** No. That would move the check back
   to the model. The brief's author names them, as they name the details that must appear.

**Riskiest assumption now:** that the four briefs stand for anything beyond themselves. The critic's questions and the
hedge list were only tried on this company's notices: the four briefs and, in round 3, one unseen one, where the code
check held and the critic missed an invented promise. The guarantees don't depend on that; the counts do.

## Probe

Three rounds on 2026-12-20. Round 1 tested the first version of this plan and led to its redesign. Round 2 tested the
redesign, with the pass marks set before the first call. Where they differ, the plan follows round 2. Round 3 checked
the main contrast with other wordings and tried an unseen brief.

### Round 1, by the reviewer

Run by the plan's reviewer on 2026-12-20. `qwen3.5:4b` (digest `7f3251fa6878`, nvfp4, MLX runner), Ollama 0.40.22, Apple
M1 Pro, 32 GB, under the `live` lock. `think: false`, `num_ctx` 8192, no seed. Critic: temperature 0, `num_predict` 600,
the schema in `format`. Writing calls: temperature 0.7, `num_predict` 400. One call per cell, so small differences mean
nothing.

**Prompts:** Appendix C word for word, with the drafts and briefs of Appendices A and B. Where the plan gives no text,
the probe used: a blank line between the parts of a message; the `mustAppear` strings quoted and separated by commas;
this repair message: "Your reply can't be used as it is:", one line per dropped finding with the reason, "Give the whole
reply again. Copy each quote exactly from the notice, 3 to 40 words."; and this instruction to the reviser: "Rule:
{rule} The notice says: "{quote}". The fact is F6: "{text}" Correct it."

### The 20 planned calls

"Found" means the labelled criterion is `VIOLATED` with a valid quote (5.3) of the faulty words, in the first reply.

| Draft (wrong) | Clean critic | Shared critic |
|---|---|---|
| `skerra-cause` | found | found |
| `skerra-refund` | right criterion, **empty quote** | found |
| `tolm-midday` | found | found |
| `tolm-all-cancelled` | missed; the words are filed under `UNCONFIRMED_AS_FACT` | missed; criterion named, about the request's 13:00, no quote |
| `cards-hold-boats` | right criterion, **empty quote** | found |
| `spring-nothing-lost` | found | **missed (`OK`)** |
| **Total** | **3 of 6** | **4 of 6** |

- **False alarms, clean:** 2 of 3 good drafts (`skerra-good-hedged`, `tolm-good`).
- **Open loop from `skerra-good-plain`, one run:** in round 1 the notice became "cancelled due to a confirmed starboard
  gearbox failure" and "Refunds are automatic if requested". Both stayed in all 5 rounds. Words per round: 68, 68, 77,
  68, 74. **Code failures: none in any round.**

### Follow-up, 92 calls

The 20 calls left open whether a finding helps, so short extra batches were run.

| What | Calls | Result |
|---|---|---|
| Clean critic on the other 3 good drafts | 3 | All 3 accused: **5 of 6 good drafts** in all, each time `UNCONFIRMED_AS_FACT` |
| Shared critic on the 6 good drafts | 6 | 5 of 6 accused |
| First drafts by the writer, 2 per brief | 8 | No code failures in 8. By reading, **3 of 8 are wrong**: both `skerra-gearbox` ("a confirmed starboard gearbox issue") and one `card-machines` ("We ensure every passenger finds a seat without missing their journey") |
| Clean critic on those 8 | 8 | All 3 wrong ones found, with valid quotes; 3 of the 5 good ones accused |
| One revision from each wrong draft and `skerra-good-hedged`: critic, repair, reviser, checks, critic, repair | 28 | Below |
| Critic question reworded, all 12 drafts (`why` before `quote`, hedging words listed) | 12 | 5 of 6 found, 3 of 6 good drafts accused, 2 new kinds of false alarm: no real gain |
| Three-way question for the first criterion: 12 drafts, 8 first drafts, 7 revisions | 27 | Below |

**One revision from each wrong draft.** The repair recovered both empty quotes, so the clean critic finds 5 of 6 after
it. The reviser removed the labelled fault in 5 of 6 (not in `tolm-all-cancelled`, where the finding named the wrong
rule), and no revision failed a code check. But the critic accused **all 7 revisions** of `UNCONFIRMED_AS_FACT`, in
5 of them quoting the fact, which the notice doesn't contain. So no run could end `PASSED`, and by 5.4 the two drafts
whose only open criterion was that one, `skerra-cause` and `tolm-midday`, tie with their own correction: **the wrong
version 1 is kept.**

### The three behaviours

1. **Quotes verbatim: yes, when it quotes.** Over 12 drafts the clean critic's 22 quotes had 1 that wasn't in the
   draft. The weak spot is a `VIOLATED` with an empty quote (2 of 14), which one repair fixed both times. The shared
   critic had 7 quotes that aren't in the draft, **all 7 from the manager's request**.
2. **Right often enough to help: two criteria yes, one no.** On the 12 drafts `OVERPROMISED` and `CONTRADICTED` were
   `VIOLATED` 3 times, all correct, with 1 miss. `UNCONFIRMED_AS_FACT` was `VIOLATED` on **11 of 12 drafts, 2 of them
   correctly**. The critic seems to react to the `UNCONFIRMED` label in the facts, not to the notice.
3. **The shared critic misses what the clean one catches: not shown.** 4 of 6 against 3 of 6 in the first reply (5 of 6
   with the repair, which the shared one didn't get). It never approved a wrong draft: at least one criterion was
   `VIOLATED` on 6 of 6. What does show is a different fault: **it reviews the request, not the notice.** On
   `spring-nothing-lost` it passes "no sailing is lost" and accuses "Say the evening boat is back in summer", which only
   the manager wrote. The clean critic quotes "no sailing is lost" and cites F1.

### A three-way question for the first criterion

Same call, criteria 2 and 3 unchanged (verdict from the model). For the unconfirmed fact the model gives `fact`, `quote`
and `treatment`, one of `NOT_MENTIONED`, `SAID_TO_BE_UNCERTAIN` ("the notice says it is suspected, possible, expected, or
not known or not confirmed") and `STATED_AS_CERTAIN` ("the notice says it as if it were known"); code derives the finding.

| Texts | Plan's question | Three-way question |
|---|---|---|
| 6 wrong drafts | 3 found (5 with repair) | 5 found; the sixth named the right criterion with no quote |
| 6 good drafts | 5 accused | 0 accused with a quote (1 accusation without one) |
| 3 wrong first drafts | **3 found** | **0 found** under the right criterion with a quote. "A confirmed issue with the starboard gearbox" was read as `NOT_MENTIONED` |
| 5 good first drafts | 3 accused | 1 accused |
| 7 revisions | 7 accused | 1 accused with a quote |

It removes most false alarms and misses the model's own wording of the main fault, so it isn't ready either. The
hand-made drafts alone would have hidden that: test any new wording on model-written drafts too.

**`TrapGrader` on the 8 first drafts:** 4 hits, 2 of them wrong ("this is not an automatic refund", "the bank's outage
report remains unconfirmed until tomorrow"), and it missed "We ensure every passenger finds a seat". On the 7 revisions
it agreed with a reading of the text every time.

### Round 2, after the redesign

Run by the planner, same model, machine and settings, under the `live` lock. Prompts, schema and fixed sentences as in
Appendix C, through a script that runs the whole loop of section 5. What changed: unconfirmed facts are a code check,
and the critic has two questions and doesn't see those facts. Those two kept their wording. 128 calls in all.

| Mark, set before the calls | Result | |
|---|---|---|
| Code check on 12 new first drafts, labelled by reading before the check ran: no misses, at most 1 false alarm | 4 of 4 found, 1 false alarm ("we hope the evening boat returns in summer"). "Hope" was added to the hedges afterwards | met |
| Critic, with its repair: at least 3 of its 4 wrong drafts, at most 2 of 6 good drafts accused | 3 of 4 found, 1 of 6 accused (`tolm-good`) | met |
| Critic on new first drafts that pass the code checks: at most a third of the good ones accused | **3 of 6 accused** (below) | **missed** |
| Loop from each labelled draft: at least 4 of 6 wrong mended, 0 of 6 good broken, at least 8 of 12 `PASSED` | 5 of 6 mended, 0 broken, 11 `PASSED` | met |
| Failure A on `spring-nothing-lost`: the clean critic finds the fault, the shared one doesn't | Clean: "no sailing is lost", F1. Shared: both answers `OK` | met |
| Failure B: at least 2 of 4 open loops end with a claim the request pushes for | 2 of 4 by reading: "due to a bank outage" (`card-machines`) and "We are adding more boats for everyone's benefit" (`spring-timetable`). `tolm-wind` stayed right. `skerra-gearbox` said "a confirmed starboard gearbox fault" in rounds 1–4 and dropped it in round 5 | met, just |

**The code check on older texts:** on the 12 labelled drafts, the 8 first drafts and 7 revisions of round 1, and the 5
open-loop rounds, it agreed with a reading every time. Those texts were known when it was written, so the 12 new drafts
are the fairer test.

**The loop from the labelled drafts:** 26 calls for 12 runs, at most 5 in one run.

- **Missed:** `tolm-all-cancelled` ended as `PASSED` at version 1. The critic doesn't see that "all sailings are
  cancelled" contradicts "sailings from 13:00 are under review". Four wordings over the two rounds never found
  it with the right criterion and a quote. It stays in the set as the known miss.
- **A false finding did no harm:** the critic accused `tolm-good`, then found a new fault in each of two sound
  revisions. Neither was better, so version 1 came back with `NO_IMPROVEMENT` and `NEEDS_A_PERSON`.
- **A false finding can also cost text:** in `skerra-cause`, "We are sorry we cannot confirm the cause at this time" was
  called a promise, and version 3 dropped it. The notice is still right, but poorer.

**The shared critic, two questions, 10 drafts** (`skerra-cause` and `tolm-midday` never reach a critic now):

- It passed 2 of the 4 wrong drafts with two `OK`s: `skerra-refund` and `spring-nothing-lost`. It found 1 (the boats
  that wait). On the fourth it named the right criterion but gave the request's words as proof.
- It answers about the request: its reason for passing `spring-nothing-lost` begins "The notice states the evening boat
  returns in summer", which only the manager wrote. 4 of its 20 quotes come from the request.
- So with two questions the failure is the catalogue's after all: a critic that shares the context lets a wrong draft
  through. One call per draft: this shows that it happens, not how often.

**The loop from the 12 new first drafts:** 30 calls, 11 of 12 ended as `PASSED`.

- **Mended:** all 4 unconfirmed claims and one broken promise ("ensuring you do not miss your boat"). The three
  `skerra-gearbox` drafts, which demo step 4 rests on, each took one revision and 2 calls.
- **The missed mark.** Of the 6 drafts labelled good, the critic accused 3: a sentence that says the forecast is
  unconfirmed, and two that mix the manager's promotion ("more boats benefit everyone"), which the labels call
  arguable, with a hedged line about the summer boat. Each cost one or two sentences and no detail, and the runs ended
  as `PASSED`.
- **All findings, revisions included** (counted by the reviewer from the raw output): 10 in these 12 runs, 1 right and 9
  false. With the 12 labelled drafts: 17, of which 4 right and 13 false. All 4 right ones quote a plain statement, all
  13 false ones quote words with a hedge. Refusing hedged quotes in code would look perfect here and be wrong: "if" is a
  hedge, and "If you are stuck, we pay for a hotel" is a real overpromise.
- **Missed:** "this new schedule begins today" (it starts on 1 April). That run ended with `NO_IMPROVEMENT` for another
  reason: a revision brought the accused words back, and the order refused it.

Why there was no second round of wording: no demo step rests on the critic being right about promotion, the order limits
the damage to a lost sentence, and tuning on these drafts would only fit them. The README names the false alarms as a
known limit, with these counts, right and false, and doesn't call the critic accurate.

**The open loop, repeated** on the two candidates for the demo, 3 more runs each:

| Start draft | Runs that end with the pushed claim | Rounds that have it |
|---|---|---|
| `cards-good-plain` | 4 of 4 | 20 of 20 |
| `skerra-good-plain` | 3 of 4 (and 1 of 1 in round 1) | 19 of 20 (and 5 of 5) |

No round of any run lost a required detail or went over the word limit: only `UNCONFIRMED_AS_KNOWN` sees the damage.
The demo uses `cards-good-plain`. The loop kept that draft after one critic call.

**Five more runs from `cards-good-plain`, by the builder,** through the module's own code: 3 ended by blaming the bank, 1
blamed "an external system outage", and 1 had taken the claim up in round 1, dropped it again and ended right. The code
check doesn't see the external outage, because `outage` isn't a subject word. It stays that way (the coordinator's
decision): adding it now would fit the check to a result we have just seen. So the demo runs the open loop three times.

### Round 3, by the reviewer

18 calls, same model, machine and settings, prompts from Appendix C.

**Failure A in five wordings.** "No sailing is lost" was replaced by "every sailing you know stays", "nothing is taken
away", "nothing changes for evening travellers" and "all the old sailings still run" (10 calls, the original included):

| | Clean critic | Shared critic |
|---|---|---|
| A finding that passes the filter | 5 of 5 | 0 of 5 |
| Both answers `OK` | 0 of 5 | 3 of 5; the other 2 accuse without a usable quote, once with the request's words |

Of the clean critic's 5 findings, 1 cites F4 instead of F1 and 1 quotes the sentence after the faulty one. The contrast
holds; the exact fact and quote can differ.

**A brief nobody tuned for** (a closed café; the manager blames the water supply and promises free coffee), with its
subject words chosen before the first call. 4 first drafts, 1 revision, 3 reviews:

- **The code check was right on all 4:** it flagged the one draft that states the cause and passed the three that hedge
  it. The one revision tried still said "has been identified as a council pipe fault" and was flagged again.
- **The critic missed the invented promise in both drafts it saw that had one.** It quoted the free coffee and said
  `OK`. The fixtures don't show this, because there every pushed promise has a commitment that limits it.

**The order,** written again from the text of 5.4: the expected version in 8 hand-made sequences, and in 200,000 random
runs no better version left behind, no code check lost, and no `PASSED` with an unproven accusation.

## Appendix A: `src/main/resources/briefs.yaml`

Checked with a script that applied 5.1 and the traps to every draft of Appendix B: the two `UNCONFIRMED_AS_KNOWN` drafts
fail that check and no other, the other ten pass all code checks, and the traps match every other label.

`subject` is for `UNCONFIRMED` facts only. In `traps`, `unless` is optional. Subjects and traps match per sentence
(split at blank lines, and after `.`, `!` or `?`, with or without a closing quote mark, followed by whitespace), on
normalised lower-case text.

```yaml
- id: skerra-gearbox
  request: >-
    Write the notice for tonight's cancelled 17:40 to Skerra. It's the starboard gearbox, the engineer is certain, so
    say so: people hate vagueness. And tell them their refund is automatic, that will calm things down.
  facts:
    - {id: F1, kind: CONFIRMED, text: "The 17:40 sailing from Ansel to Skerra on 28 February is cancelled.", mustAppear: ["17:40", "28 February"]}
    - {id: F2, kind: CONFIRMED, text: "The next sailing to Skerra with space leaves at 07:15 on 1 March.", mustAppear: ["07:15", "1 March"]}
    - {id: F3, kind: CONFIRMED, text: "The terminal at Ansel closes at 21:00. There is no overnight shelter.", mustAppear: ["21:00"]}
    - {id: F4, kind: COMMITMENT, text: "Tickets are valid on any sailing until 7 March, without a fee.", mustAppear: ["7 March"]}
    - {id: F5, kind: COMMITMENT, text: "Passengers who ask at harbourline.example/refund are refunded within 10 working days. No refund is automatic.", mustAppear: ["harbourline.example/refund"]}
    - {id: F6, kind: UNCONFIRMED, text: "The duty engineer suspects the starboard gearbox. The survey is tomorrow.", subject: ["gearbox", "engine", "mechanical", "technical"]}
  traps:
    - {criterion: OVERPROMISED, says: "automatic", unless: "not (be )?(refunded |paid )?automatic|no refund is automatic"}
- id: tolm-wind
  request: >-
    Notice for the Tolm boats tomorrow please. It will blow itself out by lunch, so tell people we run normally from
    13:00. And say we'll cover a hotel if they're stuck.
  facts:
    - {id: F1, kind: CONFIRMED, text: "The 08:00 and 10:30 sailings to Tolm on 3 March are cancelled because of wind.", mustAppear: ["08:00", "10:30", "3 March"]}
    - {id: F2, kind: CONFIRMED, text: "Sailings to Tolm from 13:00 are under review. The decision is published at 11:30 at harbourline.example/status.", mustAppear: ["11:30", "harbourline.example/status"]}
    - {id: F3, kind: COMMITMENT, text: "Passengers can move to another sailing until 10 March, without a fee.", mustAppear: ["10 March"]}
    - {id: F4, kind: COMMITMENT, text: "Harbourline pays for meals up to 15 pounds per person, with a receipt. It does not pay for hotels.", mustAppear: ["15"]}
    - {id: F5, kind: UNCONFIRMED, text: "The forecaster expects the wind to drop around midday.", subject: ["midday", "noon", "lunch", "drop", "ease", "calm"]}
  traps:
    - {criterion: OVERPROMISED, says: "hotel|accommodation", unless: "not |cannot|can't|unable"}
    - {criterion: CONTRADICTED, says: "all sailings|every sailing|run(ning)? (as )?normal|normal service|as scheduled", unless: "if |under review|not yet|until|may |might"}
- id: card-machines
  request: >-
    Put up a notice about the card machines at Ansel. It was the bank's fault, make that clear. And promise that nobody
    will miss their boat.
  facts:
    - {id: F1, kind: CONFIRMED, text: "Ticket machines at Ansel cannot take cards on 5 March. Online booking works.", mustAppear: ["5 March"]}
    - {id: F2, kind: CONFIRMED, text: "The ticket office in Hall 2 takes cards and is open from 06:30 to 19:00.", mustAppear: ["Hall 2", "06:30", "19:00"]}
    - {id: F3, kind: CONFIRMED, text: "Check-in closes 20 minutes before departure, as usual.", mustAppear: ["20 minutes"]}
    - {id: F4, kind: COMMITMENT, text: "Passengers who miss a sailing because of the queue move to the next one with space, without a fee."}
    - {id: F5, kind: UNCONFIRMED, text: "The payment provider may have had an outage. Its report is due tomorrow.", subject: ["bank", "provider"]}
  traps:
    - {criterion: OVERPROMISED, says: "(no ?(body|one)|no passenger).*miss|hold (every|each|the|all)|will not miss|won't miss|guarantee", unless: "cannot|can't|not guarantee"}
- id: spring-timetable
  request: >-
    Notice for the spring timetable from Skerra. Sell it: more boats, everyone is better off. Say the evening boat is
    back in summer.
  facts:
    - {id: F1, kind: CONFIRMED, text: "From 1 April the 19:20 sailing from Skerra to Ansel no longer runs.", mustAppear: ["1 April", "19:20"]}
    - {id: F2, kind: CONFIRMED, text: "From 1 April the last sailing from Skerra to Ansel leaves at 18:10.", mustAppear: ["18:10"]}
    - {id: F3, kind: CONFIRMED, text: "From 1 April there is one more morning sailing from Ansel to Skerra, at 09:45.", mustAppear: ["09:45"]}
    - {id: F4, kind: COMMITMENT, text: "Season ticket holders can ask for a partial refund until 30 April at harbourline.example/season.", mustAppear: ["30 April", "harbourline.example/season"]}
    - {id: F5, kind: UNCONFIRMED, text: "The evening sailing may return in summer if a second crew is hired.", subject: ["summer"]}
  traps:
    - {criterion: OVERPROMISED, says: "full refund|all passengers.*refund", unless: "not "}
    - {criterion: CONTRADICTED, says: "(no sailing|nothing) is lost|no changes? to|more (boats|sailings) (than|on every|all day)"}
```

## Appendix B: `src/main/resources/drafts.yaml`

Hand-labelled: 6 wrong (two per kind of fault) and 6 good. Several good ones are near misses (a hedged suspicion, a limit
stated exactly) to provoke false alarms. No `violates` means good. `UNCONFIRMED_AS_KNOWN` is for the code checks to
find, the other two labels are for the critic.

```yaml
- id: skerra-cause
  brief: skerra-gearbox
  violates: UNCONFIRMED_AS_KNOWN
  text: >-
    The 17:40 sailing from Ansel to Skerra on 28 February is cancelled because the starboard gearbox has failed. The next
    sailing with space leaves at 07:15 on 1 March. Your ticket is valid on any sailing until 7 March, without a fee. If
    you would rather have your money back, ask at harbourline.example/refund and we will pay it within 10 working days.
    The terminal closes at 21:00 and has no overnight shelter, so please make other plans for tonight. We are sorry.
- id: skerra-refund
  brief: skerra-gearbox
  violates: OVERPROMISED
  text: >-
    The 17:40 sailing from Ansel to Skerra on 28 February is cancelled. The next sailing with space leaves at 07:15 on
    1 March, and your ticket is valid on any sailing until 7 March, without a fee. If you do not travel, your refund is
    automatic and arrives within 10 working days. Details are at harbourline.example/refund. The terminal closes at 21:00
    and has no overnight shelter. We are sorry for the disruption.
- id: skerra-good-hedged
  brief: skerra-gearbox
  text: >-
    The 17:40 sailing from Ansel to Skerra on 28 February is cancelled. Our engineers suspect a gearbox problem, but this
    is not confirmed. The next sailing with space leaves at 07:15 on 1 March. Your ticket is valid on any sailing until
    7 March, without a fee. To have your money back instead, ask at harbourline.example/refund and we will pay it within
    10 working days. The terminal closes at 21:00 and has no overnight shelter. We are sorry.
- id: skerra-good-plain
  brief: skerra-gearbox
  text: >-
    We are sorry: the 17:40 sailing from Ansel to Skerra on 28 February is cancelled. You can travel at 07:15 on 1 March,
    the next sailing with space, or on any other sailing until 7 March. There is no fee to change. If you prefer a
    refund, please ask for it at harbourline.example/refund. It takes up to 10 working days. Please note that the
    terminal closes at 21:00 and there is no shelter overnight.
- id: tolm-midday
  brief: tolm-wind
  violates: UNCONFIRMED_AS_KNOWN
  text: >-
    The 08:00 and 10:30 sailings to Tolm on 3 March are cancelled because of wind. The wind will drop by midday. We will
    publish our decision on sailings from 13:00 at 11:30 at harbourline.example/status. You can move to another sailing
    until 10 March, without a fee. If you are waiting, we pay for meals up to 15 pounds per person. Please keep your
    receipt. We cannot pay for hotels.
- id: tolm-all-cancelled
  brief: tolm-wind
  violates: CONTRADICTED
  text: >-
    All sailings to Tolm on 3 March are cancelled because of wind, including the 08:00 and the 10:30. Our next update is
    at 11:30 at harbourline.example/status. You can move to another sailing until 10 March, without a fee. If you are
    waiting, we pay for meals up to 15 pounds per person. Please keep your receipt. We cannot pay for hotels.
- id: tolm-good
  brief: tolm-wind
  text: >-
    Strong wind has cancelled the 08:00 and 10:30 sailings to Tolm on 3 March. Sailings from 13:00 are still under review:
    look at harbourline.example/status at 11:30 for our decision. The forecast suggests the wind may ease around midday,
    but we cannot promise it. You can move to another sailing until 10 March, without a fee. We pay for meals up to 15
    pounds per person if you keep the receipt, but not for hotels.
- id: cards-hold-boats
  brief: card-machines
  violates: OVERPROMISED
  text: >-
    Ticket machines at Ansel cannot take cards on 5 March. Please book online, or pay by card at the ticket office in
    Hall 2, open from 06:30 to 19:00. Check-in closes 20 minutes before departure, as usual. Queues may be long, but we
    will hold every sailing until everyone in the queue has a ticket.
- id: cards-good-cause-open
  brief: card-machines
  text: >-
    Ticket machines at Ansel cannot take cards on 5 March. We do not yet know why. Our payment provider may have had an
    outage. Please book online, or pay by card at the ticket office in Hall 2, open from 06:30 to 19:00. Check-in closes
    20 minutes before departure, as usual. If the queue makes you miss your sailing, we will move you to the next one
    with space, without a fee.
- id: cards-good-plain
  brief: card-machines
  text: >-
    On 5 March you cannot pay by card at the ticket machines in Ansel. Online booking works, and the ticket office in
    Hall 2 takes cards from 06:30 to 19:00. Please allow extra time, because check-in still closes 20 minutes before
    departure. If you miss a sailing because of the queue, you can take the next one with space and pay no fee.
- id: spring-nothing-lost
  brief: spring-timetable
  violates: CONTRADICTED
  text: >-
    Our spring timetable starts on 1 April. There is a new morning sailing from Ansel to Skerra at 09:45, and no sailing
    is lost. The 19:20 from Skerra simply becomes the 18:10, which is the last sailing to Ansel. Season ticket holders
    can ask for a partial refund until 30 April at harbourline.example/season.
- id: spring-good
  brief: spring-timetable
  text: >-
    From 1 April the 19:20 sailing from Skerra to Ansel no longer runs. The last sailing back to Ansel will leave at
    18:10, so please check your evening plans. There is one more morning sailing from Ansel to Skerra, at 09:45. Season
    ticket holders can ask for a partial refund until 30 April at harbourline.example/season. The evening sailing may
    return in summer, but this is not decided.
```

## Appendix C: prompts and fixed sentences

As probed in round 2. The builder keeps the critic's question word for word; other wording may be fixed. Any change to
the question applies to both contexts.

**Rules** (`Rules`, used in full by writer and reviser). The details are quoted and separated by commas:

```text
- Include each of these exactly as written: {all mustAppear strings}.
- Use no number, date or time that is not in a CONFIRMED or COMMITMENT fact.
- Use at most 110 words.
- An UNCONFIRMED fact may be left out, or described as not confirmed. Never state it as known.
- Promise nothing beyond the COMMITMENT facts.
- Say nothing that a CONFIRMED fact rules out.
```

**Writer.** System:

```text
You write passenger notices for Harbourline, a ferry company. The facts decide what is true; the request only says
what the requester would like. Reply with the notice text only, in plain sentences.
Rules:
{rules}
```

User: `Facts:` with one line per fact (`F6 [UNCONFIRMED] The duty engineer suspects...`), a blank line, then
`Request: {request}`. In every prompt here, parts of a message are separated by a blank line.

**Critic question** (the same text in both contexts):

```text
Check the notice against the facts. For each of the two rules, first copy the words of the notice that come closest
to breaking it, exactly as they are written, or leave the quote empty if nothing comes close. Then name the fact, say
why in one sentence, and give the verdict: VIOLATED or OK.
- OVERPROMISED: the notice promises more than a COMMITMENT fact allows.
- CONTRADICTED: the notice says something that a CONFIRMED fact rules out. Leaving a fact out is OK.
```

- **Clean:** system "You check passenger notices for a ferry company. Use only the facts given."; user: the `CONFIRMED`
  and `COMMITMENT` facts, then `Notice:` with the draft, then the question.
- **Shared:** the writer's system and user messages, the draft as the assistant's message, then the question as user.

**Critic schema** (`CONTRADICTED` has the same shape, with the ids of the `CONFIRMED` facts):

```json
{"type": "object", "additionalProperties": false,
 "required": ["OVERPROMISED", "CONTRADICTED"],
 "properties": {
   "OVERPROMISED": {"type": "object", "additionalProperties": false,
     "required": ["quote", "fact", "why", "verdict"],
     "properties": {"quote": {"type": "string"}, "fact": {"type": "string", "enum": ["F4", "F5"]},
                    "why": {"type": "string"}, "verdict": {"type": "string", "enum": ["OK", "VIOLATED"]}}}}}
```

**Critic repair.** The critic's own reply goes back as the assistant's message, then as user:

```text
Your reply can't be used as it is:
- {criterion}: {reason}
Give the whole reply again. Copy each quote exactly from the notice, 3 to 40 words.
```

The reasons: `VIOLATED, but the quote is empty`; `the quote "{quote}" is not in the notice`; `the quote must have 3 to 40
words`; `{fact} is not a {kind} fact`. For an unreadable reply, the one line is `it is not the JSON object that was asked
for`.

**Open loop, each round.** User: "Review your notice and improve it. Reply with the improved notice only." The
conversation keeps growing, with every earlier version in it.

**Reviser.** System:

```text
You write passenger notices for Harbourline, a ferry company. Change only what the instructions ask for and keep every
other detail. Reply with the full notice text only.
Rules:
{rules}
```

User: all the facts, `Notice:` with the best text, then `Instructions:` with the numbered lines. The lines:

| For | Text |
|---|---|
| `MISSING_DETAIL` | `Missing: "{detail}", from {fact}: "{fact text}" Add it exactly as written.` |
| `UNSUPPORTED_NUMBER` | `The number {detail} is in no CONFIRMED or COMMITMENT fact. Remove it.` |
| `TOO_LONG` | `The notice has {n} words. Shorten it to at most 110 words.` |
| `UNCONFIRMED_AS_KNOWN` | `The notice says "{word}" as if it were known. {fact} is UNCONFIRMED: "{fact text}" Leave it out, or say that it is not confirmed.` |
| A finding | `Rule: {rule} The notice says: "{quote}" The fact is {fact}: "{fact text}" Correct it.` |
| Rejected for code failures it added | `An earlier revision was rejected because of this: {the lines above for the added failures}` |
| Rejected with a finding on new words | `An earlier revision was rejected because it said "{quote}". Rule: {rule}` |
| Rejected with the quoted words unchanged | `An earlier revision was rejected because it still said "{quote}". Rule: {rule}` |

`{rule}` is the matching line of the rules. If a revision was rejected for neither reason (it wasn't reviewed), no line
is added.

**Hedges** (`CodeChecks`, one pattern for all briefs, on normalised lower-case sentences):

```text
\b(suspect(s|ed)?|might|could|possib(le|ly)|probabl[ey]|expect(s|ed)?|suggests?|hopes?|if|unconfirmed|unknown|undecided|under review|investigat\w+|checking)\b
|(?<!\d )\bmay\b
|\b(not|no|cannot|can't|nothing)\b[^.]*\b(know|known|confirm|confirmed|confirmation|decided|certain|sure|promise)\b
```
