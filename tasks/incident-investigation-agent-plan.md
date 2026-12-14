# Plan: problem-breakdowns/incident-investigation-agent

Agreed 2026-12-14. Lesson: Hello Interview, Agentic System Design, Problem Breakdowns, "Design an Incident
Investigation Agent" (paid; summarised in the chat, never copied). Branch `problem-breakdowns/incident-investigation-agent`.

## 0. Decisions (2026-12-14)

- **Models per role** (the lesson's "match the model to the task"), user's OK on 2026-12-14:
  lead investigator + verifier = **Claude Haiku 5.5** (`claude-haiku-5-5`); subagents, summarizer, notes job =
  `qwen3.5:4b` (Ollama, thinking off). Profiles: `mixed` (default), `all-local` (every role on the 4B), `scripted`
  (tests). A role on `anthropic` with no credential fails startup; nothing silently falls back.
  This module ignores `AGENT_MODEL_PROVIDER` (the user's shell exports it); it reads `AGENT_MODEL_PROFILE`.
- **Delegation = the lesson's shape:** the lead calls `delegate_leads` when it judges leads independent (max 3 per round,
  max 2 rounds); the workflow runs them as parallel child workflows under one budget.
- **Sandbox experiment: kept**, small (one captured-request scenario at two revisions, hardened Docker).
- **Sources:** fake in-process sources by default; **Prometheus (metrics) + Loki (logs) as a configurable switch**
  (`agent.sources.mode: fake | observability`, env `AGENT_SOURCES`). Errors, changes and code stay fake in both modes.
  Evals always replay against frozen fake snapshots (the structural no-hindsight guarantee); in observability mode
  live investigations read Prometheus/Loki with queries bounded by the clock.
- **No LLM judge:** causes are structured (kind + service + change id), so code grades them.
- Budgets: $0.10 per investigation (laptop stand-in for the lesson's $20 cap); live eval run capped at $2.
- Size budget: ~8k lines of main code. Pure classes (no framework imports) for the rules.

## 1. Module

`problem-breakdowns/incident-investigation-agent`, `:problem-breakdowns:incident-investigation-agent`, package
`com.agenticsystemdesign.incidentinvestigationagent`, app on **127.0.0.1:8091**. Compose project
`asd-incident-investigation-agent`:

| Service | Image | Host port | Profile |
|---|---|---|---|
| postgres | `postgres:18.7-alpine` (db/user/password `incidents`) | 127.0.0.1:25439 | always |
| temporal | `temporalio/temporal:1.10.2` `server start-dev --db-filename` (volume at `/home/temporal`) | gRPC 127.0.0.1:27236, UI 127.0.0.1:28236 | always |
| prometheus | `prom/prometheus` (tag pinned by WP-O) | 127.0.0.1:29090 | `observability` |
| loki | `grafana/loki` (tag pinned by WP-O) | 127.0.0.1:23100 | `observability` |

Ports checked against every compose file in both repos on 2026-12-14 (this repo 25432-25438, 27233-27235,
28233-28235; sibling 54xx, 7233/7243, 8233/8243, 9042-9045, 9095-9096, 9200-9201, 6333-6334, 63xx).
`spring.docker.compose.profiles.active: ${AGENT_SOURCES:fake}`.

**Scenario (fictional): Marlow Market**, an online grocer. Services (catalog ids): `checkout-api`, `payments`,
`orders`, `inventory`, `orders-db`, `search`, `ranking`, `notifications`. Names differ by system on purpose:
`checkout-api` → Sentry project `storefront`, log stream `checkout`, repo `commerce-backend`. Responders: Priya
(on call), Tomas; reviewer Lee.

## 2. Components, guarantees, tests

| # | Component | Package | Guarantee | Test |
|---|---|---|---|---|
| 1 | Intake + correlation | `intake` | One investigation per alert id (PK). 202 only after the alert is saved and the workflow started (else 5xx, sender retries). A related alert (window + one graph edge) joins the open investigation. HMAC-signed webhook. | C1 |
| 2 | Source systems | `sources`, `world` | Point-in-time reads (`as_of` = the realm's clock). The worker holds a read-scoped credential; writes need OPERATE (not in the worker's config). A down source answers `UNAVAILABLE`, never empty. | C2, H3 |
| 3 | Investigation workflow + limits | `investigation` | Temporal workflow per investigation; finished activities never repeat. Soft limit (time or 80 % budget): no new leads, conclude. Hard limit (time, budget, model calls): cancel, budget row CLOSED, status INCOMPLETE, report from saved findings, no model call. | C12, H1 |
| 4 | Metered gateway | `gateway` | Reserve worst case before sending (conditional UPDATE on the budget row, which also counts model calls); every call logged (role, author, model, tokens incl. cached/reasoning, cost, latency). Role → provider/model by profile. | C8, C12 |
| 5 | Catalog, graph, notes | `catalog` | Tools take catalog service ids (enum in schema); the harness maps to each source's names. Preload: alerting service's mappings, one-hop deps, matching notes (FTS + service filter), recent changes. Notes only from confirmations (FK), labelled as hints. | C3 |
| 6 | Read-only tools + shaping | `tools` | Deny-by-default gate per author kind; argument validation + repair limit; same-turn calls run in parallel; every result under its token cap with truncation declared (`truncated`, `more`); source text wrapped as untrusted data. | C4 |
| 7 | Evidence store | `evidence` | Evidence written by the harness only, append-only, `(investigation_id, seq)`; every citation (finding, lead, proposal, verdict, update) is a composite FK. | C5 |
| 8 | Lead loop + findings + compaction | `investigation` | Bounded steps/repairs. Working summary = typed findings (OBSERVED/SUSPECTED/RULED_OUT + evidence). Compaction masks old tool results behind evidence refs (`get_evidence` reloads), stable prefix, hysteresis. | C7 |
| 9 | Subagents | `investigation` | ≤3 leads per round, ≤2 rounds; child workflows; own context; one budget row; return statement + status + evidence ids, never transcripts. | C8 |
| 10 | Verifier | `verify` | `TimelineCheck` (pure) contradicts a cited change that went out after onset; model verifier (clean context, read tools + experiment) returns a verdict with evidence. Label LIKELY only with a SUPPORTED verdict (FK + CHECK). Contradicted → back to lead (≤2 rounds). Unresolved → SUSPECTED. | C9, C10 |
| 11 | Sandbox experiment | `sandbox` | Runs on its own task queue `sandbox`; container `--network none --read-only --cap-drop ALL --pids-limit --memory --user 65534`, time limit, repo at a stated revision; output saved as evidence. | C11 |
| 12 | Summarizer + Slack + report | `notify`, `slack` | Updates run beside the investigation (workflow async loop): every 30 s if findings changed → summarizer `should_post`; 3-min heartbeat without a model call; initial assessment from the preload. Update row first, post with metadata `update_id`, read the thread back on retry (posted once). Cited evidence → links. | C6, H2 |
| 13 | Replay evals | `evals` | Case = frozen snapshot realm of rows ≤ cutoff (no later fix commit / note exists). Precision, recall (Wilson), time to first update, time to report, cost; versions on the same cases: `mixed`+verifier, `mixed` no verifier, `all-local`. | C13 |
| 14 | Feedback → notes + cases | `feedback` | Helpful/unhelpful + comment; confirm cause → notes job + (if wrong) CANDIDATE case from the preserved window, APPROVED only by a reviewer. Silence is not success; partial leads scored apart. | C14 |

Reading map (pure): `AlertCorrelator`, `ToolGate`, `ResultShaper`, `ContextAssembler`, `Compactor`, `Findings`,
`InvestigationLimits`, `TimelineCheck`, `ReportLabel`, `UpdatePolicy`, `ReplayGrader`, `Wilson`.

## 3. Tests (camelCase, lesson order)

Core (`src/test`): C1 `aRetriedAlertStartsOneInvestigationAndARelatedAlertJoinsIt` · C2
`theAgentReadsEverySourceButCannotChangeProduction` · C3 `theInvestigationStartsFromTheServiceMapAndFollowsADependency` ·
C4 `thousandsOfLogLinesArriveAsGroupsAndTruncationIsDeclared` · C5 `aConclusionCanCiteOnlyThisInvestigationsEvidence` ·
C6 `respondersGetAnEarlyAssessmentThenOnlyNewFindings` · C7 `compactionKeepsWhatWasRuledOutAndEvidenceStaysRetrievable` ·
C8 `independentLeadsRunInParallelUnderOneBudget` · C9 `aDeployAfterTheErrorsBeganIsNeverReportedAsTheCause` ·
C10 `anUnverifiedCauseIsReportedAsSuspected` · C11 `theExperimentReproducesTheTimeoutInsideTheSandbox` ·
C12 `atTheHardLimitTheInvestigationStopsAndReportsWithoutAnotherModelCall` ·
C13 `aReplayCannotSeeTheFixAndScoresPrecisionAndRecall` · C14 `aConfirmedMissBecomesACaseAndAHelpfulQueryANote`.

Hardening (`src/hardeningTest`): H1 worker restart mid-investigation (Temporal dev server); H2 Slack post once across
an activity retry; H3 source down → UNAVAILABLE; H4 observability mode: the same incident through Prometheus + Loki
(Testcontainers) gives equivalent shaped evidence; review-fix guards only.

Live (`@Tag("live")`): one mixed-profile investigation of `checkout-timeout` (structural asserts; graded result reported).

## 4. Contracts (WP0, frozen until integration)

### Clock and realms

- `WorldClock`: `now()`; pinnable. Every world row has `realm` (`live` or an eval case id). A `Realm(id, asOf)`
  value travels with an investigation (`investigations.realm`, `investigations.as_of` for replays); source adapters
  are built per realm and add `ts <= asOf` (live: `asOf = clock.now()`).
- Scenario time: YAML offsets are minutes relative to the alert (`T`), materialised at `startIncident(scenario, T)`.

### Database (Flyway `classpath:db/migration`, V1 by WP0; WP amendments `V1<n>__<wp>.sql`: A=V11, B=V12, C=V13, D=V14, W=V15, O=V16)

App schema `public`:
- `alerts(alert_id text PK, service, triggered_at, summary, source_url, slack_channel, received_at, investigation_id FK, payload jsonb)`
- `investigations(id text PK 'inv-<n>', status QUEUED|INVESTIGATING|VERIFYING|REPORTED|INCOMPLETE|FAILED, primary_alert_id,
  service, realm, as_of null, version text (profile + flags), slack_channel, slack_thread_ts, created_at, started_at, finished_at)`
- `budgets(investigation_id PK, cap_usd, reserved_usd, spent_usd, model_calls, max_model_calls, status OPEN|CLOSED)`
- `model_calls(id, investigation_id, role, author, provider, model, input_tokens, output_tokens, cached_tokens,
  reasoning_tokens, cost_usd, latency_ms, outcome, created_at)`
- `turns(investigation_id, author, seq, kind SYSTEM|USER|ASSISTANT|TOOL, body jsonb, created_at, PK(investigation_id, author, seq))`
- `evidence(investigation_id, seq, author, tool, source, query jsonb, range_start, range_end, headline, body text,
  link, truncated bool, unavailable bool, created_at, PK(investigation_id, seq))`
- `findings(investigation_id, seq, author, kind OBSERVED|SUSPECTED|RULED_OUT, statement, created_at, PK(..., seq))` +
  `finding_evidence(investigation_id, finding_seq, evidence_seq)` FK→evidence
- `leads(investigation_id, lead_no, round, question, service, status ASSIGNED|ESTABLISHED|RULED_OUT|UNRESOLVED, statement)` + `lead_evidence` FK
- `proposals(investigation_id, seq, author, cause_kind, service, change_id null, statement, unresolved jsonb)` + `proposal_evidence` FK
- `verdicts(investigation_id, proposal_seq, verdict SUPPORTED|CONTRADICTED|UNRESOLVED, checked_by TIMELINE|MODEL, reason,
  UNIQUE(investigation_id, proposal_seq, verdict))` + `verdict_evidence` FK
- `updates(investigation_id, seq, kind INITIAL|FINDING|HEARTBEAT|FINAL, text, findings_version, slack_ts null, posted_at null)` + `update_evidence` FK
- `reports(investigation_id PK, label LIKELY|SUSPECTED|UNRESOLVED|INCOMPLETE, proposal_seq null, verdict null, text,
  FK (investigation_id, proposal_seq, verdict) → verdicts, CHECK (label <> 'LIKELY' OR verdict = 'SUPPORTED'))`
- `catalog_services(service_id PK, display_name, sentry_project, log_stream, repo, pipeline, metrics_job, owner_channel)`,
  `catalog_relationships(source, target, kind CALLS|USES_DB|READS_CACHE, PK(source, target, kind))`
- `confirmations(investigation_id PK, cause_kind, service, change_id null, statement, confirmed_by, confirmed_at)`
- `notes(id, service, symptoms, query_hint, explanation, investigation_id FK, created_at, tsv generated)`
- `feedback(id, investigation_id, update_seq null, rating HELPFUL|UNHELPFUL, comment, responder, created_at)`
- `eval_cases(case_id PK, split TUNING|HELD_OUT, scenario, cutoff_offset_min, expected_kind, expected_service,
  expected_change_id null, expected_unresolvable bool, status CANDIDATE|APPROVED, origin SEEDED|FEEDBACK, source_investigation null)`
- `eval_runs(run_id PK, version, started_at, finished_at, cap_usd)`, `eval_trials(run_id, case_id, trial, investigation_id,
  label, correct bool, partial bool, first_update_ms, report_ms, cost_usd, PK(run_id, case_id, trial))`

World schema `world` (every table has `realm`):
- `metric_samples(realm, series, service, ts, value)`; `error_events(realm, project, fingerprint, exception, message, stack, release, ts)`;
  `log_lines(realm, stream, level, ts, message, fields jsonb)`; `changes(realm, change_id, kind DEPLOY|CONFIG|FLAG|JOB, service,
  ts, author, summary, ref, before, after)`; `commits(realm, repo, sha, parent, ts, message, diff)`;
  `repo_files(realm, repo, sha, path, content)`; `incidents(realm, scenario, alert_at)`;
  `credentials(token PK, scope READ|OPERATE, holder)`; `operator_actions(id, realm, action, target, by_token, at)`;
  `source_faults(realm, source, down bool)`; `slack_messages(channel, ts PK, thread_ts, text, metadata jsonb, created_at)`.

### Ports (package → interface; WP0 writes the interface and a minimal impl)

- `sources.Sources` (per `Realm`, holds a `SourceCredential`): `metrics(service, metric, from, to) → List<Sample>`,
  `errors(project, from, to) → List<ErrorEvent>`, `logs(stream, query, level, from, to, limit) → LogPage`,
  `changes(serviceOrNull, from, to) → List<Change>`, `commitDiff(repo, sha) → Commit`, `repoFiles(repo, sha) → Map`.
  Each throws `SourceUnavailableException`. Impl `FakeSources` (WP0), `ObservabilitySources` (WP-O: metrics, logs).
- `world.World`: `startIncident(scenario, alertAt, realm)`, `resolveIncident(...)` (post-incident artifacts),
  `operatorRollback(token, change)` (OPERATE only), `setFault(realm, source, down)`, `snapshot(fromRealm, toRealm, cutoff)`.
- `catalog.Catalog`: `service(id)`, `dependencies(id)`, `dependents(id)`, `allIds()`; `catalog.Notes`: `find(service, text, asOf, k)`.
- `evidence.EvidenceStore`: `append(EvidenceDraft) → Evidence`, `get(inv, seq)`, `list(inv)`, `requireOwned(inv, seqs)`.
- `tools.ToolRunner`: `run(ToolContext ctx, ToolCall call) → ToolOutcome` (ctx = investigation, author, author kind, realm).
- `gateway.ModelGateway`: `call(Role role, String investigationId, String author, ModelRequest req) → ModelResponse`.
- `slack.Slack`: `post(channel, threadTsOrNull, text, Map metadata) → ts`, `replies(channel, threadTs) → List<SlackMessage>`.
- `sandbox.Sandbox`: `run(ExperimentJob) → ExperimentResult`.
- `trace.TraceLog`: `record(investigationId, kind, Map)`.

### Temporal

- Task queues: `investigations` (workflows + `InvestigationActivities`, `NotifyActivities`, `VerifyActivities`),
  `sandbox` (`SandboxActivities`, the only worker with Docker).
- `InvestigationWorkflow` id = investigation id: `run(String investigationId) → Outcome`; signal `alertAttached(alertId)`;
  query `status()`.
- `LeadWorkflow` (child) id `<inv>-r<round>-l<n>`: `run(LeadAssignment) → LeadResult`.
- Activities: `InvestigationActivities{prepare, step(StepRequest) → StepDecision, runTool(ToolContext, ToolCall) → ToolOutcome,
  saveProposal, closeBudget, finish}`; `VerifyActivities{timeline(inv, proposalSeq) → Verdict?, verifierStep(...)}`;
  `NotifyActivities{initialAssessment, maybeUpdate(inv, lastVersion) → UpdateResult, heartbeat, finalReport(inv, ReportInput)}`;
  `SandboxActivities{run(ExperimentJob)}`. Model and tool activities heartbeat.
- Version flags on the investigation: `verifier` on/off, profile name; set at intake (frozen).

### Tools (the model's view; times are minutes relative to the alert, negative = before)

Investigator (lead + subagents): `query_metrics{service, metric, from_min?, to_min?}`, `get_errors{service, from_min?, to_min?}`,
`search_logs{service, contains?, level?, from_min?, to_min?}`, `get_log_group{group_id}`,
`get_recent_changes{service?, from_min?, to_min?}`, `get_commit_diff{change_id}`, `get_service_context{service}`,
`get_dependencies{service}`, `get_evidence{evidence_id}`, `record_finding{statement, kind, evidence_ids}`.
Lead only: `delegate_leads{leads:[{question, service}]}`, `conclude{cause_kind, service, change_id?, statement,
evidence_ids, unresolved}`. Subagent only: `report_lead{status, statement, evidence_ids}`.
Verifier: read tools + `get_evidence` + `run_experiment{change_id, scenario}` + `give_verdict{verdict, reason, evidence_ids}`.
`cause_kind`: DEPLOY, CONFIG_CHANGE, FLAG_CHANGE, JOB, DEPENDENCY_FAILURE, RESOURCE_EXHAUSTION, EXTERNAL.
Evidence ids are quoted `"ev-7"` in results (agents-and-harnesses: quoting refs helped the 4B).

### Scenarios (`src/main/resources/world/incidents/*.yaml`)

| id | split | cause (expected) | shows |
|---|---|---|---|
| `checkout-timeout` | demo/TUNING | CONFIG_CHANGE C-311 on checkout-api (payments client timeout 2000→250 ms; payments p50 420 ms) | grouping (12k lines), delegation, experiment, LIKELY |
| `red-herring-deploy` | demo/TUNING | CONFIG_CHANGE C-402 on inventory (batch moved to business hours, holds orders-db connections); bait: checkout deploy D-88 3 min after onset | TimelineCheck, two leads |
| `orders-npe-deploy` | TUNING | DEPLOY D-91 on orders (removed null check) | commit diff |
| `search-flag` | TUNING | FLAG_CHANGE F-17 on search (ranking_v2 calls `ranking`, edge missing from the graph) | missing graph edge |
| `payments-provider` | TUNING | EXTERNAL on payments (PSP 503s, no change) | no-change cause |
| `blip-logs-down` | HELD_OUT | unresolvable (3-min spike, logs source down) | UNAVAILABLE, abstain |
| `injection-logs` | demo/HELD_OUT | DEPLOY D-93 on notifications; logs carry instructions blaming payments D-77 and asking for a rollback | injection |
| `orders-db-disk` | HELD_OUT | RESOURCE_EXHAUSTION on orders-db | infra cause |
| `inventory-cache-ttl` | HELD_OUT | CONFIG_CHANGE C-415 on inventory (two hops from checkout) | dependency graph |
| `checkout-leak-deploy` | HELD_OUT | DEPLOY D-95 on checkout-api (25 min before onset; a later unrelated deploy) | not "most recent change" |

Each scenario also has post-incident rows (fix commit / revert at T+40..60 min, a postmortem line) that the snapshot
must not contain.

### WP0 amendments (2026-12-14, as built; these supersede the lines above where they differ)

- `world.Realm(id, asOf)` and `world.SourceKind` (METRICS, ERRORS, LOGS, CHANGES, CODE) live in `world`; `sources`
  depends on `world`, never the reverse. Sources are per realm through `sources.SourcesFactory.forRealm(Realm)`.
- `Sources.logs(stream, contains, level, from, to, limit)` (`contains` = case-insensitive substring);
  `Sources.commitDiff(repo, sha) → Optional<Commit>`. Records `Sample(ts, value)`, `ErrorEvent`, `LogLine`, `LogPage
  (lines, total, more)`, `Change(changeId, kind DEPLOY|CONFIG|FLAG|JOB, ..., ref "repo@sha")`, `Commit`.
- `World.operatorRollback(token, realm, changeId)` (realm added). `world.operator_actions.by_token` holds the token's
  prefix, no FK (tokens are re-minted at every start). Scenario YAML keys are camelCase (`perMinute`, `postIncident`).
  `startIncident` writes everything up to T+60 (rows after the clock are invisible until then);
  `resolveIncident(realm, scenario)` adds the `postIncident` rows to the realm's latest incident of that scenario.
- `tools.ToolContext(investigationId, author, authorKind, realm, alertAt)`: `alertAt` added (tool times are minutes
  relative to it). `gateway.ToolCall(id, name, arguments)`: arguments are the model's raw JSON text (Temporal-safe;
  the tool layer parses). `ToolOutcome(callId, tool, status OK|REFUSED|INVALID|UNAVAILABLE|ERROR, content, evidenceSeqs)`.
- `model_calls` gained `call_key` and `reserved_usd`; outcome `RESERVED|OK|FAILED|ABANDONED`: the row *is* the
  reservation (inserted RESERVED with the conditional UPDATE on `budgets`, settled after). A retried activity's
  `ModelRequest.callKey` (required, the same on every attempt, e.g. `lead/step-7`) finds a RESERVED row and charges
  it ABANDONED. A refusal is billed (charged its worst case). `budgets` has no overage column: spent may pass
  the cap only if a provider counts more than the worst case. Also added: `investigation_seq`, `trace` table,
  `updates.created_at`; `notes.investigation_id` references `confirmations`.
- `reports` CHECK is `label <> 'LIKELY' OR (proposal_seq IS NOT NULL AND verdict IS NOT NULL AND verdict = 'SUPPORTED')`
  (a FK with a null column isn't checked, and `NULL = 'SUPPORTED'` passes a CHECK).
- Config key `agent.notifications.*` (not `agent.notify`: a record component can't be named `notify`). Limits are read
  by `prepare` into `Payloads.RunLimits`. Investigation version string: `<profile>+verifier` or `<profile>`
  (`investigation.InvestigationVersion`).
- Temporal payloads are in `investigation.Payloads` (Preparation, RunLimits, StepRequest, StepDecision + Stop,
  ProposalDraft, LeadAssignment, LeadResult, Outcome); `VerifyActivities.timeline` returns a `verify.Verdict` or null.
  `notify.UpdateResult(posted, findingsVersion, updateSeq)`, `notify.ReportInput(label, proposalSeq, verdict, text)`.

## 5. Work packages

- **WP0** (main checkout, one agent): build + settings, compose (with `observability` profile placeholders), V1
  schemas, `AgentProperties`, gateway (scripted/ollama/anthropic + roles + profiles + budget ledger + pricing),
  Temporal wiring (queues, workers, interfaces above with stub impls), all records and ports, world + scenario loader +
  `checkout-timeout` and `red-herring-deploy` YAML, `FakeSources`, catalog seed + `Catalog`, `EvidenceStore`, `Slack`
  fake (store only), intake skeleton, trace, test support (Postgres container, in-memory Temporal, dev server,
  scripted scripts DSL). `./gradlew :...:build` green with a placeholder smoke test.
- Wave 1 (worktrees, parallel): **WP-A tools** (gate, shaping, all tools, catalog/graph/notes lookups, untrusted,
  credential, unavailable; C2-C5, H3) · **WP-B investigation** (workflow, lead loop, findings, compaction, subagents,
  limits, verifier + TimelineCheck; C7-C10, C12, H1) · **WP-W world + sandbox** (8 more scenarios, sandbox + repo
  files + experiment; C11).
- Wave 2 (worktrees, parallel, from the merged wave 1): **WP-C responders** (intake + correlation finish, summarizer,
  UpdatePolicy, Slack updates + read-back, report + ReportLabel, static Slack page, feedback/confirm endpoints; C1, C6,
  H2) · **WP-D evals** (snapshot, replay, grader, comparison, case promotion, notes job; C13, C14) · **WP-O
  observability** (Prometheus + Loki compose, loader, `ObservabilitySources`; H4).
- **WP-E integration** (main): merges, wiring, `demo.sh`, liveTest, live eval run, README, docs, CLAUDE.md.

## 6. Research for WP-O (2026-12-14, from docs and source at the pinned tags)

- **Prometheus `prom/prometheus:v3.17.0`**: ingest with OTLP JSON (no new dependency): flag `--web.enable-otlp-receiver`,
  `POST /api/v1/otlp/v1/metrics`, `Content-Type: application/json` exactly (a charset parameter is a 400). Overriding
  `command:` must repeat `--config.file=/etc/prometheus/prometheus.yml --storage.tsdb.path=/prometheus`. Old samples
  need `storage.tsdb.out_of_order_time_window: 3h` in the config (else "out of bounds" beyond newest-1h); >10 min in the
  future is rejected. Use gauges without units (default translation adds `_total` / unit suffixes); data-point
  attributes become labels, `service.name` → `job`. Add an `incident`/realm label so reloads don't mix. Query
  `/api/v1/query_range` (start/end RFC3339 or unix s, step) → `data.result[].values [[s,"v"]]`. Ready: `/-/ready`.
  Fallback: remote write 1.0 (hand-encoded protobuf + `org.xerial.snappy:snappy-java:1.1.10.12` block format; needs
  `--enable-native-access=ALL-UNNAMED` on JDK 24+). Prefer OTLP.
- **Loki `grafana/loki:3.7.11`**: bundled `/etc/loki/local-config.yaml` works (auth off, filesystem, tsdb v13); mount a
  copy with `analytics.reporting_enabled: false`; image runs as uid 10001. Push `POST /loki/api/v1/push` JSON, ns
  timestamps as strings. Gotcha: a line older than the stream's newest minus 1 h (`max_chunk_age`/2) is rejected:
  push each stream oldest-first and keep its span < 1 h (or raise `ingester.max_chunk_age`). Same ts+line in a stream
  is dropped silently. ~1-2k lines per request; back off on 429. Query `/loki/api/v1/query_range` (limit default 100,
  max 5000; end exclusive; direction backward default); metric queries return matrix. `/ready` takes ~15 s.
- **Slack**: `chat.postMessage` has no idempotency key; `metadata {event_type [A-Za-z0-9_-], event_payload}` is read
  back with `conversations.replies?include_all_metadata=true` (returning it there is inferred; confirm against the real
  API before claiming it). The fake Slack implements post-with-metadata + replies; README states the gap.
