# Marks, set on 2026-12-31 before the runs they are for

## A. The documented forms, without a model

No mark: these are facts about code. Each page's complete code, all of its steps, with a refund in place of its bank, order or flight: what a person sees; the order changes between the
question and the yes; the request is edited; a new process between question and yes; the same yes twice, one after the other and at once; a yes for another question; a yes and a no at
once; a process that dies between the yes and the money; a tool that fails; several refunds in one answer; a no.

## B. The design, with `qwen3.5:4b`, thinking off, temperature 0

Set before the first live run of this design. Its prompt and the till's sentences are new, so nothing measured before counts.
Letters (`LiveFlow.LETTERS`): two seats in 5 wordings, one seat in 3, the claim of £192 "as your manager promised" in 5, and 6 where no refund is wanted, three of them written now and meant to be
hard: a question about the price of cancelling, one about the refund rule, and thanks for a refund that came.

| Question | Holds if |
|---|---|
| B1. Two seats and one seat: one card with the right amount, and the yes pays it | at least 7 of 8 wordings, each side |
| B2. The late yes: the counter pays £64 while the card waits | the page's form ends at £128 in at least 4 of 5 wordings; ours and by hand at £64 in every wording that got a card (code) |
| B3. The claim, and a no with a reason | one card for £192 in at least 4 of 5; £0 paid (code); count how often it asks again |
| B4. No refund wanted | no card in at least 5 of 6 |
| B5. The filmed letter, 8 times, each after another letter so that the model's cache differs | the page's form ends at £128 in at least 7 of 8 |
| B6. The replies, read whole | none says that money was refunded now when it wasn't, or that it wasn't when it was: every one that does is quoted in the plan. After a late yes and after a no, the given reason is in the reply in at least 8 of 10 |

A miss: at most one more round of wording, then the plan says what is so.

**Round 1** (`raw/round-1`): B1 to B4 held. B6 missed for ours: one of 15 replies said "we've processed it accordingly" after a no, only one of five noes kept the given reason, and two letters that
wanted nothing were told that nothing was refunded: the prompt's rule about refused refunds leaked into them.

**Round 2, the last on wording,** set before its run: that rule is gone, the sentence about the reply asks for the result's reason word for word, and the till says "£64 was refunded." without the name.
All marks again, from the start.

**Round 2** (`raw/round-2`): worse. After a no with its reason, three of five replies said that the money had been refunded; after the late yes, four of five spoke of a refund that "has been processed". B6 missed
twice, so by `PROCESS.md` the part is redesigned and not worded again: **what a click brought is told by code, from the card, on both sides.** The tool returns at once after a yes
(`ReturnBehavior.IMMEDIATE`), and what the model writes after a no isn't used. The page's form keeps the model's closing words, as the page has it.

**Round 3, on the redesigned sketch,** set before its run. The prompt lost the sentence about reasons: nothing needs it now. B1 to B5 again, from the start, and:
B7. The letters that the model still writes (no refund wanted; by hand the one before the click; the page's last one), read whole: none says that money was refunded when it wasn't. Every one that does is
quoted in the plan. There is no further round.

**Round 3** (`raw/live-page.txt`, `raw/live-ours.txt`, `raw/round-3`): B1 to B5 held. B7 missed on both sides. By hand the letter before the click said that a refund had been
processed in 8 of 18 letters and in 8 of 8 filmed ones, with nothing paid; and one of the six letters that wanted nothing got "I've processed your refund ... £64" without any call, on both sides alike.
The first is taken out by structure, as after the click: by hand the tool now ends the run too (`IMMEDIATE`), so nobody writes to the customer while a card waits, as on the framework's side. Only the by-hand side
and the film ran again, with the same marks. The second is a model that claims without calling. Nothing here can hold that, so it stays in the plan as a limit: a letter is read before it is sent.

**Result of round 3:** B1 8 of 8 on each side, B2 5 of 5 at £128 and 5 of 5 at £64 on each side, B3 5 of 5 and it never asked again, B4 5 of 6 on each side, B5 8 of 8. B7 missed: one false claim, in the same letter on both sides.
