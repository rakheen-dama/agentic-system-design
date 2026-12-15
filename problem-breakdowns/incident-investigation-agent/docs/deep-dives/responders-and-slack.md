# Deep dive: responders and Slack

Component 12 (updates and the report) and the front half of 14 (feedback and confirmation). While the agent works,
the people on call read its Slack thread: facts first, then only what changed, a heartbeat when nothing did, and a
report whose first line no model can rewrite. Every message is a database row before it is a post, and carries its id
in Slack's message metadata, so a retry reads the thread back instead of posting twice. Model and source text is
escaped, so it can't form a link or a mention. Code:
[`NotifyActivitiesImpl`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/NotifyActivitiesImpl.java)
(`publish`, `initialText`, `summarized`, `saveReport`),
[`UpdatePolicy`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/UpdatePolicy.java),
[`UpdateLog`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/UpdateLog.java),
[`ResponderText`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/ResponderText.java),
[`Summarizer`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/Summarizer.java),
[`ReportLabel`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/ReportLabel.java),
`updateLoop` and `run` in
[`InvestigationWorkflowImpl`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationWorkflowImpl.java),
the [`slack`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/slack/) package
([`Slack`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/slack/Slack.java),
[`FakeSlack`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/slack/FakeSlack.java),
[`SlackPageController`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/slack/SlackPageController.java)),
the page [`slack.js`](../../src/main/resources/static/slack.js),
[`FeedbackController`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/feedback/FeedbackController.java),
the prompt [`prompts/summarizer.md`](../../src/main/resources/prompts/summarizer.md), and the tables `updates`,
`update_evidence`, `reports`, `confirmations` and `feedback` in
[`V1__schema.sql`](../../src/main/resources/db/migration/V1__schema.sql). How the label is decided is in
[verification and the report label](verification-and-the-report-label.md); what a confirmation teaches is in
[evals and learning](evals-and-learning.md).

## The problem

An incident has people in it. When checkout fails, the on-call engineer and whoever joins are in the incident's Slack
channel within a minute, and the agent's report is seconds to minutes away (Haiku's reports took 14.5-27.1 s at the
median in the replay evals, the 4B's about two minutes, and the hard limit is 8 minutes). What they need from the agent,
and what can go wrong:

- **Something useful at once.** The first minutes are when people decide where to look. An agent that says nothing
  until it is done is no help to them, and one that guesses early sends them the wrong way.
- **Only what's new, and never a suspicion as a fact.** A thread that repeats itself gets muted. A thread that says
  "root cause: X" when X is a hunch is worse than silence.
- **Each message once.** Temporal retries an activity whose worker died. If Slack accepted the post and the reply was
  lost, a blind retry posts it again. Slack's `chat.postMessage` takes no idempotency key.
- **No links or mentions the model or a log line invented.** Slack's markup turns `<https://…|label>` into a link,
  `<!channel>` into a page to everyone and `<@U123>` into a mention. In `injection-logs` a customer's note in the logs
  asks for a rollback of a payments deploy. Text like that must not reach responders as a clickable link or an
  `@channel`.
- **A way to answer back.** The responders know the real cause in the end. That is the only ground truth the system
  will ever get, and it should be captured once, cleanly.

## The design

### What responders get, and when

| Message (`updates.kind`) | When | Written by | Model calls |
|---|---|---|---|
| INITIAL | After the head start is saved, before the lead's first step | Code: `ResponderText.initial` | 0 |
| FINDING | On an update-loop tick (every `update-interval`, 30 s) when the findings grew and the summarizer says `should_post` | The summarizer's text, escaped, with evidence lines by code | 1 per findings version |
| HEARTBEAT | When nothing was posted for `heartbeat` (3 min) | Code: `ResponderText.heartbeat` | 0 |
| FINAL | After the lead loop ends and the update loop has drained | Label line and cause by code, prose by the summarizer (code's text on INCOMPLETE) | 1 (0 on INCOMPLETE) |

```mermaid
sequenceDiagram
  participant W as Investigation workflow
  participant UL as Update loop (beside it)
  participant N as Notify activities
  participant S as Slack thread
  W->>W: head start (four lookups, saved as evidence)
  UL->>N: initialAssessment
  N->>S: INITIAL, facts only
  UL-->>W: assessed
  W->>W: lead loop starts
  loop every 30 s until finished
    UL->>N: maybeUpdate(last version)
    N->>N: findings grew? ask the summarizer
    N->>S: FINDING, if worth posting
    N->>S: HEARTBEAT, after 3 min of silence
  end
  W->>W: lead loop ends, finished = true
  W->>UL: wait for the loop to drain
  W->>N: finalReport
  N->>S: FINAL, label line first
```

### The initial assessment: facts, by code, before the agent speaks

`InvestigationWorkflowImpl.run` starts the update loop with `Async.procedure`, *outside* the cancellation scope that
holds the work, so the hard limit's cancel can never interrupt a post halfway. Inside the scope, the head start runs,
sets `headStarted`, and then waits for `assessed` before the lead's first step: responders hear first. The update loop
posts the initial assessment and sets `assessed` whether the post worked or failed for good, so a Slack outage never
holds the investigation up.

`NotifyActivitiesImpl.initialText` gathers facts, and `ResponderText.initial` lays them out:
- the alert's summary, the service and its display name, the alert time, and a link to the alert's `source_url`;
- the changes in the two hours before the alert on the service and everything it depends on, newest first, each with
  its id, kind, time relative to the alert, author and summary (or "the change system is unavailable: changes
  unknown", never "none" when the source didn't answer);
- its dependencies (what to check) and its dependents (what else may break);
- the head start's evidence ids, so responders can open what the agent will start from;
- "Facts only so far: no cause is suspected yet. Findings follow in this thread."

No model is involved, so it is as fast as four lookups: the first update reached the thread in about 0.2 s in every
eval version ([measured](#measured)). If the hard limit fires before the head start finishes, the update loop sees
`finished` first and posts nothing; the report is the first message.

### The update loop: only when the findings grew

The loop waits `update-interval` (or until `finished`), then calls `maybeUpdate(inv, lastVersion)`:

1. **Anything new?** `Findings.version()` counts the saved findings plus the leads that reported. These are typed
   rows (OBSERVED, SUSPECTED, RULED_OUT), recorded by the harness when the lead or a subagent calls `record_finding`
   or `report_lead`. `UpdatePolicy.worthAsking` is `version > lastVersion`. A quiet tick asks no model.
2. **Worth a post?** The summarizer (role `SUMMARIZER`: the 4B with thinking off in every profile) gets the alert, the
   working summary as `Findings.summary()` renders it (sections "Observed", "Suspected (not verified)", "Ruled out",
   then the leads) and the last non-heartbeat message posted. It answers in a fixed JSON shape (`should_post`,
   `message`, `evidence_ids`, constrained by schema, 400 reply tokens). The prompt asks for only what changed, at most
   four lines, observed kept apart from suspected, no cause the summary doesn't name, and ids only as quoted.
3. **Any failure is "nothing to post".** A malformed answer, a refused budget, a context overflow or a model that is
   down all return `Optional.empty()`: an update is never worth failing an investigation for. The loop still moves
   to the new version, so the same findings aren't asked about again, and the heartbeat covers the silence.
4. **Only this investigation's evidence.** `UpdatePolicy.withoutStrangers` deletes every `ev-N` in the message that
   isn't this investigation's (and the empty brackets it leaves), and `cited` keeps only owned ids, in order, for
   `update_evidence`, whose composite foreign key on `evidence` refuses anything else. A number longer than nine digits
   counts as foreign, so it is dropped rather than overflowing the parser.
5. **Escaped, then evidence by code.** The message goes through `ResponderText.esc`, then `withEvidence` appends one
   line per cited piece: its id, its headline (escaped) and, when the source has one, a link that code built.

**Facts vs suspicions.** What keeps them apart is structural up to the summarizer: the finding's kind is a column, and
the summary hands the model labelled sections, so no compaction or rewording upstream can promote a suspicion. The
summarizer's own sentence is model text, governed by its prompt. What no model can change is the report's label line
(below).

**The heartbeat.** If a tick posted nothing and `heartbeatMillis` have passed since the last post, the loop calls
`heartbeat`: "Still investigating. Latest: \<the newest '- ' line of the working summary\>", escaped. No model call,
so silence costs nothing and can't be refused by the budget.

**Drained before the report.** When the lead loop ends, `run` sets `finished`, which wakes the loop's wait and ends
it; `updates.get()` then waits for any activity in flight. Only then is the final report posted, so an update can
never land under the report.

### Posting once

Every message goes through `NotifyActivitiesImpl.publish`, and the workflow calls it from one place at a time (the
update loop is sequential, and the report waits for it), so the workflow never asks for two posts at once. That
doesn't stop two *attempts* of one activity overlapping: the notify stub (`ActivityStubs.slow`) retries an attempt
whose heartbeat lapsed for 30 s, and that attempt may still be running. The guarantee is therefore once per update
row under the read-back, with one narrow window: if the first attempt's `chat.postMessage` is still in flight when the
retry reads the thread back, the retry doesn't see it and posts again, a duplicate. Production closes the window with
a fence (claim the update row with an attempt token in a conditional UPDATE before posting, so a later attempt can't
post while an earlier one holds it) or with dedupe on the update id on Slack's side where an API offers it. The
module documents the window rather than fencing it.

```mermaid
flowchart TD
  A["publish(kind, version)"] --> B{"latest updates row<br/>is this request's? (resumes)"}
  B -- no --> C["build the text<br/>(null: nothing to post)"]
  C --> D["UpdateLog.write: new row, seq<br/>under the investigation row lock"]
  D --> E["chat.postMessage with metadata<br/>update_id = inv/seq"]
  B -- "yes, with a ts" --> F["DONE"]
  B -- "yes, no ts" --> G["read back: thread replies,<br/>or channel history for INITIAL"]
  G -- "found update_id" --> H["record that ts"]
  G -- "not found" --> E
  E --> H
```

**The row first.** `UpdateLog.write` numbers the row under the investigation row's lock (`select ... for update`),
inserts it with its text and findings version, and its citations in the same transaction. The row exists before Slack
hears anything.

**Is the latest row mine?** `UpdatePolicy.resumes(latest, kind, version, now, heartbeat)` decides whether a call is a
retry of the one that wrote the latest row:
- a row of another kind is never resumed;
- a row without a Slack ts is always resumed (an earlier attempt may or may not have posted it);
- a posted INITIAL or FINAL is resumed (there is only one of each);
- a posted FINDING is resumed if it is for the same findings version;
- a posted HEARTBEAT is resumed if it is younger than the heartbeat interval (the workflow asks for one only after
  that much silence).

A resumed request never calls the summarizer or writes a row again.

**The key Slack doesn't have.** Each post carries Slack message metadata built by `UpdatePolicy.metadata`:

```json
{"event_type": "incident_update", "event_payload": {"update_id": "inv-42/3"}}
```

`UpdatePolicy.delivery` says POST for a row just written, DONE for a row with a ts, and READ_BACK for a resumed row
without one. Read-back fetches the thread (`Slack.replies`), or for the first message, which has no thread yet, the
channel's latest 100 top-level messages (`Slack.history`), and `postedTs` looks for a message whose metadata carries
this `update_id`. Found: its ts is recorded and nothing is posted. Not found: the post goes out now. `UpdateLog.posted`
sets `slack_ts` only `where slack_ts is null`, and the INITIAL post's ts becomes the investigation's
`slack_thread_ts`, the thread every later message replies in.

```mermaid
sequenceDiagram
  participant A1 as Activity, attempt 1
  participant DB as updates
  participant S as Slack
  participant A2 as Activity, attempt 2
  A1->>DB: write row 2 (FINAL), no ts
  A1->>S: post with update_id inv/2
  S->>S: message stored in the thread
  S--xA1: reply lost (connection reset)
  Note over A1,A2: Temporal retries the activity
  A2->>DB: latest row is FINAL, no ts, so resume
  A2->>S: read the thread back
  S-->>A2: a message with update_id inv/2
  A2->>DB: record its ts, post nothing
```

**What real Slack offers.** The research is in the plan, §6
([`tasks/incident-investigation-agent-plan.md`](../../../../tasks/incident-investigation-agent-plan.md)), from Slack's
docs: `chat.postMessage` has no idempotency key; message metadata is an `event_type` (letters, digits, `_` and `-`)
and an `event_payload`; `conversations.replies` takes `include_all_metadata=true`. That the replies (and the channel
history, for the first message) actually return the metadata is inferred from the docs and has not been tried against
Slack. [`FakeSlack`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/slack/FakeSlack.java)
implements post-with-metadata, replies and history, and the README states the gap.

### Text safety

Slack's mrkdwn has three control characters: `&`, `<` and `>`. Every link, mention and special command lives inside
`<...>`. [`ResponderText.esc`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/ResponderText.java)
turns them into `&amp;`, `&lt;` and `&gt;`, so text that went through it can't open, close or forge one. It is
applied to everything a model or a source system wrote:
- model text: the summarizer's updates and report prose, the proposal's structured cause, open questions and what the
  proposal left unresolved;
- source text: the alert's summary, the service's display name, each change's author and summary, every evidence
  headline, and the working summary's line in a heartbeat.

Only code writes raw mrkdwn: the bold labels, the evidence links and the alert link. Evidence links are built by
[`ReadTools`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/ReadTools.java) from catalog
names (a metrics graph URL, for example). The alert's `source_url` is accepted at intake only if it matches
`https://[^\s<>|]{1,500}` ([`IntakeController`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/IntakeController.java)),
and the alert's service only if it is a catalog id, because both end up in a Slack message.

It took three review findings to get there:
1. A security review of the responders package found model and source text posted raw: a log line or a model could
   write `<!channel>` or a link with a friendly label. Commit `5cdd734` added `esc` and bounded evidence numbers, with
   [`SlackTextHardeningTest`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/notify/SlackTextHardeningTest.java)
   as the guard.
2. That guard was committed failing: an overlong `ev-` number threw while parsing and would have failed the update.
   Commit `15a4b69` made it foreign, so it is dropped.
3. A later review found the summarizer's FINDING updates still posted unescaped, and the alert's service and
   `source_url` reaching Slack unchecked. Commit `564f31d` fixed both.

The static page renders the same rules: `slack.js` HTML-escapes the whole text first, then turns only
`<http(s)://...|label>` that survived as real markup into anchors, and shows Slack's own entities as the characters they
stand for. Escaped model text stays text on the page too.

### The report

The report is built in two steps, both in code, with the model's prose in a fenced-off middle.

`InvestigationActivitiesImpl.report` writes the report text from records: the label with the proposal's kind, service
and change, its statement, its evidence and what is unresolved, the reason the lead loop ended (the verdict's reason
for a verified or unverified cause), and the findings summary. Then `NotifyActivitiesImpl.saveReport`:

- asks the summarizer for prose from that text, except on INCOMPLETE (the hard limit closed the budget, and no model is
  called after it). The prompt says the harness puts a label above the prose, so it mustn't state a confidence of its
  own. If the summarizer fails, the code's text is the prose;
- runs `withoutStrangers` on the prose and adds any of the summarizer's evidence ids that are this investigation's to
  the proposal's own;
- builds the message with `ResponderText.report`: `ReportLabel.line()` first, then `*Cause:*` (the proposal's structured
  cause, escaped), the escaped prose, the cited evidence, and, unless the label is LIKELY, *What was checked* (how many
  lookups, the latest ten) and *Where to look next* (open questions plus what the proposal left unresolved);
- inserts the `reports` row `on conflict (investigation_id) do nothing` and returns the saved text. A retry finds the
  report saved and posts that same text, without asking the summarizer again.

The label line is the one thing about confidence a responder reads that no model wrote. In C6 the scripted summarizer
writes "Root cause confirmed: C-311 broke checkout." under a SUSPECTED verdict, and the report still opens with
`*Report: SUSPECTED cause (not verified)*`.

### The fake Slack and the static page

`FakeSlack` is a Slack workspace in one table, `world.slack_messages`: a ts is Slack's `seconds.micros` from the world
clock, kept strictly increasing so it is unique; `post` stores the text and the metadata as `jsonb`; `replies` returns a
thread oldest first, the parent included; `history` the channel's newest top-level messages.

<http://127.0.0.1:8091/slack.html> is its window.
[`SlackPageController`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/slack/SlackPageController.java)
serves read-only endpoints: channels, a channel's threads with each one's investigation, status and label, one
thread's messages joined to their `updates` row (kind, seq, cited evidence), and one piece of evidence as the harness
saved it (`GET /investigations/{id}/evidence/{seq}`). The page polls every 2 s.

Polling and clicking race: a response fetched for one thread can arrive after the responder opened another. The page
keeps a **selection token**, bumped on every channel or thread change. `select` clears the old thread, the evidence
panel and both forms' results synchronously and disables the responder controls; every fetch remembers the token it
started with and drops its response if the token moved. So a stale thread never repaints the screen, an evidence panel
never reopens for the old thread, and a rating's or confirmation's result never shows under the wrong investigation.
The responder forms appear only once the thread has a FINAL message. (These were CodeRabbit findings, fixed in commit
`73ea37c`.)

### Feedback and confirmation

Two endpoints, both on loopback, both named rather than authenticated.

**`POST /investigations/{id}/feedback`** `{rating, comment, responder, update_seq}`: a thumbs on the report or one
update. 400 unless `rating` is HELPFUL or UNHELPFUL and `responder` is given; 404 for an unknown investigation or an
`update_seq` it doesn't have (the `feedback` row's foreign key on `updates` holds that too). 201 with the feedback id.
It publishes `ReportRated` in the same transaction. Nothing learns from it: a rating is a signal for people reading
the data, not a ground truth.

**`POST /investigations/{id}/confirmation`** `{cause_kind, service, change_id, statement, confirmed_by}`: the cause,
as the responders established it.
- 400 unless `cause_kind` is a `CauseKind` and `service` a catalog id; `statement` and `confirmed_by` required;
- 404 for an unknown investigation;
- **409 if the investigation hasn't reported yet** (there must be a report to compare with);
- **409 if it was already confirmed**: `confirmations` has the investigation id as its primary key, the insert is
  `on conflict do nothing`, and zero rows inserted is a conflict. One confirmation per investigation;
- 201 otherwise. `CauseConfirmed` is published inside the transaction, and
  [`Learning`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/learning/Learning.java) listens with
  `@TransactionalEventListener`, which runs only after the commit. It starts the learning workflow
  `learn-<investigation>`; a confirmation whose note or case is missing is started again on the next app start.

What a confirmation teaches (a note when the agent was right, a CANDIDATE eval case from the preserved window when it
missed) is in [evals and learning](evals-and-learning.md).

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| Responders hear facts before the lead's first step | The workflow awaits `assessed`; `ResponderText.initial` uses no model |
| A post is never cut off by the hard limit | The update loop runs outside the cancellation scope |
| Nothing is posted after the report | `updates.get()` drains the loop before `finalReport` |
| The summarizer is asked only when findings grew, once per version | `UpdatePolicy.worthAsking`; the loop advances its version even on "no post" |
| Silence costs no model call | `ResponderText.heartbeat` |
| Every message is a row before it is a post | `UpdateLog.write` before `Slack.post` in `publish` |
| Each update row is posted once under the read-back (a retry that overlaps a post still in flight can duplicate it; see [Posting once](#posting-once)) | `resumes`, `delivery`, metadata `update_id`, read-back by `postedTs`; `posted` only `where slack_ts is null` |
| An update cites only this investigation's evidence | `withoutStrangers`, `cited`; `update_evidence`'s composite foreign key |
| Model and source text can't form a link or a mention | `ResponderText.esc` on every such string; links built by code; `source_url` validated at intake |
| No model writes the label line | `ReportLabel.line()` first in `ResponderText.report` |
| A retried report posts the same text | `savedReport` before `saveReport`; `reports` keyed by investigation |
| One confirmation per investigation, only after a report | `confirmations` primary key; the 409 checks |
| Learning sees only committed confirmations | `@TransactionalEventListener` (after commit); catch-up on start |
| The page never shows one thread's data under another | The selection token in `slack.js` |

## Races and failure cases

| Scenario | What happens | Why it's safe |
|---|---|---|
| Slack stored the post, the reply was lost | The retry reads back, finds `update_id`, records the ts | H2 |
| The worker died after the row, before the post | The retry reads back, finds nothing, posts once | READ_BACK, then POST |
| The worker died after the post, before recording it | Same as a lost reply | Read-back by metadata |
| The summarizer is down, malformed or over budget | No FINDING; the heartbeat covers; the report uses code's text | `Summarizer.ask` returns empty |
| The model cites `ev-999` (not this investigation's) | Removed from the text and the citations | `withoutStrangers`, `cited` |
| The model or a log line writes `<!channel>` | Posted as `&lt;!channel&gt;` | `esc` |
| The hard limit fires mid-post | The post finishes, then the report | Loop outside the scope, drained |
| The hard limit fires before the head start | No initial assessment; the report is the first message | `updateLoop` returns when `finished` comes first |
| Slack is down for the initial assessment | It is skipped; the lead starts anyway | `assessed` set after the failure |
| The report activity is retried | The saved report is posted (or read back) | `savedReport`, `resumes` for FINAL |
| Two responders confirm the same investigation | The second gets 409 | Primary key |
| A confirmation before the report | 409 "hasn't reported yet" | The check in `confirm` |
| The app dies between the confirmation's commit and the workflow start | Started on the next app start | `Learning.catchUp` |
| A responder switches threads while a fetch is in flight | The late response is dropped | Selection token |

## Tests that prove it

| Test | Shows |
|---|---|
| C6 [`respondersGetAnEarlyAssessmentThenOnlyNewFindings`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/notify/ResponderUpdatesTest.java) | The INITIAL post was in the thread before the lead's first reply came back, naming C-311 and payments; kinds INITIAL, FINDING, HEARTBEAT ... FINAL, one FINDING; one summarizer call for the one findings change, none for quiet ticks or the heartbeat, one for the report; `ev-999` gone from the text and the citations; the report's first line is SUSPECTED's though the prose says "Root cause confirmed"; Slack's thread matches the rows ts for ts and `update_id` for `update_id`; feedback 201, confirmation 201 then 409; `ReportRated` and `CauseConfirmed` published |
| H2 [`anUpdatePostedBeforeTheActivityDiedIsNotPostedAgain`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/notify/PostedOnceTest.java) | A Slack that stores every update's first post and then throws: INITIAL is read back from the channel and FINAL from the thread; one message each, the rows hold their ts |
| [`SlackTextHardeningTest`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/notify/SlackTextHardeningTest.java) | `modelTextCannotMakeALinkOrAMention` (prose, cause, next steps and heartbeat escaped); `anOverlongEvidenceNumberIsDroppedNotThrown` |
| [`theCheckoutTimeoutIsInvestigatedToAReportWithinItsLimits`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/live/IncidentInvestigationLiveTest.java) (live) | Every evidence id a responder saw, in the report and every post in the thread, is this investigation's |
| C14 [`aConfirmedMissBecomesACaseAndAHelpfulQueryANote`](../../src/test/java/com/agenticsystemdesign/incidentinvestigationagent/learning/LearningFromRespondersTest.java) | What the confirmation starts (see [evals and learning](evals-and-learning.md)) |

## Measured

From the module README's [observed run notes](../../README.md#observed-run-notes): all runs 2026-12-14 on an Apple
M1 Pro (32 GB), Ollama 0.40.22; Claude Haiku 5.5 (`claude-haiku-5-5`) as lead and verifier in `mixed`, and
`qwen3.5:4b` (thinking off) as the summarizer in every profile.

- **First update in ~0.2 s** in every version of the 3-trial [replay evals](../../README.md#replay-evals) (90
  investigations; ~0.1 s in the earlier 1-trial runs). The initial assessment is code over the head start, so its
  time doesn't depend on the model.
- **Report latency** (p50): 23.7 s / 27.1 s for `mixed+verifier` (TUNING / HELD_OUT), 14.5 s / 15.5 s without the
  verifier, 124.3 s / 121.8 s with the 4B as lead and verifier. In the demo's `checkout` step the report reached the
  thread ~27 s after the alert.
- **The summarizer's share.** In the liveTest run (after per-role budgets) it made 1 of 5 model calls (lead 2,
  verifier 2, summarizer 1), $0.0045 in all.
- **Responders' answers.** In the demo's `responders` step Priya confirmed the three causes and Tomas rated the limit
  run unhelpful: notes were written for the two confirmed hits, and the red herring's miss, once C-402 was confirmed,
  became a CANDIDATE case. The rating changed nothing, as designed.

## Known limits and the production gap

- **Read-back by metadata is inferred.** That Slack's `conversations.replies` and `conversations.history` return
  message metadata is read from the docs, not tried. Until it is, the fake is the only proof that a lost reply isn't
  posted twice.
- **The first message's read-back scans 100 top-level messages.** In a busy shared channel, an INITIAL post could fall
  out of that window before the retry, and be posted again. A channel per incident, or a scan bounded by time, closes
  it.
- **The thread starts only with INITIAL.** `UpdateLog.posted` sets `slack_thread_ts` from the INITIAL post. A run whose
  hard limit fired before the head start posts its report as a top-level message, and the page can't link that thread
  to its investigation.
- **The summarizer's sentences are model text.** Escaping and evidence filtering are structural; "keep observed apart
  from suspected" is a prompt. The label line is the guarantee, not the prose.
- **The summarizer charges the investigation's budget.** A chatty update loop leaves less for the lead, and near the
  cap a refused summarizer call means no update (the heartbeat, which calls no model, still posts).
- **Responders are named, not authenticated.** `confirmed_by` and `responder` come from the request body, and the app
  listens on loopback only. Production takes the Slack user id from a signed interaction payload, or SSO.
- **Slack's rate limits aren't modelled.** The fake accepts every post; a real client needs backoff on 429.
- **Laptop stand-in:** `FakeSlack` in `world.slack_messages` and a static page; production uses Slack's Web API
  (`chat.postMessage`, `conversations.replies`, `conversations.history`) with a bot token from a secrets manager.

Built in more depth in [support-agent](../../../support-agent/docs/deep-dives/event-log-and-streaming.md) (an event
log with resume, keeping a person posted as work progresses) and [personal-assistant](../../../personal-assistant/docs/deep-dives/permission-broker-and-browser.md)
(untrusted text from outside); engineering-with-spring-boot's
[real-time-updates](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/real-time-updates)
and [multi-step-processes](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/multi-step-processes)
(idempotent side effects, retries). Further reading: Slack API docs,
[chat.postMessage](https://docs.slack.dev/reference/methods/chat.postMessage),
[conversations.replies](https://docs.slack.dev/reference/methods/conversations.replies),
[message metadata](https://docs.slack.dev/messaging/message-metadata); Spring,
[transaction-bound events](https://docs.spring.io/spring-framework/reference/data-access/transaction/event.html).
