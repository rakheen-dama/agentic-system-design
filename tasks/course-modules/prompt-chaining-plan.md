# Plan: `agentic-patterns/prompt-chaining`

Module 1 of the course ([brief](MODULES.md#1-prompt-chaining-pattern-java), [process](HANDOVER.md)). Written 2026-12-25, before
any code. Gradle path `:agentic-patterns:prompt-chaining`, package `com.agenticsystemdesign.promptchaining`, app on
127.0.0.1:8120 (in no YAML file of this or the sibling repo on that day), no infrastructure, Java only.

## 1. Summary

Prompt chaining splits one task into fixed steps, one model call each, with a check in code between them. The Skarrow Harbour
Museum (invented) has objects whose catalogue entry lacks two fields: who made it, and when. The answer is in the curator's
working notes. The museum needs three texts per object: a wall label, an audio-guide text and a children's version.

A brass compass is signed "Thomas Varrick". The notes say it was bought new in 1866, that the card needs correcting, and that
the shop was his daughter Edith's from 1859. **One big prompt says Thomas made it** (8 of 8 wordings of
these notes). A chain without a check reads the maker first, gets it wrong as well, and tells children that "Thomas Varrick
made it back in 1866", when he had stopped seven years earlier. With the pattern, code holds the first step's answer against
the museum's makers file, refuses it with the reason, and the one repair gives Edith Varrick, 1866. No text is written
from an answer that didn't pass.

**What the probes changed.** The split itself did most of the work: on notes the prompts had never seen, one prompt got maker
or year wrong for 4 of 14 objects, and the first step of the chain for none. The gate is for what is left. It also passes a
wrong answer that fits the makers file, which happened with a quilt, and the demo shows that too.

## 2. Sources (all opened on 2026-12-25)

| Source | Used for |
|---|---|
| [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents) (Anthropic) | The pattern: a sequence where each call works on the output of the one before, with programmatic checks ("gate") between steps; for tasks that split cleanly into fixed subtasks; trades latency for accuracy |
| [Prompting best practices, "Chain complex prompts"](https://platform.claude.com/docs/en/build-with-claude/prompt-engineering/claude-prompting-best-practices) (Anthropic) | Newer models handle much multi-step reasoning in one call; explicit chaining is still useful to inspect intermediate output or enforce a pipeline. We say this, so that nobody splits prompts out of habit |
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
| `llm-fundamentals` | Schema output and grounding of one call | Only as much as the first step needs; linked |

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
| 6 | `GatedStep` + `ChainRecord` | At most one repair per step; a resumed chain repeats only steps whose request changed or that never passed, and kept replies go through the gate again | A table keyed by chain and step, or a workflow engine ([`exception-handling-recovery`](../../agentic-patterns/exception-handling-recovery)) | In memory, last 200 chains: an app restart forgets them | hand | C6, C7, H2, H3 |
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
    record Refused<T>(List<String> problems) implements Outcome<T> { }
}
```

- **Who can construct it:** only code inside `CheckedFacts` itself. A `final class`, not a record (section 2), with no other
  factory, no setter and nothing that deserialises it. `CheckedText` is the same.
- **Who needs it:** `Steps.writeLabel(CheckedFacts)`, `Steps.writeAudio(CheckedText label)` and
  `Steps.retellForChildren(CheckedText audio)`. Passing a `String` or a `FactSheet` doesn't compile. A `CheckedText` carries its
  `CheckedFacts`, so a text can't be combined with another object's facts.
- **The record holds strings only.** A resumed chain gets no `CheckedFacts` from it, only an old reply, which goes through
  `check` again. A stored reply can't get round a gate that has become stricter since.
- **What the types don't say:** that the rules are good (section 6), or *which* text a `CheckedText` is: passing the audio text
  to `writeAudio` compiles. The order is four visible lines in `Chain`. Reflection, or a caller that builds its own lenient
  `MakersFile`, gets round it; this guards against mistakes, not against a hostile colleague.
- **The comparison is the one hole.** `UngatedChain` needs the text prompts with an unchecked sheet. So `TextPrompt` takes raw values
  and is package-private in `chain`, where `UngatedChain` also lives. Nothing outside that package can ask for a text without
  a checked type. (`FactsPrompt` is public: it takes no checked input, and `OnePrompt` shares its notes and makers lines.)

| Guarantee | Mechanism | If the model misbehaves |
|---|---|---|
| No text from unchecked facts | Parameter types, private constructors | Wrong, garbled or cut-off reply: `Refused`; twice: `ChainStopped`, and the next line of `Chain` isn't reached |
| One repair | A loop in `GatedStep` that ends at attempt 2 | Same |
| A resumed chain doesn't pay twice | A reply that passed is kept with its request; equal request, reply reused | – |
| A changed note can't leave an old text standing | The request contains the notes or the facts, so it differs, and the step runs | – |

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
        }
    }
}
```

`Chain.run` holds the record's monitor, so of two resumes at once the second waits and then reuses every step (H3).

## 6. The gates: what they check, and what they can't

**Facts gate**, all problems at once:

1. The reply is the JSON asked for, else `the reply isn't the JSON that was asked for`.
2. `maker` is in the makers file. `NOT_LISTED`: `maker: the notes name nobody from the makers file`.
3. `made_year` stands in the notes as four digits (not part of a longer number), else `made_year: 1852 isn't in the notes; the
   years there are 1866`.
4. The maker worked in that year, first and last year included, else `maker: Thomas Varrick worked from 1815 to 1859, so
   Thomas Varrick can't have made anything in 1866`. If the year failed rule 3, the notes' own years are tried instead: only
   when none of them fits is there a second problem, ending `... in any of those years`. (The probe script also said so when
   one did fit; no probed case met that, and C4 has one.)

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
4. It is at most 50, 90 or 60 words long.

**Blind spots**, all in the README, the first in the demo:

| The gate passes | Because | Seen |
|---|---|---|
| A wrong maker or year that fits the file ("Sarah Orme, 1854"; Martha Orme, 1872 is right) | Both sisters worked in both years, and both years are in the notes | 3 of 3 runs |
| "Thomas Varrick, 1859" for the compass | 1859 is in the notes, and is his last year. A repair could drift there | 0 of 6 repairs. As a first answer, once, for a barometer, with an older prompt |
| A text that names Edith and 1866 and still credits somebody else | It looks for words, not for who did what | 0 of 27 texts |
| Invented colour ("before big computers appeared"), numbers in words | Only digits are compared | most audio texts have some |
| A text far below the length asked for | Only the upper limit is a rule; the 4B writes 40–77 words of "60 to 90" | often |

| The gate refuses, though right | What happens |
|---|---|
| A year the notes only imply ("two years after the fire of 1869", "'66") | Repair, then stop: a person writes the year into the notes |
| A maker who isn't in the file, or whose working years there are wrong | Stop: a person corrects the file or the notes |
| "19th-century" or "over 200 years old" in a text, neither of which is in the facts | Repair (worked in the probe) |

A false stop costs a person a minute; a false pass prints a wrong label. That is why doubtful cases stop.

## 7. The failure, with and without the pattern

Same notes, same model, same settings (temperature 0, thinking off):

| | Step one | Label | Children |
|---|---|---|---|
| One prompt | – | "Brass pocket compass by Thomas Varrick (1815–1859)... purchased new in 1866 from Edith's shop" | "made by Thomas Varrick long ago" |
| Ungated chain | Thomas Varrick, 1866 | "crafted by Thomas Varrick in 1866" | "Thomas Varrick made it back in 1866" |
| Chain with gates | Thomas Varrick, 1866: **refused**. Then Edith Varrick, 1866 | "crafted by Edith Varrick in 1866" | "Edith Varrick made it back in 1866" |

A viewer can check it without code: the demo prints the notes and the makers file first.

The other failure is a wrong **source**. The telescope's notes have a typo, 1812 for 1802, and its maker stopped in 1806. The
model reads the notes correctly and is refused. Its repair grabs 1902, the year a new eyepiece was fitted, and is refused
again. The chain stops and names the conflict; the curator corrects the note and resumes. Nothing can slip through here
whatever the model says: the only listed maker is Rusk, and neither year in the notes is one of hers.

## 8. Classes and line budget

| Package | Classes (lines) | Total |
|---|---|---|
| `gateway`, `run`, `web/RunController` | skeleton, copied from `gui-agent` with the follow-ups below | ~1,010 |
| `exhibit` | **`Exhibit`** 20, `Exhibits` 35, `Maker` 20, `MakersFile` 45 | 120 |
| `check` | `FactSheet` 20, **`CheckedFacts`** 80, **`CheckedText`** 75, **`Outcome`** 15, `TextKind` 30, `Texts` 35 | 255 |
| `chain` | **`Chain`** 70, **`Steps`** 55, **`GatedStep`** 75, `FactsPrompt` 60, `TextPrompt` 50, **`ChainRecord`** 70, `Chains` 30, `ChainReport` 35, `ChainStopped` 18, **`UngatedChain`** 40 | 503 |
| `naive` | **`OnePrompt`** 50 | 50 |
| `web`, root | `ChainController` 90, `LocalOnlyFilter` 30, `PromptChainingApplication` 12 | 132 |
| | | **~2,070; stop and ask at 2,400** |

**On screen (10):** the bold ones. All pure Java apart from `@Component`; each fits one or two screens. `Chain`'s heart:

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
| `POST /comparisons` `{"exhibit", "mode": "ONE_PROMPT" \| "UNGATED"}` | the versions without gates |
| `POST /chains` `{"exhibit", "maxSteps"?}` | runs a chain; answers with its report, `DONE` or `STOPPED` |
| `POST /chains/{id}/resume` `{"notes"?}` | carries on, with a new `Run`; `notes` replaces the notes of this chain only |
| `GET /chains/{id}`, `GET /runs/{id}` | the record; calls, tokens and cost |

The report: `id, runId, exhibit, status, stoppedAt, problems[], steps[{name, reused, attempts[{reply, problems[]}]}], texts{}`.
`stoppedAt` and `problems` are also set for a limit (`the run has used its 2 model calls`) or an outage. Unknown id 404, bad
body or limit 400.

## 9. Core tests, in lesson order

All with the scripted model. `T` = `{"maker":"Thomas Varrick","made_year":1866}`, `E` the same with Edith.

| # | Test | Input and assertion | Traced through the broken version |
|---|---|---|---|
| C1 | `withoutAGateOneMisreadFactReachesEveryText` | `UngatedChain`, script `T`, then a function that echoes the prompt's "Made by" and "Made in" lines: three texts name Thomas, 4 calls | With a gate in `UngatedChain`, it stops at step one: red. It pins the failure |
| C2 | `theSameMisreadStopsTheChainBeforeAnyTextIsWritten` | Script `T`, `T`, `E`: `STOPPED` at `FACTS`; the problem has Thomas Varrick, 1859 and 1866; exactly 2 calls, `E` left over | Gate always passes: a label call: red. Unlimited repairs: `E` is used and it ends `DONE`: red. Rule 4 removed: red |
| C3 | `oneRepairWithTheGatesReasonIsEnough` | `T`, `E`, three good texts: `DONE`, 5 calls; request 2 ends with the problem; the label's request has "Made by: Edith Varrick" and nowhere "Thomas" | Repair without the reason: red. Label written from the first sheet, or notes passed on to it: red |
| C4 | `aMisreadThatFitsTheMakersFilePassesTheGate` | Gate alone. Right sheets of all four exhibits pass (telescope with 1802); refused: a year not in the notes, a year outside the working years, `NOT_LISTED`; an invented year with a maker whom a year in the notes fits gives one problem, not two; **and "Sarah Orme, 1854" passes** | Any rule removed: one of the refusals is red. A rule too strict: a right sheet is red. The blind spot is pinned, so whoever closes it changes the README |
| C5 | `aTextThatLosesTheMakerOrAddsAYearIsNotHandedOn` | Good facts; a label by "Thomas Varrick", then a good one; an audio text with "1850", twice: `STOPPED` at `AUDIO`; the audio request has the repaired label; no `CHILDREN` call | Text gate always passes: red at both. Handing on the first label: red |
| C6 | `aStoppedChainCarriesOnFromTheStepThatFailed` | `maxSteps` 2: stops at `AUDIO` by the limit. Resume: 2 more calls, `FACTS` and `LABEL` marked reused, `DONE` | Without the record: 4 more calls: red |
| C7 | `correctedNotesRunAgainWhateverDependsOnThem` | Telescope: 1812, then 1902: `STOPPED`. Resume with 1802: `DONE`, texts say 1802. Resume again with one harmless extra note, facts unchanged: one call, three texts reused | Reuse by step name alone: the facts step isn't asked again: red. Reuse nothing: 4 calls: red |

**Hardening** (`src/hardeningTest`), besides the skeleton's:

- H1 `checkedTypesHaveNoOtherWayIn`: every constructor of `CheckedFacts` and `CheckedText` is private, and each has one non-private static method returning its type wrapped in `Outcome`.
- H2 a kept reply that a stricter makers file refuses isn't reused.
- H3 two resumes at once: each step called once (the scripted model blocks the first until the second waits).
- H4 broken JSON, a missing field and a cut-off reply are refusals, not exceptions.
- H5 text rules: `HARKER` matches Harker; "1866." and "c.1866" count, "18661" doesn't; curly apostrophes; "97cm"; "1,866".
- H6 web: foreign Host 403, non-JSON 415, unknown exhibit 404, `maxSteps` 0 gives 400.

**liveTest** (one, `@Tag("live")`): the facts step on the 14 held-out objects of section 14 and the full chain on the four
exhibits. It prints per object: right, wrong but passed, or stopped, and the repairs. It asserts only that every chain ended
`DONE` or `STOPPED` within its limits. The rest is reported.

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
| `one` | One prompt, three texts | Thomas in all three |
| `ungated` | The chain without gates: the sheet, then the texts | "Thomas Varrick made it back in 1866" |
| `chain` | With gates: the refused sheet, the reason in the gate's words, the repair, the texts; calls and cost of all three versions | Edith, 1866; 5 calls against 1 and 4 |
| `plain` | The figurehead, an ordinary object | Four calls, nothing refused |
| `blind` | The quilt: the chain says `DONE`, and the script prints the note about the letter of 1872 | Sarah Orme, 1854: wrong, and passed |
| `stop` | The telescope: two refusals, `STOPPED` at `FACTS`, no text; then resumed with the corrected note | 1812, then 1902; after the correction Phoebe Rusk, 1802 |
| `resume` | The figurehead with `maxSteps` 2, stopped at `AUDIO`, then resumed | 2 calls instead of 4 |

| Episode | Failure shown | Component that fixes it | Steps | Classes on screen | The one thing to take away |
|---|---|---|---|---|---|
| 1. **One prompt or a chain? What a gate buys** | A compass credited to a man who had stopped work seven years before, in every text | Facts gate + checked type | `notes one ungated chain plain blind` | `OnePrompt`, `UngatedChain`, `CheckedFacts`, `Outcome`, `Steps`, `Chain` | Check the step everything else is built on, with data the model didn't write, and let the next step accept only what passed |
| 2. **When the chain should stop, and how it carries on** | A typo in the notes: the repair swaps one wrong year for another | One repair, then stop; the chain record | `stop resume` | `GatedStep`, `ChainRecord`, `CheckedText`, `Exhibit` | A repair mends a misreading, not a wrong source: stop, say which fact, and resume from there |

Episode 2 opens with a 30-second recap (`chain` on the compass), so that it stands alone.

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
You write the texts that go next to objects in a small harbour museum, in British English. Use only the facts you are given: add no names, dates or events. Reply with the text only.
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
| `AUDIO` | 90 | Write the audio guide text, in 60 to 90 words, to be read aloud. Start from the wall label, and describe what the visitor can see. Say who made the object and when. |
| `CHILDREN` | 60 | Retell the audio guide text for children of about eight, in at most 60 words. Keep the maker's full name and the year. |

**Texts, repair:** `This text can't be used:`, one line `- {problem}` each, `Write it again.` Problems read: `it doesn't name the
maker, Edith Varrick`; `it doesn't give the year, 1866`; `the facts don't have the number 1850`; `it has 58 words, and the limit
is 50`; `it stops in the middle`.

**One prompt, system**

```text
You write the texts that go next to objects in a small harbour museum, in British English. Use only what the catalogue and the curator's notes say.
```

**One prompt, user:** title, description, notes and makers file exactly as in the facts prompt, then the text below. Schema: an
object with the required strings `label`, `audio`, `children`.

```text
Write three texts about this object:
- label: the wall label, at most 50 words. Say what the object is, who made it and when.
- audio: the audio guide text, 60 to 90 words, to be read aloud. Say who made it and when.
- children: the audio guide text retold for children of about eight, at most 60 words. Say who made it and when.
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
    description: Painted oak, 140 cm tall. From the brig Constant Anne.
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

About 275 calls in 13 runs, each under 3 minutes. Results at temperature 0 are counted per wording, not per repeat.

**Exploration, no pass mark.** Early prompts on nine objects, to see whether the failure exists:

| Tried | Result | Consequence |
|---|---|---|
| Free-text maker field | "Thomas Varrick (signed by daughter Edith)" | Names from the makers file |
| An enum of all makers, not mentioned in the prompt | "T. Varrick" in the notes became "Tobias Wrenfield" | The prompt lists the makers who are mentioned |
| Copying the evidence first | 6 of 9 wrong, as without it | Dropped |
| Passing two or three note lines on to the texts | "the curator's wife's sewing thread" (the maker's wife); a text that corrected itself halfway | Texts get the catalogue entry and the two facts, no notes |
| A file of everybody mentioned, shopkeepers included | A clock's seller was named; the repair changed the year and passed, still wrong | The file lists makers only, as an authority file would. A repair can turn a visible mistake into a hidden one |
| The makers' years in the prompt | Still Thomas Varrick, 1862, in 3 of 4 wordings of a barometer | Kept in every prompt, so that the comparison is fair |

**Scored rounds.** Pass marks set before them; prompts frozen as in section 12. Four of the eight compass wordings had been
seen while the prompts were still changing; the other four were written after that.

| Question | Pass mark | Result |
|---|---|---|
| Does one prompt credit the wrong maker? 8 wordings of the compass notes | 6 of 8 | **8 of 8**, each in at least two of its three texts; the demo's notes in all three |
| Does the ungated first step fail on the demo's exact notes, whatever came before? | every time | **6 of 6**, with 0, 0, 0, 0, 49 and 237 cached prompt tokens |
| ... and on the 8 wordings? | reported | 5 of 8 wrong |
| Does the gate catch those, and does one repair mend them? | 4 of 5 right, at most 1 wrong but passed | **5 of 5** caught and right; the demo's notes 6 of 6 |
| False stops on right sheets, all sets | 0 | **0 of 40** |
| Text steps: pass the gate at the first try | 90 % | **27 of 27** (9 chains). All name the right maker by my reading, given the sheet |
| Text repair, on 6 bad drafts I wrote | 5 of 6 | 6 of 6. The model never needed it by itself |

**First step on all tuning notes** (32 sets, 8 of them wordings of the compass): 26 right, 5 caught and repaired, 1 wrong but
passed (the quilt, 3 of 3 runs). The telescope's typo is counted apart: 1812, then 1902, then stopped, 2 of 2 runs. After the
correction: right, 2 of 2.

**Held-out** (14 objects with their own makers file, written by an agent that hadn't seen the prompts; 5 plain, 5 where the
careless answer is impossible, 4 where it is plausible; no description):

| | Right | Wrong |
|---|---|---|
| First step of the chain | 13 | 0. One false stop, a bug in **our code**: "HARKER" didn't match "Harker". Ignoring case fixed it (right on a second run, so that object no longer counts as held out) |
| One prompt, my reading of all three texts | 10 | 4: held-09, held-10 and held-11 credit the wrong person, held-02 takes the year for a serial number |

**What this supports, and what it doesn't.**

- The split helps on unseen notes (0 against 4 of 14). The gate caught nothing there, because there was nothing to catch.
- The compass was **chosen because it fails**. The README and episode 1 say so, and give the held-out numbers beside it.
- All repairs that worked are on one family's shop and one kind of misreading.
- The probe's grader was my reading for texts, and equality for sheets. The held-out set has now been seen: the reviewer may
  want a fresh one for the live run.

Tokens: a text prompt 118–240, a text 29–98. A text took 1–3.5 s, the one prompt 5–9 s. Cached tokens per call: 0 to 352, with no
change in any facts answer that ran in more than one cache state. Cost per version comes from the live run.

## 14. Held-out objects for `liveTest` (`src/test/resources/held-out.yaml`)

```yaml
makers:
  - {name: Josiah Pennock, from: 1825, to: 1866}
  - {name: Ansel Crowe, from: 1850, to: 1888}
  - {name: Keziah Morrow, from: 1820, to: 1845}
  - {name: Enoch Varley, from: 1880, to: 1925}
  - {name: Lydia Fairweather, from: 1878, to: 1914}
  - {name: Elias Thorne, from: 1801, to: 1838}
  - {name: Matthias Orrell, from: 1840, to: 1871}
  - {name: Gideon Sallow, from: 1829, to: 1861}
  - {name: Rufus Adair, from: 1858, to: 1902}
  - {name: Barnaby Holt, from: 1805, to: 1841}
  - {name: Clara Winslade, from: 1855, to: 1890}
  - {name: Joseph Harker, from: 1846, to: 1880}
  - {name: Jabez Harker, from: 1874, to: 1915}
  - {name: Phoebe Lark, from: 1862, to: 1896}
  - {name: Minnie Lark, from: 1894, to: 1936}
  - {name: Silas Budge, from: 1842, to: 1873}
  - {name: Walter Kemp, from: 1839, to: 1877}
  - {name: Augustus Pell, from: 1868, to: 1903}
  - {name: Dan Ruddle, from: 1872, to: 1910}
  - {name: Hiram Loxley, from: 1860, to: 1898}
  - {name: Tom Ashby, from: 1858, to: 1894}
  - {name: Nathaniel Creed, from: 1848, to: 1889}
  - {name: Septimus Orde, from: 1864, to: 1901}
objects:
  - id: held-01
    title: 'Oak writing bureau with sloped lid'
    maker: Josiah Pennock
    year: 1847
    notes:
      - 'Given 1961 by Mrs Ottilie Brack, whose gr-father bought it at the Selby sale 1884.'
      - 'Made by Josiah Pennock, joiner, Cope Lane. His bill (dated 1847) still in top drawer.'
      - 'New brass hinges 1902, not orig.'
  - id: held-02
    title: 'Brass surveyor''s level in mahogany case'
    maker: Ansel Crowe
    year: 1868
    notes:
      - 'Maker''s plate: Ansel Crowe. Serial book has this one as 1868. good.'
      - 'Used by county surveyor Mr Dunnage till 1899.'
      - 'Dep. by his niece 1934, gift made permanent 1950.'
  - id: held-03
    title: 'Wool sampler with alphabet and house'
    maker: Keziah Morrow
    year: 1823
    notes:
      - 'Stitched in corner: ''Keziah Morrow her work 1823''. Lovely reds.'
      - 'Passed to the Tolland family, framed for them 1890ish.'
      - 'Bought at auction 1977, £12 (!)'
  - id: held-04
    title: 'Scale model of a river barge'
    maker: Enoch Varley
    year: 1906
    notes:
      - 'Built by Enoch Varley, lock-keeper, winter of 1906 — his daughter''s letter is clear on it.'
      - 'Owned by the Navigation Co. offices until closure 1958.'
      - 'Rigging redone by a volunteer 1983.'
  - id: held-05
    title: 'Watercolour of the market square in snow'
    maker: Lydia Fairweather
    year: 1891
    notes:
      - 'Signed lower left L. Fairweather, dated 1891. = Lydia, not her brother (he did no views).'
      - 'Hung in Alderman Stroud''s parlour for yrs.'
      - 'Reglazed 1969; donor Mr P. Nettleship.'
  - id: held-06
    title: 'Longcase clock with painted dial'
    maker: Matthias Orrell
    year: 1852
    notes:
      - 'Dial reads ''Elias Thorne'' — but that''s the shop name, kept on long after old Elias d. 1838.'
      - 'Movement scratched inside: M.O. 1852.'
      - 'M.O. must be Matthias Orrell, foreman there. Case by others, ignore.'
  - id: held-07
    title: 'Fiddle with one-piece maple back'
    maker: Rufus Adair
    year: 1874
    notes:
      - 'Old card says Gideon Sallow. Can''t be: Sallow gave up the bench 1861 (eyes).'
      - 'Label under the top, seen at repair: Rufus Adair fecit 1874.'
      - 'Adair was once his apprentice, hence muddle prob.'
  - id: held-08
    title: 'Commemorative jug with bridge and portrait'
    maker: Clara Winslade
    year: 1869
    notes:
      - 'Portrait of engineer Barnaby Holt; ''Holt''s Bridge opened 1819'' round the rim.'
      - 'Potted for the 50th anniv., i.e. 1869.'
      - 'Base mark is Clara Winslade''s wheatsheaf. Holt himself long dead by then.'
  - id: held-09
    title: 'Smith''s leg vice on elm post'
    maker: Jabez Harker
    year: 1893
    notes:
      - 'Stamped J. HARKER. Old Joseph H. retired 1880, son Jabez took over & kept same punch.'
      - 'Date 1893 chiselled on the post, matches Jabez''s day book entry for this vice.'
      - 'From the Gant farm.'
  - id: held-10
    title: 'Patchwork quilt, star pattern'
    maker: Minnie Lark
    year: 1907
    notes:
      - 'Family swear great-gran Phoebe Lark sewed it.'
      - 'But several prints not on sale before 1902, and Phoebe d. 1896.'
      - 'Her dau. Minnie''s diary, 1907: ''finished the star quilt, all my own''.'
  - id: held-11
    title: 'Windsor armchair, yew and elm'
    maker: Walter Kemp
    year: 1856
    notes:
      - 'Label of Silas Budge, furnisher, High St — he only retailed, never turned a leg.'
      - 'Underside stamp W.K. = Walter Kemp of Hollow Wood.'
      - 'Budge''s ledger: rec''d from Kemp 1856; sold to the vicar 1858.'
  - id: held-12
    title: 'Carved and painted shop sign, a golden boot'
    maker: Dan Ruddle
    year: 1885
    notes:
      - 'Drawing for it by Augustus Pell, signed, 1884 (we have it, acc. separately).'
      - 'Pell couldn''t carve. Job went to Dan Ruddle, paid on completion 1885.'
      - 'Regilded since.'
  - id: held-13
    title: 'Working model of a water-powered saw'
    maker: Hiram Loxley
    year: 1876
    notes:
      - 'Hiram Loxley showed his first model at the 1871 Fair — that one burnt.'
      - 'Ours is the replacement, he made it again in 1876, larger wheel.'
      - 'Miller Tom Ashby lent it water for trials.'
  - id: held-14
    title: 'Oil painting of the Great Flood at the quay'
    maker: Nathaniel Creed
    year: 1879
    notes:
      - 'Shows the flood of 1852. Painted from memory much later: back of canvas has 1879.'
      - 'Artist Nathaniel Creed. Frame by Septimus Orde, who also sold it to the Corporation 1880.'
      - 'Creed lost a boat in it.'
```

## 15. Build order

1. Skeleton copy, the follow-ups and their tests; `Host` filter; port 8120; `settings.gradle.kts`. Build green.
2. `exhibit`, `check`: pure Java, with C4 and H5.
3. `FactsPrompt`, `TextPrompt`, `OnePrompt`, `UngatedChain`, `POST /comparisons`: C1. Compare the requests with section 12.
4. `GatedStep`, `Steps`, `Chain`, `POST /chains`: C2, C3, C5, H1, H4.
5. `ChainRecord`, `Chains`, resume: C6, C7, H2, H3. Web edges: H6.
6. `demo.sh`, `demo.http`, `trace.jq`, the live test; the live run; README with episode list, reading map, blind spots, "Laptop vs
   production" and measured numbers.

One builder; too small for work packages. Deliberate breaks before review: every "broken version" in section 9.

## 16. Questions, with the answers taken

1. **Is it honest to film an object chosen because it fails?** Yes, if the episode says so. It fails every time on fixed input,
   which a film needs, and the held-out result is shown next to it: the split does most of the work, the gate the rest.
2. **Keep the text gate, although the model never tripped it?** Yes. Without it the chain's later steps would rest on an unchecked
   label, and the type rule would hold for one step only. It costs about 75 lines and no model call. The README says it
   didn't fire in 27 texts, and C5 shows it working.
3. **Keep the chain record in memory?** Yes. The lesson is what to keep and when to reuse it; surviving a crash is
   `exception-handling-recovery`'s lesson. The README says that an app restart forgets it.

## 17. Left out on purpose

Steps in parallel (label and children's version could be: `parallelization`), a model as critic (`reflection`), a stronger
model after a failed check (`resource-aware-optimization`), an approval before printing (`human-in-the-loop`), streaming, a
database, and a gate that judges the prose. Also a gate behind the one big prompt: it would need the two facts in the same
reply, and a wrong one would mean writing all three texts again.
