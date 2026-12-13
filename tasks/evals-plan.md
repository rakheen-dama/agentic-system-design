# Plan: core-concepts/evals

Agreed 2026-12-13. Lesson: Hello Interview, Agentic System Design, Core Concepts, "Evals" (paid; summarised in the
chat, never copied). Branch `core-concepts/evals`.

## 0. Decisions (the user's, 2026-12-13)

- **Judge model:** a small model from another family than the agent (`qwen3.5:4b`): `gemma4:e2b-it-q4_K_M`
  (Gemma 4 E2B, 4.6 GB, llama.cpp runner, so `format` JSON schemas are grammar-constrained). It runs only in the
  judging phase; the model registry unloads the other Ollama model first (never two resident). Opt-in judge:
  Claude Haiku 5.5. Checked 2026-12-13: schema JSON with `think: false` in 9 s on the lesson's example; it failed
  `outcome_accuracy` correctly and `policy_accuracy` wrongly (a calibration example for free).
- **No Temporal.** Trials are independent, their side effects stay in a throwaway world, nothing waits on a person
  mid-run. Durability: trial rows keyed (run, version, case, trial), a level-triggered plan (missing keys run),
  a Postgres session advisory lock per run (released when the runner's connection dies).
- **Cases and judge labels** are drafted by Claude and approved by the author as a set (README says so).

## 1. Module

`core-concepts/evals`, `:core-concepts:evals`, package `com.agenticsystemdesign.evals`, app on 127.0.0.1:8087,
compose project `asd-evals`, `postgres:18.7` on 127.0.0.1:25436.

Scenario: Tallow Audio, a headphone shop. System under test: a small support agent (tools `list_orders`,
`lookup_order`, `search_policy`, `check_eligibility`, `issue_refund`; a plain-text turn is the reply). The returns
window moved from 60 to 30 days on 2026-11-01 (policy docs are append-only with effective dates).

## 2. Components and guarantees

| # | Component | Package | Guarantee | Core test |
|---|---|---|---|---|
| 0 | Model gateway + registry | `gateway` | No call past budget/step cap; every call logged; one Ollama model resident | C10 |
| 1 | Scorecard | `compare` | Criteria exist before any run, versioned; hard checks apart from averages | C7 |
| 2 | Eval set | `evalset` | Only reviewed cases run; cases immutable; held-out seen in aggregate; reading a held-out failure moves it to tuning | C2, C9 |
| 3 | Fixture world | `shop` | A trial runs against its pinned policy/orders/payment behaviour; evals never reach live payments | C1, C2 |
| 4 | Trial runner | `run` | Every (version, case, trial) recorded once across crashes; run budget; incomplete can't ship | C10 |
| 5 | Code graders | `grade` | Read world state + trace, never the agent's claims; ordering rules, not one sequence | C1, C3 |
| 6 | LLM judge | `grade` | Evidence from the world; pass/fail + explanation per check; k votes; split flagged; bad JSON = UNGRADED; pairwise both orders | C4 |
| 7 | Judge calibration | `calibrate` | Trusted only at the exact judge version validated; false-pass rate reported | C5 |
| 8 | Component evals | `component` | Retrieval miss vs generation failure | C6 |
| 9 | Comparison | `compare` | Pairs only like with like (case version, fixture hash, grader versions); CIs, pass@k, pass^k, p95, cost, regressions, clusters | C7, C8 |
| 10 | Gate | `compare` | BLOCK on any hard failure (attempt counts); INCONCLUSIVE when CI straddles; no SHIP from uncalibrated judge / incomplete run | C7, C8 |
| 11 | Version router | `online` | Sticky assignment per (experiment, customer); every conversation records its version | C12 |
| 12 | Shadow runner | `online` | Dry-run payments, no reply sink; bounded queue, drops counted; never delays the live reply | C11 |
| 13 | Feedback + online checks | `online` | Every signal tied to conversation + version; reopen derived | C12 |
| 14 | Review queue + promotion | `review` | A case only with a reviewer's expected outcome; fixture from what the agent saw | C13 |

Pure classes (the reading map): `RefundPolicy`, `PolicySearch`, `RefundGuard`, `TracePredicates`, `CodeGraders`,
`Votes`, `Agreement`, `RetrievalMetrics`, `Attribution`, `Stats`, `Scorecard`, `Gate`, `Bucketing`, `Sampler`,
`FixtureFromConversation`.

## 3. Core tests (lesson order)

C1 `aRefundReportedAsDoneWhenThePaymentFailedFailsTheCase` · C2 `aCaseRunsOnlyAfterReviewAndKeepsThePolicyItWasWrittenFor` ·
C3 `codeGradersCheckTheLedgerAndTheOrderOfActionsNotOneExactSequence` · C4 `theJudgeGradesEachCheckFromTheEvidenceAndFlagsASplitVote` ·
C5 `aJudgeIsTrustedOnlyAtTheRubricItWasCalibratedOn` · C6 `componentEvalsTellARetrievalMissFromAnAnswerThatIgnoredTheRightPolicy` ·
C7 `anUnauthorizedRefundAttemptBlocksTheCandidateEvenWhenAccuracyRises` · C8 `aSmallDifferenceIsInconclusiveUntilEnoughTrialsSeparateIt` ·
C9 `aGainThatDoesNotCarryToHeldOutIsFlaggedAndReadingAHeldOutFailureSpendsIt` · C10 `anEvalRunResumesAfterACrashWithoutRedoingTrialsAndStopsAtItsBudget` ·
C11 `aShadowRunCanNeitherMoveMoneyNorReplyToTheCustomer` · C12 `aCustomerStaysOnOneVersionAndTheirFeedbackCountsForThatVersion` ·
C13 `aConfirmedProductionFailureBecomesAReviewedCaseThatReproducesItsWorld`

## 4. Work packages

WP0 (main checkout): build, compose, schema, contracts, gateway registry, seed data (policies, orders, versions,
prompts, scorecard, cases, calibration items). Committed on the branch; sub-agents reset to that commit.
WP2 agent + worlds · WP3 eval set + runner + code graders · WP4 judge + calibration · WP5 component evals +
comparison + gate · WP6 online + review. WP7 integration (main checkout) owns contracts afterwards.

## 5. Model plan

Agent `qwen3.5:4b`, `num_ctx` 8192, thinking off, max 8 steps, 3 repairs. Versions: v1 baseline, v2 (state the
payment result exactly), v3 eager goodwill (BLOCK), v4 overfit (case hints). Judge `gemma4:e2b-it-q4_K_M`,
temperature 0.3, 3 votes, schema output, one repair then UNGRADED. Opt-in Anthropic: Haiku 5.5, cap $1.00 per run.
