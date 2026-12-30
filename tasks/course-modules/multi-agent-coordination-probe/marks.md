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
