# Handover: agents-and-harnesses rebuild (2026-12-13)

Read this, then `tasks/agents-and-harnesses-plan.md` (the agreed plan, with the user's decisions at the top),
`CLAUDE.md` and `tasks/lessons.md` (the last four lessons came out of this work).

## Where things are

- **Branch:** `core-concepts/agents-and-harnesses-rebuild`, from `main`. Commit `f010658` holds the lessons and
  the plan.
- **The first build:** a demo patched towards production, judged unusable by the user. It is archived on tag
  `archive/agents-and-harnesses-v1`. PR #3 was closed unmerged; its old Docker volume and container are deleted.
  Reuse its fixtures and findings (README, live runs), never its design. Read it with
  `git show archive/agents-and-harnesses-v1:<path>`.
- **WP0 (contracts + skeleton): done**, commit `af0791c`. The build is green: 1 wiring test, 25 hardening tests.
  `bootRun` was checked against a real dev server. The "WP0 findings" section of the plan records:
  - Temporal's dev-server volume goes at `/home/temporal`; `/data` is root-owned and unwritable for uid 1000.
  - A sandbox running as uid 65534 can write bind mounts on Docker Desktop.
  - All 24 contract records survive Temporal's Jackson 2 payload converter.
  - Small contract additions: `WorkspaceRef.editsRunId`, `Decision.decidedBy` is a `Requester`, `publish(key,
    Proposal, approvedBy)`, `recordTask` at seq 0.

### What WP1-WP6 agents must be told (from WP0's report)
- Every skeleton bean is a `@Fallback`. A plain `@Component` implementing the same port, activity interface or
  `WorkflowRegistrar` replaces it. WP6 must provide a `WorkflowRegistrar`; WP7 deletes `skeleton/`.
- `ScriptedModel` (src/test) is the `@Primary` test model; don't build a second DSL. It covers `calls`, `says`,
  `finishes`, `garbled`, `fails`, `slowUntilCancelled` and `failAfter`. Tool-call ids are `call_<turn>_<n>`.
- WP2: the model activity must heartbeat and interrupt the adapter call on cancellation (the slow fault only stops
  when interrupted). Seq numbering: with harness notes, the notes are recorded at `seq` and the reply at `seq + 1`.
- Activity types carry name prefixes (`ToolRun`, `ModelNextTurn`, and so on). Tool arguments:
  `finish_task {"summary"}`, `investigate {"question"}`.
- WP3 and WP4 may read `tools/ProdLogs.java` and `sandbox/TestRunner.java` from the archive tag for reference.
- `Workers.kill()` and `start()` simulate a crash in tests, and time skipping works (a 3-day timer took 355 ms).

## Next steps

1. ~~Review WP0~~ (done: contracts frozen at `af0791c`; change them only in WP7).
2. **Run WP1-WP6 in parallel**, one sub-agent each, each in its own git worktree (Agent tool,
   `isolation: "worktree"`) branched from the WP0 commit, so half-built packages can't break each other's
   builds. Brief each agent with:
   - its row of plan section 7;
   - the contracts it builds against;
   - "own only your package; build and test green; commit; report in 30 lines or fewer".

   Then merge the worktree branches (the packages own disjoint files).
3. **WP4 (sandbox & verifier) must also do this**, from a security review of the archived build: javac doesn't
   tie a file's folder to its package, so a file under `src/shop` can declare `package harness;` and put a
   stand-in class beside the probe, or obscure `java.lang.System` and `shop.Checkout`.
   - Compile the agent's sources on their own, into their own output directory.
   - Refuse the check if any source declares a package other than `shop`, or if any type is named `java`,
     `shop` or the probe's package name.
   - Compile the probe separately, against only that output, with fully qualified names and no imports.
   - Hardening test: a stand-in class declared that way comes out NOT_FIXED.
4. **WP7 (integration + core tests C1-C16), then WP8** (liveTest against Ollama, demo.sh including crash and
   wait-restart, suite, README with "Laptop vs production", root README row, CLAUDE.md "Current state").
5. **Section 8 of the plan** (CLAUDE.md and skill wording) is a *proposal*: show it to the user, never apply it
   without their OK.
6. **Push and open a PR only when the user asks.** Assess every CodeRabbit and security-review comment for truth.
   Fix what serves the guarantees; document the rest as limits. Stop and re-plan if review keeps finding narrower
   races in one area.

## What the user wants (from this session)

- **The production end state of the harness**, made solid by structure, within laptop limits. Not a demo, and not
  the path to get there. "The harness must be correct whatever the model does."
- **Few core tests** that walk the reader through the lesson in order, named after the scenario or the lesson's
  claim, camelCase like the other modules. Mechanics are extra asserts. Hardening tests stay separate
  (`src/hardeningTest`) and are kept only when needed.
- **Check in before big design changes.** Present a plan or options with a recommendation and wait. Keep
  messages concise.
- **Sub-agents do the building**; the main session coordinates and reviews, to save its context.
