# Building the agentic patterns: how the agents work together

**For the course modules (from 2026-12-25), [`../course-modules/HANDOVER.md`](../course-modules/HANDOVER.md) changes some of
this** (size, stages, money, ports, branch and file names) and wins where they differ.

For every agent working on a module in `agentic-patterns/CATALOGUE.md`. The user delegated plan approval to a strong
reviewing agent on 2026-12-20; a coordinator assigns the work and integrates it.

Read first: `CLAUDE.md`, `tasks/lessons.md`, the module's catalogue entry, and the `agent-module` skill. The skill and
the lock below are local files (`.claude/` is git-ignored), so a worktree doesn't have them. Find the main checkout with:

    MAIN="$(dirname "$(git rev-parse --path-format=absolute --git-common-dir)")"
    # $MAIN/.claude/skills/agent-module/SKILL.md, $MAIN/.claude/tools/machine-lock.py

Without the skill, a plan needs: summary and sources; what is new versus the overlapping modules; a Mermaid component
map; a table with each component's guarantee, production design, laptop stand-in and test; the failure with and without
the pattern; classes with a line budget; core tests; the model plan; the demo script; and the build order.

## Stages

1. **Plan.** A planner writes `tasks/patterns/<slug>-plan.md` (the skill's Phase 2, as a file). Questions it would ask
   the user go in the plan with a recommended answer.
2. **Review.** A fresh agent reviews the plan against the checklist below and ends its report with APPROVED or
   CHANGES REQUIRED. The planner revises until it is approved. No code before that.
   A reviewer may fix small things in the plan. When they change a guarantee or cut a component, the planner checks those
   edits before the build: nobody approves their own work.
   The reviewer saves the findings to `$MAIN/.claude/reviews/<slug>-plan.md` (code reviews: `<slug>-code.md`), so the
   planner or builder reads them in full; the report to the coordinator is the verdict and the findings' titles. A sketch
   of concurrent code in a plan gets run in a throwaway script: parallelization's had a race that reading missed.
   **Probe the riskiest model assumption first.** If the demo depends on how `qwen3.5:4b` behaves, the planner or the
   reviewer sends the plan's actual prompt and schema to Ollama's REST API (`curl`, under the `probe` lock, about 10–20
   calls) and records the counts in the plan. A demo that rests on a behaviour the model doesn't show gets redesigned
   on paper, not in code. Probe **every model step the demo shows**, including the ordinary ones after the pattern has
   done its work: routing's router held, and its booking handler acted in 0 of 7 runs. At temperature 0 with thinking off,
   repeats are one observation: vary the wording instead. The same request can still give
   another answer, and with thinking on another length (1,669 to 5,000 tokens), when the model read something else before
   it: what is in Ollama's prompt cache differs. From a freshly loaded model, the same calls in the same order repeat
   exactly, as long as the cache is empty: on 2026-12-25, with 0.40.22, unloading the model left it in place. So vary the order or what comes before, not only the count. Include inputs the model wrote itself, not only hand-made ones, and check
   that the failure *without* the pattern really happens: reflection's didn't. Set the pass mark before probing, and
   after two rounds that miss it, drop or redesign the part.
   Above temperature 0, run the failing side at least 8 times: reflection's failed 4 of 4 in the probe, then 4 of 5 in
   the build, and five agreeing votes in parallelization hid a 75 % rate. A demo step that can come out either way runs
   several times and prints every result, or injects the failure so that it can't.
   Probe the step *after* the failure first, since that is where designs broke (planning's re-plan was right in 0 of 20 at
   first). Keep wordings you tuned a prompt on apart from the ones you score it on. A held-out set is
   written by an agent that hasn't seen the prompts. Plan about 10 calls per model step the demo shows, not per module. Record the cached
   token count with every call: the same request gave another answer when the cache state differed.
   With thinking on, read the thinking text too: one vague prompt rule had inflated it by about half.
3. **Build.** A builder works in its own worktree and branch `patterns/<slug>`, and commits as it goes. Deliberate breaks
   run on an exported copy of the commit (`git archive`), so the worktree stays free and nothing needs restoring.
   `demo.sh` must run the code in the worktree: `down` stops the JVM itself (record the JVM's pid, not a subshell's), and
   `up` refuses or rebuilds when something already answers on the port. Run it with `/bin/bash`: macOS ships 3.2, where
   `"${2:-{\}}"` is invalid JSON.
   Set `LC_ALL=C.UTF-8` in a script that formats numbers: with this Mac's decimal comma, `awk` reads 0.0042 as 0.
   No test may reach a paid model whatever the shell exports: take the key and the switches out of the test environment.
   `down` and `up` recognise the app by the absolute path of this worktree's jar: every worktree's command line holds
   `-jar app.jar`. In the README, install Ollama, start it and pull the model as separate steps: `a && b &` sends both to
   the background.
4. **Code review.** A fresh agent reviews the code against the approved plan. Every finding is assessed; true ones are
   fixed. The reviewer breaks the code on a scratch copy, one guarantee at a time, and reports which breaks no test
   notices: 14 of 20 survived the skeleton's first tests although its builder had seen four tests fail.
   Whatever decides a count (a grader, a check, a report) gets the same review as a guarantee, before any number
   that it produces is written down.
5. **Live run, then docs.** Demo and `liveTest` on `qwen3.5:4b`, results into the module README.
6. **Integration.** The coordinator updates the shared files, opens the pull request, and merges it once CI is green and
   every posted review comment is assessed and the true ones fixed (the user's go-ahead, 2026-12-20).
   CodeRabbit includes about one review an hour here; an on-demand one costs money, so never start one without the user's
   OK. Ask for the included review once per pull request, after the code reviewer has approved the final code.
   At most two CodeRabbit rounds per pull request (the user, 2026-12-22): fix the first round's true points, push, and
   assess the second. A third round only for Major or Critical items; otherwise merge, and note minor leftovers as
   follow-ups.

## Size

A pattern module shows one control structure. Budget: **at most 3,000 lines of main Java** (llm-fundamentals is 3.7k,
later modules 7–11k), about 6–8 core tests, and hardening tests only for a real race or edge. The plan gives a line
budget per component and names the 6–10 classes that carry the lesson. Over budget by more than 15 %: stop and tell
the coordinator what you would cut.

The catalogue's component list is a starting point. Merge or drop a component that the failure in the demo doesn't
need, and say so in the plan.

## Plan review checklist

- The demo's failure is shown **with and without the pattern**, from the same input, and a reader can see the difference.
- Each guarantee holds by structure, whatever the model returns. A check placed before an action gets a second look.
- What is new here compared with the overlapping modules is stated, and is most of the code.
- Claims about a pattern cite a primary source that was actually opened. No text, code or diagrams from the Gulli book.
- Nothing speculative: no component, option or abstraction that no demo step or core test uses.
- Core tests read as a path through the lesson and would fail if the guarantee were removed. Trace each test's input
  through the broken version to check (routing's first C1 passed either way).
- Library APIs the plan relies on were checked in the docs or the jar, not recalled.
- It fits the size budget, the assigned ports and `CLAUDE.md`'s defaults (Temporal for waits and crashes, one local
  model, budget and step caps).
- Every endpoint that changes state or starts work (an approval, a run, a reset, a DELETE) refuses a Host other than
  127.0.0.1/localhost on its port, and those that take a body are JSON-only: a page in the user's browser can otherwise
  act through DNS rebinding, where JSON alone doesn't help (a rebound request is same-origin).

## What planners take from the modules before them

- The skeleton (gateway, `Run`, trace, adapters) is fixed in `routing-plan.md` section 7. Copy it; list what your module
  changes and why. Use its real names.
- Write the prompts, schemas and fixture texts in the plan, and probe them yourself before review. Two of the first
  plans failed review on an ordinary prompt, not on the pattern.
- Give the 4B what it needs in the prompt (the records in play) rather than a lookup tool it must remember to call.
- A known limit of the model that no demo step depends on is written down as a limit, not engineered around.

## Sharing the machine

One laptop (10 cores, 32 GB, one GPU, one local model) runs everything. Wrap every Gradle command, container start and
model call:

    "$MAIN/.claude/tools/machine-lock.py" build -- ./gradlew ...     # the one build slot
    "$MAIN/.claude/tools/machine-lock.py" probe -- python3 probe.py  # the model only: for what it answers, not how fast
    "$MAIN/.claude/tools/machine-lock.py" live  -- ./demo.sh         # the whole machine: demos, liveTest, anything timed

Builds run beside a probe; a live run gets the machine to itself. Commands that need the same thing start in the order
they arrived, except that builds and probes may pass a live run that has waited less than ten minutes. Hold a build slot for five minutes at most, and split mutation and stress runs into several commands: a live run waits
for every running build, and everything else waits behind it. Waiting can take longer than a foreground command may run, so start these in the background. Keep a `probe`
under about three minutes and queue at most one `probe` and one `build` at a time: three in a row from one agent held up everyone else. Only a
module's full demo may hold `live` longer. Builds can slow a probe down, so give its calls a generous timeout.
**Containers run on GitHub, not here.** One build runs at a time on this laptop (a second one fought the first over CPU
and Docker). A full build and every test that needs Postgres, Temporal or another container run in CI: send the
coordinator the hash. Locally: `plaintest.py` and live runs. A break that only a Spring or container test can catch
also goes to CI: commit it alone on a local branch `break/<slug>-<name>` on top of the commit it breaks, don't push,
and send the coordinator the branch and hash. The coordinator pushes it, runs CI, reports red or green and deletes the
remote branch. A local hold for a break only when CI can't show it (timing on this laptop, a demo).
GitHub's API allows 5,000 calls an hour for every tool and agent together: poll a run every minute or so, never
`gh run watch` on many runs at once (it polls every 3 s; two dozen at once used the hour up in minutes).

**Most tests need no Gradle, and then no lock either.** `plaintest.py` compiles every source set with plain `javac` and runs
the tests that need no Spring context and no containers, in seconds; with a list of deliberate breaks it applies each one
to a scratch copy and says whether a test notices. It names the classes it skipped: a break that stays GREEN there may
still be caught by one of those, so run those breaks through the lock. Run it before every commit.

    "$MAIN/.claude/tools/plaintest.py" agentic-patterns/<slug>                        # add --only RunTest to narrow it
    "$MAIN/.claude/tools/plaintest.py" agentic-patterns/<slug> --breaks breaks.json   # the format is in --help
    "$MAIN/.claude/tools/machine-lock.py" build -- "$MAIN/.claude/tools/plaintest.py" agentic-patterns/<slug> --classpath
                                                                                      # once, and when dependencies change

When a green build of a finished commit is all you are waiting for, send the coordinator the hash instead: CI builds the
whole repo in one to three minutes. Keep the local queue for deliberate breaks, stress runs and demos. Keep throwaway files in your own subfolder of the scratchpad, since agents share it. Build only your module (`:agentic-patterns:<slug>:build`).
Live runs use `caffeinate -i`, and pass the provider explicitly (the user's shell exports
`AGENT_MODEL_PROVIDER=anthropic`). Claude runs are opt-in, Haiku 5.5 only, at most $0.25 per module.

Stop what you start: the app, its containers, background jobs. Leave containers and processes you didn't start alone.

## Ports

| Module | App | Other |
|---|---|---|
| routing | 8092 | |
| parallelization | 8093 | |
| reflection | 8094 | |
| planning | 8095 | |
| goal-monitoring | 8096 | |
| resource-aware-optimization | 8097 | |
| guardrails | 8098 | |
| exception-handling-recovery | 8099 | Temporal 27237, UI 28237 |
| human-in-the-loop | 8110 | Postgres 25440, Temporal 27238, UI 28238 |
| mcp | 8111 | MCP HTTP server 8112 |
| a2a | 8113 | remote agent 8114 |
| gui-agent | 8115 | demo site 8116, driver 8117 |

All on 127.0.0.1. Checked against both repos on 2026-12-20 (the sibling's news-feed uses 8100-8103).

## Git

- Commit only your module's folder and your plan, plus the lines your module needs in `settings.gradle.kts` and
  `gradle/libs.versions.toml`. The coordinator owns the root `README.md`, `CLAUDE.md`, the catalogue, `tasks/todo.md`
  and this file: propose changes to those in your report.
- Worktrees start at `main`. If `git rev-parse --short HEAD` isn't the commit in your brief, run
  `git reset --hard <commit>` before anything else (the new worktree is clean).
- Don't push, merge or open pull requests: the coordinator does.
- The repository is public: no secrets, no personal details, no absolute home paths in the module's files.

## Reports

Short: what is done, what was verified and how (paste the decisive line, such as `BUILD SUCCESSFUL` and the test
counts), what failed or was skipped, deviations from the plan, main Java line count, and one thing about this process,
the skill or your brief that would have helped. Say plainly when something doesn't work.
