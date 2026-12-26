# One course: words, tables and episodes

For planners, builders and viewer reviewers of modules 3-14. Written after modules 1 and 2 were read as a pair (2026-12-25): each was
fine as a page of its own, and together they contradicted each other. Checks marked **V** belong to the viewer review.

## Words

| Word | Means | Don't use it for |
|---|---|---|
| **gate** | A check in code between two steps: the next step can't run without it | The way into a database or a tool (say "entry", or name the class for what it does). Module 2's class `Gate` predates this |
| **check** | Any test done by code. A gate is a check that stops something | What a model or a person thinks of an answer (say "judge", "review") |
| **refusal** | What a check says no to, with its reason | A model that declines (say "says no") |
| **repair** | The refusal's reason goes back to the model, a stated number of times | A person's correction |
| **without the fix** | The plainest version, which shows the failure; code in package `naive` | The rival |
| **the rival** | The strongest simple version, with everything the module's own prompts know | The plainest version |
| **held-out questions / cases** | Written after the code was approved, by somebody who saw no prompt; run once | Anything a prompt was tuned on |

An earlier takeaway may be departed from, with one sentence that says why and a link ("a refusal goes back once" in module 1, twice in
module 2). **V:** the reviewer also reads the previous module's README, and lists each word and takeaway that changed without a reason.

## The first screen

One fault carries it: the first paragraph, the title, the quoted rule and episode 1 are about the same failure. Within 200 words, and
before any table, one sentence gives the numbers without the fix, with it, and where it doesn't help.
**V:** cover everything below word 200, then say the problem, the failure, the fix and the result.

## The results table

One row per version (without the fix, the rival, the module), one column per outcome, then calls, seconds and cost per case. "Wrong, and
nothing says so" is a column of its own. Under it: model, date, hardware, how many runs, and **the command or test that prints it**. The
cases are in the repository. A number that nobody can produce again is left out.
**V:** pick three numbers and find the code and the cases behind each.

## The rival is on screen

The rival runs from code in the repository, as a demo step, on the input of the episode it belongs to. If it does as well as the module,
the episode says so. A rival that exists only as a row in a README doesn't count.

## A run sheet per episode

In the plan, and again with measured times before the viewer review. An episode is 8-12 minutes.

| Line | Limit |
|---|---|
| The question a viewer would search for | one |
| The failure, as the wrong line on screen | one; a second failure is another episode, or is cut |
| The same input put right | the same command, or the next |
| Commands, with measured seconds | no wait over 60 s; a longer run is shown from its saved report |
| Code on screen, as `Class.method` | at most 5 pieces, 40 lines and 110 columns each, 150 lines together |
| The takeaway | one sentence |

Each episode's commands show the failure and the fix when they run **alone after a fresh `up`**: a small model answers differently after other
steps. Ask the same question before the step that gets the blame, or the step may be blamed for an answer that was already wrong.

The pieces of code also stand in the README's episode table. A method that needs another class explained first is rewritten or not
shown. Measuring is an episode only if it has a failure too, such as a grade that knows only the perfect reader.
**V:** read each piece aloud.
