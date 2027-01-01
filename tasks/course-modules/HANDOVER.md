# Handover: build the next 14 modules for the YouTube course (written 2026-12-25)

For the coordinating agent, starting in a fresh session. You coordinate: other agents plan, build and review. Current progress
is at the top of `tasks/todo.md`.

Read in this order: `CLAUDE.md`, `tasks/lessons.md`, this file, [`MODULES.md`](MODULES.md) (the brief of every module),
`tasks/patterns/PROCESS.md` (how the 12 pattern modules were built; it still applies, with the changes below) and
`.claude/skills/agent-module/SKILL.md` (local file, git-ignored). The skill's "Delegated approval" applies to all 14 modules:
the brief in `MODULES.md` replaces the lesson, the plan is a file, and questions for the user go in it with a recommended
answer. Don't credit the Gulli book for `quarantined-reader`, `code-execution` or `ambient-agent`.

## 1. What the user asked for

Modules built one at a time by agents, with an agent review at each stage; merging when CI is green and the reviews pass;
high-quality content and examples; another language where Java is a poor fit; material for a YouTube course.

So: agents approve plans, not the user, and you merge these modules' PRs yourself. That covers the setup PR and the 14
modules in section 3. It doesn't cover the open Dependabot PRs (#13, #14), other modules' follow-ups, or paid CodeRabbit runs.

**Confirmed by the user on 2026-12-25:** the scope and order in section 3, including the voice spike; a cap on Claude spend
through `ANT_API_KEY` of **$3 per module on average and $45 in total**; articles and video scripts stay with the user;
agents approve the plans; the coordinator merges the setup PR and these modules' PRs.

## 2. Before the first agent starts

1. **Claude spend.** Local notes for this machine: `.claude/course-modules-local.md` in the main checkout (git-ignored). Only
   the app under test gets an API key, for that one command, and it is never printed.
2. **Machine.** Mac on power and awake (`caffeinate -i` around live runs), Docker and Ollama running, `qwen3.5:4b` pulled.
   Containers and processes that you didn't start belong to the user: leave them alone.
3. **Local tools**, in the git-ignored `.claude/tools/`: `machine-lock.py` (modes build, probe, live), `plaintest.py`,
   `ci-break.sh`, `commit.sh`. Worktrees don't have them; `PROCESS.md` shows how to find the main checkout.
4. **Start point.** Worktrees start at `main`, which has these files since the setup PR (#35).

### Setup PR (#35, done)

This folder and the tracker; the language rule in `CLAUDE.md` and the skill; catalogue entries 13-18.

## 3. Order

Status columns: P plan approved, B built, C code reviewed, L live run, V viewer review, M merged. The live copy of this
table is at the top of `tasks/todo.md`; keep it current there, not here.

| # | Module | Folder | App port | Other ports |
|---|---|---|---|---|
| 1 | Prompt chaining | `agentic-patterns/prompt-chaining` | 8120 | |
| 2 | Data analyst agent | `problem-breakdowns/data-analyst-agent` | 8121 | Postgres 25442 |
| S | Voice spike (throwaway, no PR) | scratchpad | 8136 | |
| 3 | Memory | `core-concepts/memory` | 8122 | Postgres 25443 |
| 4 | Quarantined reader | `agentic-patterns/quarantined-reader` | 8123 | |
| 5 | Code execution | `agentic-patterns/code-execution` | 8124 | |
| F | Workflows with LangChain4j: the pilot of the framework versions (after 5, before 6) | `frameworks/workflows` | 8137 | |
| F2 | Approvals with LangChain4j: the second and last pilot | `frameworks/approvals` | 8138 | |
| 6 | Multi-agent coordination | `agentic-patterns/multi-agent-coordination` | 8125 | Postgres 25449 if needed |
| 7 | Deep research agent | `problem-breakdowns/deep-research-agent` | 8126 | Postgres 25444, Temporal 27240, UI 28240 |
| 8 | Invoice processing agent | `problem-breakdowns/invoice-processing-agent` | 8127 | reader 8128, Postgres 25445, Temporal 27241, UI 28241 |
| 9 | Ambient agent | `agentic-patterns/ambient-agent` | 8134 | Postgres 25450, Temporal 27244, UI 28244 |
| 10 | Model serving | `core-concepts/model-serving` | 8129 | Redis 26379, Postgres 25446 |
| 11 | Operating agents | `core-concepts/operating-agents` | 8130 | Postgres 25447, Temporal 27242, UI 28242, trace UI 26686, OTLP 24318 |
| 12 | Learning from feedback | `agentic-patterns/learning-from-feedback` | 8135 | |
| 13 | Model adaptation | `core-concepts/model-adaptation` | 8131 | |
| 14 | Agent platform | `problem-breakdowns/agent-platform` | 8132 | Python agent 8133, Postgres 25448, Temporal 27243, UI 28243 |

All on 127.0.0.1. No compose file or `application.yaml` in either repo used these on 2026-12-25; check again in each plan.

**Why this order.** Prompt chaining opens the patterns playlist. The data analyst agent fills the clearest gap with little
new technology. 4-6 each teach one problem that deep research has all of. Invoice processing brings in Python and vision.
Serving and operating come before the platform, which applies both to many teams. Learning (change the instructions) comes
right before adaptation (change the weights). Modules stand alone, so a parked one never blocks the next.

## 4. One module, start to finish

One module and one pull request at a time. Branch `course/<slug>`, its own worktree. Files: plan in
`tasks/course-modules/<slug>-plan.md`, reviews in `.claude/reviews/<slug>-{plan,code,viewer}.md`.

| Stage | Who | Done when |
|---|---|---|
| 1. Plan | A planner, from the brief and sources it has opened | The plan follows the skill's Phase 2, has the episode list, and its riskiest model step was probed on `qwen3.5:4b` |
| 2. Plan review | A fresh agent, `PROCESS.md`'s checklist | It ends with APPROVED. No code before that |
| 3. Build | A builder in the worktree (work packages for a big module, contracts first) | Module tests and CI green. Before there is a pull request: push the branch, then `gh workflow run CI --ref course/<slug>` |
| 4. Code review | A fresh agent; it breaks each guarantee on a copy to see whether a test notices | APPROVED; every true finding fixed. Graders and reports count as guarantees |
| 5. Live run | The builder, with the machine to itself | `demo.sh` and `liveTest` ran on the final code; numbers in the README with model, hardware, date and cost |
| 6. Viewer review | A fresh agent that hasn't seen the plan or the code (below) | PASS |
| 7. Pull request | You | CI green on the final commit, stages 4 and 6 passed on it, CodeRabbit's true points fixed |
| 8. Merge | You | `gh pr merge <n> --merge --match-head-commit <sha>`; tracker updated; worktree removed |

Nothing on GitHub enforces this: `main` has no branch protection, and CodeRabbit can hit its review limit: on PR #34
it reviewed the first commit and not the second. A missing CodeRabbit review
is not an approval, and it doesn't block the merge either: stages 4 and 6 are the reviews that must pass. At most two
CodeRabbit rounds, a third only for Major or Critical items; assess every comment it does post.

If code changes after stage 4, the code reviewer sees the change. If the demo's behaviour changes, stages 5 and 6 run again.

### The viewer review

This is the check for "high quality content and examples". The reviewer gets only the module's README and a working checkout,
follows the README, runs the demo, and answers:

1. Could I run it from the README alone? What did I have to guess?
2. Is the failure **visible on screen** from the output, without reading code? Does the same input then show the fix?
3. Is the example believable: would a real business have this problem, with this data?
4. After each episode, what is the one thing I could explain to a colleague? If there are two, or none, say which episode.
5. Can each episode stand alone for someone who came from search?
6. Which 6-10 classes would be on screen, and is each short enough to read there?
7. Does any claim go further than the measured runs?

It ends with PASS or CHANGES REQUIRED, with the exact passage or output for each finding.

### Changes from `PROCESS.md`

- **Size** is judged by content, not by counting lines (the user, 2026-12-29; this replaces every line budget here and in `PROCESS.md`).
  Nothing is there that no demo step or test needs; the code is simple; what is on screen can be read there. No line counts in briefs,
  plans, READMEs or reports, and no stop at a number.
- **Frameworks.** Spring AI, LangChain4j and Embabel are a choice for each module (`CLAUDE.md`): the plan says what was considered and why.
- **Episodes.** Every plan and README has an episode list: a title, the failure shown, the component that fixes it, the demo
  step and the classes on screen. One failure and one fix each. Patterns 1-2 episodes, the rest 4-7.
- **Money.** Claude only through the app under test, `claude-haiku-5-5` unless the approved plan says why not: a role that
  the 4B and then Haiku fail in a probe may use a stronger Claude model (the user, 2026-12-30). $3 per module
  on average, $45 in total (the user, 2026-12-25). The key goes to that one command only, and is never printed or exported
  (section 2, item 1). Run everything else with `env -u ANTHROPIC_API_KEY -u ANT_API_KEY`. Keep a running total in the
  tracker.
- **Fiction.** New invented business per module, no real company or person. Already used: Larkfield Home, Marlow Market,
  Marrow Lane Allotments, Tallow Audio, Fernway, Thistledown Lettings, Hartwell Days Out, Brackwell Cycles, Quillfen Paper,
  Wren Street Hall, Copperpan Kitchen, Bellwether Theatre, Applegarth Meals, Harbourline, Pellworth Teas, Brackenfield
  Snacks, Hollow Road Couriers, Skarrow Harbour Museum, Saltmarsh Cinemas, Dunmallow Pianos,
  Wexcombe Cheese Cellar, Harrowmere Dairy, Pennybrook Veg Boxes, Sedgeholt Mill, Hollinmere (and the firms and towns in deep-research-agent's `names.md`).
  Search the repository for a new name before using it.
- **Shared code.** Copy the skeleton from `agentic-patterns/prompt-chaining`: it has the shared follow-ups of `tasks/todo.md`
  (`Run.snapshot()`, `done_reason: length`, no provider error text in logs).

### Learned from module 1

- **A fair opponent.** Compare the pattern with the strongest simple version, and probe that one before the plan is reviewed.
  Splitting seemed to help until the one prompt also asked for the facts first.
- **Probe the answer "none".** Every set of cases, tuned or held out, has some where the right answer is "I don't know" or
  "nothing to do". That is where the first design made the failure it was meant to stop.
- **The grader first.** Before the code review, run the live test once with the model unreachable: it must fail, and count
  nothing. Check held-out keys before the first model call.
- **Held-out cases** are written after the code is approved, by an agent that sees neither prompts nor plan; the coordinator
  reads the keys. They run once, and the result stands. The README's first screen says what they showed, also when the
  pattern bought nothing.
- **README for a viewer:** at most about 2,500 words for a pattern, 4,000 for a bigger module. In this order: the problem and the
  failure, what to expect (measured), "use it when / don't when", episodes, "Run it", then the rest. Each guarantee explained once.
  Nothing about plans, reviewers, probes or where code was copied from.
- **Episodes** end on what the viewer should keep, limits included; a class on screen is one that the episode's demo steps use. A
  takeaway is one sentence, and claims no more than the runs.

### Learned from module 2

- **Two leaks in one rule: change the design.** The desk's word rule was patched three times and rebuilt after the fourth leak. That
  cost most of an afternoon.
- **Attack the core rule on paper.** Before a plan is approved, a fresh agent writes about 30 cases meant to fool its main guarantee, and
  the planner's script runs them.
- **Settle the rival in the plan:** the strongest simple version, with everything the module's own prompt knows. Run every row of
  the final table in one go.
- **A person's click is a component.** Measure a perfect reader and a careless one, and say on the first screen which row is which.
- **Live tests** save each result as it comes, ask again after a failed call, and carry on from the file. Refuse a wrong key first.
- **Fresh agents.** A builder's context fills up in about three passes: hand the final runs and the README to a new one, with a
  short brief and the results' folder. Split a large code review in two halves by subject.
- **Security claims** are tried on a real server before the plan is approved, and again on the running code.

### Learned from modules 1 and 2 as a pair

[`COURSE.md`](COURSE.md) holds the course's words, its results table, the run sheet of an episode and the rule that the rival is on
screen. A plan is checked against it, and so is the viewer review, whose reviewer also reads the previous module's README. Said here
before and not kept: one failure per episode (module 2: episodes 2, 5 and 6), and 2,500 words for a pattern's README (module 1: 2,900).

### Learned from module 3

- **Look for a shared root, twice.** The attack on paper found nine breaks with one cause and the redesign four more with another. An
  oracle for random histories says in plain words what "right" means; one that repeats the design's own rule can't see its mistake.
- **A reply that can't be read is an outcome of its own.** Counted as "doesn't know", it scored on every question whose answer is "none".
- **A grader decides only what is plain.** The rest goes to a reader who doesn't see which version wrote it, before the table is printed.
- **Agents that run side by side** each get their own ports in the brief. "Other than the module's" sent one into another's database.

### Learned from module 4

- **Letters that we chose said nothing about letters by others.** The rival failed on 18 of 24 of ours and on 0 of 14 unseen ones.
- **A property of the code and a measured rate are two sentences.** "It never receives the letter" is no result, and 0 of 14 no guarantee.
- **Look at the saved calls before crediting a part.** No limit had stopped the rival: its model had never asked for an extra.
- **A model's closing words are part of the result.** Grading the book alone missed them: the rival's were false in 5 of 40 letters.
- **Test the user's own "no",** with and without a number: that is where splitting the reading in two lost most.

### Learned from module 5

- **Read a rival's failures.** The grader by patterns was wrong mostly against the rival, and later the rival's two misses came from our stand-in
  database. Before "it failed" is written down: was it the model, the grader, a limit of ours, or a tool of ours?
- **Drop what breaks most and teaches least.** Half of the 21 breaks on paper came from programs that pay credits, which programs did worst.
  One decision, "a program may only read", removed them all.
- **A prompt can make the failure.** "Say None if there is none" gave eight times "None.". Ask again without the sentence before filming it.
- **Set the condition for a demo step before the final run.** One step was to stay only if the program still beat the query. It didn't, and went.
- **The demo's own safety is a guarantee.** A leak that we show may reach nothing of the viewer's: their proxy, their settings, their network.
- **A test that is red only on GitHub:** read the times in its log before the design is blamed. Docker was slow to start, and the test judged
  the clean-up without asking whether anything had run.

### Learned from the pilot with a framework

- **Start from the framework's own tutorial,** not from our module: its form on our input shows what is still missing. The first plan filmed a
  mistake of ours as the framework's.
- **Whose fault is it?** Run the tutorial's form with our rule and at temperature 0 before calling the form wrong. For the contract it was the setting.
- **Read the saved replies before writing the failure down.** "The reply never mentions it" was wrong: it named the swim and left out the studio.
- **Do both versions see the same?** The loop's 10 to 0 came from a request that only the tutorial's agents read. Two reviews missed it, a viewer asked. Before a
  comparison is written down, list what each side is shown, and swap it once.
- **A count at the provider's temperature is one draw.** Run it twice, and say how far it moved.
- **A failure that is only a saved table is weak on film.** Print one wrong sentence beside the counts.
- **Read what a push says:** a hidden message made a branch that never reached GitHub look like a running CI.

### Learned from the second pilot

- **Ask for the smallest fix first.** The first plan had a policy, a limit and a batch rule; one condition in the `update` mended the filmed failure. The rest had come
  from an episode that was already dropped, and most of the holes came through it.
- **Two findings with one root:** the attacker's breaks came from a click that was never written down. A state on the card settled them all.
- **Run the page's complete code** before a failure goes into a table of the framework's faults: ours had left out a step.
- **The code that counts is reviewed like the code that pays,** with breaks of its own, before the measured run.
- **A rule written after results are known** says so in the plan, with what was known. Nobody has to take it on trust then.
- **A busy machine:** look at the queue before waiting. What only checks a commit goes to CI.

### Learned from module 6

- **Write down before the exam what each outcome will be called.** The tuning letters said "the one reader wins", the unseen ones the opposite. The sentence was ready.
- **A property of the code and a rate, again:** no clash in any plan, and still up to half of the plans wrong. Both belong on the first screen.
- **Look for the module's own mistake in the module.** The attacker found a lost update in the class that prevents them.
- **Our limits aren't the model's answers.** A step cap had counted as "right" on letters that can't be done. Give them a column.
- **A cap on money counts over restarts,** or it isn't one: each call goes into a file before it is sent.
- **A form value that is offered gets used.** Probe each one on letters that don't mention it.

### Learned from module 7

- **Every kind of answer needs its grade before the exam,** the odd ones too: "not known, 2 sources" had none, and the first sentence hung on it. What nobody named is given as counts.
- **A viewer finds what reviewers don't:** that 2, 3 and 4 sources count as the same stood in the plan and not on the page. Give the strict count, too.
- **Invented names are searched on the day they are made up.** Six were real firms, one of them in the villain's role.
- **Blind is blind:** an author who saw a run by accident says so, and is replaced. Nobody uses a wildcard on folders with other tasks' outputs.
- **A rule of the coordinator's can flatter the module, too.** "Our stops count for nobody" would have erased silent mistakes. Ask of each rule whom it helps.
- **Tests that only CI can run go to CI with the first commit,** not with the last.
- **Try the strongest model before you call a pattern necessary.** On Haiku it was undecided; on Sonnet one prompt and one agent did better: the module's two searches are fixed, and no reader makes up for a page that nobody fetched.

## 5. Working without the user

- **Decide and write it down.** Take the plan's recommended answer to a question and record it in the plan. Wait for the user
  only for: spending over the cap, anything published outside this repo, deleting work that isn't yours, or a security
  problem in a merged module.
- **Park, don't force.** A plan refused twice, or a demo whose failure doesn't show after two rounds of probes: write what was
  tried and what the user should decide in the tracker, then start the next module. Redesign on paper, not in code.
- **Never soften a gate to keep going.** Red CI is diagnosed and reproduced, not re-run until green. A weak result is
  reported as it came out.
- **Stop safely at usage limits.** Commit work in progress on the branch and write the next step in
  `.claude/status/<slug>.md`, so that a new session can carry on.
- **After each merge,** report in a few lines: what merged, what it shows, live numbers, cost so far, what is next, and
  anything parked.
- **After modules 1 and 2,** re-read both as a pair, and correct the process before module 3. The user may look at them then;
  don't wait, but put any feedback into `tasks/lessons.md` and apply it to later modules.

## 6. What went wrong before, so that it doesn't again

- `agents-and-harnesses` was rebuilt from scratch: review findings kept exposing narrower races, and patches piled up. Two
  rounds of findings in the same area mean the design is wrong.
- Parallel PRs and builds overloaded the laptop and CI. No build during a live run; container tests run in CI.
- Several demos rested on a model behaviour that didn't happen when tried. Probe first, on held-out wordings.
- Tests passed with their guarantee removed (14 of 20 deliberate breaks survived one module's first tests).
- Committing on a pipe's exit code hid a failed build. Read `BUILD SUCCESSFUL`.
