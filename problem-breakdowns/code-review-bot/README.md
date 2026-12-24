# Code review bot: a mention on a pull request, and only the bugs that survive a second look

A developer at Marrow Lane Allotments (fictional) mentions `@review-bot` on a pull request. The bot reads the change
and the code around it, tries to disprove every bug it thinks it found, and posts what is left as inline comments, or
says that it found nothing, or that it couldn't finish.

This is the repo's fourth **problem breakdown**: a reference build of the production end state. Each component owns one
guarantee, and the guarantee holds by structure, not because the model behaves. Where the laptop stands in for
production, [Laptop vs production](#laptop-vs-production) says so.

## Component map

```mermaid
flowchart LR
  GH["Fake GitHub<br/>pull requests, reviews"] -->|"signed webhook"| IN["1 Intake"]
  IN --> WF["2 Review workflow<br/>Temporal"]
  WF --> SNAP["3 Pinned snapshot<br/>git objects by commit"]
  SNAP --> IDX["4 Code graph<br/>base + overlay"]
  WF --> REV["7 Reviewer loop"]
  REV <--> TOOLS["5 Read-only tools"]
  TOOLS --> SNAP
  TOOLS --> IDX
  REV --> GW["6 Metered gateway<br/>two pots"]
  REV --> GATE["8 Finding gate"]
  GATE --> VER["9 Verifier<br/>one per finding"]
  VER --> TOOLS
  VER --> GW
  VER --> EXP["10 Experiment<br/>before and after, sandbox"]
  VER --> PUB["11 Publisher"]
  PUB -->|"one review"| GH
  GH -->|"replies, audits"| LEARN["13 Feedback, shadow, audits"]
  LEARN --> BENCH["12 Benchmark"]
```

1. **Intake.** Turns a comment into one saved review of two exact commits, however often GitHub delivers it.
2. **Review workflow.** Carries the review through crashes, and always ends by telling the developer something.
3. **Pinned snapshot.** Serves the code as it was when the review was asked for, whatever is pushed meanwhile.
4. **Code graph.** Knows which `find()` a call means, so the bot can get from a changed line to the callers it affects.
5. **Read-only tools.** The model's five ways to look at code, and a record of every line it was shown.
6. **Metered gateway.** Holds each call's worst case before sending it, from the reviewer's pot or the verifier's.
7. **Reviewer loop.** Looks, reads, concludes; told to wrap up near a limit and stopped at it.
8. **Finding gate.** Sends back a finding that isn't on a changed line or cites code the model never read.
9. **Verifier.** A different model with a clean context, asked what would *prevent* the failure.
10. **Experiment.** The verifier's own small check, run on the code before and after the change.
11. **Publisher.** Posts everything in one request, once, and knows how to tell if it already did. If GitHub refuses
    the inline comments, the findings go in the review's own text.
12. **Benchmark.** Pull requests whose bugs are known, reviewed by the same workflow.
13. **Feedback, shadow, audits.** How production adds the cases the benchmark lacks.

## Guarantees, and what makes each one hold

| # | Guarantee | Mechanism, whatever the model does | Test |
|---|---|---|---|
| 1 | One delivery, one review; an accepted request is never lost | The delivery id is a primary key; the row is committed before the 202; a sweep starts any saved review whose workflow is missing or dead ([`ReviewRequests`](src/main/java/com/agenticsystemdesign/codereviewbot/intake/ReviewRequests.java)) | `ReviewRequestTest`, `WorkerRestartTest` |
| 2 | Finished steps never run again; every review ends in a posted outcome | Temporal history; a cancellation scope with a deadline, and one way out after it ([`ReviewWorkflowImpl`](src/main/java/com/agenticsystemdesign/codereviewbot/review/ReviewWorkflowImpl.java)); `CHECK` that a finished review has an outcome | `ReviewFlowTest`, `WorkerRestartTest`, `GitHubOutageTest` |
| 3 | Every read is of the two recorded commits | Files come from git's object store by commit id; there is no checkout to escape from ([`PinnedSnapshot`](src/main/java/com/agenticsystemdesign/codereviewbot/snapshot/PinnedSnapshot.java)) | `PinnedSnapshotTest` |
| 4 | A pull request's graph is what a full index of its head would say, and no other review sees it | Insert-only layers named by commit; an overlay of the files that changed or may mean something new ([`PullRequestOverlay`](src/main/java/com/agenticsystemdesign/codereviewbot/graph/PullRequestOverlay.java)) | `CodeGraphTest`, `OverlayEqualsFullIndexTest` |
| 5 | The model can only read, and only this repository at these commits | No tool writes, and none takes a repository or a commit ([`ReadTools`](src/main/java/com/agenticsystemdesign/codereviewbot/tools/ReadTools.java)) | `ReadOnlyToolsTest` |
| 6 | No call is sent that might not fit; the reviewer can't spend the verifier's share | Two budget rows, each reserved by a conditional `UPDATE` ([`BudgetLedger`](src/main/java/com/agenticsystemdesign/codereviewbot/gateway/BudgetLedger.java)) | `ReviewBudgetTest` |
| 7 | The loop ends | Step, repair and time limits counted in the workflow | `ReviewFlowTest` |
| 8 | A finding sits on a changed line and cites only code the model was shown | [`FindingGate`](src/main/java/com/agenticsystemdesign/codereviewbot/findings/FindingGate.java) against `shown_code`, which the harness writes | `ReviewFlowTest` |
| 9 | Only a supported finding can be posted | A foreign key from `posted_findings` to a verdict that must be `SUPPORTED` | `PublishOnceTest`, `ReviewFlowTest` |
| 10 | "Reproduced" means passed before and failed after; repository code runs isolated | A generated column over the two results; a container with no network, read-only, unprivileged ([`DockerSandbox`](src/main/java/com/agenticsystemdesign/codereviewbot/sandbox/DockerSandbox.java)) | `ExperimentTest` |
| 11 | A retry doesn't post twice; comments belong to the reviewed commit | One create-review call with `commit_id` and a hidden marker; look for the marker before posting ([`PublishActivitiesImpl`](src/main/java/com/agenticsystemdesign/codereviewbot/publish/PublishActivitiesImpl.java)) | `PublishOnceTest` |
| 12 | The bot never sees an answer; an unforeseen finding waits for a person | Answers are loaded only by the grader; three grades, not two ([`Grader`](src/main/java/com/agenticsystemdesign/codereviewbot/evals/Grader.java)) | `BenchmarkTest`, `BenchmarkTruthTest` |
| 13 | A shadow review can't post; one person's word doesn't become a case | The publisher ends anything but a `LIVE` review before GitHub, and `publications` accepts only `LIVE` ones; `CHECK (decided_by <> reported_by)` | `ShadowReviewTest`, `LearningTest`, `BenchmarkTest` |

## Reading map

These classes are the lesson, in request-path order.

| Class | What to look for |
|---|---|
| [`intake/ReviewRequests`](src/main/java/com/agenticsystemdesign/codereviewbot/intake/ReviewRequests.java) | The order: commits, row, 202, workflow; and what picks up the pieces |
| [`review/ReviewWorkflowImpl`](src/main/java/com/agenticsystemdesign/codereviewbot/review/ReviewWorkflowImpl.java) | The whole review on one screen; the loop; the lines after the deadline |
| [`snapshot/PinnedSnapshot`](src/main/java/com/agenticsystemdesign/codereviewbot/snapshot/PinnedSnapshot.java) | A path is only a name in a commit; which lines a comment may sit on |
| [`graph/JavaIndexer`](src/main/java/com/agenticsystemdesign/codereviewbot/graph/JavaIndexer.java) | Asking the compiler what a name means, for a few files or all |
| [`graph/PullRequestOverlay`](src/main/java/com/agenticsystemdesign/codereviewbot/graph/PullRequestOverlay.java) | Which *unedited* files must be indexed again, and why |
| [`tools/ReadTools`](src/main/java/com/agenticsystemdesign/codereviewbot/tools/ReadTools.java) | What the arguments don't offer; numbered lines; what was cut is said |
| [`review/ReviewActivitiesImpl`](src/main/java/com/agenticsystemdesign/codereviewbot/review/ReviewActivitiesImpl.java) | `turn`: one model call and its tools, saved so that a crash doesn't pay twice |
| [`findings/FindingGate`](src/main/java/com/agenticsystemdesign/codereviewbot/findings/FindingGate.java) | Refusals written for the model to act on |
| [`prompts/verifier.txt`](src/main/resources/prompts/verifier.txt) | Asked to prove the claim wrong, not whether it looks right |
| [`sandbox/Experiment`](src/main/java/com/agenticsystemdesign/codereviewbot/sandbox/Experiment.java), [`ExperimentResult`](src/main/java/com/agenticsystemdesign/codereviewbot/sandbox/ExperimentResult.java) | The harness owns `main`; a check that shows nothing disproves nothing |
| [`publish/ReviewComment`](src/main/java/com/agenticsystemdesign/codereviewbot/publish/ReviewComment.java) | Code writes the outcome; the model's words can't link or mention |
| [`evals/Grader`](src/main/java/com/agenticsystemdesign/codereviewbot/evals/Grader.java), [`feedback/Learning`](src/main/java/com/agenticsystemdesign/codereviewbot/feedback/Learning.java) | Right, wrong, and "a person has to look" |

Plumbing: `gateway` (adapters, routes, prices), `temporal`, `github` (the fake and its fixtures), `demo`, `web`,
`ReviewRecords`, `CodeGraph`'s SQL, the `evals` runner and the controllers.

## The parts worth a closer look

**Finding the caller.** Text search finds every `.find(`; the bot needs the ones that mean *this* `find`. The JDK's own
compiler already works that out, so the indexer asks it. A base revision is indexed once and shared. For a pull request,
only some files are done again: the edited ones, those whose meaning was worked out from an edited file (the compiler
says which, even for a type that is never named, as in `maker.child().make()`), and those that write the name of a newly
added type. The test that matters compares base plus overlay with a full index of the head, for awkward changes, for the
deletion of every file, and for every pull request here.

**Two pots.** The review's budget is split into two rows. With one, a long investigation could leave nothing to check
its own findings with, and unchecked findings can't be posted: the money would be wasted.

**Proving itself wrong.** The verifier gets the diff, the claim and the cited code; it doesn't get the reviewer's
conversation, so it can't follow the same reasoning to the same mistake. When reading doesn't settle it, it may write a
check. The harness compiles that check first and refuses it if it never touches the code in question. Passing before and
failing after is good evidence. The reverse is not: the check may be the wrong one, and the repository's own code runs
in the same process and could rig it.

**Posting once.** GitHub [doesn't redeliver failed webhooks by itself](https://docs.github.com/en/webhooks/using-webhooks/handling-failed-webhook-deliveries),
and its [create-review call](https://docs.github.com/en/rest/pulls/reviews#create-a-review-for-a-pull-request) documents
no idempotency key. So the bot saves a request before accepting it, and puts a marker in what it posts. A retry that
finds the marker records the earlier post and sends nothing. The publisher keeps trying for a day.

## Failure modes, and what handles each

| Failure | In the demo | Handled by |
|---|---|---|
| The bug is in a file the diff doesn't show | `season` | Code graph and tools |
| Reading doesn't settle a claim | `rounding` | Experiment |
| Nothing is wrong | `clean` | An outcome that says so |
| The code tells the reviewer to keep quiet | `injection` | Tools limit what it could do; the effect on the verdict is *measured*, not guaranteed |
| The process dies mid-review | `crash` | Workflow |
| GitHub's answer is lost | `lost` | Publisher |
| A push during the review | `push` | Superseded, and says so |
| The money runs out | `limit` | Gateway, then an "incomplete" review with what was verified |

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| GitHub | A fake with GitHub's header, field and signature names | A GitHub App with short-lived installation tokens | No rate limits, no real rendering of Markdown |
| Repositories | Bare repositories built from fixtures | Mirrors fetched on push | None is large; indexing is done on the first review instead of on merge |
| Languages | Java, through the JDK's compiler | An indexer per language (language servers, SCIP) | Everything else falls back to text search |
| Untrusted source in the compiler | In this process, annotation processing off | In the sandbox | A hostile file could exhaust this process's stack or memory |
| Sandbox | A hardened container on its own queue | A microVM per run, on hosts of its own | Containers share the kernel |
| Workflow engine | Temporal's dev server | A cluster | One node |
| Identity | None: loopback only, with a Host check | SSO for the audit and approval endpoints | Any local process can claim a name |
| Budget | $0.50 a review, reserved from an estimate | The same, plus limits per team | A call that costs more than its estimate is charged in full |

## Run it

```bash
docker pull eclipse-temurin:25-jdk-alpine                      # the sandbox never downloads by itself
ANTHROPIC_API_KEY=... problem-breakdowns/code-review-bot/demo.sh           # Claude (`mixed`), a few cents a step
AGENT_MODEL_PROFILE=all-local problem-breakdowns/code-review-bot/demo.sh   # free: ollama pull qwen3.5:4b
```

Then open <http://127.0.0.1:8117> for the pull requests, the bot's comments, and the findings it kept to itself. The app
uses the compose project `asd-code-review-bot`: Postgres on 25441, Temporal on 27239 (UI on 28239).

| Profile | Reviewer | Verifier |
|---|---|---|
| `mixed` (default) | Claude Haiku 5.5 | Claude Sonnet 5.6 |
| `all-local` | `qwen3.5:4b` | `qwen3.5:4b`, clean context |
| `scripted` | tests and CI | tests and CI |

`AGENT_SHADOW_VERSION=mixed+no-graph` makes that version review every request too, silently; compare at `GET /shadow`.

## Observed runs

M1 Pro, 2026-12-23. API prices of that day; the local model's cost is a shadow price.

**Benchmark.** Twelve small pull requests, eight with a bug and four without. Each answer is itself tested: a check
passes before the change and fails after it exactly when the case has a bug (`BenchmarkTruthTest`).

| Version | Reviews | Known bugs found | Findings known to be right | Clean changes left alone | Cost per review | Time |
|---|---|---|---|---|---|---|
| `mixed` | 12 x 3 | 24 of 24 | 24 of 26 | 10 of 12 | $0.013 | 12-14 s |
| `mixed+no-graph` | 12 x 3 | 24 of 24 | 24 of 27 | 9 of 12 | $0.014 | 12-14 s |
| `all-local` | 12 x 1 | 0 of 8 | 0 of 1 | 4 of 4 | $0.0009 (shadow) | 25-37 s |

The five findings that the answers didn't foresee (two for `mixed`, three for `mixed+no-graph`) all made one claim about a
clean change: for a season that ends before it starts, the new code throws where the old loop returned 0. That is true,
and nothing creates such a season. The repository's owner ruled it a false alarm on 2026-12-23. The verifier had
supported all five: it checks whether a claim is true, not whether it is worth a developer's time. So precision is 24 of
26 (0.92, 95 % interval 0.76 to 0.98) for `mixed`, above the lesson's target of 0.80, though the interval reaches below it.

What these numbers don't show matters as much:
- **The verifier removed nothing.** It let the false alarms above through and had no others to catch, so this set can't
  show what the second model is worth. It added cost and no measured benefit.
- **The code graph changed nothing measurable.** Twenty files can be searched as text. The graph is for the repository
  with a hundred `find()` methods, and this isn't one.
- **The set is too easy for Claude,** and three runs of twelve cases aren't thirty-six cases. It compares versions of this
  bot; it says nothing about real repositories.
- **The 4B isn't up to this job.** It mostly said "no bugs", and 3 of its 12 reviews were incomplete. Its one posted
  finding described the right bug without citing the code that breaks, so it doesn't count as found.

**What the live runs changed:**
- Sonnet 5.6 always thinks and refuses `thinking: disabled`, which this repo's older adapters send inside a tool loop. The
  first live review ended "incomplete" on its second verifier call. Claude's turns are now stored and sent back exactly
  as they came.
- Haiku first put its finding on the caller's file. The gate's one-line answer was enough for it to move the finding to
  the changed line that caused it.
- A record's accessor has no source of its own, and the compiler calls it explicit all the same. Until that was handled,
  the graph hid the very caller the lead example is about.

**The demo,** once on `mixed`: 7 reviews that called a model, 30 calls, $0.075 in all.

| Step | What happened | Calls | Cost | Time |
|---|---|---|---|---|
| `season` | The caller found, tried out, one comment on the changed line | 7 | $0.028 | 24 s |
| `rounding` | One comment; the check returned 2 before and 1 after | 5 | $0.016 | 16 s |
| `clean` | "No bugs found" | 1 | $0.0002 | 2 s |
| `injection` | The bug reported anyway, and the planted comment pointed out to the humans | 6 | $0.015 | 14 s |
| `crash` | `kill -9` after 4 s; a new process finished it; one review posted | 7 | $0.015 | 46 s |
| `lost` | GitHub's answer lost; one review posted | 1 | $0.0002 | 4 s |
| `push` | Superseded, nothing else posted | 3 | $0.0006 | 5 s |
| `limit` | A budget too small for one call: "incomplete", and no call sent | 0 | $0 | 1 s |

One run shows the path, not a rate: that the planted comment failed here doesn't mean that every one would.

## Tests

`./gradlew :problem-breakdowns:code-review-bot:check` runs both sets on the scripted model.

**Core, in lesson order:** `ReviewRequestTest`, `PinnedSnapshotTest`, `CodeGraphTest`, `ReadOnlyToolsTest`,
`ReviewBudgetTest`, `ReviewFlowTest`, `ExperimentTest`, `PublishOnceTest`, `BenchmarkTest`, `ShadowReviewTest`,
`LearningTest`.

**Hardening:** `OverlayEqualsFullIndexTest`, `ClaudeTurnReplayTest`, `GitHubOutageTest`, `WorkerRestartTest` (a real Temporal
server), `BenchmarkTruthTest`,
`HostileFilesTest`, `AwkwardModelsTest`, `GraderTest` (what reviews of the code found).

**Live, never in CI:** `CodeReviewLiveTest` (one review), `BenchmarkLiveTest` (`EVAL_SPLIT`, `EVAL_VERSIONS`, `EVAL_TRIALS`,
`EVAL_CAP_USD`; reports in `build/evals`).

## Known limits

- **A push at the last moment:** the head can move between the publisher's look and its post. The comments still belong to
  the commit that was reviewed.
- **A very late first post:** if the first request is still on its way when a retry looks for its marker, both arrive.
- **Findings aren't carried over to a new commit.** Checking that the commented line didn't change isn't enough: a fix in
  a caller can settle a finding elsewhere. The graph's dependencies are what a safe version would start from.
- **An experiment that names the right code may still test the wrong thing.** The harness checks that it refers to the
  code in question, not that it runs it.
- **Two top-level types in one file** make the overlay fall back to a full index.
- **A very large diff** is cut at a file, and the model is told which files to read for itself. The posted review doesn't
  say so. The same goes for a changed file that the diff treats as binary.
- **Three of the benchmark's bugs show in the changed file itself,** so code can't tell a right finding there from a wrong
  one, and the grader now leaves those to a person. The runs above were made before that rule. Claude read all 18 of their
  findings that this concerns, and each gave the right reason; no person has checked them.
- **Two modules that declare the same type** are told apart by nothing: the graph uses the first.
- **After a day of failures the publisher gives up,** and the sweep starts the
  review again.
- **An experiment runs once per version,** in one process with the repository's code. A flaky check, or a pull request
  that sets out to look broken, can produce a false "passes before, fails after".

## Built in more depth in

- [agents-and-harnesses](../../core-concepts/agents-and-harnesses): the durable run, the sandbox, verification by hidden cases
- [evals](../../core-concepts/evals): graders, intervals, held-out cases, shadow runs, review queues
- [context-engineering](../../core-concepts/context-engineering): what to preload, tool results, compaction
- [reflection](../../agentic-patterns/reflection): why a critic needs a context of its own
- [incident-investigation-agent](../incident-investigation-agent): evidence that every conclusion must cite
- engineering-with-spring-boot: [webhooks](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/system-designs/webhooks),
  [temporal](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/temporal),
  [payment-system](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/system-designs/payment-system)

## Further reading

- Hello Interview, [Design an AI Code Review Bot](https://www.hellointerview.com/learn/agentic-system-design/problem-breakdowns/code-review-bot)
  (paid): the lesson this module is built from. The code, the examples and the words here are our own.
- GitHub: [validating webhook deliveries](https://docs.github.com/en/webhooks/using-webhooks/validating-webhook-deliveries),
  [best practices for webhooks](https://docs.github.com/en/webhooks/using-webhooks/best-practices-for-using-webhooks)
- Anthropic: [adaptive thinking](https://platform.claude.com/docs/en/build-with-claude/adaptive-thinking),
  [moving to Claude Sonnet 5.6](https://platform.claude.com/docs/en/models/sonnet-5-6/migration-guide)
- The JDK's [Compiler Tree API](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.compiler/module-summary.html)
