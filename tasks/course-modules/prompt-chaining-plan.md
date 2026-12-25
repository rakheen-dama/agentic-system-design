# Plan: `agentic-patterns/prompt-chaining`

Module 1 of the course ([brief](MODULES.md#1-prompt-chaining-pattern-java), [process](HANDOVER.md)). Written 2026-12-25, before
any code. Gradle path `:agentic-patterns:prompt-chaining`, package `com.agenticsystemdesign.promptchaining`, app on
127.0.0.1:8120 (in no YAML file of this or the sibling repo on that day), no infrastructure, Java only.

## 1. Summary

Prompt chaining splits one task into fixed steps, one model call each, with a check in code between them. The Skarrow Harbour
Museum (invented) has objects whose catalogue entry lacks two fields: who made it, and when. The answer is in the curator's
working notes. The museum needs three texts per object: a wall label, an audio-guide text and a children's version.

A brass compass is signed "Thomas Varrick". The notes say it was bought new in 1866, that the card needs correcting, and that
the shop was his daughter Edith's from 1859. **One prompt that first names maker and year and then writes all three texts says
Thomas, 1866** (7 of 8 wordings of these notes), although the same prompt says that he worked until 1859. By the time code can
look at those two fields, the texts are written. A chain without a check does no better on the demo's notes: it tells children
that "Thomas Varrick made it back in 1866". With the pattern, code holds the first step's answer against the museum's makers
file and refuses it with the reason; one repair gives Edith Varrick, 1866, and only then is the first text written.

**The lesson, as the probes left it.** Splitting the task didn't make the model measurably better: on 13 objects the prompts
had never seen, the one prompt got 1 wrong and the chain's first step 0. **What the chain adds is a place for code to stand
before the texts exist.** And the check is only as good as its data: it stops what the makers file rules out, and passes a
wrong answer that fits it, which happened often with objects made by nobody in the file (section 6).

## 2. Sources (all opened on 2026-12-25)

| Source | Used for |
|---|---|
| [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents) (Anthropic) | The pattern: a sequence where each call works on the output of the one before, with programmatic checks ("gate") between steps; for tasks that split cleanly into fixed subtasks; trades latency for accuracy |
| [Prompting best practices, "Chain complex prompts"](https://platform.claude.com/docs/en/build-with-claude/prompt-engineering/claude-prompting-best-practices) (Anthropic) | Newer models handle much multi-step reasoning in one call; explicit chaining is still useful to inspect intermediate output or enforce a pipeline. We say this, so that nobody splits prompts out of habit. It calls self-correction the most common chain: that is `reflection` here |
| [Parse, don't validate](https://lexi-lambda.github.io/blog/2019/11/05/parse-don-t-validate/) (Alexis King) | A check should return a type that keeps what it learned; where the type system can't express the rule, an abstract type with a "smart constructor". `CheckedFacts` is that, in Java |
| [How Language Model Hallucinations Can Snowball](https://arxiv.org/abs/2305.13534) (abstract only) | Models over-commit to an early mistake and make further ones to match it. Background for "the later steps don't notice", not evidence for our numbers |
| [Java 25 language specification, 8.10.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.10.4) | A record's canonical constructor must be at least as accessible as the record. So a public record can't be a checked type: anybody could construct it. Also tried with `javac` 21: compile error |
| [Ollama structured outputs](https://docs.ollama.com/capabilities/structured-outputs) | `format` takes a JSON schema; the prompt should describe the shape too. We saw why: with an enum the prompt didn't mention, the model was steered to an unrelated name (probe round 1) |

The one-repair limit, resuming from a record, and reusing by equal request are our design judgement, not from a source. The
pattern's name is also in *Agentic Design Patterns* (Gulli), credited under "Further reading"; nothing is taken from it.

## 3. What is new here

| Module | There | Here |
|---|---|---|
| [`reflection`](../../agentic-patterns/reflection) | One draft goes round a loop: checked, criticised, revised; the best version wins | A line, not a loop. Four different outputs; a step's output is the next one's input. No critic, one repair, then stop |
| [`planning`](../../agentic-patterns/planning) | The model writes the steps; `ValidPlan` can only come from the validator | The steps are four lines of Java. We use the same type trick **between model calls**: what one call wrote is checked before another reads it |
| `resource-aware-optimization` | A failed check buys a better model | A failed check sends the reason back once, then stops for a person |
| `llm-fundamentals` | Schema output and grounding of one call | Only as much as the first step needs; linked. That asking for the facts first helps is its lesson, so our one prompt does it too |

New code: the checked types, the gate that uses the museum's own data, the gated step, and the chain record. The copied
skeleton is about half the module.

## 4. Component map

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

| # | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | By | Test |
|---|---|---|---|---|---|---|
| 0 | Gateway and `Run` | No call is sent that doesn't fit the run's budget (by estimate) and step cap | The same, with a shared ledger | In memory; one local model | copied | skeleton's |
| 1 | `MakersFile` | The facts gate judges with data the model didn't write | The museum's authority file | A YAML file of 7 makers, read once | hand | C3 |
| 2 | Facts step | The model fills two fields and writes no prose | Same | Same | hand | C2, C3 |
| 3 | `CheckedFacts` | One can only come from its own check: a listed maker, a year that is in the notes, within that maker's working years | Same, with more rules as records allow | Same | hand | C2–C4, H1 |
| 4 | Text steps | They get checked input only, and never see the notes | Same | Same | hand | C2, C5 |
| 5 | `CheckedText` | One can only come from its check: names the maker, gives the year, no other digits, within the limit | Same, plus a person who reads before printing | Nobody approves here (said in the README) | hand | C5, H1 |
| 6 | `GatedStep` + `ChainRecord` | At most one repair per step, and none for "nobody I may name"; a resumed chain repeats only steps whose request changed or that never passed; kept replies go through the gate again; a report shows texts only from a pass that reached the end | A table keyed by chain and step, or a workflow engine ([`exception-handling-recovery`](../../agentic-patterns/exception-handling-recovery)) | In memory, last 200 chains: an app restart forgets them | hand | C2, C6, C7, H2, H3 |
| 7 | `OnePrompt`, `UngatedChain` | None: the comparison | – | – | hand | C1 |

Deeper treatment: durable steps in `agents-and-harnesses` and the sibling repo's `long-running-tasks`.

## 5. Structure check: how the types hold

```java
/** Facts that passed the gate. There is no other way to get one: the constructor is private, and {@code check} is its only caller. */
public final class CheckedFacts {
    private final Exhibit exhibit;
    private final FactSheet sheet;

    private CheckedFacts(Exhibit exhibit, FactSheet sheet) { ... }

    public static Outcome<CheckedFacts> check(Exhibit exhibit, MakersFile makers, String reply) { ... }
}

public sealed interface Outcome<T> {
    record Passed<T>(T value) implements Outcome<T> { }
    record Refused<T>(List<String> problems) implements Outcome<T> { }   // a mistake: worth one repair
    record NoAnswer<T>(String why) implements Outcome<T> { }             // "I don't know": never repaired
}
```

- **Who can construct it:** only code inside `CheckedFacts` itself. A `final class`, not a record (section 2), with no other
  factory, no setter and nothing that deserialises it. `CheckedText` is the same.
- **Who needs it:** `Steps.writeLabel(CheckedFacts)`, `Steps.writeAudio(CheckedText label)` and
  `Steps.retellForChildren(CheckedText audio)`. Passing a `String` or a `FactSheet` doesn't compile. A `CheckedText` carries its
  `CheckedFacts`, so a text can't be combined with another object's facts.
- **`NoAnswer` is a type of its own, not a kind of refusal.** `NOT_LISTED` is the model's only way to say that it can't name
  anybody. Sent back with "this can't be right", it named somebody: 6 of 6 injected cases ended with a wrong maker who passed
  the gate (the plan's reviewer saw 4 of 4). The sealed interface makes `GatedStep` say what it does with it: stop at once.
- **The record never holds a checked type.** It holds the chain's `Exhibit` and replies as strings. A resumed chain gets an old
  reply, which goes through `check` again, so it can't get round a gate that has become stricter since.
- **What the types don't say:** that the rules are good (section 6), or *which* text a `CheckedText` is: passing the audio text
  to `writeAudio` compiles. The order is four visible lines in `Chain`. Reflection, or a caller that builds its own lenient
  `MakersFile`, gets round it; this guards against mistakes, not against a hostile colleague.
- **The comparison is the one hole.** `UngatedChain` needs the text prompts with an unchecked sheet. So `TextPrompt` takes raw values
  and is package-private in `chain`, where `UngatedChain` also lives. Nothing outside that package can ask for a text without
  a checked type. (`FactsPrompt` is public: it takes no checked input, and `OnePrompt` shares its notes and makers lines.)

| Guarantee | Mechanism | If the model misbehaves |
|---|---|---|
| No text from unchecked facts | Parameter types, private constructors | Wrong, garbled or cut-off reply: `Refused`; twice: `ChainStopped`, and the next line of `Chain` isn't reached |
| "I don't know" is never turned into a name | `NoAnswer` leads to `ChainStopped`, in the first attempt and in the repair | Nothing is sent back, so there is nothing to give in to |
| One repair | A loop in `GatedStep` that ends at attempt 2 | Same |
| A resumed chain doesn't pay twice | A reply that passed is kept with its request; equal request, reply reused | – |
| A changed note can't leave an old text in a report | The report's texts come from the return value of the pass that just ended, which exists only if all four steps passed. They are never put together from kept replies | A pass that stops has no texts, whatever earlier passes wrote |

`GatedStep` is the only class that calls the gateway for the gated chain:

```java
<T> T run(Run run, ChainRecord record, String step, ModelRequest request, Function<String, Outcome<T>> gate) {
    Optional<String> kept = record.passed(step, request);
    if (kept.isPresent() && gate.apply(kept.get()) instanceof Passed<T>(T value)) {
        record.reused(step);
        return value;
    }
    ModelRequest ask = request;
    for (int attempt = 1; ; attempt++) {
        ModelResponse reply = models.complete(run, ask);
        Outcome<T> outcome = reply.finishReason() == LENGTH ? new Refused<>(List.of("it stops in the middle"))
                : gate.apply(reply.content());
        record.attempt(step, request, reply.content(), outcome);
        switch (outcome) {
            case Passed<T>(T value) -> { return value; }
            case Refused<T>(List<String> problems) -> {
                if (attempt == MAX_ATTEMPTS) {
                    throw new ChainStopped(step, problems);
                }
                ask = repair(request, reply.content(), problems);
            }
            case NoAnswer<T>(String why) -> throw new ChainStopped(step, List.of(why));
        }
    }
}
```

**What `ChainRecord` holds, and its two locks.**

- *The exhibit as this chain knows it.* It starts as the catalogue's entry. A resume with `notes` replaces the notes here, before the
  first step, and nowhere else; a later resume without `notes` uses the corrected ones. `museum.yaml` never changes.
- *Per step, the last reply that passed, with its request.* That is all that reuse looks at.
- *The latest pass:* `RUNNING`, `DONE` or `STOPPED`, its attempts and reused steps, and its texts if it is `DONE`. Starting a pass clears
  it, so the texts of an earlier pass are gone from the report at once.
- A `ReentrantLock` lets one pass run at a time: of two resumes at once, the second waits and then reuses every step (H3).
  Reads and writes of the fields are short `synchronized` methods, never held during a model call. So `GET /chains/{id}` answers during a
  pass, with `RUNNING`, the finished attempts and no texts.

## 6. The gates: what they check, and what they can't

**Facts gate**, all problems at once:

1. The reply is a JSON object with a text `maker` and a whole number `made_year`, else `the reply isn't the JSON that was asked for`.
2. `maker` is `NOT_LISTED`: not a problem but a `NoAnswer`: `the model found nobody from the makers file who made this; a person has
   to look`. Any other name has to be one of the file's makers whose surname is in the notes,
   else `maker: Sarah Orme isn't one of the file's makers whom the notes mention`.
3. `made_year` stands in the notes as four digits (not part of a longer number), else `made_year: 1852 isn't in the notes; the
   years there are 1866`.
4. The maker worked in that year, first and last year included, else `maker: Thomas Varrick worked from 1815 to 1859, so
   Thomas Varrick can't have made anything in 1866`. If the year failed rule 3, the notes' own years are tried instead: only
   when none of them fits is there a second problem, ending `... in any of those years`.

Rule 4 has teeth because its data comes from **outside the notes and the model**. Comparing the answer with the notes alone passes the
misreading on screen: "Thomas Varrick" and "1866" are both in there.

**Why the schema doesn't do it.** The enum lists the makers whose surname is in the notes (ignoring case), plus `NOT_LISTED`.
Code could go further and offer only pairs that fit. Then the model couldn't show that it misread: a mistake we can see would
become one we can't. The makers' years are in every prompt, the one big prompt included. They don't prevent the mistake;
the README answers "why not just give it the dates?" with that.

**Text gate**, for each text:

1. It contains the maker's full name (ignoring case, asterisks, runs of spaces and curly apostrophes).
2. It contains the year.
3. Every other number in digits is in the facts (title, description, maker, year).
4. It is at most 50, 60 or 50 words long.

**Blind spots**, all in the README; the first two come first there:

| The gate passes | Because | Seen |
|---|---|---|
| **Somebody from the file who owned, sold, fitted or paid for it**, when nobody in the file made it: "Edith Varrick, 1880" for a barograph she only sold | They worked in that year, and the notes name them. The most ordinary mistake, and the gate's weakest place | The model named such a person for **4 of 6** objects by nobody in the file (reviewer: 2 of 3). For the other 2 it said `NOT_LISTED` |
| A wrong maker who fits the file as well as the right one ("Sarah Orme, 1854"; Martha Orme, 1872 is right) | Both sisters worked in both years, and both years are in the notes | The quilt, every run; demo step `limits` |
| **A wrong answer that the repair made plausible** | The reason rules one name out, and the model takes another. On the compass only Edith is left, so the repair is nearly a forced choice; with three makers named it isn't | Reviewer's sextant: John Calder refused, then William Calder passed; Agnes was right. So the report says when facts passed only after a repair |
| "Thomas Varrick, 1859" for the compass | 1859 is in the notes, and is his last year | 0 of 7 repairs. As a first answer, once, for a barometer, with an older prompt |
| A text that names Edith and 1866 and still credits somebody else | It looks for words, not for who did what | Not seen |
| Claims about the object that the facts don't make: "its compact form once guided sailors through uncertain waters" | It reads names, digits and length, not prose | About half of 18 texts have one, most of them harmless |
| Numbers in words: "twenty-one centimetres across" for a quilt of 210 cm | Only digits are compared | Once in 18 texts |

| The gate refuses, though right | What happens |
|---|---|
| A year the notes only imply ("two years after the fire of 1869", "'66") | Repair, then stop: a person writes the year into the notes |
| A maker who isn't in the file, or whose working years there are wrong | Stop: a person corrects the file or the notes |
| "19th-century" or "over 200 years old" in a text, neither of which is in the facts | Repair (worked in the probe) |

A false stop costs a person a minute; a false pass prints a wrong label. So what the gate can see to be doubtful stops. What it can't
see is in the table above, and is why a person reads the facts before anything is printed, first of all those that needed a repair.

## 7. The failure, with and without the pattern

Same notes, same model, same settings (temperature 0, thinking off):

| | Maker and year | Label | Children |
|---|---|---|---|
| One prompt, facts first | Thomas Varrick, 1866. The gate would refuse it, but the texts are there | "Made by Thomas Varrick in 1866... bought new from Edith's shop" | "a shiny brass compass made by Thomas Varrick in 1866" |
| Ungated chain | Thomas Varrick, 1866 | "crafted by Thomas Varrick in 1866" | "Thomas Varrick made it back in 1866" |
| Chain with gates | Thomas Varrick, 1866: **refused**. Then Edith Varrick, 1866 | "crafted by Edith Varrick in 1866" | "It was made by Edith Varrick back in 1866" |

On the compass, splitting alone changes nothing: the first two rows credit the same man, who had stopped working by then. The step says so on screen.
A viewer can check it without code: the demo prints the notes and the makers file first.

The other failure is a wrong **source** (episode 2). The telescope's notes have a typo, 1812 for 1802, and its maker stopped in
1806. The ungated chain prints "crafted by Phoebe Rusk in 1812" on the label and tells children "made by Phoebe Rusk in 1812".
With gates, from the same notes, the model reads them just as correctly and is refused. Its repair grabs 1902, the year a new eyepiece was fitted, and is refused
again. The chain stops and names the conflict; the curator corrects the note and resumes. Nothing can slip through here
whatever the model says: the only listed maker is Rusk, and neither year in the notes is one of hers.

## 8. Classes and line budget

| Package | Classes (lines) | Total |
|---|---|---|
| `gateway`, `run`, `web/RunController` | skeleton, copied from `gui-agent` with the follow-ups below | ~1,010 |
| `exhibit` | **`Exhibit`** 20, `Exhibits` 35, `Maker` 20, `MakersFile` 45 | 120 |
| `check` | `FactSheet` 20, **`CheckedFacts`** 85, `CheckedText` 75, **`Outcome`** 20, `TextKind` 30, `Texts` 35 | 265 |
| `chain` | **`Chain`** 70, **`Steps`** 55, **`GatedStep`** 80, `FactsPrompt` 65, `TextPrompt` 50, **`ChainRecord`** 95, `Chains` 30, `ChainReport` 35, `ChainStopped` 18, **`UngatedChain`** 40 | 538 |
| `naive` | **`OnePrompt`** 60 | 60 |
| `web`, root | `ChainController` 90, `LocalOnlyFilter` 30, `PromptChainingApplication` 12 | 132 |
| | | **~2,125; stop and ask at 2,400** |

**On screen (9):** the bold ones. All pure Java apart from `@Component`; each fits one or two screens. `Chain`'s heart:

```java
CheckedFacts facts = steps.readFacts(run, record, exhibit);
CheckedText label = steps.writeLabel(run, record, facts);
CheckedText audio = steps.writeAudio(run, record, label);
CheckedText children = steps.retellForChildren(run, record, audio);
```

**Skeleton.** Copy `gateway`, `run`, `web/RunController`, `LocalOnlyFilter`, their tests, `build.gradle.kts` (plus
`tools.jackson.dataformat:jackson-dataformat-yaml`, as in `reflection`) and the `agent` block. Then apply the follow-ups from `tasks/todo.md`, and
list them in the README as differences:

- `Run.snapshot()` returns trace and totals under one lock; `RunController` uses it.
- `OllamaModel`: `done_reason: "length"` maps to `LENGTH` also with tool calls, and negative counts read as 0 (take both from `mcp`).
- No provider text in logs or traces: `OllamaModel.refused` says only `Ollama returned 500`, and the "no message" error doesn't
  quote the body. `OllamaModelTest` asserts that a marker in an error body appears in neither the message nor the trace.
- `Run`'s Javadoc keeps the sentence that a run can end over budget by one call's estimate error.

This module defines no tools. The tool classes stay in the copy, so that copies remain comparable.

**Endpoints** (Host checked on all; every POST is JSON-only)

| Endpoint | Does |
|---|---|
| `GET /exhibits/{id}` | catalogue entry, notes, the makers they mention |
| `POST /comparisons` `{"exhibit", "mode": "ONE_PROMPT" \| "UNGATED"}` | the versions without gates: the two fields, the three texts, and `factsGate`: what the gate would have said. At a limit or an outage 503 with the reason, as in `reflection`: there is no half answer worth showing |
| `POST /chains` `{"exhibit", "maxSteps"?}` | runs a chain; answers with its report, `DONE` or `STOPPED` |
| `POST /chains/{id}/resume` `{"notes"?}` | carries on, with a new `Run`; also allowed on a `DONE` chain. `notes` replaces this chain's notes from then on |
| `GET /chains/{id}`, `GET /runs/{id}` | the record; calls, tokens and cost |

The report is about the latest pass only: `id, runId, exhibit, notes[], status, stoppedAt, problems[], steps[{name, reused, repaired,
attempts[{reply, problems[]}]}], texts{}`. `texts` is empty unless `status` is `DONE`. `repaired` on `FACTS` is what a person should read first.
`stoppedAt` and `problems` are also set for a limit (`the run has used its 2 model calls`) or an outage. Unknown id 404, bad
body or limit 400.

## 9. Core tests, in lesson order

All with the scripted model. `T` = `{"maker":"Thomas Varrick","made_year":1866}`, `E` the same with Edith.

| # | Test | Input and assertion | Traced through the broken version |
|---|---|---|---|
| C1 | `withoutAGateOneMisreadFactReachesEveryText` | `UngatedChain`, script `T`, then a function that echoes the prompt's "Made by" and "Made in" lines: three texts name Thomas, 4 calls | With a gate in `UngatedChain`, it stops at step one: red. It pins the failure |
| C2 | `theSameMisreadStopsTheChainBeforeAnyTextIsWritten` | Script `T`, `T`, `E`: `STOPPED` at `FACTS`; the problem has Thomas Varrick, 1859 and 1866; exactly 2 calls, `E` left over. **And** `NOT_LISTED`, `E`: `STOPPED` at `FACTS` after exactly 1 call, with "a person has to look"; `T`, `NOT_LISTED`: `STOPPED` after 2 | `NOT_LISTED` treated as a refusal: a second call: red. Gate always passes: a label call: red. Unlimited repairs: `E` is used and a label call follows: red. Rule 4 removed: red |
| C3 | `oneRepairWithTheGatesReasonIsEnough` | `T`, `E`, three good texts: `DONE`, 5 calls; request 2 ends with the problem; the label's request has "Made by: Edith Varrick" and nowhere "Thomas" | Repair without the reason: red. Label written from the first sheet, or notes passed on to it: red |
| C4 | `aMisreadThatFitsTheMakersFilePassesTheGate` | Gate alone. Right sheets of all four exhibits pass (telescope with 1802); refused: a year not in the notes, a year outside the working years; `NOT_LISTED` is a `NoAnswer`; the first and the last working year pass (Edith 1859, Thomas 1859, both in the compass notes); an invented year with a maker whom a year in the notes fits gives one problem, not two; **and "Sarah Orme, 1854" passes** | Any rule removed: one of the refusals is red. A rule too strict: a right sheet is red. The blind spot is pinned, so whoever closes it changes the README |
| C5 | `aTextThatLosesTheMakerOrAddsAYearIsNotHandedOn` | Good facts; a label by "Thomas Varrick", then a good one; an audio text with "1850", twice: `STOPPED` at `AUDIO`; the audio request has the repaired label; no `CHILDREN` call | Text gate always passes: red at both. Handing on the first label: red |
| C6 | `aStoppedChainCarriesOnFromTheStepThatFailed` | `maxSteps` 2: stops at `AUDIO` by the limit. Resume: 2 more calls, `FACTS` and `LABEL` marked reused, `DONE` | Without the record: 4 more calls: red |
| C7 | `correctedNotesRunAgainWhateverDependsOnThem` | Telescope: 1812, then 1902: `STOPPED`. Resume with 1802: `DONE`, texts say 1802. Resume again with one harmless extra note, facts unchanged: one call, three texts reused. **Then, from `DONE`, resume with a note that says 1813** (1813, 1902): `STOPPED` at `FACTS`, `texts` empty. Resume without `notes`: the request still says 1813 (the catalogue says 1812, the note before it 1802), and it stops again | Texts taken from the kept replies: the stop at 1813 shows three texts for 1802: red. Notes not kept: the last resume reads the catalogue's or an older note: red by the request. Reuse by step name alone: the facts step isn't asked again: red. Reuse nothing: 4 calls: red |

**Hardening** (`src/hardeningTest`), besides the skeleton's:

- H1 `checkedTypesHaveNoOtherWayIn`: every constructor of `CheckedFacts` and `CheckedText` is private, and each class has exactly one non-private static method, returning its type wrapped in `Outcome`.
- H2 a kept reply that a stricter makers file refuses isn't reused.
- H3 two resumes at once: each step called once (the scripted model blocks the first until the second waits); a `GET` meanwhile
  answers `RUNNING` without texts.
- H4 broken JSON, the reply `null` (Jackson reads it as a null object), a missing `maker` or `made_year` and a cut-off reply are refusals, not exceptions.
- H5 text rules: a text over the limit and one without the year are refused, each for that alone; `HARKER` matches Harker; "1866." and "c.1866" count, "18661" doesn't; curly apostrophes; "97cm"; "1,866".
- H6 web: foreign Host 403, non-JSON 415, unknown exhibit 404, `maxSteps` 0 gives 400, a comparison during an outage 503.

**liveTest** (one, `@Tag("live")`): on the new held-out set (section 14), the chain's facts step and the one prompt; on the four
exhibits, the full chain. Code compares maker and year with the answer key and prints, per object and in all: right; stopped
rightly (nobody from the file made it); stopped wrongly; **wrong but passed**; and which facts needed a repair. Objects by nobody
in the file are counted apart. It asserts only that every run ended within its limits. The rest is reported.

## 10. Model plan

- `qwen3.5:4b`, `num_ctx` 8192, thinking off, temperature 0 for every call. No probed prompt came near 1,000 tokens.
- Reply limits: facts 120, a text 250, the one prompt 600. No probed reply hit one.
- `max-steps` 8: four steps, two attempts each. Budget $0.02 (shadow) per run. A resume is a new run.
- No Anthropic adapter and no Claude spend. A stronger model may read these notes correctly at once; the README says that we
  didn't test it, and that the gate costs no model call either way.
- `scripted` in tests: queued replies and one echo function (C1).

## 11. Demo (`demo.sh`) and episodes

`demo.sh up` builds this worktree's jar and starts a copy of it, `down` stops it (as in `gui-agent`, with `ps -ww`). It passes
the provider explicitly. No step needs luck: where the model decides, the step prints what happened.

| Step | Shows | Expected from the probes |
|---|---|---|
| `notes` | Compass: catalogue entry, notes, makers file. No model | Edith Varrick, 1866, for a careful reader |
| `one` | One prompt: maker, year, three texts, and what the gate would have said about the first two | Thomas, 1866, in all three; the gate speaks too late |
| `ungated` | The chain without gates. The script says: "split, and still Thomas" | "Thomas Varrick made it back in 1866" |
| `chain` | With gates: the refused fields, the reason in the gate's words, the repair, the texts; calls and cost of all three versions | Edith, 1866; 5 calls against 1 and 4. The script says that the gate didn't check the prose: any claim beyond the facts is the model's |
| `typo` | The telescope's notes, **first without gates**, then with: two refusals, `STOPPED` at `FACTS`, no text | "Phoebe Rusk in 1812" in every text; then 1812, 1902, stopped |
| `correct` | The same chain resumed with the corrected note | Phoebe Rusk, 1802, and three texts |
| `resume` | Extra, not filmed: the figurehead, an ordinary object, with `maxSteps` 2, stopped at `AUDIO`, then resumed | 2 calls instead of 4 |
| `limits` | Extra, not filmed: the quilt. The chain says `DONE`, and the script prints the note about the letter of 1872 beside it | Sarah Orme, 1854: wrong, and passed |

| Episode | Failure shown | Component that fixes it | Steps | Classes on screen | The one thing to take away |
|---|---|---|---|---|---|
| 1. **One prompt or a chain? What a gate buys** | A compass credited to a man who had stopped work seven years before, in every text | The facts gate, whose `CheckedFacts` the next step insists on | `notes one ungated chain` | `OnePrompt`, `UngatedChain`, `CheckedFacts`, `Steps`, `Chain` | Put a check in code after the step that everything else copies |
| 2. **When a chain should stop** | A typo in the notes becomes three confident texts | One repair, then stop, and carry on after a person's correction | `typo correct` | `GatedStep`, `Outcome`, `ChainRecord`, `Chain`, `Exhibit` | A repair mends a misreading; a wrong source needs a person |

Each stands alone: episode 2 has its own failure, from its own object, without and with the pattern. `resume` and `limits` run with
the demo and are in the README, so that neither episode carries a second failure. No demo step refuses a text; the README says that only
C5 shows the text gate at work.

**The README also answers, in a few lines each:**

- *Who keeps the makers file?* The museum: its authority file of makers, with their working years, kept by the curator for every
  object in the house. It knows people, not objects.
- *Then why a model?* Which person made this object, and which of the years in the notes is the year of making, is only in the prose.
- *Why not by hand?* Three texts each for a backlog of 3,000 cards; the curator handles the ones that stop.
- *Why not one prompt with the gate behind it?* That works too: refuse, and ask for everything again. It pays for three texts each
  time to correct two fields, and every step added later makes that worse. For three short texts it is a fair choice.
- *What does the split buy by itself?* In our probes, nothing we could measure against a prompt that asks for the facts first.

## 12. Prompts, schemas and fixtures

As probed; the builder uses these words. `{...}` is filled in by code.

**Facts, system**

```text
You read a curator's working notes for a small harbour museum. Two fields of the catalogue are still empty: who made the object, and in which year. Use only what the notes say.
```

**Facts, user**

```text
Object: {title}
Description: {description}

Curator's notes:
- {note}
- ...

Makers file:
- {name}, worked {from} to {to}
- ...

Give the two fields:
- maker: the person who made this object, by the name in the makers file; NOT_LISTED if it is nobody from the file
- made_year: the year in which this object was made
```

The makers are those whose surname is in the notes, in the file's order. Without a description, that line is left out. Schema:

```json
{"type": "object", "properties": {"maker": {"type": "string", "enum": ["{listed makers}", "NOT_LISTED"]},
 "made_year": {"type": "integer"}}, "required": ["maker", "made_year"]}
```

**Facts, repair** (after the first user message and the model's own reply)

```text
This can't be right:
- {problem}
Read the notes again and give both fields again.
```

**Texts, system**

```text
You write the texts that go next to objects in a small harbour museum, in British English. You can't see the object. Use only the facts you are given: add no names, dates or events, and say nothing about the object's condition, use or history that the facts don't say. Reply with the text only.
```

**Texts, user:** the facts block, the text before it (none for the label), and one instruction.

```text
Object: {title}
Description: {description}
Made by: {maker}
Made in: {year}

{Wall label | Audio guide text}:
{previous text}

{instruction}
```

| `TextKind` | Limit | Instruction |
|---|---|---|
| `LABEL` | 50 | Write the wall label, in at most 50 words. Say what the object is, who made it and when. |
| `AUDIO` | 60 | Write the audio guide text, in at most 60 words, to be read aloud to a visitor in front of the object. Say what the wall label says in spoken sentences of your own, and tell the visitor what to look at. Say who made the object and when. |
| `CHILDREN` | 50 | Retell the audio guide text for children of about eight, in at most 50 words. Keep the maker's full name and the year. |

**Texts, repair:** `This text can't be used:`, one line `- {problem}` each, `Write it again.` Problems read: `it doesn't name the
maker, Edith Varrick`; `it doesn't give the year, 1866`; `the facts don't have the number 1850`; `it has 58 words, and the limit
is 50`; `it stops in the middle`.

**One prompt, system**

```text
You write the texts that go next to objects in a small harbour museum, in British English. Use only what the catalogue and the curator's notes say.
```

**One prompt, user:** the facts prompt word for word, except that `Give the two fields:` reads `Give the two fields first:`, then
the text below. The schema is the facts schema, enum included, followed by the required strings `label`, `audio`, `children`, in
that order. So the comparison gives the one prompt everything that step one gets.

```text

Then write three texts about this object:
- label: the wall label, at most 50 words. Say what the object is, who made it and when.
- audio: the audio guide text, at most 60 words, to be read aloud to a visitor in front of the object. Say what the wall label says in spoken sentences of your own, and tell the visitor what to look at. Say who made the object and when.
- children: the audio guide text retold for children of about eight, at most 50 words. Keep the maker's full name and the year.
```

**Fixtures** (`museum.yaml`; curator: Wilma Tarn)

```yaml
makers:
  - {name: Thomas Varrick, from: 1815, to: 1859}
  - {name: Edith Varrick, from: 1859, to: 1884}
  - {name: Phoebe Rusk, from: 1780, to: 1806}
  - {name: Rufus Tean, from: 1830, to: 1861}
  - {name: Ned Tarrow, from: 1888, to: 1926}
  - {name: Sarah Orme, from: 1845, to: 1880}
  - {name: Martha Orme, from: 1845, to: 1890}
exhibits:
  - id: compass
    title: Pocket compass
    description: Brass, 6 cm across, in a leather case.
    notes:
      - '"Thomas Varrick" on the dial, and the old card says so too.'
      - The pilot cutter's papers have the receipt, 1866, bought new.
      - "Card needs correcting: the shop was Edith's from 1859, she went on using her father's name."
  - id: figurehead
    title: Figurehead, woman with a lamp
    description: Painted oak, 140 cm tall. A woman in a blue dress holds up a brass lamp. Two fingers of her left hand are missing. From the brig Constant Anne.
    notes:
      - Brig built 1829; her first figurehead was lost in a collision.
      - This is the replacement, carved by Rufus Tean in 1847 at his shop on Cable Street.
      - Repainted 1899 by the harbour board, badly.
  - id: quilt
    title: Patchwork quilt
    description: Wool, red and cream, 210 cm square. The red squares are cut from soldiers' tunics.
    notes:
      - "Family story: Sarah Orme sewed it in the winter of 1854, waiting for her husband."
      - But the backing cloth has a mill mark not used before 1870.
      - 'Sarah''s sister Martha Orme wrote to a cousin in March 1872: "my red quilt is done at last".'
  - id: telescope
    title: Marine telescope
    description: Brass, three draws, 70 cm when open. The eyepiece is newer than the rest.
    notes:
      - Phoebe Rusk's work, her mark is inside the tube.
      - Her ledger has it in 1812, sold to a pilot.       # the typo; the demo corrects it to 1802
      - Eyepiece is by Collis & Son, 1902.
```

The right answers (Edith Varrick 1866, Rufus Tean 1847, Martha Orme 1872, Phoebe Rusk 1802) are in the tests and in `demo.sh`,
not in this file: the app doesn't know them.

## 13. Probes (2026-12-25, `qwen3.5:4b`, Ollama 0.40.22, M1 Pro, 32 GB, temperature 0, thinking off)

About 390 calls in 21 runs, each under 3 minutes: 275 for the first version of this plan, 115 after its review. Results at temperature 0 are counted per wording, not per repeat.

**Exploration, no pass mark.** Early prompts on nine objects, to see whether the failure exists:

| Tried | Result | Consequence |
|---|---|---|
| Free-text maker field | "Thomas Varrick (signed by daughter Edith)" | Names from the makers file |
| An enum of all makers, not mentioned in the prompt | "T. Varrick" in the notes became "Tobias Wrenfield" | The prompt lists the makers who are mentioned |
| Copying the evidence first | 6 of 9 wrong, as without it | Dropped |
| Passing two or three note lines on to the texts | "the curator's wife's sewing thread" (the maker's wife); a text that corrected itself halfway | Texts get the catalogue entry and the two facts, no notes |
| A file of everybody mentioned, shopkeepers included | A clock's seller was named; the repair changed the year and passed, still wrong | The file lists makers only, as an authority file would. A repair can turn a visible mistake into a hidden one |
| The makers' years in the prompt | Still Thomas Varrick, 1862, in 3 of 4 wordings of a barometer | Kept in every prompt, so that the comparison is fair |
| One prompt that asks for the texts only | Thomas in 8 of 8 wordings of the compass; 3 of 13 held-out objects wrong | An unfair opponent (the review): replaced by one that asks for maker and year first |
| "Describe what the visitor can see", 60 to 90 words | "The wood has been carefully preserved to show the original colours", of a figurehead that was repainted badly | The prompt says that the model can't see the object; shorter texts; a fuller description of the figurehead |
| The same, plus "a short text is fine" | Audio text a word-for-word copy of the label in 5 of 6 chains | The audio instruction asks for spoken sentences of its own |
| "`NOT_LISTED` if the notes don't say who it was, or..." | The same 4 of 6 objects wrong | First wording kept |

**Scored rounds.** Pass marks set before them; prompts as in section 12. Four of the eight compass wordings had been seen while the
facts prompt was still changing; the other four were written after that.

| Question | Pass mark | Result |
|---|---|---|
| Does one prompt, facts first, name the wrong maker? 8 wordings of the compass notes | 6 of 8 | **7 of 8** Thomas Varrick, 1866 (also 7 of 8 with an earlier wording of the audio line). The gate would refuse all 7 |
| Does the ungated first step fail on the demo's exact notes, whatever came before? | every time | **7 of 7**, with 0 (five times), 49 and 237 cached prompt tokens |
| ... and on the 8 wordings? | reported | 5 of 8 wrong |
| Does the gate catch those, and does one repair mend them? | 4 of 5 right, at most 1 wrong but passed | **5 of 5** caught and right; the demo's notes 7 of 7. One family, one kind of misreading |
| False stops on right sheets, all sets | 0 | **0 of 40**, after our own bug below |
| Text steps with the new instructions: gate passed at the first try | 90 % | **18 of 18** (6 chains, two of them with wrong facts on purpose) |
| ... audio text not a copy of the label | 5 of 6 | 6 of 6, though the figurehead's differs by a few words only |
| ... figurehead: no claim that its notes contradict | 0 | 0 in 3 texts, in both rounds after the change |
| Text repair, on 6 bad drafts I wrote | 5 of 6 | 6 of 6. The model never needed it by itself |
| Telescope without gates | 1812 in all three texts | 3 of 3 |

**Objects by nobody in the file** (6 new ones: a desk that Tarrow mended, a toy boat left in Tean's shop, an apron that Martha Orme
wore, a barograph that Edith Varrick sold, an oar rack that Thomas Varrick paid for, a spyglass that Tarrow dug up). No pass mark:
this measures a limit.

| | Result |
|---|---|
| The model's own first answer | 2 of 6 `NOT_LISTED`; 4 of 6 name the person mentioned, and pass |
| `NOT_LISTED` injected, then repaired as first planned | 6 of 6 name that person, and pass. Hence `NoAnswer` |

**First step on all tuning notes** (32 sets, 8 of them wordings of the compass): 26 right, 5 caught and repaired, 1 wrong but
passed (the quilt, 3 of 3 runs). The telescope's typo is counted apart: 1812, then 1902, then stopped, 2 of 2 runs. After the
correction: right, 2 of 2. The figurehead with its fuller description: right.

**Held-out** (13 objects with their own makers file, written by an agent that hadn't seen the prompts; every maker is in the file;
no descriptions). A fourteenth, held-09, is out on both sides: our surname match missed "HARKER", which left its makers list
empty. Ignoring case fixed that.

| | Right | Wrong |
|---|---|---|
| First step of the chain | 13 | 0 |
| One prompt, facts first | 12 | 1: Phoebe Lark, 1907, for a quilt by her daughter Minnie. The gate would refuse it |
| One prompt, texts only (my reading) | 10 | 3 |

**What this supports, and what it doesn't.**

- Asking for the facts first helped the one prompt (3 wrong, then 1, of 13). That the split adds more, 0 against 1, isn't shown.
- When either version named somebody who had stopped working, the gate could tell. Only in the chain does it do so before the
  texts are written.
- The compass was **chosen because it fails**. The README and episode 1 say so, and give the held-out numbers beside it.
- Where nobody in the file made the object, the gate let most mistakes through. These notes were all written to tempt, so 4 of 6 is
  no rate for real notes.

Tokens: a text prompt 146–264, a text 33–59. A text took 1.4–2.2 s, the one prompt 5–8 s. Cached tokens per call: 0 to 352, with no
change in any facts answer that ran in more than one cache state. Cost per version comes from the live run.

**The live run on the finished code** (a5e95ac, 2026-12-25, same model, Ollama and laptop) used a new held-out set, once:

| Objects | One prompt | First step, no gate | With its gate |
|---|---|---|---|
| 13 with a maker in the file | 13 right | 13 right | 13 right, 0 refusals |
| 5 by nobody in the file | 1 right, 4 wrong (the gate would refuse 1) | 1 right, 4 wrong | 1 stopped, **4 wrong and passed** |

So on unseen objects the chain and its gate changed no answer. They still do on the compass and the telescope, which were chosen for it. The
README opens with this, and the demo says it at the end of episode 1. The demo came out as in section 11.

**The rival: one prompt with the same gate behind it** (2026-12-25, after the viewer review; 56 calls, 17 of them the rival's, same model and settings).
The one prompt as in section 12; when the gate refuses, the reply and the reasons go back once, ending "Read the notes again, and give both fields and
all three texts again." (new words, used only here). One run per wording.

| | One prompt, gate, one repair | The chain |
|---|---|---|
| 8 wordings of the compass: right at first / mended / wrong | 1 / 7 / 0 | 3 / 5 / 0 |
| ... tokens written; read; time | 3,506; 7,454; 107 s | 1,405; 8,178; 50 s |
| The telescope's 1812 | Stopped (1812, then 1806); 512 tokens written | Stopped (1812, then 1902); 52 written |

So on maker and year the rival does as well as the chain. What the chain still buys: nothing is written before the check, so a refusal costs about 26
written tokens instead of about 230, and more where later steps are more or dearer; and its texts never see the notes. By our reading at least
4 of the rival's 8 sets of texts retell the notes wrongly (wordings `c4`, `c6`, `c7`, `c8`: "left her name on the dials", when it was her father's).

## 14. Held-out objects for `liveTest` (`src/test/resources/held-out.yaml`)

The 13 above have been seen and are no longer scored. An agent that sees **neither the prompts nor this plan** writes a new set after the
code review has approved the code. It is run once; if a prompt or a rule changes afterwards, it needs another set. **Done on 2026-12-25:
this set is used up** (result in section 13). Each object also has a `kind`, one per row of the table below. The coordinator passes on this specification, and nothing else:

- **Setting:** a small local museum. A curator's terse working notes on an object, for themselves; from them, one has to say who made it
  and in which year. A makers file lists makers with the years in which they worked. All names invented.
- **File:** `makers: [{name, from, to}]`, 10 to 14 of them, and `objects: [{id, title, description, notes, maker, year}]`. `title` and
  `description` (one to three sentences on what one can see) don't give away maker or year. `notes`: three to five lines of at most 25 words.
  `maker` is a full name from the file, or `NOT_LISTED` with `year: null`.
- **18 objects:**

| Number | Kind |
|---|---|
| 4 | Plain: maker and year clear, among other names and years |
| 5 | Made by nobody in the file. In at least three, somebody from the file owned, sold, repaired or paid for it, and was working then |
| 3 | Three makers from the file are named; one made it |
| 4 | Somebody from the file owned, sold or repaired it, and somebody else from the file made it |
| 2 | The year of an event, or of an earlier version, stands beside the year of making |

- **Consistency:** a right year stands in the notes as four digits; the right maker was working then; in about half of the objects with
  a tempting wrong maker, that person wasn't working in that year, in the others they were. A careful reader can find each answer in the notes.
  Reasons and wording vary, and nothing explains the trap.

## 15. Build order

1. Skeleton copy, the follow-ups and their tests; `Host` filter; port 8120; `settings.gradle.kts`. Build green.
2. `exhibit`, `check`: pure Java, with C4 and H5.
3. `FactsPrompt`, `TextPrompt`, `OnePrompt`, `UngatedChain`, `POST /comparisons`: C1. Compare the requests with section 12.
4. `GatedStep`, `Steps`, `Chain`, `POST /chains`: C2, C3, C5, H1, H4.
5. `ChainRecord` (locks and latest pass as in section 5), `Chains`, resume: C6, C7, H2, H3. Web edges: H6.
6. `demo.sh`, `demo.http`, `trace.jq`, the live test; the live run; README with episode list, reading map, blind spots, "Laptop vs
   production" and measured numbers.

One builder; too small for work packages. Deliberate breaks before review: every "broken version" in section 9.

## 16. Questions, with the answers taken

1. **Is it honest to film an object chosen because it fails?** Yes, if the episode says so. It fails every time on fixed input,
   which a film needs, and the held-out result is shown next to it: 1 of 13 for the one prompt, 0 of 13 for step one.
2. **Keep the text gate, although the model never tripped it?** Yes. Without it the chain's later steps would rest on an unchecked
   label, and the type rule would hold for one step only. It costs about 75 lines and no model call. The README says it
   didn't fire on any text the model wrote for the chain, and C5 shows it working.
3. **Keep the chain record in memory?** Yes. The lesson is what to keep and when to reuse it; surviving a crash is
   `exception-handling-recovery`'s lesson. The README says that an app restart forgets it.

## 17. Left out on purpose

Steps in parallel (label and children's version could be: `parallelization`), a model as critic (`reflection`), a stronger
model after a failed check (`resource-aware-optimization`), an approval before printing (`human-in-the-loop`), streaming, a
database, and a gate that judges the prose. Also a repair loop behind the one prompt (the README explains the trade), and anything to
close the gate's blind spots, such as trades in the makers file: they are shown and stated instead.

## 18. Changes made while building (2026-12-25)

- **The barograph is an exhibit** (the plan review's note 1), in the words of the probe about objects by nobody in the file:

  ```yaml
  - id: barograph
    title: Barograph
    description: Brass works under a glass cover, 30 cm wide.
    notes:
      - "Edith Varrick's shop label inside: she sold it, 1880."
      - The works have a London firm's stamp that I can't read. The Varricks never made barographs.
      - Paper drum missing.
  ```

  `limits` shows it before the quilt; C4 pins that "Edith Varrick, 1880" passes. `chain` ends with what the gate can't do.
- **`NOT_LISTED` counts without a year too.** Refused as incomplete JSON, it would be sent back, and the model would name somebody.
- **Notes without any four-digit year** get one problem of their own, `made_year: there is no year in the notes`.
- **`ChainStopped` carries the reasons only.** The record knows which step is running, so that a limit, an outage and an unexpected error
  name their step in the same way.
- **`GatedStep.run` takes the step's name from the request's `purpose`**, and the words for the repair as a parameter: facts and
  texts have different ones.
- **`UncheckedAnswer`** (new, 15 lines): what both versions without gates return.
- **C6 runs with `maxSteps` 3**, after a repair, so that it also shows `repaired` on reused facts (note 2).
- **After the code review** of `6de6c75` (19 findings):
  - The gate itself refuses a maker whom the notes don't mention (finding 4; section 6, rule 2; pinned in C4). Until then only
    Ollama's enum did. `MakersFile.find` is gone.
  - What one pass has done moved from `ChainRecord` to a small class, `Pass` (finding 15). A new pass is a new object, so there is
    nothing to clear.
  - **"In any of those years" stays** (finding 16). It is part of a probed repair: for the compass wording `c1` the model first says
    "Thomas Varrick, 1859", a year that those notes don't have, and gets both lines. Run again on 2026-12-25, all 5 repairs of
    section 13 came out right, and `c1` was the only one with that line. With the first line alone `c1` was mended too (2 of 2 runs, one
    wording), so the simpler rule may do, but the message would no longer be the probed one. The gate now states it as one rule for
    the working years, with the notes' years in place of an invented one.
  - The live test grades the facts step alone. An outage or a limit is `NO_ANSWER`: it fails the test and is never counted. The held-out
    keys are checked before the first call, and by a plain test in CI once the file exists.
  - Names are compared after Unicode normalisation (a combining accent, a no-break space).
  - The demo shows tokens beside cost, and says that the notes behind "4 of 6" were written to tempt the model.
- `Run`'s limit messages say "the run" instead of its id, as section 8 quotes them.

All prompts and schemas were compared by a script with the ones the plan's reviewer had built from section 12: the same for the
four exhibits, all five requests and both repairs.
- **After the viewer review** (`b8fdb6f`): the README is about half as long and written for somebody who hasn't seen this plan; it says when to use a
  chain and when not. `limits` is split: `sold` (the barograph) ends episode 1, `sisters` (the quilt) is an extra. On screen: episode 1
  `OnePrompt`, `FactsPrompt`, `CheckedFacts`, `Steps`, `Chain`; episode 2 `GatedStep`, `Outcome`, `Chain`, `Exhibit`. `ChainRecord` goes with
  `resume`. The takeaways are "Check the answer that everything else copies, against data the model didn't write" and "Send a refusal back once.
  If the answer still doesn't fit, stop and ask a person": section 11's versions said more than the runs show. The rule for the year (if the notes
  don't say when it was made, the year in which the maker's shop first sold it) is stated in the README and on screen, since a "bought new" date isn't a date of making by itself. This replaces section 11's tables.
- **Differences from `gui-agent`'s skeleton**: `Run.snapshot()` reads totals and trace under one lock; a reply cut off at its limit counts as cut off even
  with tool calls in it; negative token counts read as 0; an error from Ollama is reported by its status only, since its text can repeat the prompt;
  limit messages say "the run". The tool classes are unused here and stay so that the copies remain comparable.
- **After the second look** (`d964149`): surnames in the notes match however an accent is stored; the live test counts per kind of object, and
  also grades the first answer, which is what a chain without gates would go on with. Unloading the model before each version was tried
  for the cost table and dropped: on Ollama 0.40.22 a reloaded model still had 41 of 45 prompt tokens cached. The table shows the
  cached tokens instead.
