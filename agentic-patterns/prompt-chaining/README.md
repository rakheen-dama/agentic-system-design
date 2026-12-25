# Prompt chaining: check the answer before the next prompt copies it

A museum (invented) has 3,000 objects whose catalogue entry lacks two fields: who made the object, and when. The answer is
somewhere in the curator's working notes. For each object the museum wants a wall label, an audio-guide text and a version for
children.

A brass compass is signed "Thomas Varrick". The notes add that it was bought new in 1866, that the card needs correcting, and
that the shop was his daughter Edith's from 1859. **Ask a small model for everything in one prompt, and all three texts say that
Thomas made it in 1866**, seven years after he stopped working. Split the job into four calls, and they still do.

**Prompt chaining** splits a task into fixed steps, one model call each, with a check in code between them. Here the check after
the first step holds the answer against the museum's makers file, which says who worked in which years. It sends a wrong answer back
once, with the reason, and only a checked answer reaches the step that writes the first text.

> **Check the answer that everything else copies, against data the model didn't write.**

## What to expect from it

Less than the compass suggests. When the code was finished, we ran it once on 18 new objects, written by an agent that hadn't seen
the prompts or the code:

- **13 objects whose maker is in the file:** one prompt and the chain's first step were both right on all 13. The check had
  nothing to refuse, so the chain bought nothing.
- **5 objects that nobody in the file made:** both named the wrong person in 4 of 5, the one who had sold the object, paid
  for it or mended it. **The check let all 4 of the chain's wrong answers through.**

Splitting the task didn't make the answer better. It gives code a chance to refuse the answer before anything is built on it, and
that code is only as good as its data.

**Use a chain when** the steps are always the same, later steps copy an earlier answer, and code can check that answer against data
that neither the model nor its input wrote. It pays more as more steps, or more expensive ones, follow.

**Don't when**

- you have no such data: the split alone bought us nothing;
- the output is short enough to throw away and ask for again: one prompt with the check behind it may do (we didn't try that);
- the steps depend on the input: that is [`planning`](../planning).

## Two episodes

| Episode | The failure you see | What fixes it | Demo steps | Classes on screen | Take away |
|---|---|---|---|---|---|
| 1. **One prompt or a chain?** | A compass credited to a man who had stopped work, in every text | The facts gate; and then an object that gets past it | `notes one ungated chain sold` | `OnePrompt`, `FactsPrompt`, `CheckedFacts`, `Steps`, `Chain` | Check the answer that everything else copies, against data the model didn't write |
| 2. **When a chain should stop** | A slip in the notes becomes three confident texts | One repair, then stop, and carry on after a person's correction | `typo correct` | `GatedStep`, `Outcome`, `Chain`, `Exhibit` | Send a refusal back once. If the answer still doesn't fit, stop and ask a person |

We chose the compass **because** the model misreads its notes, in every run so far. Other objects: of 26 new ones with a maker in the
file (the 13 above, and 13 in an earlier test), one prompt misread 1, which the check would have refused, and the first step none. Of
4 more in another test, the first step misread 1, and the repair made it worse (the sextant, below). Too few for a rate.

## Run it

You need macOS or Linux, a JDK (17 or newer; Gradle fetches Java 25 itself), `jq` and [Ollama](https://ollama.com). On a Mac:

```bash
brew install ollama jq
```

Start Ollama, and leave it running in a terminal of its own:

```bash
ollama serve
```

In another terminal, fetch the model (once, 3 to 4 GB):

```bash
ollama pull qwen3.5:4b
```

Then, from the root of the repository:

```bash
agentic-patterns/prompt-chaining/demo.sh                                  # everything, about a minute
agentic-patterns/prompt-chaining/demo.sh up notes one ungated chain sold  # episode 1
agentic-patterns/prompt-chaining/demo.sh up typo correct                  # episode 2
agentic-patterns/prompt-chaining/demo.sh down                             # stop the app
```

| Step | Shows |
|---|---|
| `up` | Builds the app and starts it on 127.0.0.1:8120 |
| `notes` | The compass: the notes, and the makers they mention. No model |
| `one` | One prompt: maker, year, three texts, and the right answer beside them |
| `ungated` | The same from a chain without checks |
| `chain` | With checks: refused, repaired, three texts; tokens and cost of all three versions |
| `sold` | A barograph that Edith only sold: `DONE`, and wrong |
| `typo` | A telescope with a wrong year in its notes, first without checks, then with them: refused twice, stopped |
| `correct` | The same chain, after the curator has corrected the note |
| `resume` | Extra: a run that may make two calls only, and the next one, which carries on without paying twice |
| `sisters` | Extra: a quilt, and a second kind of wrong answer that passes |

[`demo.http`](demo.http) has the same requests one by one. The app answers on loopback only, and takes JSON only.

## How it works

```mermaid
flowchart TD
  N[Curator's notes] --> F
  M[(Makers file<br/>who worked when)] --> F & GF
  F[Read the facts<br/>model: maker, year] --> GF{Facts gate<br/>code}
  GF -->|refused: once more, with the reason| F
  GF -->|CheckedFacts| L[Write the label<br/>model]
  L --> GL{Text gate} -->|CheckedText| A[Write the audio text]
  A --> GA{Text gate} -->|CheckedText| C[Retell for children]
  C --> GC{Text gate} --> T[Three texts]
  GF -->|"nobody from the file"| S
  GF & GL & GA & GC -->|refused twice| S[Stopped: which step, and why]
  S -.->|resume, with corrected notes| F
```

The **facts gate** wants the JSON it asked for, a maker from the file whose surname is in the notes, a year that is in the notes, and
a maker who was working in that year. The last rule catches the compass. Comparing the answer with the notes alone wouldn't:
"Thomas Varrick" and "1866" are both in there.

The **text gate** wants the maker's full name, the year, no other number in digits, and no more words than allowed. The model never
tripped it in our chains; only a test shows it at work.

**The museum's rule for the year** is the year in which the maker's shop first sold the object. So "bought new, 1866" and "in her
ledger in 1802, sold to a pilot" count as the year of making. The barograph's 1880 doesn't: Edith's shop sold it, and hadn't made it.

### Guarantees

| Guarantee | What makes it hold | Test |
|---|---|---|
| No text is written from unchecked facts | The text steps take `CheckedFacts` or `CheckedText`. Their constructors are private, and the gate is the only caller, so handing on the model's words doesn't compile | `theSameMisreadStopsTheChainBeforeAnyTextIsWritten`, `checkedTypesHaveNoOtherWayIn` |
| At most one repair per step | A loop that ends at the second attempt. The report marks a repaired step | `oneRepairWithTheGatesReasonIsEnough` |
| "I don't know" is never turned into a name | `NoAnswer` is a case of its own, and stops the chain at once. When we sent it back as a mistake, the model named somebody in 6 of 6 tries, and all passed | `theSameMisreadStopsTheChainBeforeAnyTextIsWritten` |
| A resumed chain pays only for what changed | A reply that passed is kept with its request, and used again only for an equal request. Changed notes or facts make another request. A kept reply goes through the gate again | `aStoppedChainCarriesOnFromTheStepThatFailed`, `aKeptReplyGoesThroughTheGateAgain` |
| A report never shows texts from older notes | Its texts come from the latest pass, and only if all four steps passed | `correctedNotesRunAgainWhateverDependsOnThem` |
| No more model calls than the run allows | Each call is reserved before it is sent. The budget is checked the same way, by estimate, so the last call can go a little over | `aCallIsSentOnlyWhenItsWorstCaseFitsTheRun` |

## What the gates can't see

| They pass | Because | Seen |
|---|---|---|
| **Somebody from the file who sold, paid for or mended it** | They were working then, and their name is in the notes. The gate doesn't read what the notes say about them | **4 of 5** in the live run. All these notes name such a person on purpose, so it isn't a rate for a real backlog. Demo step `sold` |
| The wrong one of two makers who both fit | Both were working in both years | The quilt, every time. Demo step `sisters` |
| **A wrong answer that a repair made plausible** | The reason rules one name out, and the model takes another | A sextant with three makers in its notes: John Calder was refused, William Calder passed, Agnes was right |
| Claims that the facts don't make: "observe how the metal gleams" | The text gate reads names, digits and length, not prose | About half of 18 texts, most of them harmless |

| They refuse, though it's right | What happens |
|---|---|
| A year that the notes only imply ("two years after the fire of 1869") | One repair, then stop: a person writes the year into the notes |
| A maker who isn't in the file, or has wrong years there | Stop: a person corrects the file |

A false stop costs somebody a look at the notes; a false pass prints a wrong label. **So a person reads the facts before anything is
printed, the repaired ones first.** This module ends before that approval; [`human-in-the-loop`](../human-in-the-loop) has one.

## Questions

- **What does the museum save, then?** The curator would have to write 9,000 texts. Here they read two fields per object
  against the notes, and correct the ones that stopped.
- **Why a model, if there is a makers file?** The file knows people, not objects. Who made this one is only in the notes.
- **Why not give the model the working years?** It has them, in every prompt here, and still writes "Thomas Varrick, 1866".
- **Why not let the schema offer only pairs that fit?** Then the model couldn't show that it had misread. A mistake that we can see
  would become one that we can't.
- **Why only one repair?** On the compass one reason was enough, every time. With three makers in the notes, a repair also produced a
  plausible wrong answer. So: one try, marked as repaired, and never a second.
- **Is the check worth it?** On the 18 new objects it changed no answer. It is about 180 lines of code (`CheckedFacts`, `GatedStep`,
  `Outcome`), costs no model call unless it refuses, and refused no right answer. What you get: a misreading that the file rules out is
  refused, and often mended, and a wrong year stops as a question instead of being printed three times.

## What we measured

2026-12-25, `qwen3.5:4b` on Ollama 0.40.22, temperature 0, thinking off, Apple M1 Pro with 32 GB. The local model costs nothing; the
dollars are what the tokens would cost at Claude Haiku 5.5's price.

**18 objects kept apart until the code was finished** ([`held-out.yaml`](src/test/resources/held-out.yaml)), run once, scored by code:

| Objects | One prompt, facts first | First step, no check | First step, checked |
|---|---|---|---|
| 13 whose maker is in the file | 13 right | 13 right | 13 right, none refused |
| **5 by nobody in the file** | 1 right, **4 wrong** | 1 right, **4 wrong** | 1 rightly stopped, **4 wrong and passed** |

The check would have refused 1 of the one prompt's 4 wrong answers. The first step took 18 calls and $0.000628; the one prompt, which
also writes the texts, 18 calls and $0.002559.

**The compass**, in `demo.sh`:

| Version | Maker and year | Calls | Tokens read (cached) | Written | Cost |
|---|---|---|---|---|---|
| One prompt | Thomas Varrick, 1866: wrong | 1 | 362 (358) | 229 | $0.000118 |
| Chain without checks | Thomas Varrick, 1866: wrong | 4 | 819 (803) | 167 | $0.000093 |
| Chain with checks | refused, then Edith Varrick, 1866: right | 5 | 1,152 (1,132) | 185 | $0.000106 |

Compare tokens, not dollars: most were cached from earlier runs, and a cached token costs a tenth. The whole
demo took 32 calls and $0.001062.

**Earlier tests**, same day and settings:

| Question | Result |
|---|---|
| One prompt on 8 wordings of the compass notes | 7 name Thomas |
| The chain's first step on the same 8 | 5 name Thomas. All 5 were refused, and one repair mended each |
| Another prompt that asks for the texts only, on 13 other objects | 3 wrong, against 1 with the facts first. Asking for the facts first helps, chain or not |

## Laptop vs production

| Concern | Here | Production |
|---|---|---|
| Chains | In memory, the last 200. **A restart forgets them** | A table, or a workflow engine ([`exception-handling-recovery`](../exception-handling-recovery)) |
| Makers file | YAML with 7 makers, read at start | The museum's own records, with editors and history |
| Approval | None | A person approves facts and texts before printing |
| Identity | None: anybody on this laptop can correct a chain's notes | Sign-in, and who corrected what |
| Model | A small local one | A stronger model may read these notes at once; not tested. The check stays the same |
| Budget | $0.02 and 8 calls per run, in memory | The same caps, and one ledger for all runs |

## Reading map

The lesson, in the order of a request. The first eight are on screen:

| Class | What to look for |
|---|---|
| [`Exhibit`](src/main/java/com/agenticsystemdesign/promptchaining/exhibit/Exhibit.java) | A catalogue entry, and notes that a person can correct |
| [`FactsPrompt`](src/main/java/com/agenticsystemdesign/promptchaining/chain/FactsPrompt.java) | The first prompt, and the schema with a way to say "nobody" |
| [`OnePrompt`](src/main/java/com/agenticsystemdesign/promptchaining/naive/OnePrompt.java) | The fair opponent: the same question first, then the texts, in one call |
| [`Chain`](src/main/java/com/agenticsystemdesign/promptchaining/chain/Chain.java) | `takeSteps`: the four lines that are the chain |
| [`Steps`](src/main/java/com/agenticsystemdesign/promptchaining/chain/Steps.java) | What each step takes: the parameter types are the rule |
| [`CheckedFacts`](src/main/java/com/agenticsystemdesign/promptchaining/check/CheckedFacts.java) | A private constructor with one caller: the gate |
| [`Outcome`](src/main/java/com/agenticsystemdesign/promptchaining/check/Outcome.java) | Passed, refused, or no answer |
| [`GatedStep`](src/main/java/com/agenticsystemdesign/promptchaining/chain/GatedStep.java) | The `switch`: go on, repair once, or stop |
| [`CheckedText`](src/main/java/com/agenticsystemdesign/promptchaining/check/CheckedText.java), [`UngatedChain`](src/main/java/com/agenticsystemdesign/promptchaining/chain/UngatedChain.java) | The same idea for texts; and the chain without it |

Behind `resume`: [`ChainRecord`](src/main/java/com/agenticsystemdesign/promptchaining/chain/ChainRecord.java) (replies that passed) and
[`Pass`](src/main/java/com/agenticsystemdesign/promptchaining/chain/Pass.java) (what one run over the chain has done). Plumbing:
`gateway/` and `run/` (model calls and their limits), `web/`, [`museum.yaml`](src/main/resources/museum.yaml).

## Tests

```bash
./gradlew :agentic-patterns:prompt-chaining:build                                              # no model, no containers
./gradlew :agentic-patterns:prompt-chaining:liveTest -i | grep -E 'LIVE|FAILED|BUILD'          # needs Ollama
```

[`PromptChainingTest`](src/test/java/com/agenticsystemdesign/promptchaining/PromptChainingTest.java) is the lesson, top to bottom:

1. `withoutAGateOneMisreadFactReachesEveryText`
2. `theSameMisreadStopsTheChainBeforeAnyTextIsWritten`
3. `oneRepairWithTheGatesReasonIsEnough`
4. `aMisreadThatFitsTheMakersFilePassesTheGate`
5. `aTextThatLosesTheMakerOrAddsAYearIsNotHandedOn`
6. `aStoppedChainCarriesOnFromTheStepThatFailed`
7. `correctedNotesRunAgainWhateverDependsOnThem`

`src/hardeningTest` has the edges: broken replies, two runs at once, an outage in the middle, who may call. The live test prints
its counts and fails only when there is nothing to count: no answer from Ollama, a limit, or a wrong key. Its 18 objects have been used:
after a change to a prompt or a rule, new ones are needed.

## Further reading

- Anthropic, [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents): prompt chaining, with checks
  between the steps.
- Anthropic, [Prompting best practices](https://platform.claude.com/docs/en/build-with-claude/prompt-engineering/claude-prompting-best-practices),
  "Chain complex prompts". About Claude, not a 4B model: it handles most multi-step reasoning in one call, and chaining is still useful to
  look at what lies between the steps.
- Alexis King, [Parse, don't validate](https://lexi-lambda.github.io/blog/2019/11/05/parse-don-t-validate/): the idea behind `CheckedFacts`.
- Zhang et al., [How Language Model Hallucinations Can Snowball](https://arxiv.org/abs/2305.13534) (we read the abstract): why later
  text tends to agree with an early mistake.
- In this repository: [`llm-fundamentals`](../../core-concepts/llm-fundamentals) (schemas, and why the order of fields matters),
  [`reflection`](../reflection) (one draft that goes round until it is good),
  [`resource-aware-optimization`](../resource-aware-optimization) (a failed check that buys a better model).
- The pattern's name is also in *Agentic Design Patterns* by Antonio Gulli (Springer). One repair and then stop is our own choice.
