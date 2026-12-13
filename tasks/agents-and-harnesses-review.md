# agents-and-harnesses: review findings and the fix pass (2026-12-13)

Three read-only reviews of PR #4 (one architect, two engineering), checked against the code by the coordinator.
The dev server's `default` namespace keeps a closed workflow for 24 h (`WorkflowExecutionRetentionTtl 24h0m0s`),
so D2 can happen in an ordinary demo.

**User decisions:** fix D1-D6 and B1-B7 in one pass, minor items where cheap, the rest listed as known limits in
the README. No restructure: the README gets a reading map (the ~12 classes that are the lesson, in request order;
the rest labelled plumbing). Order: let WP8a finish, apply the fixes, re-run the live rounds and the suite on the
fixed code, then WP8b writes the README from the final numbers.

## Design (guarantees resting on trust or inference)

- **D1 Approval authority trusts the payload.** The validator checks `decision.decidedBy().role()`
  (`run/AgentRunWorkflowImpl.java:224`), built by the caller (`publish/ApprovalController.java:73`). Any client that
  can send an Update approves. Fix: freeze the maintainer set into `TaskSpec` at intake; the validator checks the
  decider's name against it (role in the payload is not trusted). Production: a signed approval token checked
  against the IdP key + a Temporal authorizer limiting UpdateWorkflowExecution; README gap. Decide and document
  whether a requester may approve their own run.
- **D2 Run identity outlives Temporal's dedupe.** Workflow id `run-<requester>-<key>` with REJECT_DUPLICATE holds
  only while the closed history is retained (24 h). Every DB key uses the workflow id, so a reused key replays old
  replies (`context/ModelActivitiesImpl.java:77-79`), old tool results, ALREADY_PUBLISHED. Also: same key, different
  issue silently returns the first run (`run/IntakeController.java:83-87`). Fix: a `submissions(requester, key,
  request_hash, run_id)` row is the dedupe of record at intake (409 on a different request); records keyed so a new
  run can't read an old one's.
- **D3 Money cap is reconstructed, not reserved.** `gateway/BudgetMath.earlierCharges` infers earlier attempts'
  spend from the call log; correct only if a cancelled call stops within `temporal/Heartbeat`'s 10 s join. Fix: the
  workflow owns model retries (model activity maxAttempts 1; on failure the workflow charges that attempt's cap, as
  `run/AgentLoop.java:124-125` already does, and reschedules with what is left); delete `earlierCharges`. Estimate:
  state the calibrated-estimate caveat in the plan/README (Claude's token-count call is an option).
- **D4 Regression check forgeable.** `verify/Workbench.originals` parses PASS/FAIL from the agent's JVM stdout.
  Fix: the hidden, harness-held probe cases are the only gate; add hidden regression cases (Money, Receipt, other
  issues' behaviour) to `checks.yaml`; original tests become advisory (reported, not gating). Fixes B5's impact too.
- **D5 Slots.** Released only in the detached scope (terminate/reset/timeout leaks the row forever); held during
  the 7-day approval wait. Fix: release before `awaitDecision`, re-acquire for rebase/verify; bound each slot row
  by an expiry derived from a workflow execution timeout (a bound, not a reaper).
- **D6 Approved publish can be abandoned.** `changes()` gives up after 10 attempts (~5 min); the run ends
  INCOMPLETE. Fix: publish retries without limit (idempotent by key) with a capped interval; replace JDK
  `IllegalStateException`/`IllegalArgumentException` in `setDoNotRetry` (`run/ActivityPolicies.java:101`) with
  typed `ApplicationFailure`s.

## Bugs

- **B1** Rebase over WRITE/DELETE silently reverts a teammate's change (`tools/Edit.java:30-48`). Record the prior
  content hash with WRITE/DELETE (or "absent" for a new file); conflict on replay if it differs.
- **B2** Case-only path differences (`checkout.java` beside `Checkout.java`) break materialisation on macOS
  (`Workspaces` CREATE_NEW -> retried forever) and make the verifier compile other bytes (`Workbench.write`).
  Refuse a path equal to another ignoring case in `Edit.applyTo` WRITE and `SnapshotStore.freeze`.
- **B3** A NUL in a model reply or tool-call arguments can't be stored (`context/ModelActivitiesImpl.java:93-94`,
  `RunRecord`): paid three times, then MODEL_FAILED. Sanitise in `RunRecord.append` for every role.
- **B4** Unfixable pre-send failures (no price, no task at seq 0) are retried and charged the whole allowance.
  Non-retryable typed failures; a pre-send failure charges nothing.
- **B5** A partial baseline run is cached forever (`verify/VerifyActivitiesImpl.java:193-198`); `DockerSandbox`
  exit code doesn't check `State.Status`. Finished = exit 0 + summary line; status must be `exited`.
- **B6** Sandbox label shared across attempts; a stale attempt's `removeAll` can kill the live attempt's container.
  Put the attempt in the label; remove only lower attempts.
- **B7** Folded tool output becomes a user-role message (`context/ProgressNote.java`, `ContextBuilder.java:121`).
  Quote folded outcomes as a delimited data block; say so in the system prompt.

## Minor (cheap ones in the pass, the rest README known limits)

Rate-limit claim wording (activity starts, not provider RPM/TPM); cap rebase cycles (`AgentRunWorkflowImpl:121`);
Update id = hash + decider so a retried POST isn't 409; recorded histories for deadline, budget stop, admission
wait, cancel during a model call; move the hash rule and failure type names into `contracts/` (verifier depends
only on contracts); cleanup in `finally`; cancelled call's trace row (clear the interrupt around the write); gate
`/demo/code-host/merge` and `/sandbox/probe` behind a demo property; suite survives one run's failure and its cap
is global; worker-versioning note for 7-day waits.
