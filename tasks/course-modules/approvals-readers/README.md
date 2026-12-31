# The result of the rule for more framework versions (2026-12-31)

The rule stands in section 10 of [the plan](../approvals-plan.md). It was written after the sketch's results were known, and before any reader saw code and before any measured run.
Nine fresh agents read `Desk` with LangChain4j's tool approval and the same behaviour by hand, called X and Y in random order ([`map.json`](map.json)), without names that give the side away ([`make_folders.py`](make_folders.py), code at cc0b1f16).
[`key.md`](key.md) was written before they started. Another agent graded their 90 answers ([`grades.md`](grades.md)) without seeing the choices; the answers as they came are in [`answers.json`](answers.json).

| | Result | Says |
|---|---|---|
| **A. Chosen:** of 9 readers, for the framework | **0** | **no** |
| **B. Understood:** right answers of 45 | LangChain4j 43, by hand 44 | yes |
| **C. Same work:** right cases of 36 | LangChain4j 33, by hand 35: the same letters right, and the two lost yeses | yes, with nothing to spare |
| **D. Holds** | 153 tests and `KillTest` green; every break is noticed, apart from three that change nothing; no internal class, no reflection | yes |
| **E. Lasts** | 1.26.0 / 1.26.0-beta36: the build and every test are green, without a change in the code | yes |

**So: no more framework versions.** One no is a no. The user decides.

Why the readers chose the version by hand:

- Click, money and result are one transaction. After a crash or an error the card is open, and a second yes works. With LangChain4j the yes is written down first and the tool runs later, so a failure in between leaves a yes that paid nothing and can't be given again.
- From the click to the money it is a few lines of plain Java and SQL. With LangChain4j one has to know when it gives a question out, and what `resume` does after a yes and after a no.
- LangChain4j's side keeps the waiting question as the library's JSON in two places, which has to stay readable across an upgrade while cards wait.

Where they found LangChain4j better: a second tool, and a letter that the model writes after the yes. It runs the right tool by itself, and the conversation is still there. That wasn't measured.

What the result can't say: nine agents of the same kind aren't independent. They were told to use nothing but the folders, but the repository's general notes were in their context. Two approaches to one tool that ends with the yes were compared, and no agent with many tools.
B's one unclear point (question 5 by hand: is "since nothing of the conversation is kept" required?) was decided by the key's author as a reason and not a required point; the other reading gives 43 to 41 and the same yes.
