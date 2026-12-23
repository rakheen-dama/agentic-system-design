# Plan: problem-breakdowns/code-review-bot

Agreed 2026-12-23. Lesson: Hello Interview, Agentic System Design, Problem Breakdowns, "Design an AI Code Review Bot"
(paid; summarised in the chat, never copied). Branch `problem-breakdowns/code-review-bot`.

## 0. Decisions (user's OK, 2026-12-23)

- **Models:** profile `mixed` is the default: reviewer Claude Haiku 5.5, verifier Claude Sonnet 5.6. `all-local`: both
  `qwen3.5:4b` (verifier in a clean context). `scripted`: tests and CI. Reads `AGENT_MODEL_PROFILE`, not
  `AGENT_MODEL_PROVIDER`. No credential for an Anthropic role = startup fails; no silent fallback.
- **API key:** only the bot under test gets one, passed to that one command, under the caps below.
- **Fake GitHub only**, with GitHub's header names, field names and signature.
- **Benchmark PRs and expected bugs:** drafted by Claude, approved by the user as a set BEFORE any precision or recall
  number is reported.
- Budgets: $0.50 per review, $5 per full eval run. Context 32K (Claude), 16K (local). Thinking on for Claude, off for 4B.
- Size budget ~7,500 lines of main code; report the count after each wave.
- Left out: reusing findings across new commits (README says why the commented line alone isn't enough).

## 1. Module

Package `com.agenticsystemdesign.codereviewbot`; app 127.0.0.1:8117; compose `asd-code-review-bot`: Postgres 18.7 on
127.0.0.1:25441, Temporal dev server gRPC 27239, UI 28239. New library: JGit 8.0.0.202612020050-r (check on Java 25;
fall back to 7.8.1). World: Marrow Lane Allotments (plots, seasons, rents, waiting list).
Lead example: `Season.end()` becomes inclusive; `RentCalculator` charges a day too few; `SeasonCalendar` copes itself.

## 2. Components, guarantees, tests

| # | Component | Package | Guarantee | Mechanism | Test |
|---|---|---|---|---|---|
| 1 | Intake | `intake` | One delivery, one review; an accepted request is never lost | HMAC; write permission; `delivery_id` PK; row before 202; sweep starts reviews with no workflow | C1 |
| 2 | Review workflow | `review` | Finished steps never rerun; every review ends in a posted outcome | Temporal; one exit rendering findings / no bugs / incomplete / superseded | C2, H1 |
| 3 | Pinned snapshot | `snapshot` | Reads only the recorded base or head | JGit object reads by SHA, no checkout | C3 |
| 4 | Code graph | `graph` | PR graph = full index of head; shared base graph never changes | javac Trees (`-proc:none`); insert-only base rows by commit; overlay per PR | C4, H2 |
| 5 | Tools | `tools` | Read only, this repo at these commits | no repo or commit argument exists; deny by default | C5 |
| 6 | Gateway | `gateway` | Spend never passes the cap; reviewer can't use the verifier's share | two pots, conditional UPDATE before the call | C6 |
| 7 | Reviewer loop | `review` | Ends within step, time and money limits | counters in the workflow | C7 |
| 8 | Finding gate | `findings` | On a changed line; cites only code it was shown | diff lines; ranges recorded by the harness | C8 |
| 9 | Verifier | `verify` | Only SUPPORTED findings can be posted | FK from the publish table to a SUPPORTED verdict | C9 |
| 10 | Experiment | `sandbox` | REPRODUCED = passed on base, failed on head; not reproduced never disproves | hardened container, both revisions | C10, H3 |
| 11 | Publisher | `publish` | One review per request, against the reviewed commit | one create-review call with `commit_id` and a marker; read back before a retry | C11, H4 |
| 12 | Benchmark | `evals` | Answers hidden from the bot; unexpected finding not called false until a person checks | separate loading path; adjudication queue; Wilson intervals | C12 |
| 13 | Feedback, shadow, audit | `feedback` | Shadow can't post; a reply becomes a case only after review | shadow run has no publisher; CANDIDATE state | C13 |

Known gaps for the README: head can move between check and post (`commit_id` still pins the comment); a very late first
post can duplicate (GitHub documents no idempotency key); PR code can forge an experiment's pass.

## 3. Work packages

- Status 2026-12-23: a signed mention goes in and one review comes out, on the scripted model and live on Claude.
  Tests: 18 core, 22 hardening, 1 live.
- Findings to keep for the README:
  - Live, lead example, `mixed` (Haiku 5.5 reviews, Sonnet 5.6 verifies): FINDINGS in 18.8 s, 7 calls, $0.0180. The
    right bug, on the changed line, citing RentCalculator:19; SeasonCalendar left alone. One run, not a pass rate.
  - The run before it ended INCOMPLETE ($0.0095): Sonnet 5.6 rejects `thinking: disabled`, which this repo's adapters send
    inside a tool loop. Claude's turns are now stored and replayed as they came. The other modules' adapters would fail the
    same way on Sonnet 5.6.
  - Haiku first put the finding on the caller's file; the gate's message was enough for it to move it to the changed line.
  - javac calls a record's implicit accessor EXPLICIT: only "has no tree" tells it apart (it hid the lead example's caller).
  - Backslash escapes don't make model text safe in Markdown (its own backslash undoes them); entities do.
  - Benchmark on `mixed`, 2026-12-23, 12 cases x 3 trials (reports in build/evals): recall 24/24; 24 findings right, 2 not
    foreseen (both calendar-stream; the user ruled them false alarms: precision 24/26); clean changes left alone 10/12; 0 incomplete; mean
    $0.013 and 12-14 s per review. `mixed+no-graph`: recall 24/24, 3 not foreseen, $0.014. All 5 unforeseen findings
    make one claim: datesUntil throws for a season that ends before it starts, where the loop returned 0.
  - On these cases the verifier removed nothing and the graph changed nothing measurable: the set is too easy for Haiku,
    and the repository small enough for text search. Say so; don't claim a benefit.
  - API spend so far $1.90, of which $0.84 was lost to a time limit set too tight.
- Final demo on `mixed`, 2026-12-23: every step as planned, 30 calls, $0.075. API spend for the module: $1.98.

## Review (2026-12-23)

An independent review found 11 issues, all real. Ten fixed, with regression tests for those in the review path
(HostileFilesTest, AwkwardModelsTest, OverlayEqualsFullIndexTest): a file name that could write into a comment, an absurd line number that
crashed a step, one broken verifier abandoning the others, unfinished reviews scored as quiet, a moved type missed by the
overlay, an overlapping retry's reply, a refusal by GitHub, lone carriage returns, two reports in one reply, a trial retried
forever, and the "Reproduced" wording. The eleventh (the grader checks the place, not the words) was fixed after
CodeRabbit raised it too; Claude read the 18 past findings it applies to, and they are right. CodeRabbit round 1 on PR #29: 7 comments, all true, all fixed (the grader leaves a match on place alone to a person,
odd file names, multi-module repositories, the end of a review retried through an outage, dead workflows restarted by
the sweep, huge files named without loading their diff). Result: 23 core, 68 hardening, 2 live tests; 6.5k lines of main code
(budget 7.5k).
- [x] WP0 contracts, schema, gateway, Temporal wiring, fixtures (C6)
- [x] WP-A intake, github, publish (C1, C11, H4)
- [x] WP-B snapshot, graph, tools (C3-C5, H2)
- [x] WP-C review, findings, verify (C7-C9)
- [x] WP-D sandbox (C10, H3), and the publisher retries for a day (it gave up after 5 attempts)
- [x] WP-E evals, feedback, shadow, audits (C12, C13). 12 cases, approved by the user 2026-12-23, each proved by running it
- [x] WP-F integration, demo.sh, live runs, README, root README, CLAUDE.md (C2, H1, live)

## 4. Demo

1 Season.end() PR · 2 trace: references vs text search · 3 dropped finding · 4 rounding PR, base/head test · 5 clean PR ·
6 injected comment · 7 kill -9 mid-review · 8 lost reply after post · 9 push during review · 10 tiny budget ·
11 disputed finding becomes a case, versions compared.
