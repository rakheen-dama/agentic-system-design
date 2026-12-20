# Building the agentic patterns: how the agents work together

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
3. **Build.** A builder works in its own worktree and branch `agentic-patterns/<slug>`, and commits as it goes.
4. **Code review.** A fresh agent reviews the code against the approved plan. Every finding is assessed; true ones are
   fixed.
5. **Live run, then docs.** Demo and `liveTest` on `qwen3.5:4b`, results into the module README.
6. **Integration.** The coordinator updates the shared files and opens the pull request.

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
- Core tests read as a path through the lesson and would fail if the guarantee were removed.
- Library APIs the plan relies on were checked in the docs or the jar, not recalled.
- It fits the size budget, the assigned ports and `CLAUDE.md`'s defaults (Temporal for waits and crashes, one local
  model, budget and step caps).

## Sharing the machine

One laptop (10 cores, 32 GB, one GPU) runs everything. Wrap every Gradle command, container start and live run:

    "$MAIN/.claude/tools/machine-lock.py" build -- ./gradlew ...
    "$MAIN/.claude/tools/machine-lock.py" live  -- ./demo.sh

Two builds run at a time; a live run gets the machine to itself. Waiting in the queue can take longer than a
foreground command may run, so start these in the background. Build only your module (`:agentic-patterns:<slug>:build`).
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
| human-in-the-loop | 8100 | Postgres 25440, Temporal 27238, UI 28238 |
| mcp | 8101 | MCP HTTP server 8102 |
| a2a | 8103 | remote agent 8104 |
| gui-agent | 8105 | demo site 8106, driver 8107 |

All on 127.0.0.1.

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
