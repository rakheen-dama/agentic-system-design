# Handover: open items after PR #29 and PR #30 (written 2026-12-25)

**Closed 2026-12-25: nothing here is open.** Items 1, 2, 3 and 6 are done; the user dropped 4 and 5. The rest is kept as a
record.

For an agent starting fresh. Read `CLAUDE.md` and `tasks/lessons.md` first (the last three lessons come from this work),
then this file. `main` is at `70c044c`, clean, CI green. Nothing here is half-done: each item can be taken alone.

## What was just finished

- **PR #29**, `problem-breakdowns/code-review-bot`: plan, findings and review in `tasks/code-review-bot-plan.md`.
- **PR #30**, Claude's thinking in tool loops, in `evals`, `support-agent`, `personal-assistant` and
  `incident-investigation-agent`. Each module's `gateway/SignedThinking` sends a turn's signed thinking back only while
  everything before it is unchanged. Measured on the API (Haiku 5.5 and Sonnet 5.6, 2026-12-23):

  | Sent | Haiku 5.5 | Sonnet 5.6 |
  |---|---|---|
  | Thinking sent back, nothing before it changed | works | works |
  | Thinking left out | works | works |
  | Thinking sent back after the prompt or an earlier message changed | 400 | 400 |
  | `thinking: disabled` | works | 400 |

## Open items, in the order I'd take them

### 1. `ResponderUpdatesTest` depends on real time (free): DONE 2026-12-25
The test now waits for a heartbeat *after* the finding and lets earlier ones pass. It passes with the 3.5 s delay, and
fails when a finding is written twice, posted twice or never posted (each tried by breaking the code).
- **Where:** `problem-breakdowns/incident-investigation-agent`,
  `notify/ResponderUpdatesTest.respondersGetAnEarlyAssessmentThenOnlyNewFindings`.
- **Fault:** it expects INITIAL, FINDING, HEARTBEAT with a 2 s heartbeat. If the lead's second step takes longer than that,
  a HEARTBEAT comes before the FINDING.
- **Reproduce:** `Thread.sleep(3500)` in the lead's second scripted answer, right after `changes.set(...)`. It fails
  every time, also on code from before PR #30.
- **Watch out:** the lead's third answer waits for *any* HEARTBEAT, then reads the summarizer's call count. An early
  heartbeat ends that wait too soon, so loosening the order assertion alone isn't enough.
- **Done when:** it passes with the 3.5 s delay in place, and still fails if a finding is posted twice or never.

### 2. Shadow reviews in `code-review-bot` have no test (free): DONE 2026-12-25
`feedback/ShadowReviewTest`, with `scripted+no-graph` as the version under trial so that the two reviews end differently.
- **Where:** `intake/ReviewRequests.accept` makes a second review `<id>-shadow` when `agent.shadow-version` is set
  (`AGENT_SHADOW_VERSION`); `GET /shadow` in `feedback/LearningController` compares the two. The benchmark test shows
  that EVAL reviews can't post; nothing runs the SHADOW path.
- **Done when:** a test with a shadow version set shows one mention making two reviews of the same commits, one posted
  review, no publication for the shadow, a budget of its own, and both outcomes in `GET /shadow`. The version `scripted` is
  enough; the property needs a Spring context of its own.

### 3. `evals` and `personal-assistant` on Claude with thinking on (paid, cents): DONE 2026-12-25
Both ran on Haiku 5.5: no 400, thinking after tool calls, no reply cut off, and saved thinking counted as sent back;
$0.0103 in all (63 calls). Results are in both READMEs; `evals` has a new version, `v2-haiku-think`. All 12
`personal-assistant` trials are graded as failed: in the nine whose replies were printed, Claude asked for details and the
scripted user can't answer. Nothing below needs running again; it is how the runs were planned.
- **personal-assistant:** `AssistantLiveTest` with `AGENT_MODEL_PROVIDER=anthropic` and `agent.thinking.agent=true`
  (`AGENT_THINKING_AGENT=true`). Budget: `AGENT_BUDGET_USD` per task.
- **evals:** `v2-think` in `versions.yaml` runs on Ollama. Add a version with `provider: anthropic`, `claude-haiku-5-5`,
  `think: true`; adding one is a visible change to the module, so say so. Budget: `EVALS_RUN_BUDGET_USD`.
- **Look for:** no 400, and reasoning tokens above 0 on calls after the first tool call. `reply-tokens` is 1024 in
  personal-assistant and thinking counts against it: check for replies cut off at the limit (`LENGTH`).
- **Done when:** both ran, and the result is in each README with the model, the cost and the date.

### 4. The four modules on Sonnet 5.6 (paid; needs code first): DROPPED 2026-12-25
The user's decision: no lesson needs it, and `code-review-bot` already runs Sonnet. The notes below hold if it comes back.

It won't work by changing the model name:
- Sonnet rejects `thinking: disabled`, and many calls send it: routers, judges, memory, summarizers, `evals`' default
  versions. The adapter has to leave thinking on (low effort) for models that can't turn it off, or refuse at startup.
- `claude-sonnet-5-6` has no entry under pricing in these modules. `code-review-bot`'s `application.yaml` has one
  ($2 / $10 per million tokens, read 2026-12-23): check the price again.
- **Ask the user first whether they want it at all.** No lesson needs Sonnet in these modules.

### 5. A harder benchmark for `code-review-bot` (paid, a design task): DROPPED 2026-12-25
The user's decision: the module is finished without it, and its README says what the 12 cases don't show. If it comes back,
a few changes that look like bugs but aren't would test the verifier in the existing repository; the graph needs a larger one.

The 12 cases are too easy for Claude: 24 of 24 bugs found, the verifier removed nothing, and the code graph made no
measurable difference. Showing what those two are worth needs a larger codebase (many methods sharing a name, callers
several files away) and changes that look like bugs but aren't.
- Prove each answer by running it, as `BenchmarkTruthTest` does. The user approves the cases as a set before any score is
  reported. Never tune prompts on held-out cases.
- **Plan it with the user first.** Main code is 6.5k lines, of a 7.5k budget.

### 6. Merged branches (ask first): DONE 2026-12-25, deleted locally and on GitHub
`fix/claude-thinking-in-tool-loops` and `problem-breakdowns/code-review-bot` went with the user's OK, and so did
the branches of PR #31 and #32.

Older follow-ups from other modules are in `tasks/todo.md`. (The flaky `ApproveVoidRaceTest` was fixed on 2026-12-25: a void
landing between an approval and its answer makes the answer VOIDED, which is right; the test didn't allow for it.)

## Rules the user set

- **API key:** only the application under test gets one, passed to that one command; everything else runs without it
  (`env -u ANTHROPIC_API_KEY`). The project memory note `live-run-credentials` says how. Never print it.
- **Paid runs:** say the cap and the estimate before, the cost after. Save results as the run goes, and give it a time limit
  well above its expected length (a tight one lost $0.84 of calls).
- **Commits and PRs:** when the user asks. Merging always needs their word.
- **CodeRabbit:** check every comment against the code; at most two rounds, a third only for Major or Critical. It has
  skipped the second commit of the last two PRs.
- **No builds or tests while a live run is measuring.** The user's other projects also run on this Mac: compare a timing
  failure with `main` under the same load before calling it flaky.
- The repository is public: no key names' locations, account details or paid course text in it.
