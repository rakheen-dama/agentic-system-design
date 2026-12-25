# Prompt chaining: a place for code to stand before the texts exist

The Skarrow Harbour Museum (invented) has a backlog of 3,000 objects whose catalogue entry lacks two fields: who made the
object, and when. The answer is somewhere in the curator's working notes. For each object the museum wants three texts: a
wall label, an audio-guide text and a version for children.

A brass compass is signed "Thomas Varrick". The notes also say that it was bought new in 1866, that the card needs
correcting, and that the shop was his daughter Edith's from 1859. **Ask for everything in one prompt, and all three texts
say that Thomas made it in 1866**, seven years after he stopped working. Split the job into four calls, and they still do.

**Prompt chaining** splits a task into fixed steps, one model call each, with a check in code between them. Here the check
after the first step holds the model's answer against the museum's makers file, refuses it with the reason, and only a checked
answer can reach the step that writes the first text:

> **Put a check in code after the step that everything else copies.**

**What to expect from it.** Splitting the task didn't make the model measurably better: on 13 objects that the prompts had
never seen, one prompt got 1 wrong and the chain's first step 0. What the chain adds is a moment, before any text exists, at
which code can look at the facts. And **the check is only as good as its data**: it refuses what the makers file rules out. A
wrong answer that fits the file passes, and [that is easy to provoke](#what-the-gates-cant-see).

## Two episodes

| Episode | The failure you see | What fixes it | Demo steps | Classes on screen | Take away |
|---|---|---|---|---|---|
| 1. **One prompt or a chain? What a gate buys** | A compass credited to a man who had stopped work seven years before, in every text | The facts gate: the next step only takes its `CheckedFacts` | `notes one ungated chain` | `OnePrompt`, `UngatedChain`, `CheckedFacts`, `Steps`, `Chain` | Put a check in code after the step that everything else copies |
| 2. **When a chain should stop** | A slip in the notes becomes three confident texts | One repair, then stop; carry on after a person's correction | `typo correct` | `GatedStep`, `Outcome`, `ChainRecord`, `Chain`, `Exhibit` | A repair mends a misreading; a wrong source needs a person |

Each stands alone. Two more steps, `resume` and `limits`, show a run that hits its limit and two objects that get past the gate.

**The compass was chosen because the model misreads it**: on these notes, in 7 of 7 probe runs. How often that happens with
other objects is another question. On 13 unseen objects whose maker is in the file, one prompt got 1 wrong and the chain's
first step 0: too few to call it a rate.

## Component map

```mermaid
flowchart TD
  N[Curator's notes + catalogue entry] --> F
  M[(1 Makers file<br/>who worked when)] --> F & GF
  F[2 Read the facts<br/>model: maker, year] --> GF{3 Facts gate<br/>code}
  GF -->|refused: once more, with the reason| F
  GF -->|CheckedFacts| L[4 Write the label<br/>model]
  L --> GL{5 Text gate} -->|CheckedText| A[4 Write the audio text]
  A --> GA{5 Text gate} -->|CheckedText| C[4 Retell for children]
  C --> GC{5 Text gate} --> T[Three texts]
  GF -->|nobody from the file| S
  GF & GL & GA & GC -->|refused twice| S[Stopped: which step,<br/>which fact, why]
  R[(6 Chain record<br/>request, replies, reasons)] --- F & L & A & C
  S -.->|resume, with corrected notes if needed| R
  G[0 Model gateway: budget, step cap, trace] --- F & L & A & C
  O[7 One prompt / ungated chain<br/>for comparison] --- G
```

| # | Component | Why it exists |
|---|---|---|
| 0 | Gateway and `Run` | Every model call is counted, priced and capped |
| 1 | `MakersFile` | Data that neither the model nor the notes wrote: who worked when |
| 2 | Facts step | The model fills in two fields and writes no prose, so there is something small to check |
| 3 | `CheckedFacts` | The facts gate, and the proof that it was passed, in one type |
| 4 | Text steps | One text per call, from checked input only. They never see the notes |
| 5 | `CheckedText` | The text gate: a text that lost the maker or gained a year isn't handed on |
| 6 | `GatedStep`, `ChainRecord` | One repair, then stop; and carry on later without paying twice |
| 7 | `OnePrompt`, `UngatedChain` | The same work without gates, for comparison |

## The failure, without and with the pattern

The same notes, the same model, temperature 0, thinking off. You can check the answer yourself: `demo.sh notes` prints
the notes and the makers file first.

| | Maker and year | The children's text says |
|---|---|---|
| One prompt, facts first | Thomas Varrick, 1866. The gate would refuse it, but the texts are written | "This shiny brass compass was made by Thomas Varrick back in 1866" |
| Chain without gates | Thomas Varrick, 1866 | "Thomas Varrick made it back in 1866" |
| Chain with gates | Thomas Varrick, 1866: **refused**. Then Edith Varrick, 1866 | "It was made by Edith Varrick back in 1866" |

The one prompt is a fair opponent: it asks for maker and year first, in the words and with the schema of the chain's first step,
and it gets the same makers file with the same working years.

The second failure is a wrong **source**. The telescope's notes say 1812 where the ledger says 1802, and its maker
stopped work in 1806. Without gates, all three texts say that Phoebe Rusk made it in 1812. With them, the model reads the notes just as
correctly and is refused; its repair grabs 1902, the year of a new eyepiece, and is refused too. The chain stops and
says what doesn't fit. The curator corrects the note, and the same chain carries on.

## Guarantees, and what makes each one hold

| Guarantee | Mechanism | Test |
|---|---|---|
| No text is written from unchecked facts | [`Steps`](src/main/java/com/agenticsystemdesign/promptchaining/chain/Steps.java) takes `CheckedFacts` and `CheckedText`, and their only constructor calls are inside their own `check`. Handing on a `String` doesn't compile | [`theSameMisreadStopsTheChainBeforeAnyTextIsWritten`](src/test/java/com/agenticsystemdesign/promptchaining/PromptChainingTest.java), `aTextThatLosesTheMakerOrAddsAYearIsNotHandedOn`; [`checkedTypesHaveNoOtherWayIn`](src/hardeningTest/java/com/agenticsystemdesign/promptchaining/check/CheckedTypesTest.java) |
| At most one repair per step | A loop in [`GatedStep`](src/main/java/com/agenticsystemdesign/promptchaining/chain/GatedStep.java) that ends at the second attempt | `theSameMisreadStopsTheChainBeforeAnyTextIsWritten`, `oneRepairWithTheGatesReasonIsEnough` |
| "I don't know" is never turned into a name | `NoAnswer` is a case of its own in the sealed [`Outcome`](src/main/java/com/agenticsystemdesign/promptchaining/check/Outcome.java), and `GatedStep` stops on it at once: nothing is sent back | `theSameMisreadStopsTheChainBeforeAnyTextIsWritten`; [`nobodyIsAnAnswerWithoutAYearToo`](src/hardeningTest/java/com/agenticsystemdesign/promptchaining/check/GateEdgesTest.java) |
| A resumed chain pays only for what changed or never passed | [`ChainRecord`](src/main/java/com/agenticsystemdesign/promptchaining/chain/ChainRecord.java) keeps each reply that passed with its request, and reuses it only for an equal request. The request contains the notes or the facts, so a change in them makes it another one | `aStoppedChainCarriesOnFromTheStepThatFailed`, `correctedNotesRunAgainWhateverDependsOnThem` |
| A reply that is used again passes today's gate | The record holds plain text, never a checked value, so the only way on is through `check` | [`aKeptReplyGoesThroughTheGateAgain`](src/hardeningTest/java/com/agenticsystemdesign/promptchaining/chain/ChainRecordTest.java) |
| A report never shows texts next to notes they weren't written from | A report's texts come from the pass that just ended, and only if all four steps passed. Each pass is a new `Pass` object, so nothing of the one before is left in it | `correctedNotesRunAgainWhateverDependsOnThem` |
| One pass at a time, and none stays RUNNING | A lock held for the pass; notes are replaced, and the caller's report is built, while it is held. `endPass` runs in a `finally` | `ofTwoPassesAtOnceTheSecondWaitsAndPaysForNothing`, `aWaitingPassChangesNothingBeforeItsTurn`, `everyCallerGetsTheReportOfItsOwnPass`, `aPassThatBreaksDoesNotStayRunningAndTheNextOneCanStart` (all in `ChainRecordTest`) |
| No call is sent that doesn't fit the run's step cap and, by estimate, its budget | `Run.reserve` before every call | [`GatewayTest`](src/test/java/com/agenticsystemdesign/promptchaining/gateway/GatewayTest.java) |

What the types don't promise: that the rules are good (next section), or *which* text a `CheckedText` is. Passing the audio
text to `writeAudio` compiles; the order is four visible lines in `Chain`. Reflection, or a colleague who builds a lenient
`MakersFile`, gets round them: they guard against mistakes, not against hostile code.

## What the gates can't see

The facts gate checks that the reply is the JSON that was asked for, that the maker is in the file and their surname in the
notes, that the year stands in the notes, and that the maker worked in that year. (Ollama's schema already limits the names
to those makers. The gate doesn't rely on that.) The text gate checks that a text has the maker's full name and the year, no
other number in digits, and no more words than allowed.

| The gates pass | Because | Seen |
|---|---|---|
| **Somebody from the file who owned, sold, fitted or paid for it**, when nobody in the file made it: "Edith Varrick, 1880" for a barograph that she only sold | She worked in that year, and the notes have her surname. That is all the gate looks for there, not what they say about her. The most ordinary mistake, and the gate's weakest place | The model named such a person for 4 of 6 objects by nobody in the file, and said `NOT_LISTED` for the other 2; a second set by the plan's reviewer: 2 of 3. All were written to tempt, so this is no rate for real notes. Demo step `limits` |
| A wrong maker who fits the file as well as the right one: "Sarah Orme, 1854"; her sister Martha, 1872, is right | Both worked in both years, and both years are in the notes | The quilt, in every run. Demo step `limits` |
| **A wrong answer that the repair made plausible** | The reason rules one name out, and the model takes another. On the compass only Edith is left, so its repair is nearly a forced choice | A reviewer's sextant, with three makers in its notes: John Calder refused, William Calder passed, Agnes was right. That is why a report marks facts as `repaired`: read those first |
| "Thomas Varrick, 1859" for the compass | 1859 is in the notes, and is his last year | In 0 of 7 repairs. Once as a first answer, for another object and with an older prompt |
| A text that names Edith and 1866 and still credits somebody else | It looks for words, not for who did what | Not seen |
| Claims that the facts don't make: "observe how the metal gleams" | It reads names, digits and length, not prose | In about half of 18 texts, most of them harmless |
| Numbers in words, right or wrong | Only digits are compared | "twenty-one centimetres" for a quilt of 210 cm, once in 18 texts |

| The gates refuse, though right | What happens |
|---|---|
| A year that the notes only imply ("two years after the fire of 1869", "'66") | One repair, then stop: a person writes the year into the notes |
| A maker who isn't in the file, or whose working years there are wrong | Stop: a person corrects the file or the notes |
| "19th-century" or "over 200 years old" in a text | One repair, which worked when we tried it |

A false stop costs a person a minute; a false pass prints a wrong label. **So a person reads the facts before anything is
printed, first of all those that needed a repair.** This module ends before that approval; see
[`human-in-the-loop`](../human-in-the-loop).

## Questions a reviewer would ask

- **Who keeps the makers file?** The museum: its list of makers and their working years, kept by the curator for the whole house.
  It knows people, not objects.
- **Then why a model?** Which of those people made this object, and which of the years in the notes is the year of making, is only
  in the prose.
- **Why not by hand?** Three texts each for 3,000 cards. The curator handles the ones that stop.
- **Why not one prompt with the gate behind it?** It can be done: refuse, and ask for everything again (we checked that the gate
  would refuse those answers, not that asking again gives the right one). It pays for three texts each time to correct two
  fields, and every step added later makes that worse. For three short texts it is a fair choice.
- **What does the split buy by itself?** In our probes, nothing we could measure against a prompt that asks for the facts first.
  [Anthropic's prompting guide](https://platform.claude.com/docs/en/build-with-claude/prompt-engineering/claude-prompting-best-practices)
  makes a related point about Claude, not about a 4B model: it handles most multi-step reasoning by itself, and explicit chaining
  is still useful to look at what lies between the steps, or to enforce them.
- **Why not simply tell the model when each maker worked?** It is told, in every prompt here. It writes "Thomas Varrick, 1866"
  with "worked 1815 to 1859" in front of it.
- **Why doesn't the JSON schema offer only pairs that fit?** Then the model couldn't show that it had misread. A mistake we can see
  would become one we can't.

## Reading map

The lesson, in request-path order. The first nine are the ones on screen:

| Class | What to look for |
|---|---|
| [`exhibit/Exhibit`](src/main/java/com/agenticsystemdesign/promptchaining/exhibit/Exhibit.java) | The input: a catalogue entry, and notes that a person can correct |
| [`naive/OnePrompt`](src/main/java/com/agenticsystemdesign/promptchaining/naive/OnePrompt.java) | The fair opponent: facts first, then the texts, in one call |
| [`chain/UngatedChain`](src/main/java/com/agenticsystemdesign/promptchaining/chain/UngatedChain.java) | Four calls, and each believes the one before it |
| [`chain/Chain`](src/main/java/com/agenticsystemdesign/promptchaining/chain/Chain.java) | The four lines that are the chain |
| [`chain/Steps`](src/main/java/com/agenticsystemdesign/promptchaining/chain/Steps.java) | What each step takes: the parameter types are the rule |
| [`check/CheckedFacts`](src/main/java/com/agenticsystemdesign/promptchaining/check/CheckedFacts.java) | A private constructor with one caller: the gate |
| [`check/Outcome`](src/main/java/com/agenticsystemdesign/promptchaining/check/Outcome.java) | Passed, refused, or no answer: three cases, so that nobody forgets the third |
| [`chain/GatedStep`](src/main/java/com/agenticsystemdesign/promptchaining/chain/GatedStep.java) | Ask, judge, repair once, stop |
| [`chain/ChainRecord`](src/main/java/com/agenticsystemdesign/promptchaining/chain/ChainRecord.java) | What is kept: replies that passed, with their requests. What one pass has done is in [`Pass`](src/main/java/com/agenticsystemdesign/promptchaining/chain/Pass.java), and each pass gets a new one |
| [`check/CheckedText`](src/main/java/com/agenticsystemdesign/promptchaining/check/CheckedText.java) | The same idea for texts |
| [`chain/FactsPrompt`](src/main/java/com/agenticsystemdesign/promptchaining/chain/FactsPrompt.java), [`TextPrompt`](src/main/java/com/agenticsystemdesign/promptchaining/chain/TextPrompt.java) | The words. `TextPrompt` takes unchecked facts because `UngatedChain` needs that, so it stays package-private |

Plumbing: `gateway/` and `run/` (the model gateway and its limits), `web/` (endpoints and the Host check), `exhibit/MuseumFile`
(reads [`museum.yaml`](src/main/resources/museum.yaml)), `chain/Chains` and `chain/ChainReport`.

The skeleton is a copy of [`gui-agent`](../gui-agent)'s, with these differences: `Run.snapshot()` reads totals and trace under one
lock; a reply cut off at its limit counts as cut off even with tool calls in it; negative token counts read as 0; an error from
Ollama is reported by its status only, since its text can repeat the prompt; limit messages say "the run" instead of its id.
This module defines no tools; the tool classes stay so that the copies remain comparable.

## How each guarantee is made solid

**Checked types.** "Please call the gate first" is a rule that somebody forgets. Here the gate is the only place where a
`CheckedFacts` can be made, and the text steps ask for one, so forgetting it is a compile error. It is a final class and not a
record, because [a record's constructor is at least as accessible as the record](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.10.4).
A `CheckedText` carries its facts along, so a text can't be combined with another object's facts. The idea is old:
[Parse, don't validate](https://lexi-lambda.github.io/blog/2019/11/05/parse-don-t-validate/).

**Data from outside.** Comparing the answer with the notes alone would pass the misreading on screen: "Thomas Varrick" and "1866"
are both in there. The gate has teeth because the working years come from neither the model nor the notes.

**Repair once, then stop.** The gate's reason goes back to the model as the next message of the same conversation. A misreading is
usually mended by that. What isn't mended by one clear reason is usually wrong in the source, and a second repair would only
invite the model to find something that fits.

**"I don't know".** `NOT_LISTED` is the model's only way to say that it can't name anybody. An earlier version of this design sent
it back as a mistake, and the model then named somebody in 6 of 6 cases; every one passed the gate.

**The record.** Reuse goes by the whole request, not by the step's name. Correct a note, and the facts step runs again; if the
facts come out the same, the text requests are the same and their replies are reused.

## Failure modes, and what handles each

| Failure | Shown by | Handled by |
|---|---|---|
| The first step misreads, and every text repeats it | demo `one`, `ungated`, `chain` | 3: refused with the reason; 6: one repair |
| The notes are wrong | demo `typo`, `correct` | 6: refused twice, stopped; a person corrects the notes, and the chain carries on |
| Nobody in the file made it | demo `limits` | 6 stops when the model says so. When it names the seller, **nothing here notices** |
| A text loses the maker or invents a year | `aTextThatLosesTheMakerOrAddsAYearIsNotHandedOn`. The model never did this in our chains, so no demo step shows it | 5: refused, repaired once |
| Broken, empty or cut-off JSON | `aReplyThatCannotBeReadIsRefusedAndNeverThrows`, `aReplyCutOffAtItsLimitIsRefusedEvenIfItWouldPass` | 3, 6: refused like any other mistake |
| The run hits its limit, or Ollama is down | demo `resume`; `anOutageStopsTheChainAtItsStepAndTheNextPassCarriesOn` | 0 refuses or retries; 6: stopped at that step, carried on later |

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| Chain record | In memory, the last 200 chains | A table keyed by chain and step, or a workflow engine ([`exception-handling-recovery`](../exception-handling-recovery)) | **A restart of the app forgets every chain** |
| Makers file | A YAML file with 7 makers, read at start | The museum's authority file, with its own editors and history | Corrections here need a new build |
| Approval | None: the chain ends with three texts | A person approves the facts and the texts before printing | The gates' blind spots reach the label |
| Identity | None: loopback only, a Host check, JSON-only POSTs | Sign-in; who corrected which note, and when | Anybody on this laptop can correct a chain's notes |
| Model | `qwen3.5:4b` on Ollama, thinking off | A stronger model may read these notes correctly at once; not tested here | The gate costs no model call either way |
| Volume | One object per request, waited for | A queue over the backlog; label and children's text could run side by side ([`parallelization`](../parallelization)) | |
| Budget | $0.02 and 8 model calls per run, at a shadow price | The same caps per run, and one ledger for all | In memory. A run can end over budget by what its last call was underestimated |
| Logs | Sizes, cost and times per call, never the prompt or Ollama's error text | The same, collected centrally | |

## Run it

You need macOS or Linux, a JDK to start Gradle with (17 or newer; Gradle fetches Java 25 itself if it is missing), `jq` and
[Ollama](https://ollama.com). On a Mac:

```bash
brew install ollama jq
```

Ollama runs natively, because Docker can't use a Mac's GPU. Start it, and leave it running in a terminal of its own:

```bash
ollama serve
```

In another terminal, fetch the model (once, 3 to 4 GB):

```bash
ollama pull qwen3.5:4b
```

Then, from the root of the repository:

```bash
agentic-patterns/prompt-chaining/demo.sh                          # every step, about a minute after the build
agentic-patterns/prompt-chaining/demo.sh notes one ungated chain  # episode 1, once the app is up
agentic-patterns/prompt-chaining/demo.sh typo correct             # episode 2
agentic-patterns/prompt-chaining/demo.sh down                     # stop the app
```

`demo.sh up` (part of the first line) builds the app and starts it on 127.0.0.1:8120. The local model costs nothing; the dollar
amounts are what the tokens would cost at Claude Haiku 5.5's price.

| Step | Shows |
|---|---|
| `up` | Builds and starts the app; says so if Ollama or the model is missing |
| `notes` | The compass: catalogue entry, notes, and the makers they mention. No model |
| `one` | One prompt: maker, year, three texts, the right answer beside them, and what the gate would have said |
| `ungated` | The same from the chain without gates |
| `chain` | With gates: the refused facts, the reason, the repair, the texts; calls, tokens and cost of all three versions; what the gate can't do |
| `typo` | The telescope's notes, first without gates, then with: refused twice, stopped |
| `correct` | The same chain with the corrected note |
| `resume` | An ordinary object in a run of two calls: stopped at the audio text, then carried on with two more calls |
| `limits` | The barograph and the quilt: DONE, and wrong |
| `down` | Stops the app (never by default) |

To start the app without the demo: `AGENT_MODEL_PROVIDER=ollama ./gradlew :agentic-patterns:prompt-chaining:bootRun`, then use
[`demo.http`](demo.http).

| Endpoint | Body | Returns |
|---|---|---|
| `GET /exhibits/{id}` | | `compass`, `figurehead`, `quilt`, `telescope` or `barograph`: the entry, the notes, the makers they mention |
| `POST /comparisons` | `{"exhibit", "mode": "ONE_PROMPT" or "UNGATED"}` | The two facts, three texts, and `factsGate`: what the gate would have said. 503 at a limit or an outage |
| `POST /chains` | `{"exhibit", "maxSteps"?}` | The report of the first pass, `DONE` or `STOPPED` |
| `POST /chains/{id}/resume` | `{"notes"?}` | The report of another pass. `notes` replaces this chain's notes from now on; the catalogue doesn't change |
| `GET /chains/{id}` | | The latest pass; during one, `RUNNING` with the steps so far |
| `GET /runs/{id}` | | Model calls, tokens and cost of one pass |

The app answers only to `Host: 127.0.0.1:8120` or `localhost:8120`, and every `POST` takes `application/json` only.

## What we measured

**The live run of the finished code, with a new held-out set, is still to come.** Its numbers go here: counts per version on the
held-out objects, calls, tokens, latency and cost per version, with model, hardware and date.

From the design's probes (2026-12-25, `qwen3.5:4b`, Ollama 0.40.22, Apple M1 Pro with 32 GB, temperature 0, thinking off). The
prompts are the ones used here, except in the row that says otherwise:

| Question | Result |
|---|---|
| Does one prompt, facts first, name the wrong maker of the compass? 8 wordings of its notes | 7 of 8. The gate would refuse all 7 |
| Does the chain's first step fail on the demo's exact notes? | 7 of 7 runs; on the 8 wordings, 5 |
| Did the gate catch those, and did one repair mend them? | 5 of 5 wordings, and 7 of 7 runs. One family, one kind of misreading |
| Right facts refused by mistake | 0 of 40, after we fixed a bug of our own (surnames in capitals) |
| Texts that passed the text gate at the first try | 18 of 18 |
| 13 unseen objects, every maker in the file: the chain's first step | 13 right |
| ... one prompt, facts first | 12 right, 1 wrong; the gate would refuse that one |
| ... another prompt, which asks for the texts only | 10 right, 3 wrong. So asking for the facts first helped, chain or not |
| 6 objects by nobody in the file | 2 `NOT_LISTED`, **4 wrong and passed** |

0 against 1 of 13 doesn't show that the split helps, and the wordings of the compass are one object told eight times.

## Tests

`./gradlew :agentic-patterns:prompt-chaining:build` compiles everything and runs the core and hardening tests on a scripted
model: no Ollama, no containers.

**Core** ([`PromptChainingTest`](src/test/java/com/agenticsystemdesign/promptchaining/PromptChainingTest.java), top to bottom):

1. `withoutAGateOneMisreadFactReachesEveryText`
2. `theSameMisreadStopsTheChainBeforeAnyTextIsWritten`: two calls and no text; "I don't know" stops after one
3. `oneRepairWithTheGatesReasonIsEnough`: the label is written from the repaired facts and never sees the notes
4. `aMisreadThatFitsTheMakersFilePassesTheGate`: what the gate can tell, and the two blind spots, pinned
5. `aTextThatLosesTheMakerOrAddsAYearIsNotHandedOn`
6. `aStoppedChainCarriesOnFromTheStepThatFailed`
7. `correctedNotesRunAgainWhateverDependsOnThem`

Plus the skeleton's `GatewayTest`.

**Hardening** (`src/hardeningTest`): `CheckedTypesTest` (no second way to a checked value), `GateEdgesTest` (unreadable and cut-off
replies, names in capitals, digits, limits), `PromptsTest` (the model can answer "nobody", it is told who worked when, and the one prompt
gets the same), `ChainRecordTest` (passes that meet or break, an outage), `WebLayerTest` and `LocalOnlyTest` (who may call,
corrected notes over HTTP), `VerdictTest` and `HeldOutTest` (the live test's grader, and the keys of the held-out set), and
the skeleton's three.

**Live** (needs Ollama, never in CI): `PromptChainingLiveTest` runs the full chain on the museum's five exhibits, and the chain's
first step and the one prompt on `src/test/resources/held-out.yaml`. It prints one line per object and the counts; objects by nobody in
the file are counted apart. How often the model is right is reported, not demanded. The test fails when Ollama doesn't answer, when
a run hits its limits, or when a held-out key can't be right (checked before the first call): then there is nothing to report.
Until the held-out file is there, that part is skipped and says so. Before you use a count, look for `BUILD SUCCESSFUL` and
`scored n of n objects`.

```bash
./gradlew :agentic-patterns:prompt-chaining:liveTest -i | grep -E 'LIVE|FAILED|BUILD'
```

## Known limits

- The blind spots [above](#what-the-gates-cant-see). The first one is ordinary.
- The same step doesn't answer in the same words every time: what Ollama has cached can change a reply, also at temperature 0.
- A chain has fixed steps. If the steps depend on the input, that is [`planning`](../planning); if one draft goes round until it is
  good, [`reflection`](../reflection), which Anthropic's prompting guide calls the most common chain.
- An app restart forgets all chains and runs.

## Built in more depth in

- [`llm-fundamentals`](../../core-concepts/llm-fundamentals): schema output, grounding, and why the order of fields matters.
- [`exception-handling-recovery`](../exception-handling-recovery) and
  [`agents-and-harnesses`](../../core-concepts/agents-and-harnesses): steps that survive a crash.
- [`human-in-the-loop`](../human-in-the-loop): the approval that should follow this chain.
- [`resource-aware-optimization`](../resource-aware-optimization): a failed check that buys a better model instead of a repair.
- In the sibling repository: [long-running tasks](https://github.com/rakheen-dama/engineering-with-spring-boot).

## Further reading

- Anthropic, [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents): prompt chaining with
  programmatic checks between the steps, for tasks that split cleanly into fixed subtasks.
- Anthropic, [Prompting best practices](https://platform.claude.com/docs/en/build-with-claude/prompt-engineering/claude-prompting-best-practices),
  "Chain complex prompts".
- Alexis King, [Parse, don't validate](https://lexi-lambda.github.io/blog/2019/11/05/parse-don-t-validate/).
- Zhang et al. 2023, [How Language Model Hallucinations Can Snowball](https://arxiv.org/abs/2305.13534) (we read the abstract): models
  that commit to an early mistake go on to make others that match it.
- Ollama, [Structured outputs](https://docs.ollama.com/capabilities/structured-outputs).
- Our own design judgement: one repair and then stop, "I don't know" as a case of its own, and reuse by equal request.
- The pattern's name is also in *Agentic Design Patterns* by Antonio Gulli (Springer).
