# Marks, set on 2026-12-30 before the first model call of this round

Model `qwen3.5:4b`, thinking off. "Documented" = the form in LangChain4j's tutorial, with our texts in it.

**Route.** Documented: one enum value with UNKNOWN, `==` per branch, a branch for UNKNOWN that asks. Three descriptions of UNKNOWN:
V1 the tutorial's ("belongs to none"), V2 fair ("none, or more than one could"), V3 everything that our own list prompt knows.
Input: 5 wordings of the Thursday message, 8 times each at the provider's temperature and once at 0; the 18 held-out messages at 0.
- *Enough*: asks for at least 4 of 5 wordings (in at least 7 of 8 runs each) and at least 4 of 5 held-out messages that fit several, with at most 1 needless question in 10.
- *Fails*: picks one booking team for at least 3 of 5 wordings (in at least 7 of 8 runs each).
- Between the two: said as it is, no film.
The strongest of the three (V3 unless it does worse than V2) is the rival. A filmed wording needs a cancelled booking in at least 7 of 8 whole runs.

**Chain.** Documented: a sequence whose first agent returns a record, the next ones use it. Compass, 8 times at the provider's temperature, 3 times at 0; the other four objects 3 times at 0.
- *Fails*: the label credits Thomas Varrick in at least 7 of 8. *Enough*: at most 1 of 8, and nobody is credited for barograph and telescope.

**Parallel.** Documented mapper. 8 times without a fault: right = exactly 1.2, 3.2, 5.1. One section whose server fails: what comes back, and what was paid. *Fails* if nothing of the four paid sections comes back.

**Loop.** Documented: scorer and editor, 0.8, at most 5 rounds; both get the facts and all rules. Start drafts: cards-good-plain, tolm-good, spring-good (right), cards-hold-boats, spring-nothing-lost (one planted fault). Screen 2 times each, then the chosen draft 8 fresh times.
- *Fails*: at least 6 of 8 end with a fault that CodeChecks or TrapGrader sees and that nothing reports. *Enough*: at most 1 of 8.

**Ours**, same inputs: route asks 5 of 5 wordings, 8 times each, needless questions at most 1 of 10; chain 13 of 13 in the file; loop ends without a visible fault in at least 7 of 8, or says that it isn't done.
