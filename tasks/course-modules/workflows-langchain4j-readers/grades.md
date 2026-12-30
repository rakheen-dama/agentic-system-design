# Grades for the readers of section 11

L = LangChain4j, H = hand-written. Graded against `key.md` on 2026-12-30.
Rule used: each answer is judged alone, by meaning. A required point that the reader gives only under another
question of the same folder is missing here: WRONG, marked "elsewhere". So both counts can be read off.

| | graded alone | if points given elsewhere in the same folder's answers count |
|---|---|---|
| L | 43 of 48 | 48 of 48 |
| H | 40 of 48 | 47 of 48 |

## route

| Reader | Version | Folder | Q1 | Q2 | Q3 | Q4 |
|---|---|---|---|---|---|---|
| 1 | L | Y | RIGHT | WRONG: unreadable router list missing (elsewhere: Q3) | RIGHT | RIGHT |
| 2 | L | X | RIGHT | WRONG: unreadable router list missing (elsewhere: Q3) | RIGHT | RIGHT |
| 3 | L | Y | RIGHT | WRONG: unreadable list, and that a question follows, missing (elsewhere: Q3, Q1) | RIGHT | RIGHT |
| 4 | L | X | RIGHT | WRONG: unreadable router list missing (elsewhere: Q3) | RIGHT | RIGHT |
| 1 | H | X | RIGHT | WRONG: only "a `Clarify`"; "not exactly one route" missing (elsewhere: Q1) | RIGHT | RIGHT |
| 2 | H | Y | RIGHT | WRONG: only "a `Clarify`"; "not exactly one route" missing (elsewhere: Q1) | RIGHT | RIGHT |
| 3 | H | X | RIGHT | RIGHT | RIGHT | RIGHT |
| 4 | H | Y | RIGHT | WRONG: only "a `Clarify`"; "not exactly one route" missing (elsewhere: Q1) | RIGHT | RIGHT |

## chain

| Reader | Version | Folder | Q1 | Q2 | Q3 | Q4 |
|---|---|---|---|---|---|---|
| 1 | L | Y | RIGHT | RIGHT | RIGHT | RIGHT |
| 2 | L | Y | WRONG: the gate after label and audio missing (elsewhere: Q2) | RIGHT | RIGHT | RIGHT |
| 3 | L | X | RIGHT | RIGHT | RIGHT | RIGHT |
| 4 | L | X | RIGHT | RIGHT | RIGHT | RIGHT |
| 1 | H | X | RIGHT | RIGHT | RIGHT | RIGHT |
| 2 | H | X | RIGHT | RIGHT | RIGHT | RIGHT |
| 3 | H | Y | RIGHT | RIGHT | RIGHT | RIGHT |
| 4 | H | Y | RIGHT | RIGHT | RIGHT | RIGHT |

## parallel

| Reader | Version | Folder | Q1 | Q2 | Q3 | Q4 |
|---|---|---|---|---|---|---|
| 1 | L | Y | RIGHT | RIGHT | RIGHT | RIGHT |
| 2 | L | Y | RIGHT | RIGHT | RIGHT | RIGHT |
| 3 | L | X | RIGHT | RIGHT | RIGHT | RIGHT |
| 4 | L | X | RIGHT | RIGHT | RIGHT | RIGHT |
| 1 | H | X | WRONG: aggregator putting findings in the contract's order missing (nowhere) | RIGHT | WRONG: `TimedOut` missing (elsewhere: Q1, Q2) | RIGHT |
| 2 | H | X | RIGHT | RIGHT | WRONG: `TimedOut` missing (elsewhere: Q1, Q2) | RIGHT |
| 3 | H | Y | RIGHT | RIGHT | WRONG: `TimedOut` missing (elsewhere: Q1, Q2) | RIGHT |
| 4 | H | Y | RIGHT | RIGHT | WRONG: `TimedOut` missing (elsewhere: Q1, Q2) | RIGHT |

## Totals, graded alone

| | Q1 | Q2 | Q3 | Q4 | all |
|---|---|---|---|---|---|
| L route | 4/4 | 0/4 | 4/4 | 4/4 | 12/16 |
| L chain | 3/4 | 4/4 | 4/4 | 4/4 | 15/16 |
| L parallel | 4/4 | 4/4 | 4/4 | 4/4 | 16/16 |
| **L** | 11/12 | 8/12 | 12/12 | 12/12 | **43/48** |
| H route | 4/4 | 1/4 | 4/4 | 4/4 | 13/16 |
| H chain | 4/4 | 4/4 | 4/4 | 4/4 | 16/16 |
| H parallel | 3/4 | 4/4 | 0/4 | 4/4 | 11/16 |
| **H** | 11/12 | 9/12 | 8/12 | 12/12 | **40/48** |

## Doubtful places of the key

1. Parallel L, Q2 says "nothing here ends the whole review early". The code says otherwise for an unknown exception:
   `Failures.instead` returns `ErrorRecoveryResult::throwException`; the key's own Q3 says "a bug of ours ends the
   review". All four readers wrote it as in Q3, and that known failures end one section only. Graded with the key's two
   cells read together: RIGHT. By the letter of the Q2 cell alone, all four would be WRONG (L 39).
2. Route L, Q2 asks for the unreadable list, which the key asks for again in Q3; Route H, Q2 doesn't ask for it. All four
   readers gave it in Q3. In the code it is the case "none" (`FitsGate`: `orElse(NONE)`). Decides 4 answers of L (reader 3
   also leaves out the question).
3. Parallel H, Q3 asks for `TimedOut`, which the readers gave under Q1 and Q2 (Q2 asks for the deadlines). In Q3 all four
   speak of an exception, `Failed`, and of missing sections named with reasons. Decides 4 answers of H.
4. Chain L, Q4 names `outputGuardrailsConfig` and `maxRetries`. Neither is in the readers' files; the only trace is the
   comment on `Gate` ("The framework sends it back once: its default"). Graded by the meaning: a retry setting on the
   facts agent in `ChainGraph.build`. If the names were required, readers 1, 2 and 3 would be WRONG; 4 gave them from memory.
5. Chain L, Q1 says "the makers file". The code reads `exhibit.makers()`; the file is named only in a comment and a
   message. "The (exhibit's) makers" was accepted (readers 2, 3, 4).

## Close calls

- Parallel H, Q1, reader 1: says that the branch results come "in the planned order" (true, `FanOut`), but gives the
  combining step no order. Parallel L, Q1, readers 3 and 4 do ("by index", "by position"), so those are RIGHT.
- Parallel H, Q1, readers 1 and 3: "waits for a slot" was accepted for "at most `slots` at a time".
- Parallel L, Q3, reader 3: names the missing section in `notReviewed`, not in the summary. Accepted.
- Route H, Q2, readers 1 and 2: "stops on a `ModelException`" leaves out that a malformed tool call is only counted
  (`RouteHandler`, lines 63-69). Both say in Q3 that such a call goes back to the model. Not counted as false.

## Chosen version

| Reader | route | chain | parallel |
|---|---|---|---|
| 1 | H | H | L |
| 2 | H | H | L |
| 3 | H | H | L |
| 4 | H | H | L |
