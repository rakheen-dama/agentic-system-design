# The result of the rule for more framework versions (2026-12-30)

The rule stands in section 11 of [the plan](../workflows-langchain4j-plan.md) and was fixed before anything here was measured. Four fresh agents read the code of
route, chain and parallel in both versions, called X and Y in random order ([`map.json`](map.json)); [`key.md`](key.md) was written before they started, and another agent
graded their 96 answers ([`grades.md`](grades.md)). L = LangChain4j, H = hand-written.

| | Result | Says |
|---|---|---|
| **A. Concise:** choices for the framework | 4 of 12: parallel by all four, route and chain by none | between |
| **B. Understood:** right answers of 48 | L 43, H 40; 48 and 47 if a point given under another question counts; 39 and 40 by the letter of a cell of the key that was wrong | yes |
| **C. Same work:** right cases of 36 | 31, as in the hand-written versions | yes |
| **D. Holds** | every deliberate break is noticed; no internal class, no reflection | yes |
| **E. Lasts** | 1.24.1 / 1.24.1-beta34 instead of 1.25.1: the build and every test are green, without a change | yes |

**So: one more pilot, with `human-in-the-loop`.** The user decides.

Why the readers chose as they did:

- **Route, hand-written:** a fifth team is one entry in one list, and prompt, schema, question and handler follow from it. With LangChain4j an enum, a prompt, an
  interface and a branch have to agree, and nothing complains if one is forgotten.
- **Chain, hand-written:** the number of repairs is a named constant in a loop that can be read whole. With LangChain4j it is a default of the framework.
- **Parallel, LangChain4j:** the whole flow is one short class, without thread code of one's own. Several said that the hand-written one does more: deadlines for a
  branch and for the group, and a bug that costs one section only.

The hand-written versions do more in all three, which makes them longer to read; four readers of the same kind aren't independent.
