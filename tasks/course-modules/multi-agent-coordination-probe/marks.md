# Marks, written on 2026-12-30 before any prompt existed and before any model was asked

The world is `world.py`: Sedgeholt Mill hires out rooms for parties. A request in free text wants up to three parts: music, supper, games. Each has its own catalogue.

**Cases.** TUNE: written by the planner, the only ones that a prompt may be changed on. SCORE: 18, written by an agent that knows the business and the
catalogue and neither prompt nor design; keys are predicates that code checks; feasible or not is worked out by trying every plan. Each case is asked once per version, at temperature 0.
Of the 18: 11 can be done, 4 can't (budget or rooms), 3 want fewer than three parts.

**Versions.** `plain`: three agents side by side, one catalogue each, one shared sheet, the last write wins. `merge`: the same three answers, joined by code
that names the conflicts and stops. `retry`: the write is refused with the reasons, and the agent tries again. `turns`: the same agents one after the other, each reads the sheet.
`agree`: a model first divides rooms, hours and money; code checks that; then the agents. `single`: one agent, all catalogues, the same rules, refusals and tries.

**What every version is told:** the request, the rooms, the party's numbers, the rules, that it may say "can't be done" or "not wanted". The team's agents are also told that others plan
the other parts at the same time and that the budget is for all.

**Outcomes.** Right: every wanted part planned, every rule and wish kept; or, where nothing can be found, it says so. Wrong and nothing says so. Says that it can't, though it can. No usable reply.

1. **The failure** is real if `plain` breaks a rule between parts (one room at one time, one budget) in at least 6 of the 11 that can be done.
2. **The rival is `single`.** If it is right as often as the best team or more often, the first screen says so, and the module may not claim quality.
3. **`agree` earns its place** only if it is right in at least 2 more of 18 than `retry`, or level with fewer calls. Else no model divides anything.
4. **`turns`** is the second rival: if it is level with the best team that works side by side, the README says "take turns" before it says anything about versions.
5. **After a change** ("90 guests, not 60"; "no stairs"), an agent that is refused for its old version and asked again takes the new words in at least 5 of 6.
6. **More to read:** the same with 40 entries per catalogue. A team that wins only there is reported as winning only there.
7. **The swap:** the plain team's agents read all three catalogues, as `single` does. If the contradictions go away, our prompt made them.

Two rounds of tuning at most. What misses its mark is dropped or written down as a miss.

## Changed before SCORE was asked for the first time (2026-12-30, after three rounds on TUNE)

- **`agree` as planned is out:** a model that divides rooms, hours and money got 1 of 6 on TUNE (`raw/tune-5-model-divides.jsonl`), and none of its divisions was needed: code offers what is free.
  **`agree` is now:** one call reads the letter for what belongs to nobody alone: which parts are wanted, and which part has to be over before which other one starts. Code
  turns both into rules, checked at every write. Then side by side, as `retry`.
- **`retry`** stays as the version without that call. Mark 3 holds as it is: at least 2 more right of 18, or level with fewer calls.
- **`turns`** gets the same agreement and the same rules, since it is a rival. **`single`** writes the same two things down in its one reply, and code checks them there.
- **All versions** share one agent, which writes down needs before it chooses; code sends a choice back that breaks its own needs, and finds out by itself that nothing fits. `plain` has all of this too: what it lacks
  is only what happens between the parts.
- Seen while reading the keys of SCORE, before any run: a rule that held money back for every part, wanted or not, would have refused C17 without asking anybody. It now holds money back only for parts that are known to be wanted.

## Before the filmed request and the second messages were asked (2026-12-30)

- `film.json`, four wordings of one request with enough money, so that only the room can clash: filmed only if `plain` loses a part in all 4 and `agree` is right in all 4.
- `changes.json`, six second messages: three change a number, three are words only. `kept` is what stands on the sheet if nobody refuses the old answers, `again` what comes after the refusal. Mark 5: `again` right in at least 5 of 6.
- Two more second messages, N1 and N2, change nothing. After any second message code keeps a booking that still has everything that the new reading asks for: N1 and N2 must leave all three parts as they were.

## After the 18 (SCORE), before the third design was asked

- **Mark 3 is missed.** `agree` 12 of 18, `retry` 14. The first call read the letter worse than the agents did ("supper: not wanted", three times), and one mistake there is everybody's. No model decides anything for the others.
- `turns` and `single` were not asked on SCORE: the design changed first. All versions are asked again, in one go, on 20 new requests by another author (`fresh.json`), which the planner doesn't read before the prompts are frozen.
- **Third design (`final.py`):** each agent also writes down which other part its own has to follow or precede; code collects this from everybody before any booking counts. A choice that is sent back comes
  with the list of entries that have everything. The same for every version.
- **Marks for the 20:** 1 `plain` breaks a rule between parts in at least 12. 2 `board` is right in at least 14 and wrong without a sign in at most 3. 3 `single` and `turns` as before: who is level or better is named on the first screen.

## Fourth design (`final.py`), before the 20 were asked

- The third design is out: asked for the order inside their own form, two agents read the same sentence in opposite directions, and an agent that saw the sheet read the order from the sheet (`raw/tune-8-final.jsonl`).
- `board`: **one small call for the order between parts** (right in 23 of the 24 letters already seen), then as `retry`. It stays only if it is right in at least 2 more of the 20 than without that call. For letters in which it finds no order, the two
  send the same requests, so `retry` is asked only where it found one.
- **A new rival, `reader`:** one model reads the letter, never sees a catalogue, and code looks for a plan. 6 of 6 on TUNE with one call. If it is level with `board` or better, the first screen says so.
- **Reading more (`split.py`):** when code doesn't know which entry is vegan or loud, somebody has to read the catalogues. One call that reads all three, or three calls that read one each; both only list what fits, and code plans. 40 entries each.
  Dividing the reading earns a sentence if it is right in at least 3 more of 16.

## After the 20 in the fourth design, before the fifth was asked

- **Marks for the 20:** 1 met: `plain` breaks a rule between parts in 19 of 20. 2 `board` 14 right (met), 4 wrong without a sign (missed by one). 3 `reader` is right in 16, with one call: **the rival wins**, and the first screen says so.
- **The first call for the order is out.** On new wordings the 4B copied the right sentence each time and drew the wrong order from it in 3 of 6 ("no music until the meal is completely over": music before supper).
- **The filmed request missed its mark** in one wording of the first three: the agent was offered "MILL_FLOOR 21:00", one hour before the end, and three times put a supper of two hours there. That was our list: it didn't say for how long a room is free.
- **Fifth design (now `versions.py`):** every entry says when and where it can start; nothing else changed. The change came from the filmed request, but the 20 have been seen once: their second run is no longer unseen. The exam is.

## After the 20 in the fifth design (`raw/fresh.jsonl`)

- `sheet` 14 right, 3 wrong without a sign, 3 "can't" though it can: both marks met. Two of the three needless stops (E2, E11) came from our own rule: an agent wrote down needs that nobody had asked for ("no gluten"), the sheet held £1,120 back for its supper, and the others got nothing.
  Rule mended: if all needs together are over the budget, only the cheapest entry of each part is held back. `sheet` is asked once more on all 20 (`raw/fresh-mended.jsonl`).
- The call for the order, on the 7 letters where it matters: 5 right, without it 4. One more isn't two: it stays out.

## The last runs (2026-12-30), and what they say

- **`sheet` with the mended rule** (`raw/fresh-mended.jsonl`): 14 right of 20 again, but 5 wrong without a sign instead of 3, and 1 needless stop instead of 3. **The mark "at most 3 wrong without a sign" is missed.** E2 is right now. E11 is no longer
  stopped, but breaks the order in the letter. E1 was right before; now its music was left out as "not wanted". Three of the five are an order that the letter names (E3, E11, E16), one an hour (E10), one a misread letter (E1). None breaks a rule between parts.
- **Mark 6, dividing the reading, is missed, and the other way round** (`raw/split-large.jsonl`): three calls that read 40 entries each were right in 2 of 16, one call that read all 120 in 7. On the 4B both are poor: what they list often doesn't fit.
- **Mark 7, the swap** (`raw/swap.jsonl`): shown all three catalogues, the plain team still breaks a rule between parts in 15 of 16. So our prompt doesn't make the failure by hiding catalogues.
- `reader` ran once on the 20, in the fourth design's run (`raw/fresh-fourth.jsonl`); its prompt hasn't changed since.
- Haiku was never asked. No plan was written or reviewed.

## 2026-12-31, a new planner: marks written before the runs that they judge

The example stays, and no prompt changes any more. What changes is only what code does between the parts. The 20 requests of `fresh.json` are tuning cases now.

- **`none`:** `sheet` without any money held back: the sum of what is booked may not pass the budget, and that is all. **`cheapest`:** for each wanted part that isn't booked, the price of the cheapest entry of its catalogue is held back, whatever
  its agent wrote down. Holding back stays only if `cheapest` is right in at least 2 more of the 20 than `none`. If both are more than 1 below design 5 (14), design 5's rule stays.
- **`relay`:** the same agents, the same sheet, the same refusals, one after the other. If it is right as often as side by side, the README says "one after the other" before it says anything about versions, and the module can do both.
- **A second letter clears the sheet** (it kept what still had everything before). `changes.json` again: right in at least 5 of the 6 real changes, and in both that change nothing.
- **The filmed letter,** each wording and version by itself on a model server that was just started with an empty cache: without the pattern a room clash in 4 of 4, with it right in 4 of 4, the one reader right in 4 of 4.
- **Haiku** is asked once, after the design has settled, for the same requests. No mark: it says which sentences hold for a better model.
- **Before `cheapest` and `relay` had run:** both write as a desk really would. Nobody waits for the others' first answers; until a part is booked, or its agent has said "not wanted", the price of its cheapest entry is left for it. The first reading offers whatever the money
  on the sheet still pays for. `none` got no such rule.
- **`again.py`, one reader alone,** four second messages in which no number changes (gluten), written before any was asked: the plan from the first letter is wrong in 4 of 4, the plan after reading again right in 4 of 4. Else it isn't a demo step.
- **`order.json`, for episode 2,** the filmed letter with one more sentence, in four wordings, written before any was asked: the games are over before supper starts. That sentence belongs to two parts, so to no agent. It is filmed only if the team breaks that order in at least 3 of 4 and the one reader is
  right in 4 of 4. Otherwise episode 2 shows the counts and the price only. On letters by others both kept such orders badly (3 of 6 each), and the plan has to say that beside it.

## What the first runs of 2026-12-31 say (`raw/fresh-hold.jsonl`, the 20 again)

- **No money held back: 8 right,** 2 wrong without a sign, 10 "can't" though it can. Whoever writes first spends it. **The cheapest entry of each open part held back: 12,** 4 and 4. So holding back stays (mark: 2 more; it is 4 more). But 12 is more than 1 below design 5's 14, so by the mark design 5's rule stays: hold back what each agent says that it needs.
  It is `team` in `versions.py` now, word for word the `sheet` of `raw/fresh-mended.jsonl`: 14 right, 5 wrong without a sign, 1 "can't". A script sent 1,089 made-up replies through both and got the same requests and the same plans.
- **One after the other (`relay`): 12,** 3 and 5, with 4.2 calls instead of 5.5. The same as side by side under the same money rule, 2 below design 5's. So the module can do both, and the README says it first.
- Dropped versions are in `older/versions-7-money.py`.

## The filmed letters, each alone from a fresh server (`raw/film-alone.jsonl`, `raw/order-alone.jsonl`, `raw/haiku-*.jsonl`)

- **Episode 1's mark is met:** without the fix a room clash in 4 of 4, the team right in 4 of 4, the one reader in 4 of 4. (Haiku: a clash in 3 of 4; team 4, reader 4. The episode is filmed on the 4B.)
- **`order.json` misses its mark:** the team breaks the order in 2 of 4 (mark: 3), stops once and is right once; the reader is right in 4 of 4. So it isn't filmed: episode 2 shows the counts and the price. On Haiku the team breaks it in 1 of 4.
- Haiku on the 20, $0.103431 in all: `plain` 5 right and 15 wrong without a sign, `team` 17 and 1, `relay` 19 and 0, `single` 17 and 0, `reader` 18 and 2.
- **Before it is asked:** `relay` on the filmed letter, each wording alone: a demo step only if it is right in 4 of 4.

## The rest of 2026-12-31

- **`relay` on the filmed letter:** right in 4 of 4, so it is a demo step.
- **`again.py`:** the plan from the first letter wrong in 4 of 4, after reading again right in 4 of 4, on the 4B and on Haiku. Met.
- **`changes.json` with the sheet cleared** (`raw/change-cleared.jsonl`): 5 of the 6 real changes right (D1 says "can't"), both that change nothing right. Met. After the thank-you one booking of three was another one. The old answers would have been wrong in 4 of 6.
- **"At most 3 wrong without a sign" stays missed:** 5 of 20 on the 4B (Haiku: 1). The mark isn't moved.
- Removed as no longer referred to: the first prompts and their runs (`tune-1` to `tune-9`, but for the two named above), `film.jsonl`, `film-fourth.jsonl`, `change.jsonl`, `split-tune.jsonl`, and the drafts of the plan. The branch's history has them.

## 2026-12-31, evening: after a review and an attack on the plan. Written before any of these runs

What changed: money that is kept for others is an estimate, and whoever had to wait for it gets a second turn; a "not wanted" after a "yes" isn't believed; a round belongs to one letter; the one reader plans the rest when a part can't be had, and calls nothing "not wanted" that she wants;
`for_dancing` can be NO, in every version; one after the other always goes supper, games, music. The first requests are the old ones word for word but for that one value (`try_versions.py`). The grader calls a mistake in what is booked "wrong" also when another part is open; `tab.py` grades every saved run again.
By that grade the runs before this change were: `qwen3.5:4b` plain 1 right of 20, reader 15, one after the other 12, team 14, single 7; Haiku 4, 17, 19, 17, 16.

- **First, a rule that may go:** if the needs together are over the budget, only the cheapest entry of each part was kept. It was put in because the others got nothing for ever; now they get a second turn. The four letters where it was used (E1, E2, E6, E11), team, with and without it: it stays only if more of the four are right with it. A tie: it goes.
- **The filmed letter,** each wording alone on a fresh server: without the fix a room clash in 4 of 4; team, one after the other and reader right in 4 of 4 each.
- **Episode 2, both steps,** each wording alone on a fresh server: the plan from the first letter (`stale`) has gluten in 4 of 4, the one after reading again (`again`) is right in 4 of 4.
- **The 20 used letters:** `team` right in at least 13, `reader` in at least 14: neither loses more than one. One after the other has no mark. "Wrong, and nothing says so at most 3 times" stays the mark for the team; it was missed with 5.
- **Three letters that want fewer parts** (`fewer.json`, written now; W1 is the attacker's supper for £1,200): right in 3 of 3 for team, one after the other and reader.
- **Haiku, at most $0.08 for this round:** on E8 and E11 neither team nor reader writes `for_dancing: YES`. If one does, the old form stays.
- If a mark for filming is missed, the plan says so. No sentence of a prompt is changed after this.

**The rule that may go** (`raw/rule-four.jsonl`): 2 of the 4 right with it (E2, E6), 2 without it (E1, E6). A tie, so it goes. Without it E2 and E11 end with open parts, and say so; with it E11 broke the order that the letter names, and nothing said so.
Seen in the same replies, before anything else was asked: the 4B now writes `for_dancing: NO` also where the letter says nothing about dancing. The marks for the 20 decide whether that costs more than it brings.

**The loop changed once more, before the 20 had been asked on the 4B.** On Haiku (team and one after the other, `raw/haiku-2/`, asked in part) four plans ended open because a part that waited lost its money to the next one (E6 twice, E11, E18). Now money stays kept while its part waits. With that the rule for needs that are too much together has something to do again,
so the same four letters are asked again, with and without it, by the same mark: it stays only if more of the four are right with it. `raw/rule-four.jsonl` holds these new runs. Then everything else as marked above.

**The four letters again** (`raw/rule-four.jsonl`): 3 of 4 right with the rule and 3 without it, the same three. A tie again, so it goes. The loops are settled now; what follows runs on them.

**And once more, with nine of the 20 asked for the team on the 4B (7 right) and all of Haiku's.** On Haiku a supper that had waited took £448 of £450 (E18, one after the other), though music had turned out unwanted by then and a cheaper supper and the games would both have fitted: in the second turn nothing was kept for anybody. Now turns go on as long as an estimate has been taken back;
only when nobody gets any further is nothing kept. It is one loop instead of two passes, and the saved nine were thrown away. Haiku's replies are kept by their request, so its plans are worked out again and only new requests are asked. The marks stay as they are.

**One more look at the rule that went,** written before the run: on Haiku the team lost E6, which was right when the rule was there. So the four letters are asked on Haiku with the rule in the final loop (without it: E1 and E2 right, E6 can't, E11 wrong). It comes back only if more of the four are right with it.

Haiku, the four letters with the rule (`raw/haiku-2/rule.jsonl`, $0.0005): E1 and E2 right, E6 can't, E11 wrong, as without it. It stays out.

## What the runs of 2026-12-31 and 2027-01-01 say

| Mark | |
|---|---|
| The filmed letter: a clash without the fix in 4 of 4; team, one after the other, reader right in 4 of 4 each (`raw/film-2.jsonl`) | met |
| Episode 2: the plan from the first letter wrong in 4 of 4, after reading again right in 4 of 4 (`raw/again-2.jsonl`; Haiku the same) | met |
| The 20: team at least 13, reader at least 14 (`raw/fresh-2.jsonl`) | met: 15 and 14 |
| Wrong, and nothing says so, at most 3 for the team | met for the first time: 3. One after the other 5, reader 5 |
| Three letters that want fewer parts, 3 of 3 for team, one after the other and reader (`raw/fewer-2.jsonl`) | met |
| Haiku writes no `for_dancing: YES` on E8 and E11 (`raw/haiku-2/fresh.jsonl`) | met |
| Haiku's round at most $0.08 | $0.058338 |

Read in the replies: the 4B writes `for_dancing: NO` on 16 of the 20 letters, and two ask for it. On E4 and E16 it is the opposite of the letter. The marks were met, so the value stays; the plan says what it costs.
Every "right" in the sections above that were written before this evening is by the old grade; `tab.py` prints both.

## 2027-01-01, the builder: back to the first form, and what is asked once more. Written before any of these runs

**`for_dancing` is `ANY` or `YES` again** (plan review, second round, N1). `fresh-2`, `film-2`, `again-2`, `fewer-2`, `rule-four` and everything in `haiku-2/` are runs of the second form, with `NO`. The reviewer's probe of a third one (`purpose`: `ANY`, `TO_DANCE`, `TO_LISTEN`), marks written before it: nothing against the letter; E8 and E11 both `TO_LISTEN`;
right at least as often as with the first form. Music's first answer on the 18 letters that want music, `qwen3.5:4b`, 40 calls, one run:

| Form | | Right | Invented | Lost | Against the letter |
|---|---|---|---|---|---|
| First: `ANY`, `YES` | agent | **14** | 1 | 3 (E4, E8, E11) | 0 |
| | reader | **16** | 0 | 2 (E8, E11) | 0 |
| Second: `ANY`, `YES`, `NO` | agent | 5 | 11 | 0 | 2 (E4, E16) |
| | reader | 14 | 4 | 0 | 0 |
| Third: `ANY`, `TO_DANCE`, `TO_LISTEN` | agent | **7** | 11 | 0 | 0 |
| | reader | **10** | 8 | 0 | 0 |

The third mark is missed on both sides, so the first form comes back. "Met for the first time: 3" above came from the second form (E16 only through a wrong `NO`).

**Not asked again:** `plain` (its requests are those of `fresh.jsonl` and `haiku-fresh.jsonl`) and the reader on the 20 and on the filmed letters. The reader's saved replies went through today's search once more (`replay.py`; `raw/fresh-3-reader.jsonl`, `raw/haiku-3/reader.jsonl`): 4B 16 right, 3 wrong without a sign, 1 "can't"; Haiku 17, 3, 0.

**Asked again, the prompts as they are now, and no prompt changes after it:**

| | Version | Mark |
|---|---|---|
| `fresh.json`, 4B (`raw/fresh-3.jsonl`) and Haiku (`raw/haiku-3/fresh.jsonl`, all calls new) | `team`, `relay` | `team` at least 13 right on the 4B. None for the silent ones: the number is written down as it comes |
| `film.json`, 4B, each alone on a fresh server (`raw/film-3.jsonl`) | `team`, `relay` | right in 4 of 4 each |
| `fewer.json`, 4B (`raw/fewer-3.jsonl`) | `team`, `relay`, `reader` | 3 of 3 each |
| `film.json` with a second letter (`again.py`), 4B, each alone (`raw/again-3.jsonl`) | `reader` | first plan wrong in 4, second right in 4 |

Haiku: at most $0.07 for this round. A mark that is missed is written down. Only a missed mark for the filmed letter goes back to the coordinator.

**What came out (2027-01-01):**

| Mark | |
|---|---|
| The 20 on the 4B: `team` at least 13 right | met: 15 (4 wrong without a sign, 1 "can't"). `relay` 14, 2, 4 |
| The 20 on Haiku, no mark | `team` 16, 2, 2; `relay` 15, 2, 3 |
| The filmed letter: `team` and `relay` right in 4 of 4 each | met |
| `fewer.json`: 3 of 3 each | `team` 3, `reader` 3, **`relay` 2: missed.** W1, "only a supper, for £1,200": its music agent wrote that she wants music, booked a swing band, and the supper found no money and no room |
| A second letter: first plan wrong in 4, second right in 4 | met |
| Haiku at most $0.07 | $0.039271; the same request is paid for once |

"Wrong, and nothing says so, at most 3 times" is missed by the team on the 4B again (4). In no run was a rule between parts broken. Most calls for one letter: 10. No prompt changes after this.
