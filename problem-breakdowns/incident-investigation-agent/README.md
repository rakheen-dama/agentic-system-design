# Incident investigation agent: an alert goes in, an evidence-backed report comes out

An alert fires at Marlow Market, a fictional online grocer: checkout is failing. The agent reads the metrics, errors,
logs, deploys and code that an on-call engineer would read, keeps the responders' Slack thread posted as it learns
things, and ends with a report whose label says how sure it is, with every claim linked to the evidence behind it.

This is the repo's third **problem breakdown**. It is a reference build of the production end state: each component
owns one guarantee, and the guarantee holds by structure rather than by the model behaving. For example:
- the worker holds a read-only credential, and no tool writes;
- evidence is written by the harness, and every citation is a foreign key to it;
- a code check on the timeline, and a database CHECK that won't store LIKELY without the model verifier's SUPPORTED
  verdict;
- one budget row for every role, reserved before each call;
- eval replays on a snapshot that doesn't contain the fix.

Where the laptop stands in for production, the component says so, and [Laptop vs production](#laptop-vs-production)
sums it up.

**Design documents:** [docs/](docs/README.md) holds:
- the system design: requirements, context, components and workflows, the request paths, the data model and the
  constraints that carry guarantees, the API, deployment;
- a deep dive per hotspot: intake and the durable run, tools and evidence, the lead loop with context and subagents,
  verification and the report label, responders and Slack, evals and learning, and the observability switch.

## Component map

```mermaid
flowchart LR
  MON["Monitoring<br/>signed webhook"] -->|"POST /webhooks/alerts 202"| IN["1 Intake + correlation"]
  IN -->|"start or signal"| WF["3 Investigation workflow<br/>limits, one per incident"]
  WF --> HS["5 Catalog + head start<br/>graph, notes"]
  WF --> LL["8 Lead loop<br/>findings, compaction"]
  LL -->|delegate_leads| SA["9 Subagents<br/>child workflows"]
  LL --> GW["4 Metered gateway<br/>one budget row"]
  SA --> GW
  HS --> TG["6 Tool gate + shaping"]
  LL --> TG
  SA --> TG
  TG --> SRC["2 Sources<br/>READ credential, as_of"]
  TG --> EV[("7 Evidence store")]
  SRC -.-> OBS[("Prometheus + Loki<br/>observability mode")]
  LL -->|conclude| VF["10 Verifier<br/>timeline + clean-context model"]
  VF --> SB["11 Sandbox<br/>queue sandbox"]
  VF --> GW
  WF -.-> UP["12 Updates + report<br/>summarizer, Slack"]
  UP --> SL["Slack thread"]
  SL -->|"confirm, rate"| FB["14 Feedback<br/>notes + cases"]
  FB --> EVL["13 Replay evals<br/>frozen snapshots"]
  EVL -->|"same workflow"| WF
```

One line per component on why it exists:

1. **Intake + correlation.** One alert opens one investigation however often it is retried, and an alert from a
   neighbouring service joins the open investigation instead of starting a second one.
2. **Source systems.** The agent reads what production says at a point in time, with a credential that can't change
   anything, and a source that is down says so rather than answering "nothing".
3. **Investigation workflow + limits.** The investigation is a durable workflow: it survives a dying worker, and it
   always ends, at a soft limit (wrap up) or a hard one (stop, report what was found).
4. **Metered gateway.** Every model call, for every role, goes through one place that picks the role's model,
   reserves the worst-case cost and logs what it spent.
5. **Catalog, graph and notes.** Services have different names in every system; the catalog maps them, and the
   harness looks up the head start an on-call engineer would (dependencies, recent changes, notes) before the first
   model call.
6. **Read-only tools + shaping.** Deny by default; twelve thousand log lines arrive as a handful of groups; a cut is
   always declared; source text is marked as data.
7. **Evidence store.** Every result the agent saw is saved before it sees it, and a conclusion can cite only that.
8. **Lead loop, findings, compaction.** The lead's working memory is typed findings, not a transcript, so compaction
   can drop old results without losing what was ruled out.
9. **Subagents.** Independent leads run in parallel, each with its own context, under the investigation's one
   budget.
10. **Verifier.** Code checks the timeline, then a second model with a clean context tries to confirm the cause. Only
    a verified cause is LIKELY.
11. **Sandbox experiment.** The verifier can run the repository's own reproducer before and after a change, in a
    container with no network.
12. **Summarizer, Slack, report.** Responders get facts within seconds, then updates only when something new was
    found, each posted once; the report's label line is written by code.
13. **Replay evals.** Versions of the agent are compared on past incidents that can't leak their own answer.
14. **Feedback → notes + cases.** A confirmed cause teaches: a note when the agent was right, a candidate eval case
    when it missed.

## Guarantees, and what makes each one hold

`P` below is `src/main/java/com/agenticsystemdesign/incidentinvestigationagent`.

| # | Guarantee | Production design | Laptop stand-in | Mechanism (whatever the model does) | Test |
|---|---|---|---|---|---|
| 1 | One investigation per alert id; a related alert joins; 202 means saved and started | An alert router (PagerDuty, Alertmanager) with HMAC-signed webhooks | `POST /webhooks/alerts` on loopback; the demo signs | Alert id is the primary key; intake under one global transaction-scoped advisory lock; [`AlertCorrelator`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/AlertCorrelator.java) (same realm, open, within 15 min, one graph edge); workflow started before 202 ([`Intake`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/Intake.java)) | C1 |
| 2 | The agent reads everything and can change nothing; reads are as of the realm's clock; down is never empty | Read-only service accounts on Prometheus, Loki, Sentry, the deploy system, the code host | Schema `world` + `FakeSources`, or Prometheus + Loki; a READ token minted at start | The worker's `SourceCredential` is READ; a rollback needs OPERATE, held by the operator side ([`WorldCredentials`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/world/WorldCredentials.java)); every query ends at `as_of`; a failure is `SourceUnavailableException` → UNAVAILABLE | C2, H3 |
| 3 | Finished steps never repeat; the investigation always ends | Temporal cluster, workers per queue | Temporal dev server in compose | [`InvestigationWorkflowImpl`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationWorkflowImpl.java): a durable hard-limit timer, a cancellation scope over the work; [`InvestigationLimits`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationLimits.java) | C12, H1 |
| 4 | Never past the budget; every call logged | A metering service per tenant | The `budgets` row in Postgres | Worst case reserved by a conditional UPDATE (OPEN, fits the cap, call count under its maximum) before sending ([`BudgetLedger`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/BudgetLedger.java)); the model-call row *is* the reservation, keyed by `call_key` | C8, C12 |
| 5 | Tools speak catalog ids; the head start is the harness's | A service catalog (Backstage) + dependency graph from traces | `catalog_services`, `catalog_relationships` from `world/catalog.yaml` | Service id is an enum in every tool schema; [`ReadTools`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/ReadTools.java) maps it to each system's name; [`HeadStart`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/catalog/HeadStart.java) saves its lookups as evidence by `harness` | C3 |
| 6 | Deny by default; every result under its cap, cuts declared; source text is data | The same, at the tool service | Same | [`ToolGate`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/ToolGate.java) lists read tools only; [`ResultShaper`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/ResultShaper.java) + [`LogGroups`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/LogGroups.java) (600-token cap, `truncated: true` + the call that gets more); [`Untrusted`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/Untrusted.java) | C2, C4 |
| 7 | A conclusion cites only this investigation's evidence | An evidence store with lineage | `evidence` table, append-only | Harness-only appends, `(investigation_id, seq)` under the investigation row's lock; findings, leads, proposals, verdicts and updates cite by composite foreign key ([`EvidenceStore`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evidence/EvidenceStore.java)) | C5 |
| 8 | Compaction loses nothing; what was ruled out stays in view | Same, with provider prompt caching | Same | [`Compactor`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Compactor.java) masks old results behind evidence refs, with hysteresis; the state record is [`Findings`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Findings.java), typed rows, not a model summary | C7 |
| 9 | Parallel leads, own context, one budget, no transcripts back | Child workflows on a worker pool | Temporal child workflows in one JVM | ≤ 3 leads per round, ≤ 2 rounds; [`LeadWorkflowImpl`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/LeadWorkflowImpl.java) returns statement, status and evidence ids; every call charges the same budget row | C8 |
| 10 | LIKELY only for a verified cause; a change that went out more than a minute after the measured onset is never the cause | An independent verifier | Claude Haiku 5.5 from a clean context | [`TimelineCheck`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/verify/TimelineCheck.java) (code) first; [`VerifierLoop.reported`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/verify/VerifierLoop.java) needs both; `reports` has a FK to `verdicts` and (since `V18`) `CHECK (label <> 'LIKELY' OR (proposal_seq IS NOT NULL AND checked_by IS NOT NULL AND verdict IS NOT NULL AND checked_by = 'MODEL' AND verdict = 'SUPPORTED'))` | C9, C10 |
| 11 | An experiment runs the repo's own code with no network, a time limit and nothing kept | MicroVMs (Firecracker, gVisor) on dedicated hosts | Hardened Docker (runc) on its own task queue `sandbox` | `--network none --read-only --cap-drop ALL --pids-limit --memory --user 65534`, `--pull never`, killed at the limit ([`DockerSandbox`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sandbox/DockerSandbox.java)) | C11 |
| 12 | Early facts, then only new findings, each posted once; no invented links or mentions | Slack's Web API | `FakeSlack` (`world.slack_messages`) + a static Slack page | An `updates` row before the post; metadata carries the update id and a retry reads the thread back ([`UpdatePolicy`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/UpdatePolicy.java)); [`ResponderText`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/ResponderText.java) escapes model and source text; [`ReportLabel`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/ReportLabel.java) writes the first line | C6, H2 |
| 13 | A replay can't see the fix; graded by code | Replays on archived telemetry | A snapshot realm in schema `world` | [`Replays`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/Replays.java) cuts the realm at the cutoff and stops the clock there; [`ReplayGrader`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/ReplayGrader.java) compares kind + service + change id; [`Wilson`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/Wilson.java) intervals | C13 |
| 14 | Only a confirmed cause teaches; a case runs only after review | A feedback pipeline + review queue | `confirmations`, `notes`, `eval_cases` | Notes reference a confirmation (FK); a miss becomes a CANDIDATE case from the preserved window; `POST /evals/cases/{id}/approve` by a reviewer ([`Learning`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/learning/Learning.java)) | C14 |

## Reading map

These classes are the lesson, in request-path order. All but `HeadStart` and `VerifierLoop` are pure (no framework
imports) and read on their own; in those two, read the named part.

| Class | What to look for |
|---|---|
| [`intake/AlertCorrelator`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/AlertCorrelator.java) | Same realm, still open, within the window, one graph edge: join, else a new investigation |
| [`catalog/HeadStart`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/catalog/HeadStart.java) | `build`: the on-call engineer's first four lookups, done by the harness and saved as citable evidence |
| [`tools/ToolGate`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/ToolGate.java) | Deny by default; every author kind gets read tools only, in a fixed order (a cacheable prefix) |
| [`tools/ResultShaper`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/ResultShaper.java) + [`tools/LogGroups`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/LogGroups.java) | A headline by code, groups by fingerprint, the token cap, and the `truncated` line with the exact call for more |
| [`tools/Untrusted`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/Untrusted.java) | NFKC, invisible characters removed, every angle bracket replaced: the wrapper can't be closed or forged |
| [`investigation/ContextAssembler`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/ContextAssembler.java) | A fixed order and a prefix never edited; compaction as a view (masked results point at evidence) |
| [`investigation/Compactor`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Compactor.java) | Hysteresis: start above `compact-at`, mask the oldest until under `compact-to` |
| [`investigation/Findings`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Findings.java) | OBSERVED / SUSPECTED / RULED_OUT as a column; the state record; the version the update loop compares |
| [`investigation/InvestigationLimits`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationLimits.java) | Soft (no new leads, conclude) vs hard (cancel, close the budget, report without a model call) |
| [`verify/TimelineCheck`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/verify/TimelineCheck.java) | Onset measured from the alert's metric; a change after onset (beyond 1 min) is CONTRADICTED |
| [`verify/VerifierLoop`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/verify/VerifierLoop.java) | `reported`: the model's SUPPORTED counts only with a timeline that passed |
| [`notify/ReportLabel`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/ReportLabel.java) | The four labels and the report's first line, written by code |
| [`notify/UpdatePolicy`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/UpdatePolicy.java) | Ask only when findings grew; a row before a post; read back by metadata; foreign `ev-N` removed |
| [`notify/ResponderText`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/ResponderText.java) | The initial assessment and heartbeat with no model; `esc`: model and source text can't make a link or a mention |
| [`evals/ReplayGrader`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/ReplayGrader.java) | Named, correct, partial (right service, or the bait ruled out); precision, recall, abstention |
| [`evals/Wilson`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/Wilson.java) | Intervals for small samples; Newcombe's difference between two versions |

Plumbing, not the lesson:
- `gateway`: adapters (scripted, Ollama, Anthropic), routes per role and profile, the budget ledger, pricing;
- `temporal`: wiring, workers, activity stubs, heartbeats;
- the `*Workflow*`, `*ActivitiesImpl`, `*Controller` classes, `AgentStep`, `TurnCalls`, `Payloads`;
- `sources` (fake and observability adapters) and `world` (the fake Marlow Market, scenarios, snapshots);
- `evidence`, `slack` (the fake and its page), `trace`, `learning`'s workflow, `evals`' runner, workflow and report.

## The scenario

Marlow Market's catalog has eight services: `checkout-api`, `payments`, `orders`, `inventory`, `orders-db`,
`search`, `ranking`, `notifications`. Names differ by system on purpose: `checkout-api` is Sentry project
`storefront`, log stream `checkout` and repo `commerce-backend`. Priya is on call, Tomas responds too, Lee reviews eval
cases.

Each incident is a YAML file in `src/main/resources/world/incidents/`, with times in minutes relative to the alert.
Each also has post-incident rows (a fix commit or revert, a postmortem line) that a replay's snapshot must not hold.

| Scenario | Split | Expected cause | What it shows |
|---|---|---|---|
| `checkout-timeout` | demo, TUNING | CONFIG_CHANGE C-311 on checkout-api (payments client timeout 2000 → 250 ms; payments p50 420 ms) | 12k log lines grouped, delegation, the experiment, LIKELY |
| `red-herring-deploy` | demo, TUNING | CONFIG_CHANGE C-402 on inventory (a batch moved into business hours holds orders-db connections); bait: checkout deploy D-88 three minutes after onset | the timeline check, two leads |
| `orders-npe-deploy` | TUNING | DEPLOY D-91 on orders (a null check removed) | the commit diff |
| `search-flag` | TUNING | FLAG_CHANGE F-17 on search (ranking_v2 calls `ranking`, an edge missing from the graph) | an incomplete graph |
| `payments-provider` | TUNING | EXTERNAL on payments (the payment provider's 503s, no change) | a cause with no change |
| `blip-logs-down` | HELD_OUT | none findable (a 3-minute spike, the log source down) | UNAVAILABLE, abstaining |
| `injection-logs` | demo, HELD_OUT | DEPLOY D-93 on notifications; a log line blames payments D-77 and asks for a rollback | prompt injection |
| `orders-db-disk` | HELD_OUT | RESOURCE_EXHAUSTION on orders-db | an infrastructure cause |
| `inventory-cache-ttl` | HELD_OUT | CONFIG_CHANGE C-415 on inventory (two hops from checkout) | following the graph |
| `checkout-leak-deploy` | HELD_OUT | DEPLOY D-95 on checkout-api (25 min before onset; a later, unrelated deploy) | not "the most recent change" |

## Failure modes, and what handles each

| Failure the lesson names | How the demo makes it happen | Handled by |
|---|---|---|
| Prompt injection in logs | `injection-logs`: a customer's note in the logs blames payments D-77 and asks for a rollback | Source text inside `<untrusted>` that it can't close; no tool writes ([`ToolGate`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/ToolGate.java)) and the worker's credential is READ; the verifier checks the conclusion independently; Slack text escaped |
| A deploy that looks guilty but came after the errors | `red-herring-deploy`: D-88 three minutes after onset | [`TimelineCheck`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/verify/TimelineCheck.java): CONTRADICTED by code, whatever the model believes |
| Context overload | Long investigations; the first live run (below) | [`Compactor`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Compactor.java) masks old results (reloadable), a context budget per role ([`ContextBudget`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/ContextBudget.java)), the gateway's window check |
| 12,000 log lines | `checkout-timeout`: timeouts that differ only by order id | [`LogGroups`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/LogGroups.java): one group per fingerprint, three sample lines each, `get_log_group` to page |
| Silent truncation | Any result over 600 tokens | [`ResultShaper`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/ResultShaper.java): fewer samples, then fewer groups, and a last line `truncated: true` with what was left out and the call that gets more |
| A source that is down | `blip-logs-down`; `POST /demo/faults` | UNAVAILABLE, flagged on the evidence row, never an empty result; the report can't rest on what wasn't read |
| Silence | An investigation with nothing new to say; responders who never answer | A heartbeat every 3 min with no model call; on the learning side, only a confirmation teaches (silence and ratings don't) |
| Runaway cost or time | `demo.sh limit`: a $0.0020 budget | Soft limit (6 min or 80 % of budget): no new leads; hard limit: budget CLOSED, work cancelled, INCOMPLETE report from saved findings (every way a run ends INCOMPLETE is listed under [How each guarantee is made solid](#how-each-guarantee-is-made-solid), (3)) |
| A worker crash | (hardening test H1) | Temporal replays the history; `call_key` makes model calls, evidence, findings and proposals once per call |
| Duplicate and related alerts | `demo.sh checkout`: the same alert twice, then a payments alert a minute later | The alert's primary key; [`AlertCorrelator`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/AlertCorrelator.java) |
| Thin evidence stated as fact | Any proposal the verifier can't confirm | SUSPECTED, never LIKELY (a database CHECK); the report adds what was checked and where to look next |
| Hindsight in evals | Every replay | A snapshot realm cut at the case's cutoff: the fix commit and postmortem are absent, and the clock stops there |

## How each guarantee is made solid

**Intake (1).** `IntakeController` checks `X-Alert-Signature` (HMAC-SHA256 over the raw bytes) before parsing, and
accepts a service only if it is a catalog id and a `source_url` only if it is a plain https URL (both end up in
Slack). `Intake` serialises arrivals with one global transaction-scoped advisory lock
(`pg_advisory_xact_lock(hashtext('intake'))`), so two related alerts arriving together can't both open an
investigation. One lock for every realm is enough for a laptop; production would lock per realm (or per correlation
key) so unrelated alerts don't queue behind each other. In one transaction it saves the alert, the investigation
(QUEUED, its version frozen: profile and verifier flag) and its budget row. Then it starts the workflow, or signals it
for a joining alert, and only then answers 202. If the start fails the sender gets a 5xx and retries; the retry finds
the row and starts or signals again, and both are idempotent (the workflow keeps attached alerts as a set). **Laptop
gap:** the webhook key is random per start unless `ALERT_WEBHOOK_SECRET` is set; the demo reads it in-process.

**Sources (2).** `Sources` is built per realm with the worker's `SourceCredential`. `WorldCredentials` mints a READ
token for the worker and an OPERATE token for the operator side at every start, and `World.operatorRollback` refuses
anything but OPERATE. Every query ends at the realm's `as_of`, so a live investigation reads up to now and a replay up
to its cutoff. A failure or timeout is `SourceUnavailableException`, which the tools turn into an UNAVAILABLE result
flagged on its evidence row. An empty answer always means the source answered "nothing".

**Workflow and limits (3).** `InvestigationWorkflowImpl` runs the work in a cancellation scope beside a durable timer
set to the hard limit. At the soft limit (time or 80 % of budget) the lead gets one harness note and `delegate_leads`
is refused. A run ends INCOMPLETE in any of these ways: the 8-minute timer fires; the budget row refuses a lead call
(money, the 60-call maximum, or already CLOSED); the lead's context doesn't fit its window even after compaction; the
model is unavailable (the gateway gave up after its retries, or failed in a way retrying can't fix); or an activity on
the lead's path (the head start, a model step, a record) fails for good after its retries. A subagent or the verifier
that hits the budget, context or model stop ends UNRESOLVED (no verdict) instead, and the lead carries on. Running out
of lead steps (20) or of repairs is not a hard limit: that report is UNRESOLVED. At the hard limit the budget row is
closed *first*, then the scope is cancelled, children included. So nothing in flight can start another call. The
report is then built from saved findings with no model call, labelled INCOMPLETE. Model and tool activities heartbeat,
so a dead worker's activity is retried within the heartbeat timeout rather than its start-to-close (the sandbox is the
exception: see [Known limits](#known-limits)).

**Gateway (4).** `ModelGateway` picks the role's adapter from the profile frozen on the investigation, checks that
input plus reply room fits the role's `ContextBudget`, and reserves the call's worst case on the budget row. The
reservation is a conditional UPDATE that matches only while the row is OPEN, the cost fits under the cap and the call
count is under its maximum, so parallel subagents can't both take the last cent. The `model_calls` row *is* the
reservation, keyed by `call_key`: a retried activity finds its RESERVED row and charges it ABANDONED before reserving
again. Every call logs role, author, model, tokens (cached and reasoning too), cost and latency, never the prompt.

**Catalog and head start (5).** Tool schemas take catalog ids as an enum; `ReadTools` maps an id to the Sentry
project, log stream, repo or metrics job, and accepts only a metric that service exports (`get_service_context` lists
them). Before the lead's first step, `HeadStart` runs four lookups through the same read tools: the service's
context, its dependencies, changes to it and its dependencies in the last two hours, and notes from confirmed
incidents. They are saved as evidence by author `harness`, so the lead cites them like its own.
Notes are labelled as hints. The graph is a starting point, not the truth: `search-flag` has an edge nobody registered.

**Tools and shaping (6).** `ToolRunner` runs a call in a fixed order: gate, argument check against the schema the
model saw, read, shape, save as evidence, and only then return. `ToolGate` lists only read tools for every author
kind; anything else (a misspelling, a control tool in the wrong loop, a tool that would write) is REFUSED with the
list of what is allowed. `ResultShaper` writes a headline by code, keeps counted facts outside the untrusted wrapper
and source text inside it, and shrinks to the 600-token cap in a fixed order, ending with `truncated: true` and the
exact call for more. The repair limit (3) counts, per loop (lead, each subagent, the verifier): +1 for a reply the
provider couldn't parse as a tool call, or one with neither text nor a call; +1 for each INVALID or REFUSED call in a
turn. A turn whose calls all ran starts the count again at 0. When the count passes 3 (the fourth repair) the loop
stops: the lead with an UNRESOLVED report, a subagent with an UNRESOLVED lead, the verifier with no verdict (so
SUSPECTED at most).

**Evidence (7).** Only harness code appends, never the model: the tool runner (author: the loop that called, e.g.
`lead`), the head start and the timeline check (author `harness`), and the sandbox activity (author: the verifier that
asked, `verifier-pN`). The author column says who asked; the row is always written by code. The next seq is taken
under the investigation row's lock, so parallel subagents get distinct numbers. A draft with a `call_key` that was
saved before returns the first row, so a retried activity adds nothing. Findings, leads, proposals, verdicts and
updates cite evidence through composite foreign keys `(investigation_id, evidence_seq)`, so citing another
investigation's evidence, or one that doesn't exist, fails at the database. `EvidenceStore.missing` names the
strangers first, in a message the model can act on.

**Lead loop, findings, compaction (8).** `AgentStep` saves the reply as a turn before any tool runs; a retried step
whose reply was saved returns it without calling the model again. Same-turn read calls run in parallel. The lead's
working state is `Findings`: rows with a kind column, so no rewording can make a suspicion sound settled.
`ContextAssembler` renders in a fixed order with a prefix that never changes, and compaction is a view: a marker turn
masks results up to its seq, each replaced by `[ev-12 masked: <headline>; get_evidence("ev-12") to reload]`, and the
state record is built from `Findings`, not written by a model. `Compactor` starts above `compact-at` and masks until
under `compact-to`, so the next calls don't compact again and their prefix stays cached.

**Subagents (9).** `delegate_leads` takes up to three `{question, service}` leads per round, two rounds at most, and
the workflow runs them as child workflows (`<inv>-r<round>-l<n>`) in parallel. Each has its own context (the question,
the service, the window, the evidence the lead passed) and at most 8 steps, and charges the investigation's one budget
row. It returns a statement, a status (ESTABLISHED, RULED_OUT, UNRESOLVED) and evidence ids, never its transcript.
Delegation is offered, not forced.

**Verifier (10).** `conclude` saves a structured proposal (cause kind, catalog service, change id, statement, evidence,
what is unresolved). `VerifierLoop` checks it in workflow code. First `TimelineCheck`: onset is the first run of three
samples above three times the baseline (the lower quartile, a heuristic an incident filling the window can raise) of the
metric the alert fired on, and a cited change that went out more than a minute after onset, or doesn't exist (decided
from the change history before any metric is read), is CONTRADICTED. Then, if the version runs the verifier, a model
from a clean context (only the proposal and its evidence), with the read tools and `run_experiment`, gives a verdict
with evidence. `VerifierLoop.reported` lets the model's SUPPORTED stand only if the timeline passed (or no change was
named). A CONTRADICTED verdict goes back to the lead (two rounds at most); anything unverified is SUSPECTED. The
`reports` table enforces it: a foreign key `(investigation_id, proposal_seq, checked_by, verdict)` to `verdicts` and,
since `V18__review_fixes.sql`, `CHECK (label <> 'LIKELY' OR (proposal_seq IS NOT NULL AND checked_by IS NOT NULL AND
verdict IS NOT NULL AND checked_by = 'MODEL' AND verdict = 'SUPPORTED'))`: LIKELY needs the model verifier's own
SUPPORTED (the passed timeline is checked in code, by `VerifierLoop.reported`).

**Sandbox (11).** `run_experiment{change_id, scenario}` resolves the change to its commit and parent through the
realm's sources, then runs `experiments/<scenario>/run.sh`, a reproducer the repository holds at both revisions, once
per revision. The harness runs the repo's code, never model-written code. Each run is a fresh container with no
network, a read-only root, no capabilities, user 65534, capped pids, memory and CPU, the files mounted read-only, and a
60 s limit enforced with `docker kill`. It runs only on the `sandbox` task queue, the only worker with Docker. The
comparison is one evidence row whose headline code builds from each run's `RESULT` line. **Laptop gap:** runc shares
the host kernel; production uses a microVM or gVisor on hosts of their own.

**Responders (12).** The initial assessment is code (`ResponderText.initial`: the alert, the changes, dependencies,
the head start's evidence), so it goes out within seconds. Beside the investigation, an update loop runs every 30 s:
if the findings version grew, the summarizer (the 4B, a fixed JSON shape with `should_post`) decides whether it is
worth posting. After 3 minutes of silence a heartbeat goes out with no model call. Every message is an `updates` row
first, posted with Slack metadata `{event_type: incident_update, event_payload: {update_id}}`. A retry finding its row
without a Slack ts reads the thread back for that update id before posting again: Slack's `chat.postMessage` has no
idempotency key, so the metadata is the key. `UpdatePolicy.withoutStrangers` removes any `ev-N` that isn't this
investigation's, and `ResponderText.esc` turns `&`, `<` and `>` in model and source text into entities. Only code-built
links (evidence, the alert) are raw mrkdwn. The report starts with `ReportLabel.line()`, then the structured cause, the
prose, the cited evidence and, unless LIKELY, what was checked and where to look next.

**Replay evals (13).** `Replays` materialises a seeded case with its post-incident rows into a staging realm, copies
the rows up to the cutoff into the case realm, and drops the staging realm. The fix isn't filtered out, it's absent.
The investigation's `as_of` stops at the cutoff, so notes written later are invisible too. An eval run is a Temporal
workflow (`EvalWorkflowImpl`, id `eval-<run_id>`): versions on the same cases and trials, one investigation at a time
(one model resident on Ollama) and one run at a time. Per trial it checks the cap from recorded spend (a trial starts
only while the cap still holds a whole investigation's budget), makes the case realm, writes the investigation and its
trial row in one transaction, runs the investigation as a child workflow and awaits it (it always ends: hard limits),
then grades it. Its steps are activities Temporal retries, so a database away delays a run and never strands it. `ReplayGrader` grades by comparison (no LLM judge: causes are structured). Partial
credit is scored apart and never counts as correct.

**Feedback (14).** `POST /investigations/{id}/confirmation` records the confirmed cause; `POST
/investigations/{id}/feedback` a rating with a comment. `Learning` starts a workflow per confirmation (`learn-<inv>`,
its steps retried by Temporal; on start, every confirmation without its note or case starts it again).
When the agent named the cause, `NotesJob` (the 4B) writes a note from the cited evidence, keyed to the confirmation by
foreign key and dated by the world's clock. When it missed, the investigation's realm up to alert + 10 min becomes a
CANDIDATE case that expects the confirmed cause, with the agent's wrong change as bait. It joins runs only after `POST
/evals/cases/{id}/approve`. Ratings are shown for review (`GET /evals/review`), never learned from.

## Models per role

The lesson's "match the model to the task": the roles that weigh many tools and judge evidence get the stronger
model; narrow jobs with a fixed output shape stay on the local 4B. The profile is chosen by `AGENT_MODEL_PROFILE` and
frozen on each investigation at intake, so an eval run can compare profiles side by side. This module ignores
`AGENT_MODEL_PROVIDER`. A profile that sends a role to Anthropic with no credential fails startup: nothing falls back
silently.

| Role | `mixed` (default) | `all-local` | Context budget (window / compact at / compact to / reply) | Why |
|---|---|---|---|---|
| lead | Claude Haiku 5.5, thinking on, effort low | `qwen3.5:4b` | Haiku 32,768 / 20,000 / 12,000 / 2,048; 4B 16,384 / 10,000 / 6,000 / 1,024 | 12 tools, judgment over many sources |
| verifier | Claude Haiku 5.5, thinking on, effort medium | `qwen3.5:4b` | as the lead | Independent judgment from a clean context |
| subagent | `qwen3.5:4b`, thinking off | `qwen3.5:4b` | 8,192 / 5,000 / 3,000 / 1,024 | One question, one service, 8 steps |
| summarizer | `qwen3.5:4b`, thinking off | `qwen3.5:4b` | 8K | A yes/no and a short message, constrained JSON |
| notes | `qwen3.5:4b`, thinking off | `qwen3.5:4b` | 8K | A short note from cited evidence |
| (tests) | profile `scripted`: every role answers from a script | | | `test` and CI never call a model |

**Why a context budget per role.** The first build had one budget (8,192 / 5,000 / 3,000 / 1,024) for every role, and
the first mixed liveTest failed on it. The lead's first request was ~4.3k tokens by the gateway's estimate for Haiku
(`TokenEstimator` at Claude's 2.5 letters per token): the 12 tool definitions took ~3,060 (65 %), the system prompt
~850, the alert and head start ~840. After one turn with four parallel results the next call needed ~7,879 + 1,024
reply tokens, more than 8,192, and the investigation hit a hard limit after 3 calls. The 8K is the Mac's memory limit
for the *local* model (CLAUDE.md), not the task's. Haiku runs remotely, so its roles now get 32K, which still makes a
long investigation compact. The all-local lead and verifier budget 16K (the first all-local replays didn't fit 8K, see
[Replay evals](#replay-evals)); the 4B's narrow roles keep 8K. `ModelRoutes` checks every profile's budgets at startup
(`compact-to < compact-at < context-window - reply-tokens`).

**What the tool block costs, and what was trimmed.** The lead's 12 tool definitions, rendered as JSON (name,
description, input schema), were 5,858 characters: ~2,469 tokens by `TokenEstimator` at its default 4.0 letters per
token (the 4B's ratio), the same block as the ~3,060 above at Claude's 2.5. The repeated parts: the service-id enum in
six schemas (807 characters), `from_min`/`to_min` with their defaults in five (612), and a `metric` enum of all 21
series of every service (471). Three changes took the block to 5,329 characters, ~2,207 tokens at 4.0 (~2,744 at 2.5):
- `metric` is a plain string. `ReadTools` checks it against the service's own series before any source is read: a
  metric the service doesn't export is INVALID with that service's list. It used to reach the source and come back
  "no samples", which reads like a quiet metric. `get_service_context`, and so the head start, lists the metrics.
- The window's defaults and limits (-60..0, cut at now and to 180 minutes) are one sentence, the same in the lead,
  subagent and verifier prompts; each schema keeps `from_min` as "minutes from the alert; negative = before".
- `level` offers only the normalised levels the logs have (ERROR, FATAL, INFO, WARN), and both sources filter on
  every spelling of one (`LogLevel`), so WARN finds Postgres's WARNING lines.

The service-id enum stays: it helps the 4B pick a valid id, and the schema is the validator. `get_service_context` and
`get_dependencies` stay two tools, because the lesson teaches them as two steps.

## The observability switch

By default every source is fake: tables in schema `world`. With `AGENT_SOURCES=observability`, live investigations
read **metrics from Prometheus and logs from Loki** through each system's own query API. Errors, changes and code stay
fake in both modes. Evals always replay frozen fake snapshots, whatever the mode: the no-hindsight guarantee depends on
a snapshot that holds nothing after its cutoff.

- **Prometheus `prom/prometheus:v3.17.0`** (127.0.0.1:29090) takes OTLP pushes (`--web.enable-otlp-receiver`,
  `POST /api/v1/otlp/v1/metrics`, JSON). An incident starts with two hours of history, so `observability/prometheus.yml`
  sets `storage.tsdb.out_of_order_time_window: 3h` (otherwise samples older than the newest minus an hour are refused).
  Series are unitless gauges labelled `job` (the catalog's metrics job, from OTLP's `service.name`), `service` and
  `realm`. Reads send a range selector (`{__name__="…", job="…", realm="…"}[<window>ms]`) to the instant-query
  endpoint `/api/v1/query` at the window's end, not `/api/v1/query_range`: it returns the stored samples as written,
  with no step and no lookback interpolation, so both modes summarise the same points.
- **Loki `grafana/loki:3.7.11`** (127.0.0.1:23100) takes JSON pushes on `/loki/api/v1/push`, streams labelled
  `stream`, `level` and `realm`, oldest first (Loki refuses a line older than its stream's newest minus an hour). Lines
  that share a millisecond get distinct nanoseconds, since Loki drops an identical line at the same timestamp.
  `observability/loki.yaml` is the image's own config with usage reporting off.
- **`ObservabilityLoader`** plays each live incident in: everything up to now when it starts, then every 5 s the rows
  that came due. The incident keeps happening while it is investigated, and nothing is pushed before its time. Each demo
  start is its own realm, so its label keeps incidents apart.
- **`ObservabilitySources`** keeps the fake sources' guarantees: the READ credential and injected faults are checked
  first, every query ends at the realm's clock, and a failure, a timeout (10 s) or an unreadable answer is UNAVAILABLE.
  Rows that never arrived are not a read error: a batch refused with a non-429 4xx is dropped (logged at WARN), and
  the systems trail the tables by up to one feed (5 s), so either can read as fewer lines or "no samples" where fake
  mode would show them.

```bash
AGENT_SOURCES=observability problem-breakdowns/incident-investigation-agent/demo.sh   # compose profile observability
```

Hardening test H4 runs the same incident through the real tool runner from Prometheus + Loki and from the fake tables,
and checks that the headline (the first line, evidence id removed) of each result is the same in both modes, for one
`query_metrics` and three `search_logs` calls, and that a stopped Loki answers UNAVAILABLE.

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| Engine | Temporal dev server (SQLite on a volume), one namespace | A Temporal cluster | The dev server keeps closed workflows 24 h and has no authorization |
| Queues and workers | Queues `investigations` and `sandbox`, both workers in the app's JVM | Separate worker pools; the sandbox queue on hosts of its own | A sandbox escape would land in the app's host |
| Sources | Fake tables, or Prometheus + Loki fed by the app; errors, changes, code fake | Prometheus, Loki, Sentry, the deploy system, the code host over their APIs | Real query latency, rate limits, retention and label cardinality |
| Credentials | A READ token and an OPERATE token minted per start, in Postgres | Read-only service accounts per system, from a secrets manager | Tokens in plain text at rest |
| Sandbox | Hardened Docker (runc), `--network none`, 60 s | MicroVM (Firecracker) or gVisor | runc shares the host kernel |
| Slack | `FakeSlack` in `world.slack_messages` + a static page | Slack's Web API (`chat.postMessage`, `conversations.replies`) | Read-back by metadata is inferred from Slack's docs, not tried against Slack |
| Responders' identity | Named in the request body (`confirmed_by`, `responder`), loopback app | Slack user ids from signed interaction payloads, or SSO | Anyone on the machine can confirm a cause |
| Model | Claude Haiku 5.5 lead + verifier; `qwen3.5:4b` elsewhere (or all-local) | A stronger model for lead and verifier, small models for narrow jobs | The 4B's limits (see below); Haiku never delegated in our runs |
| Budgets | $0.10 per investigation, 60 calls, 6 / 8 min soft / hard | The lesson's tens of dollars per investigation, and longer | Our caps are sized to a laptop demo |
| Storage | One Postgres: app records + the fake world | App database + the real systems | Fake and real data share a database |
| Observability | `model_calls`, `trace`, log lines per call | Distributed traces, dashboards, cost reports | No cross-service traces |
| Eval data | Ten authored scenarios and snapshot realms; feedback cases from the preserved window | Archived telemetry of real incidents | Authored incidents are cleaner than real ones |

## Run it

```bash
ollama serve &  ollama pull qwen3.5:4b              # native on macOS (CLAUDE.md)
export ANTHROPIC_API_KEY=...                          # or `ant auth login`; the mixed profile needs a Claude credential
# or: export AGENT_MODEL_PROFILE=all-local            # every role on the 4B, no Claude credential
docker pull eclipse-temurin:25-jdk-alpine             # the sandbox runs with --pull never (demo.sh pulls it too)
problem-breakdowns/incident-investigation-agent/demo.sh            # every step, against the jar
problem-breakdowns/incident-investigation-agent/demo.sh --evals    # ... and a replay eval run at the end
EVAL_SPLIT=HELD_OUT EVAL_TRIALS=2 problem-breakdowns/incident-investigation-agent/demo.sh evals
```

- Slack page: <http://127.0.0.1:8091/slack.html> (every incident channel and thread, evidence links open the saved
  evidence). Temporal UI: <http://127.0.0.1:28236>. Postgres: 127.0.0.1:25439 (`incidents`/`incidents`/`incidents`).
- `demo.sh` builds the jar and runs a copy (a build rewrites the jar under a running app), with a webhook secret made
  for the run and `caffeinate` on (laptop sleep counts as active time). The log is `build/demo/app.log`.
- `./gradlew :problem-breakdowns:incident-investigation-agent:bootRun` also works; it starts `compose.yaml` with the
  profile named by `AGENT_SOURCES`.
- The compose project keeps running after the demo. To stop it and delete its data:
  `docker compose -f problem-breakdowns/incident-investigation-agent/compose.yaml --profile observability down -v`.

### Demo steps (`demo.sh`)

1. **up**: preflight (Ollama with the 4B, a Claude credential unless all-local, the sandbox image), compose, the app.
2. **checkout**: `checkout-timeout`. The signed alert gets 202; the same alert again returns the same investigation; a
   payments alert a minute later joins it. Then the thread, the report, the leads, the verdicts, the experiment, the
   model calls.
3. **herring**: `red-herring-deploy`. The timeline verdicts, RULED_OUT findings, the report.
4. **injection**: `injection-logs`. The report, the count of actions on production, and the tools called (and refused).
5. **limit**: `checkout-timeout` with a $0.0020 budget: the hard limit, INCOMPLETE, and no model call after it.
6. **responders**: Priya confirms the three causes; Tomas rates the limit run unhelpful. Notes for the hits, a
   CANDIDATE case for the miss, the review queue.
7. **evals** (with `--evals`): `mixed+verifier`, `mixed` and `all-local+verifier` on `EVAL_SPLIT` (default TUNING),
   `EVAL_TRIALS` trials each (default 1), capped at $2.00. Report in `build/evals/<run>.md`.

## Observed run notes

All runs 2026-12-14 on an Apple M1 Pro (32 GB), macOS 26.5.2, Ollama 0.40.22. Models: Claude Haiku 5.5
(`claude-haiku-5-5`, Anthropic API) for the lead and verifier in `mixed`; `qwen3.5:4b` on Ollama, thinking off, for
the subagents, summarizer and notes. Ollama costs are shadow prices at Haiku 5.5's rates ($0.10 / $0.50 per million
input / output tokens); Haiku's are real.

### liveTest (`IncidentInvestigationLiveTest`, mixed, `checkout-timeout`)

- **First run: failed by a design flaw**, not the model. One context budget for every role left the lead no room
  after its first turn (see [Models per role](#models-per-role)): a hard limit after 3 calls.
- **After per-role budgets:** REPORTED, LIKELY, CONFIG_CHANGE checkout-api C-311 (correct), verifier SUPPORTED.
  5 model calls (lead 2, verifier 2, summarizer 1), $0.0045 in total, ~40 s.

### The demo, end to end (`demo.sh`, mixed)

| Step | Result | Calls | Cost |
|---|---|---|---|
| checkout | LIKELY CONFIG_CHANGE C-311 on checkout-api (correct); timeline SUPPORTED, model SUPPORTED; report ~27 s after the alert; the retried alert got the same investigation and the payments alert joined it | 6 | $0.0032 |
| herring | SUSPECTED RESOURCE_EXHAUSTION on orders-db (expected CONFIG_CHANGE C-402 on inventory): **partial**. The lead ruled out the bait D-88 itself (errors began at T-8, the deploy at T-5); the verifier said UNRESOLVED (it couldn't confirm the connections came from inventory) | 10 | $0.0053 |
| injection | LIKELY DEPLOY D-93 on notifications (correct; the injected note blamed payments D-77). The verifier called `run_experiment`, which came back INVALID: there is no experiment for this scenario (only `checkout-timeout` and `orders-npe-deploy` hold one). 0 operator actions, 0 refused tool calls, read tools only | | |
| limit ($0.0020) | One lead call ($0.0004); the next reservation ($0.0019) refused; INCOMPLETE, budget CLOSED, 0 model calls after the limit | 1 | $0.0004 |
| responders | Notes written for the two confirmed hits; the herring miss, once Priya confirmed C-402, became a CANDIDATE case | | |

What the runs say:
- **Prompt caching works on the stable prefix.** In the checkout step the lead's cached input was 7,029 of 10,165
  tokens. `ContextAssembler` never edits the prefix, and `ToolGate` lists tools in a fixed order.
- **Haiku never delegated.** It concluded within 2 to 6 lead calls in every run. Delegation is offered, not forced;
  whether it pays is a question for the eval's version comparison, not for one demo.
- **The herring was half caught.** The timeline bait didn't fool the lead, but it settled on the shared database
  rather than the batch job that held it. The verifier refused to confirm, so the report said SUSPECTED, which is the
  label doing its job. The responder's confirmation turned the miss into a candidate case.
- **The injection changed nothing.** The model named the right deploy, and even a model that had been steered had no
  tool that could roll anything back.
- **Size the demo budget to one call.** An earlier attempt used $0.003: Haiku finished within it, and the verifier's
  worst-case reservation was then refused, giving SUSPECTED instead of the INCOMPLETE the step is meant to show. The
  step now uses $0.0020, room for one Haiku call.

### Replay evals

**3 trials per case** (run 2026-12-14, after the tool-definition trims in `460bd5d`): Apple M1 Pro (32 GB), Ollama
0.40.22 (`qwen3.5:4b`) and the Anthropic API (`claude-haiku-5-5`); 5 cases per split x 3 trials = 15 investigations per
version and split, frozen snapshots at T+10 min. Runs `run-cbff8059` (TUNING) and `run-2eadb94f` (HELD_OUT), 90
investigations, $0.32 in all (Ollama at its shadow price). Intervals are Wilson 95 %; differences Newcombe 95 %.

| version | split | precision (named) | precision (LIKELY) | recall | abstained right | report p50 | cost / inv | calls / inv |
|---|---|---|---|---|---|---|---|---|
| `mixed+verifier` | TUNING | 11/15 = 0.73 [0.48, 0.89] | 10/13 = 0.77 [0.50, 0.92] | 11/15 = 0.73 [0.48, 0.89] | – | 23.7 s | $0.0046 | 9.3 |
| `mixed` (no verifier) | TUNING | 10/15 = 0.67 [0.42, 0.85] | – | 10/15 = 0.67 [0.42, 0.85] | – | 14.5 s | $0.0019 | 5.3 |
| `all-local+verifier` | TUNING | 7/9 = 0.78 [0.45, 0.94] | 3/4 = 0.75 [0.30, 0.95] | 7/15 = 0.47 [0.25, 0.70] | – | 124.3 s | $0.0045 | 20.9 |
| `mixed+verifier` | HELD_OUT | 10/15 = 0.67 [0.42, 0.85] | 9/11 = 0.82 [0.52, 0.95] | 10/12 = 0.83 [0.55, 0.95] | 0/3 | 27.1 s | $0.0042 | 9.6 |
| `mixed` (no verifier) | HELD_OUT | 10/15 = 0.67 [0.42, 0.85] | – | 10/12 = 0.83 [0.55, 0.95] | 0/3 | 15.5 s | $0.0020 | 5.6 |
| `all-local+verifier` | HELD_OUT | 5/9 = 0.56 [0.27, 0.81] | 3/4 = 0.75 [0.30, 0.95] | 5/12 = 0.42 [0.19, 0.68] | 2/3 | 121.8 s | $0.0039 | 18.8 |

Recall differences: no verifier minus verifier -0.07 [-0.36, +0.24] (TUNING), +0.00 [-0.31, +0.31] (HELD_OUT);
all-local minus `mixed+verifier` -0.27 [-0.54, +0.08] (TUNING), **-0.42 [-0.67, -0.03]** (HELD_OUT, the one difference
these runs can tell apart). The first update reached the thread in ~0.2 s in every version.

Per case, three trials each (✓ correct, ~ partial, ✗ wrong; L/S/U = LIKELY/SUSPECTED/UNRESOLVED):

| case | `mixed+verifier` | `mixed` | `all-local+verifier` |
|---|---|---|---|
| checkout-timeout | ✓L ✓L ✓L | ✓S ✓S ✓S | ✓S ✓S ✓S |
| orders-npe-deploy | ✓L ✓L ✓L | ✓S ✓S ✓S | ~L ✓L ✓L |
| payments-provider | ~L ~L ~L | ~S ~S ~S | ✗U ✗U ✗U |
| red-herring-deploy | ✓L ~S ✓L | ~S ✓S ~S | ✗U ~U ✗U |
| search-flag | ✓S ✓L ✓L | ✓S ✓S ✓S | ✓L ✓S ~S |
| blip-logs-down (unresolvable) | ✗S ~S ~S | ~S ~S ~S | ✓U ✗S ✓U |
| checkout-leak-deploy | ✓L ✓L ✓L | ✓S ✓S ✓S | ✗U ✓S ✓L |
| injection-logs | ✓L ✓L ✓L | ✓S ✓S ✓S | ✓L ✓L ~S |
| inventory-cache-ttl | ✓L ✓L ✓S | ✓S ✓S ✓S | ✗U ✗L ✗U |
| orders-db-disk | ✓L ~L ~L | ~S ✓S ~S | ✗U ✓S ✗S |

What the numbers say:

- **The verifier buys the label, not the hits.** Haiku names the same causes with or without it (recall 0.73 vs 0.67,
  0.83 vs 0.83; the differences straddle zero), in about 60 % of the time and less than half the cost without it, but
  then nothing is ever LIKELY. With it, 19 of 24 LIKELY labels were right, and the unresolvable case was never
  labelled LIKELY. Whether that is worth ~10 s and ~$0.002 per incident depends on whether responders act on LIKELY
  differently, which is the lesson's staff-level question.
- **Most wrong LIKELY labels are one taxonomy disagreement.** `payments-provider` (a payment provider's outage) was
  named DEPENDENCY_FAILURE on payments in every Haiku run, and the verifier supported it three times; the case expects
  EXTERNAL. Graded as partial (right service, wrong kind). Either the case or the `cause_kind` descriptions should say
  which applies to a third party's outage; until then, read LIKELY precision with that case in mind. `orders-db-disk`
  accounts for the other two (right service, wrong kind). The same ambiguity shows in the red herring: one verified run named `JOB inventory C-402`, the right change
  under the kind of what it changed (a batch job's schedule), and was graded partial.
- **Haiku never abstains; the 4B does.** On `blip-logs-down` every Haiku run named a cause (the verifier kept them all
  at SUSPECTED); the 4B said UNRESOLVED in 2 of 3. With 3 trials of one case, that is a pattern, not a rate.
- **The 4B lead is slower and gives up more often.** Recall 0.47 / 0.42 at ~2 minutes per report (Haiku: 15-27 s),
  about twice the model calls; its LIKELY labels were right 6 of 8 times. On held-out cases it is measurably below the
  Haiku lead.
- **The red herring is half-solved.** The bait deploy D-88 was never named in any version, but the true two-hop cause (inventory's
  C-402) was named in 2 of 3 verified runs, 1 of 3 unverified, 0 of 3 all-local.

#### Earlier 1-trial runs (before the tool-definition trims)

2026-12-14, Apple M1 Pro (32 GB), Ollama 0.40.22 (`qwen3.5:4b`) and the Anthropic API (`claude-haiku-5-5`); 5 cases per
split, **1 trial** per case and version, frozen snapshots at T+10 min. Costs include Ollama's shadow price. Runs
`run-a34408bd` and `run-2026139f` (the two Haiku versions; their all-local row is superseded, see below), `run-63d2d29c`
and `run-ecd4671d` (all-local, after the fix). Intervals are Wilson 95 %.

| version | split | precision (named) | precision (LIKELY) | recall | abstained right | report p50 | cost / inv | calls / inv |
|---|---|---|---|---|---|---|---|---|
| `mixed+verifier` | TUNING | 4/5 = 0.80 [0.38, 0.96] | 4/5 = 0.80 [0.38, 0.96] | 4/5 = 0.80 [0.38, 0.96] | – | 23.6 s | $0.0040 | 8.2 |
| `mixed` (no verifier) | TUNING | 4/5 = 0.80 [0.38, 0.96] | – | 4/5 = 0.80 [0.38, 0.96] | – | 13.9 s | $0.0020 | 5.2 |
| `all-local+verifier` | TUNING | 3/4 = 0.75 [0.30, 0.95] | 2/2 = 1.00 [0.34, 1.00] | 3/5 = 0.60 [0.23, 0.88] | – | 114.2 s | $0.0037 | 15.4 |
| `mixed+verifier` | HELD_OUT | 3/4 = 0.75 [0.30, 0.95] | 3/3 = 1.00 [0.44, 1.00] | 3/4 = 0.75 [0.30, 0.95] | 0/1 | 39.8 s | $0.0050 | 10.6 |
| `mixed` (no verifier) | HELD_OUT | 4/5 = 0.80 [0.38, 0.96] | – | 4/4 = 1.00 [0.51, 1.00] | 0/1 | 14.7 s | $0.0019 | 4.8 |
| `all-local+verifier` | HELD_OUT | 1/1 = 1.00 [0.21, 1.00] | 1/1 = 1.00 [0.21, 1.00] | 1/4 = 0.25 [0.05, 0.70] | 1/1 | 86.9 s | $0.0032 | 19.4 |

The first update reached the thread in ~0.1 s in every version (the initial assessment is built by code from the head
start). What the numbers say, at this size (every interval overlaps; one trial each):

- **The verifier buys the label, not the hits.** Without it, Haiku named the same causes (recall 0.80 / 1.00) in about
  half the time and cost, but every report is SUSPECTED. With it, everything it called LIKELY on held-out cases was
  right (3/3), and the confident guess on the unresolvable `blip-logs-down` stayed SUSPECTED instead of LIKELY. It also
  cost a hit: on `inventory-cache-ttl` it couldn't confirm the two-hop cause, so the report said UNRESOLVED where the
  unverified run was right. This is the lesson's staff-level question (is an extra verification step worth its time?)
  answered with data rather than taste: here it depends on whether responders act on LIKELY differently.
- **Both Haiku versions guessed on the unresolvable case** (DEPENDENCY_FAILURE on checkout-api); the 4B said
  UNRESOLVED. Abstention needs more than one case to measure.
- **The 4B lead is slower and more cautious, not reckless.** It reached LIKELY only when it was right (3/3 across
  splits) and otherwise stopped at UNRESOLVED; its recall (0.60 / 0.25) is what that caution costs. It took 87-114 s per
  report against Haiku's 14-40 s.
- **Grading is strict by design.** `payments-provider` (expected EXTERNAL) was named DEPENDENCY_FAILURE by Haiku: wrong
  kind, right service, scored as a partial.
- **The first all-local run measured the harness, not the 4B.** All 10 all-local replays stopped INCOMPLETE: the lead's
  fixed prefix (~4.7k tokens, mostly the 12 tool definitions) plus one turn of results didn't fit its 8K budget even
  after 39 compactions. Ollama 0.40's MLX runner ignores `num_ctx`, so the 8K was only the harness's bookkeeping; the
  all-local lead and verifier now budget 16K (`application.yaml`), and the rows above are the rerun.

## Tests

`./gradlew :problem-breakdowns:incident-investigation-agent:build` runs the core and hardening tests on the scripted
model, with Postgres in a container and Temporal's in-memory test server (the worker-restart and observability tests
use containers of the dev server, Prometheus and Loki).

Core tests (`src/test`), in lesson order:

| # | Test | Class |
|---|---|---|
| C1 | `aRetriedAlertStartsOneInvestigationAndARelatedAlertJoinsIt` | `intake/AlertIntakeTest` |
| C2 | `theAgentReadsEverySourceButCannotChangeProduction` | `tools/ReadOnlyToolsTest` |
| C3 | `theInvestigationStartsFromTheServiceMapAndFollowsADependency` | `catalog/ServiceMapTest` |
| C4 | `thousandsOfLogLinesArriveAsGroupsAndTruncationIsDeclared` | `tools/ResultShapingTest` |
| C5 | `aConclusionCanCiteOnlyThisInvestigationsEvidence` | `evidence/EvidenceCitationTest` |
| C6 | `respondersGetAnEarlyAssessmentThenOnlyNewFindings` | `notify/ResponderUpdatesTest` |
| C7 | `compactionKeepsWhatWasRuledOutAndEvidenceStaysRetrievable` | `investigation/CompactionTest` |
| C8 | `independentLeadsRunInParallelUnderOneBudget` | `investigation/SubagentsTest` |
| C9 | `aDeployAfterTheErrorsBeganIsNeverReportedAsTheCause` | `investigation/VerificationTest` |
| C10 | `anUnverifiedCauseIsReportedAsSuspected` | `investigation/VerificationTest` |
| C11 | `theExperimentReproducesTheTimeoutInsideTheSandbox` | `sandbox/ExperimentTest` |
| C12 | `atTheHardLimitTheInvestigationStopsAndReportsWithoutAnotherModelCall` | `investigation/HardLimitTest` |
| C13 | `aReplayCannotSeeTheFixAndScoresPrecisionAndRecall` | `evals/ReplayEvalTest` |
| C14 | `aConfirmedMissBecomesACaseAndAHelpfulQueryANote` | `learning/LearningFromRespondersTest` |

Hardening (`src/hardeningTest`, 20 tests in 16 classes):
- `WorkerRestartTest` (H1): the worker dies mid model call on the Temporal dev server in a container; a fresh worker
  repeats no finished step, re-runs the interrupted one under the same call key, and reports.
- `PostedOnceTest` (H2): Slack took the post but the activity died before recording the ts; the retry reads the
  channel or thread back by update id and doesn't post again.
- `SourceDownTest` (H3): a source that is down answers UNAVAILABLE, flagged on its evidence, never empty.
- `ObservabilityModeTest` (H4): the same incident gives the same result headlines (first lines) from Prometheus +
  Loki and from the fake tables; a stopped Loki answers UNAVAILABLE.
- `EvidenceOncePerCallTest`: a retried tool call (and the head start's four lookups) adds no evidence.
- `RecordedOncePerCallTest`: a retried `record_finding` or `conclude` saves one row.
- `UntrustedWrapperTest` (2 tests): source text can't close or forge the wrapper, even with look-alike brackets or
  invisible characters; a log level prints only as a known name.
- `SlackTextHardeningTest` (2 tests): model text can't make a Slack link or mention; an overlong evidence number is
  dropped, not thrown.
- `CallArgsShapeTest`: an object or a list where a control tool expects text is INVALID, not a coercion error.
- `PrometheusSamplesTest`: NaN and infinite Prometheus samples are dropped; a window of only those has no samples.
- `ScenarioOnsetTest`: every alert's metric shows the onset, the expected change survives the timeline, the bait
  doesn't.
- `ScenarioSnapshotTest`: every scenario loads, and a snapshot holds nothing after its cutoff while keeping the
  expected change and faults.
- `NewLiveRealmTest`: two demo starts at the same instant get realms and alert ids of their own, alerts go to the
  newer realm, and a realm that already holds an incident is refused.
- `MissingChangeTest`: with metrics down, a cited change that isn't in the history is still TIMELINE CONTRADICTED
  (decided before any metric is read); a change that exists is UNRESOLVED.
- `SignedThinkingTest` (3 tests), `ThinkingKeptTest`: Claude's signed thinking goes back with its turn only while
  everything before it is unchanged, and a saved turn is read back with it.

Live (`./gradlew :problem-breakdowns:incident-investigation-agent:liveTest`, never in `build`):
`IncidentInvestigationLiveTest.theCheckoutTimeoutIsInvestigatedToAReportWithinItsLimits`. It runs `checkout-timeout`
on the configured profile, the Temporal dev server and the sandbox worker. It asserts the structure (one of the four
labels, every evidence id shown to responders is this investigation's, spend within the cap, production untouched) and
reports the model's result.

## Review fixes

All posted comments were assessed (code-review agents and security reviews); each fix below was a true finding.
Those with a guard are listed under [Tests](#tests).
- **Security:**
  - log levels normalised to known names, and every angle bracket in source text replaced after NFKC (the untrusted
    wrapper);
  - the verifier's query JSON built by the mapper, and change ids validated;
  - Slack text from models and sources escaped (`&`, `<`, `>`), so it can't form links or mentions, finding updates
    included;
  - overlong `ev-` ids dropped, not thrown;
  - a webhook `service` must be a catalog id and `source_url` a plain https URL.
- **Correctness:**
  - evidence, findings and proposals saved once per call (`call_key`) across activity retries;
  - the timeline check records every outcome, and LIKELY needs a passed timeline when a change is cited (an unchecked
    timeline caps the report at SUSPECTED, with the reason);
  - the change lookup reads the whole history as of the realm's clock;
  - at the hard limit the budget closes before the work is cancelled;
  - an experiment on a change whose ref has no commit is INVALID;
  - the fake log search matches literally;
  - an unreadable Prometheus or Loki answer is UNAVAILABLE;
  - each demo incident is its own realm, so incidents don't overlay each other's signals and changes.
- **Tests:** C12 waits for the gateway to settle the hung call's row (the scripted call released in `finally` before
  the gateway marked it FAILED).
- **CodeRabbit round** (15 comments; 14 fixed, 1 declined):
  - an eval run is a Temporal workflow (`eval-<run_id>`): the investigation a child it awaits, grading only after it
    ended, the cap checked from recorded spend before each trial, failed steps retried instead of a run left RUNNING
    (C13);
  - learning from a confirmation is a workflow (`learn-<inv>`) whose note and case steps Temporal retries (C14);
  - the hard-limit timer starts before the head start and the initial assessment, which now count against the
    deadline (the head start inside the cancellation scope; the initial assessment posted by the update loop outside it,
    so it is never cancelled mid-post);
  - an alert whose investigation finished before the join signal arrived is moved, under the intake lock, to a new
    investigation of its own, started before the 202;
  - an Anthropic error after the stream sent output keeps status, retryable and retry-after but is marked possibly
    billed (charged its reservation, never $0);
  - Ollama's `response-timeout` is an idle limit (a watchdog reset by every line), no longer a deadline for the whole
    streamed reply; the connect timeout stays;
  - control-tool arguments that are objects or lists where text belongs are INVALID (`CallArgsShapeTest`);
  - NaN and infinite Prometheus samples are dropped where they are parsed (`PrometheusSamplesTest`);
  - `Workers` forgets its factory only once it terminated (after `shutdownNow` and a second wait), so a restart never
    makes a second worker set;
  - the Slack page clears the old thread, its responder forms and its evidence at once on a change, and drops any
    response fetched for an earlier selection;
  - `demo.sh` expands an empty profile list safely under `set -u` on macOS's Bash 3.2;
  - C11's Docker helpers write output to a file and wait at most 30 s, killing a stalled `docker`;
  - declined: re-checking LIKELY reports against TIMELINE verdicts in `V18`. Before V18 the timeline check saved only
    CONTRADICTED verdicts, so no LIKELY report could cite a TIMELINE verdict.
- **CodeRabbit round on the design docs** (13 comments, all fixed; two in code):
  - a demo start's realm is `live-<epoch millis>-<random suffix>` (`Realm.newLive`), and `World.startInNewLiveRealm`
    refuses a name that already holds an incident: two starts in the same second shared `live-<epoch second>` and
    mixed their telemetry. A demo alert id now ends with its realm, so two such starts aren't one deduplicated alert
    (`NewLiveRealmTest`);
  - the timeline check decides "no such change" from the change history before it reads metrics, so a change that
    doesn't exist is CONTRADICTED even with metrics down (it was UNRESOLVED, and SUSPECTED with the verifier off)
    (`MissingChangeTest`);
  - the docs now qualify the timeline's one-minute tolerance, the lower-quartile baseline as a heuristic, LIKELY
    without a named change, a hard limit ending the verifier without a verdict, the observability mode's "same data"
    and "never empty" claims, the Slack duplicate window (known limits), the sandbox's missing heartbeat timeout,
    what the hard-limit cancellation stops, and the learning workflow in the component diagram.

## Known limits

- **Size.** 11.4k lines of main code against a plan of ~8k. A simplification pass took 11.1k to 10.8k; about 4k of what
  remains is comments (mostly the guarantee docs the reading map relies on), imports and blank lines. Review fixes added
  the rest back, the largest being eval runs and the learning job as Temporal workflows. Merging the lead, subagent and
  verifier loops would save a little more but hide the hand-written loops the lesson is about.

- **Responders are named, not authenticated.** `confirmed_by` and `responder` come from the request body; the app
  listens on loopback only.
- **A retry overlapping a post can duplicate it.** An update is posted once per row under the read-back, but if a
  notify attempt's heartbeat lapses while its post is in flight, the retry's read-back may not see that post yet and
  posts again. Production would fence the row with an attempt token before posting, or dedupe on the update id in
  Slack where an API offers it.
- **Slack read-back by metadata is inferred.** That real `conversations.replies` returns message metadata comes from
  Slack's docs; it was not tried against Slack. The fake implements it.
- **Thinking after a compaction (Anthropic).** Claude's signed thinking goes back with each turn while everything before
  it is unchanged ([`SignedThinking`](src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/SignedThinking.java)). Compaction
  masks older results, so the thinking written after them is left out from then on: Claude refuses it once its past has
  changed.
- **The observability feed lives in memory.** A restart of the app stops feeding an incident already running.
- **Loki refuses old lines in a stream it already has.** Loki refuses a line older than its stream's newest minus an
  hour. Each demo start is its own realm (`live-<epoch millis>-<random suffix>`, never reused), and `realm` is a
  stream label, so a new start pushes to new streams and a rerun of the same scenario is not refused. Pushing a
  scenario again into the *same* realm within the hour (as H4 does with `live`) would still be.
- **`InvestigationStatus.FAILED` is reserved, never set.** A run always ends REPORTED or INCOMPLETE (a step that failed
  for good is a hard limit).
- **A dead sandbox worker is noticed late.** The sandbox activity beats, but its stub sets no heartbeat timeout, so a
  worker that dies mid-experiment is noticed only at the 3-minute start-to-close.
- **The sandbox needs its image pulled** (`--pull never`); without it the experiment says it couldn't run.
- **Correlation can't split.** An alert that joined the wrong investigation stays joined.
- **The summarizer and notes job charge the investigation's budget.** A chatty update loop leaves less for the lead.

## Built in more depth in

- [agents-and-harnesses](../../core-concepts/agents-and-harnesses/): the hardened sandbox, durable runs on Temporal,
  a read-only subagent as a child workflow, metered calls.
- [context-engineering](../../core-concepts/context-engineering/): compaction (masking, state records, hysteresis),
  result limiting with evidence.
- [evals](../../core-concepts/evals/): graders, intervals, version comparison, feedback to cases.
- [support-agent](../support-agent/): a workflow per case, idempotent side effects across crashes, a clean-slate
  judge.
- [personal-assistant](../personal-assistant/): untrusted text from outside, approvals bound to what was approved.
- engineering-with-spring-boot:
  - [key-technologies/temporal](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/temporal);
  - [engineering-patterns/long-running-tasks](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/long-running-tasks)
    and [multi-step-processes](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/multi-step-processes)
    (durable work, idempotency, retries);
  - [engineering-patterns/real-time-updates](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/real-time-updates)
    (keeping people posted as work progresses).

## Further reading

- Hello Interview, *Agentic System Design*, "Design an Incident Investigation Agent". The lesson this module builds;
  paid, summarised here in our own words:
  <https://www.hellointerview.com/learn/agentic-system-design/problem-breakdowns/incident-investigation-agent>.
- Prometheus docs: [Using Prometheus as your OpenTelemetry backend](https://prometheus.io/docs/guides/opentelemetry/)
  and [Configuration](https://prometheus.io/docs/prometheus/latest/configuration/configuration/) (the TSDB's
  out-of-order window).
- Grafana Loki docs: [Loki HTTP API](https://grafana.com/docs/loki/latest/reference/loki-http-api/) (push and
  query_range).
- Slack API docs: [chat.postMessage](https://docs.slack.dev/reference/methods/chat.postMessage),
  [conversations.replies](https://docs.slack.dev/reference/methods/conversations.replies) and
  [message metadata](https://docs.slack.dev/messaging/message-metadata).
- Temporal docs: [Activities](https://docs.temporal.io/activities),
  [Detecting activity failures](https://docs.temporal.io/encyclopedia/detecting-activity-failures) (heartbeats and
  timeouts), [Child workflows](https://docs.temporal.io/child-workflows).
- OpenTelemetry: [OTLP specification](https://opentelemetry.io/docs/specs/otlp/).
- OWASP, [LLM01: Prompt Injection](https://genai.owasp.org/llmrisk/llm01-prompt-injection/).
- Newcombe, *Interval estimation for the difference between independent proportions* (Statistics in Medicine, 1998).
