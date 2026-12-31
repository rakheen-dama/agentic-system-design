# Grades: nine readers, five questions, sides L and H

Every answer was read in full and checked against `key.md` and the code in `readers/reader-1/X` (H) and `Y` (L).
"All n" means that the answer holds all n starred points, and that I found nothing in it that contradicts the key or the code.

## Side L

| Reader | Q1 | Q2 | Q3 | Q4 | Q5 |
|---|---|---|---|---|---|
| 1 | RIGHT, all 4 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |
| 2 | RIGHT, all 4 | RIGHT, all 2; "paid once" said as "the loser never reaches LangChain4j or the till" | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |
| 3 | RIGHT, all 4 | RIGHT, all 2 ("the money moves once at most") | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |
| 4 | RIGHT, all 4 | RIGHT, all 2; "paid once" said as "never touches LangChain4j or the till" | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |
| 5 | RIGHT, all 4 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |
| 6 | RIGHT, all 4 ("if amount and version fit") | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |
| 7 | **WRONG**, elsewhere (Q4). Point 4: "does the conditional UPDATE (`refunded + 64`, `version + 1`)" doesn't say what the condition is, that the order still has the version that was read | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |
| 8 | **WRONG**, elsewhere (Q4). Point 4: "adds 64 to orders.refunded, raises the version and writes ..." names no condition at all | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |
| 9 | RIGHT, all 4 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |

## Side H

| Reader | Q1 | Q2 | Q3 | Q4 | Q5 |
|---|---|---|---|---|---|
| 1 | RIGHT, all 4 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |
| 2 | RIGHT, all 4 | RIGHT, all 2; "paid once" said as "never reaches `office.refund`" | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3; the new call and what it gets are named, but not that no conversation is kept (remark 2) |
| 3 | RIGHT, all 4 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3; as reader 2 (remark 2) |
| 4 | RIGHT, all 4 | RIGHT, all 2; "paid once" follows from the loser's `Conflict` and rollback, and "a second barrier against paying twice" | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |
| 5 | RIGHT, all 4 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3; as reader 2 (remark 2) |
| 6 | RIGHT, all 4 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |
| 7 | **WRONG**, elsewhere (Q3, Q4). Point 4: the same words as on side L, "does the conditional UPDATE (`refunded + 64`, `version + 1`)", without the condition | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |
| 8 | RIGHT, all 4 (here the condition is named) | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |
| 9 | RIGHT, all 4 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 2 | RIGHT, all 3 |

## Totals

| | L | H |
|---|---|---|
| Each answer alone | 43 of 45 | 44 of 45 |
| Points given elsewhere (same reader, same side) counted | 45 of 45 | 45 of 45 |

By question, alone: Q1 L 7 of 9, H 8 of 9; Q2 to Q5 9 of 9 on both sides.

## How far the totals hang on my reading

- Reader 7, Q1, is a close call, the same on both sides: the answer has "the order version that was read" go into the call and
  says "conditional UPDATE", but never joins the two. Accepted, it would be L 44, H 45.
- Q5 on side H, readers 2, 3 and 5: see remark 2. If the reason is required too, H is 41 alone, and also 42 with "elsewhere",
  since none of the three says it in another answer.

## Remarks on the key

1. **Q1, point 4 (both sides).** All three WRONGs come from the condition on the version. The happy path from the letter to the
   money can be described rightly without it, and all three readers give it in full in Q4, which asks about just that. The point
   is true, but it tests how much a reader writes down, not whether they understood. Graded by the letter.
2. **Q5, point 3 (H).** "... since nothing of the conversation is kept" can be read as part of the point or as the key's own
   reason for it. I took the point to be the change: a new call after the click, given what it needs to know. Readers 2, 3 and 5
   name the call and list its input (message, order, result), without the reason. The key should say which it means. This is
   the one ambiguity that touches one side only.
3. **Q2, "£64 is paid once".** On side L "at most once" is more exact: if the winner's run fails after the click, nothing is
   paid and the loser stays refused. Several readers say so. I took "at most once" and "the loser never reaches the till" as
   the point.
4. **Q4, the sentence.** "Refunded so far: £64" holds only if nothing had been refunded before. Some readers add that; it doesn't
   contradict the key.
5. **Q5, point 3 (L)** is milder than the code: for an exchange `asks` doesn't show something wrong, it throws
   (`new BigDecimal("null")`), so there is no card at all. All nine readers say so.
6. **What the key leaves out in Q5**, though nearly all readers name it: the prompt, the refund wording in `Cards.answer` and
   `Outcome.money`, on L that a letter that fails after the exchange can't be asked for again, on H that the
   new call belongs after the commit. No grade depends on it.
7. **What can't be checked from the readers' folders:** what LangChain4j does inside (that a question is given out once, that the
   model writes after a no, how far a waiting call is used up after a kill). The code only has comments on it. Readers mostly
   hedge or quote the comment; I counted none of it as false.
8. **The key hardly separates the sides**: 87 of 90 right, and the difference is one answer. It shows that both versions can
   be understood, not that one is easier to understand.
