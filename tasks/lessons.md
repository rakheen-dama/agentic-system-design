# Lessons

Rules learned from corrections. Read at the start of a session.

Inherited from engineering-with-spring-boot on 2026-12-12. Where a rule mentions known-broken
tests, contracts or episodes, apply its spirit here: this repo builds reference implementations
with smoke tests (see CLAUDE.md). New lessons learned in this repo go at the bottom.

## This repo teaches; it is not production software (2026-12-07)

**What happened:** PR #7 (blob-storage) went through several rounds of hardening driven by an
automated reviewer (CodeRabbit): slow presigned uploads, multipart races, a cleanup flag added
then removed. Each finding was technically valid, but most went beyond what any lesson teaches.
I also proposed follow-ups (write-once uploads) that no lesson calls for.

**Rule:**
- Before fixing a review finding or proposing a follow-up, ask: does this serve the module's
  lesson (an episode, a contract, a measured claim)? If not, note it in the README as a known
  limit in one line and move on.
- ~~Automated-review findings on edge cases are not a mandate.~~ Replaced on 2026-12-11, see
  "Every posted review comment gets assessed" below.
- Scope follow-ups to the lesson they belong to (e.g. "late viewers" is real-time-updates,
  not scaling-writes).

## Every module stands alone (2026-12-10)

**What happened:** Planning `core-concepts/api-design`, I put idempotency keys under "Covered
elsewhere" because `long-running-tasks` episode 5 already shows them. The user said that each
module is independent, so a lesson's idea is worth a small episode even when another module covers it.

**Rule:**
- When a lesson teaches an idea that another module already covers, give it a small episode in
  this module anyway, sized to what this lesson says about it. Link the other module as a deeper
  treatment instead of dropping the idea.
- The overlap check still matters: it keeps the episode small and avoids rebuilding the other
  module's depth. It no longer decides whether the idea gets an episode at all.

## Never `git checkout` a file to undo a temporary edit (2026-12-11)

**What happened:** To capture serialization-failure messages, I added a temporary print to `TransactionRetrier`,
then "reverted" it with `git checkout -- <file>`. The file also held uncommitted work from the same session (the new
retry counter), so the checkout threw that away too. I noticed from the diff and re-applied it.

**Rule:**
- Undo a temporary diagnostic by removing exactly the lines you added (a targeted edit), not with `git checkout`,
  unless `git diff <file>` shows the file had no other uncommitted changes.
- Better still, put diagnostics in a test file the session hasn't otherwise touched, or read server logs instead
  (the compose Postgres logs every serialization failure).

## Every posted review comment gets assessed (2026-12-11)

**What happened:** On the consistent-hashing PR, CodeRabbit posted 10 comments. I sorted them by
"does a lesson need this?", proposed fixing five, and set the rest aside as hardening or out of scope,
citing the rule above. The user said the lesson was wrong: if comments are posted, they need to be assessed.

**Rule:**
- Assess every posted review comment on its merits: is the claim true (check the code and the
  docs it cites)? If it is, fix it, whether or not an episode depends on it. Teaching scope is not
  a reason to leave a real bug, a wrong statement or an inconsistency in place.
- If a comment is wrong, or already handled, say why, comment by comment.
- A comment on a line this PR didn't change is still assessed; fix it if it is true and small.
- Teaching scope still applies to work nobody asked for: follow-ups and new episodes I propose
  myself (see "This repo teaches" above).

## Reproduce a flaky race before choosing a fix, and check what the fix hides (2026-12-12)

**What happened:** `scaling-reads`' known-broken stampede demo passed in CI (1 DB read instead of ~20). I explained it
as "a busy runner" without reproducing it and proposed a 200 ms "slow database" knob. The user asked whether I was
fixing the problem or hiding it. I was partly hiding it: the same contract guards the passing `coalesced` strategy,
and a long fixed delay would have made its own race (a reader that misses just before the fill and arrives after the
load has left) practically impossible to hit. Reproducing first (200 races, `-XX:ActiveProcessorCount=1`, CPU
saturated) showed both: naive made 1 read in 2 races, coalesced made 2 reads in 2 races.

**Rule:**
- Reproduce a flaky test and measure its distribution before proposing a cause or a fix. Saying "probably" isn't
  a diagnosis.
- Prefer a gate that constructs the interleaving the lesson is about (hold every reader after its miss, release
  together) over a delay that makes it likely. Then ask what the knob does to the *passing* strategy's test: if it
  makes that strategy's own race less likely, it hides a bug.
- A test that pins the passing strategy's edge case (here, the late reader) is worth writing whenever the gate
  makes one constructible.

## Tests are a path through the lesson; hardening lives apart (2026-12-12)

**What happened:** agents-and-harnesses grew to 62 tests. About half were regression guards for hardening fixes from
code review (a symlink through a demo endpoint, an empty `new_text`, the Anthropic schema, race windows), named in
clumsy snake_case (`weakening_the_test_does_not_make_the_fix_verified`) that also broke the repo's camelCase
convention. The user said tests should align to the lesson, be named after the scenario or the lesson, and that
they prefer fewer tests that take the reader along a path to understanding the lesson.

**Rule:**
- The core tests are a short path through the lesson, in its order: each test is one step a reader learns from,
  named after the scenario or the lesson's claim, whichever reads clearer, in the repo's camelCase sentence style
  (`whenWorkerADiesWorkerBFinishesTheFixWithoutRedoingWork`, `aSymlinkLeadingOutOfTheWorkspaceIsRefused`).
- Technical workings (exact messages, token counts, fingerprints, trace rows) are extra assertions inside the step
  that shows them, not tests of their own. Prefer one richer test to three thin ones.
- Hardening tests (regression guards for review fixes, races, edge cases) only when they are needed, and kept
  separate from the core path: their own package or tag, never mixed into the lesson's test classes. A review fix
  that needs no guard is listed in the README instead.
- Before adding a test, name the lesson step it belongs to. If there isn't one, it is hardening or nothing.
- Match the existing modules' test naming before writing the first test of a new module.

## Build the correct end state, not a demo patched towards production (2026-12-12)

**What happened:** agents-and-harnesses was built as a teaching demo (each idea as simple as possible), then pushed
towards production by rounds of automated review: leases, fences, row locks, tokens, each fix exposing a narrower
race. It ended up neither readable nor trustworthy, and the user judged it unusable: redo from scratch.

**Rule:**
- A module shows the **production end state** of its components, within laptop limits, and how each one is made
  solid. Not the path to get there, and not the simplest version that runs.
- Correctness comes from structure (a workflow engine owns the run; side effects go through an outbox bound to
  what was approved; an ephemeral workspace per run; a separate trusted verification step), not from checks added
  around a design that wasn't built for it.
- Every component states the guarantee it owns; its tests prove that guarantee. Where the laptop stands in for
  production (a hardened container for a microVM, say), the README says so at that component.
- When review findings keep exposing narrower races in the same area, stop: it's a design problem. Re-plan; don't patch.

## Show where the lesson is, not just that it works (2026-12-13)

**What happened:** the agents-and-harnesses rebuild reached ~8.5k lines of main code (llm-fundamentals: 3.7k). The
user couldn't tell business logic from plumbing: packages were split by component, so each mixed the lesson's rules
with Temporal, JDBC and Docker code, and the domain nouns lived in `contracts/` as bare payload records. Only ~1.8k
lines were free of framework or I/O imports. Review fixes that were meant to delete code (D3, D4) added more than they
removed.

**Rule:**
- Every module README has a **reading map**: the classes that *are* the lesson, in request-path order, one line each,
  then the plumbing packages named as plumbing.
- When planning a production-end-state module, budget the plumbing up front and say which classes carry the lesson;
  prefer pure classes (no framework imports) for the rules, so they can be shown and unit-tested on their own.
- Measure size against the earlier modules before review fixes land, and say so when a fix grows the code.

## Never run builds while a live model run is measuring (2026-12-14)

**What happened:** during the support-agent demo against Ollama, I ran two full `./gradlew build`s (Testcontainers,
the in-process embedder, Temporal test servers) in parallel. Agent calls that took ~10 s alone took ~60 s, two turns
hit the 2-minute turn limit and were handed off, and the step looked like a model failure.

**Rule:**
- While a live run (demo, liveTest, eval suite) is running, start no Gradle build, test run or container work on the
  same machine. Do review fixes and docs that need no build, or wait.
- Before blaming the model for a timeout, compare its per-call latency with an uncontended run of the same step.

## Know who pays before a run, and don't state billing from one command (2026-12-23)

**What happened:** building code-review-bot, I queued a paid live test without saying whose account it would bill. Asked,
I ran a sign-in check in a child process that had an API key in its environment, and reported its answer as if it
described the whole session. It didn't.

**Rule:**
- Only the application under test gets an API key, passed to that one command; every other command runs without it
  (`env -u ANTHROPIC_API_KEY`).
- Before the first paid run of a session, say what it uses, its cap and the estimate; afterwards, what it cost.
- A check run in a child process describes the child. Say what the evidence shows and what it can't.
- Give commands that start containers a time limit, so that a hang shows in minutes.
- A paid run saves its results as it goes, and gets a time limit well above its expected length: on 2026-12-23 a tight
  limit cut two benchmark runs off seconds before their reports, and $0.84 of calls gave no scores.

## A migration is only tested when an old database meets the new code (2026-12-23)

**What happened:** I added a column to personal-assistant's per-user databases and told the user that Flyway would bring it
to existing users. It ran only when a user's database was created. Every test starts from a new database, so all of them
passed; CodeRabbit found it.

**Rule:**
- Before relying on a migration, find where it runs and for which databases. "Flyway is set up" isn't an answer.
- With a schema change, test a database from the previous version: put it back to that state, reopen it, and check.

## A key in the environment doesn't say what the session is billed to (2026-12-25)

**What happened:** I took an API key set in the shell as proof of what a session was billed to, and gave a wrong warning.

**Rule:**
- `/status` decides what the running session uses. A key exported before a session starts can be used by it, so ask for
  `/status` rather than concluding either way from the environment.
- When `/status` shows the key as unused, it matters only for programs started from the shell, such as `claude -p` or an
  app under test.

## Handover notes are public too (2026-12-25)

**What happened:** a review found personal details in a handover note written for this public repository.

**Rule:**
- Before committing notes, read them as a stranger would: no quotes, absences, account or key details. Those go in a
  git-ignored file under `.claude/`.

## Never print a key, not even in an error (2026-12-26)

**What happened:** a review of `memory` found that a request that can't be sent kept the HTTP library's exception as
its cause. I fixed it there and wrote it down for two other modules as a small follow-up, without looking at the rest.
Twelve modules had a way to print a credential. Ten put the provider's own text into their exceptions, an eleventh
kept it in the cause, and a proxy's answer can repeat the key it was sent. OkHttp quotes a header that it refuses,
whole, unless the header is `Authorization`; the JDK's client, which `a2a` uses, quotes that one too. The Claude SDK
prints such an error itself when `ANTHROPIC_LOG` is `error` or `debug`.

A second review then found passwords in the SQL of two merged migrations. Postgres quotes a failed statement in its
error and its log, and an apostrophe in a password was enough to make it fail.

**Rule:**
- Where a credential is used, every failure becomes our own exception: kind, status, type and class name. No cause and no
  text from an SDK, an HTTP library or the provider.
- A request that can't be sent is never retried, and its message says what to check without showing the value.
- A record that holds a credential hides it in `toString`.
- SQL text is a place too: a password goes to Postgres as a hash (`PasswordUtil.encodeScramSha256`, or
  `PGConnection.alterUserPassword`). So is a URL: a password in one is dropped or masked before anything can quote it, only in
  front of the host. With an `@` further on nobody can tell a password from a path: refuse that URL without quoting it.
- What another side sends is masked in one place that every reply passes, whole and before it is cut to length.
- Each module has a test with a made-up key that reads the printed stack trace, causes included, and the captured output.
- Don't call a risk small before every module was looked at, and try the real path: a probe of OkHttp alone showed the key
  in a header that the SDK doesn't use for it.

## A convention isn't a ban: check a rule's reason before it decides a design (2026-12-29)

**What happened:** the first commit's `CLAUDE.md`, drafted by Claude, said not to build on Spring AI or Embabel, because they
often trail Spring Boot. Every module followed it, also where model access wasn't the lesson, and the gateway was copied 25
times. The user said that the rule was never meant to be that wide and was hurting design decisions. Its reason had also stopped
being true: Spring AI 2.1.1 is built on Spring Boot 4.2.1.

**Rule:**
- A broad "don't" that Claude drafts for `CLAUDE.md` is shown to the user as a decision, with its scope and its cost.
- When a rule decides a design, look up whether its reason still holds, and say so in the plan.
- Most people will use a framework. Hand-write what a module teaches, and consider a framework for the rest.

## Don't count lines (2026-12-29)

**What happened:** a builder stopped module 5 because it was over its line budget, and began to cut for the number. The user said to go on and
not to count lines.

**Rule:**
- No line budgets, no stops at a count, no line counts in briefs, plans, READMEs or reports. This replaces the budgets in "Show where the lesson is".
- Size is judged by content: is there something that no demo step or test needs, is the code simple, can the code on screen be read there?
