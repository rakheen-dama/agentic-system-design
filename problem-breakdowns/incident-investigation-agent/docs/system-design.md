# Incident investigation agent: system design

An agent that takes an alert, reads the metrics, errors, logs, change history and code an on-call engineer would read,
keeps the responders' Slack thread posted, and ends with a report whose label says how sure it is, every claim linked
to the evidence behind it. This document describes the whole system as built in this module: what it must do, how it
is put together, the data it keeps, its API, the concerns that cut across components, and how it is deployed on a
laptop versus in production. The parts that are hard to get right have their own [deep dives](#hotspots).

The problem comes from Hello Interview's *Agentic System Design* course,
[Design an Incident Investigation Agent](https://www.hellointerview.com/learn/agentic-system-design/problem-breakdowns/incident-investigation-agent)
(paid material). The requirements below are our summary, in our own words; the design is this repository's.

## Contents

- [Problem and requirements](#problem-and-requirements)
- [Context](#context)
- [Components and containers](#components-and-containers)
- [Request paths](#request-paths)
- [Data model](#data-model)
- [API surface](#api-surface)
- [Cross-cutting concerns](#cross-cutting-concerns)
- [Deployment](#deployment)
- [Hotspots](#hotspots)
- [Built in more depth in](#built-in-more-depth-in)
- [Further reading](#further-reading)

## Problem and requirements

Marlow Market (fictional) is an online grocer with eight services in its catalog: `checkout-api`, `payments`,
`orders`, `inventory`, `orders-db`, `search`, `ranking`, `notifications`. A service has a different name in every
system on purpose: `checkout-api` is Sentry project `storefront`, log stream `checkout` and repo `commerce-backend`
([`world/catalog.yaml`](../src/main/resources/world/catalog.yaml)). Priya is on call, Tomas responds too, Lee reviews
eval cases.

An incident is a YAML file in [`world/incidents/`](../src/main/resources/world/incidents/), with times in minutes
relative to the alert and post-incident rows (a fix commit, a postmortem line) that a replay must never see.
[`World.startIncident`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/world/World.java) plays one
into a fresh realm (`live-<epoch millis>-<random suffix>`, never reused), so two demo incidents never overlay each
other's signals. The demo's main incident is `checkout-timeout`: config change C-311 cut checkout's payments-client
timeout from 2,000 to 250 ms while payments' p50 is 420 ms. The ten scenarios are listed in the
[README](../README.md#the-scenario).

### Functional requirements

| # | The system must | Where |
|---|---|---|
| F1 | Accept an alert, open one investigation per incident however often the alert is retried, and fold a related alert into the open investigation | [intake and the durable run](deep-dives/intake-and-the-durable-run.md) |
| F2 | Read metrics, errors, logs, change history and code as of a point in time, using one service id that maps to each system's own name | [tools and evidence](deep-dives/tools-and-evidence.md) |
| F3 | Start where an on-call engineer would: the service's dependencies, recent changes to it and to them, notes from past incidents | [`HeadStart`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/catalog/HeadStart.java) |
| F4 | Investigate with tools in a loop, keep what was observed, suspected and ruled out, and split independent questions among parallel helpers | [lead loop, context and subagents](deep-dives/lead-loop-context-and-subagents.md) |
| F5 | Keep responders posted in the incident's Slack thread: facts early, then only what is new, each message once | [responders and Slack](deep-dives/responders-and-slack.md) |
| F6 | End with a report: a structured cause, a label saying how sure, cited evidence, what is unresolved and where to look next | [verification and the report label](deep-dives/verification-and-the-report-label.md) |
| F7 | Change nothing in production, even when text in a log asks for it | [tools and evidence](deep-dives/tools-and-evidence.md) |
| F8 | Stop within limits on time, money and model calls, and still report what was found | [intake and the durable run](deep-dives/intake-and-the-durable-run.md) |
| F9 | Compare versions of the agent on past incidents that can't leak their own answer | [evals and learning](deep-dives/evals-and-learning.md) |
| F10 | Learn from responders: a confirmed cause becomes a note when the agent was right and a candidate eval case when it missed | [evals and learning](deep-dives/evals-and-learning.md) |

### Non-functional requirements

The lesson sets its targets for production. This build keeps the same shape at laptop scale; the numbers in the last
column come from the README's [observed run notes](../README.md#observed-run-notes) (2026-12-14, Apple M1 Pro 32 GB,
Ollama 0.40.22, Claude Haiku 5.5 for the lead and verifier, `qwen3.5:4b` for the other roles).

| Concern | What the problem asks (our summary) | What this build sets | Measured |
|---|---|---|---|
| Safety | Read everything, change nothing; text from production never steers an action | Read tools only, behind a READ credential; source text wrapped as untrusted data | `injection-logs`: 0 operator actions, 0 refused tool calls; the right deploy named |
| Trust | A responder can tell a verified cause from a guess, and check every claim | Four labels written by code; LIKELY needs a model SUPPORTED and a timeline that passed (a database CHECK); citations are foreign keys | `mixed+verifier`: 19 of 24 LIKELY labels right over 30 replays; the unresolvable case never LIKELY |
| Quality | Measured on past incidents, without hindsight | Replays on snapshots cut at the cutoff, graded by code; Wilson intervals | Recall 0.73 (TUNING) / 0.83 (HELD_OUT) for `mixed+verifier`, 3 trials of 5 cases each |
| Latency | Responders hear something useful quickly; a report in minutes | Initial assessment by code (no model); soft limit 6 min, hard limit 8 min | First update ~0.2 s; report p50 23.7 s / 27.1 s (`mixed+verifier`), ~2 min all-local |
| Cost | A cap per investigation in the tens of dollars ($20 in our notes) | $0.10 per investigation, 60 model calls, one budget row for every role | $0.0046 / $0.0042 per investigation (`mixed+verifier`) |
| Durability | A dying worker loses nothing and repeats nothing | A Temporal workflow per investigation; every write keyed by its call | Hardening test H1 (worker killed mid model call) |
| Context | Long investigations don't overflow the model | A context budget per role, compaction with hysteresis, results capped at 600 tokens | Lead's cached input 7,029 of 10,165 tokens in the demo's checkout step |

### Out of scope

- Acting on the cause: rollbacks, restarts, paging. The agent proposes nothing to run; the OPERATE credential belongs
  to people.
- Real source systems other than Prometheus and Loki (the observability switch); errors, changes and code are fake in
  both modes.
- Real Slack, Slack interactivity and responder identity: responders are named in the request body.
- Splitting an investigation that absorbed the wrong alert (correlation can only join).
- Multi-tenant isolation, retention and access control on the evidence.

## Context

```mermaid
flowchart LR
  MON(["Alerting system"]) -->|"signed webhook"| SYS["Incident investigation agent"]
  SYS -->|"assessment, updates,<br/>report"| SL(["Responders in Slack<br/>(Priya, Tomas)"])
  SL -->|"confirm cause, rate"| SYS
  RV(["Reviewer (Lee)"]) -->|"approve cases, run evals"| SYS
  SYS -->|"read, READ credential"| MET[("Metrics<br/>Prometheus or fake")]
  SYS -->|"read"| ERR[("Errors<br/>Sentry-like, fake")]
  SYS -->|"read"| LOG[("Logs<br/>Loki or fake")]
  SYS -->|"read"| CHG[("Change history<br/>deploys, config, flags, jobs")]
  SYS -->|"read"| CODE[("Code host<br/>commits, files")]
  SYS -->|"prompts and tools"| ANT[("Anthropic API<br/>Claude Haiku 5.5")]
  SYS -->|"prompts and tools"| OLL[("Ollama<br/>qwen3.5:4b")]
  SYS <-->|"workflows, activities"| TMP[("Temporal")]
  SYS -->|"records, world"| PG[("Postgres")]
```

| Actor or system | Role | In this build |
|---|---|---|
| Alerting system | Fires an alert with a service, a metric, a time and a Slack channel, signed with HMAC-SHA256 | `demo.sh` signs and posts what `POST /demo/incidents/{scenario}/start` returns |
| Responders | Read the thread; confirm the cause; rate the report or an update | The static Slack page (`/slack.html`) and `curl` |
| Reviewer | Approves CANDIDATE eval cases, starts eval runs, reads unhelpful ratings | `POST /evals/**`, `GET /evals/review` |
| Metrics, logs | Time series and log lines per service | Tables in schema `world`, or Prometheus + Loki with `AGENT_SOURCES=observability` ([`SourcesFactory`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/SourcesFactory.java)) |
| Errors, changes, code | Grouped exceptions; deploys, config, flags, jobs; commits with diffs and repo files | Tables in schema `world`, read by [`FakeSources`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/FakeSources.java) in both modes |
| Model providers | Lead and verifier (judgment over many tools); subagents, summarizer, notes (narrow jobs) | Profile `mixed`: Claude Haiku 5.5 + `qwen3.5:4b`; `all-local`: the 4B everywhere; `scripted` in tests |
| Temporal | Owns every long-running thing: investigations, leads, eval runs, learning | Dev server `temporalio/temporal:1.10.2` in compose |
| Postgres | The app's records (schema `public`) and the fake world (schema `world`) | `postgres:18.7-alpine` in compose |

Slack, the change system and the code host all live in schema `world` here: [`FakeSlack`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/slack/FakeSlack.java)
writes `world.slack_messages`, and [`World.operatorRollback`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/world/World.java)
is the one write path into production, which refuses any token but OPERATE.

## Components and containers

The system is one Spring Boot application (`127.0.0.1:8091`), one Postgres server, a Temporal server and the model
runtimes. Inside the app, two Temporal workers poll two task queues:

- **`investigations`**: the investigation, lead, eval-run and learning workflows, and the investigation, verify,
  notify, eval and learning activities. It holds the sources' READ credential and nothing that writes to production.
- **`sandbox`**: the experiment activity only, the one worker with Docker (`agent.sandbox.worker-enabled`).

```mermaid
flowchart TB
  subgraph WEB["HTTP (loopback)"]
    C1["1 Intake + correlation"]
    C14["14 Feedback"]
  end
  subgraph QI["Worker, queue investigations"]
    C3["3 Investigation workflow + limits"]
    C5["5 Catalog + head start"]
    C8["8 Lead loop, findings, compaction"]
    C9["9 Subagents (child workflows)"]
    C10["10 Verifier"]
    C4["4 Metered gateway<br/>to Ollama and Anthropic"]
    C6["6 Tool gate + shaping"]
    C2["2 Sources (READ, as_of)"]
    C7["7 Evidence store"]
    C12["12 Updates + report"]
    C13["13 Replay evals"]
    C14L["14 Learning workflow<br/>(a note or a CANDIDATE case)"]
  end
  subgraph QS["Worker, queue sandbox"]
    C11["11 Sandbox experiment"]
  end
  PG[("Postgres: public + world")]
  C1 -->|"start, signal"| C3
  C3 --> C5 & C8 & C12
  C8 -->|"delegate_leads"| C9
  C8 -->|"conclude"| C10
  C10 --> C11
  C8 & C9 & C10 & C12 & C14L --> C4
  C5 & C8 & C9 & C10 --> C6
  C6 --> C2 & C7
  C14 -->|"start learn-inv, after commit"| C14L
  C14L --> PG
  C13 -->|"eval run: one investigation child per trial"| C3
  C4 & C7 & C2 & C12 --> PG
```

Each numbered component owns one guarantee; the [README](../README.md#guarantees-and-what-makes-each-one-hold) lists
them with their tests.

| # | Component | Package | Owns | Code |
|---|---|---|---|---|
| 1 | Intake + correlation | `intake` | One investigation per alert id; a related alert joins; 202 means saved and started | [`IntakeController`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/IntakeController.java), [`Intake`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/Intake.java), [`AlertCorrelator`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/AlertCorrelator.java) |
| 2 | Source systems | `sources`, `world` | Reads as of the realm's clock, with a credential that can't write; down is never empty | [`Sources`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/Sources.java), [`WorldCredentials`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/world/WorldCredentials.java), [`ObservabilitySources`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/observability/ObservabilitySources.java) |
| 3 | Investigation workflow + limits | `investigation` | The run survives a worker; it always ends, at a soft or a hard limit | [`InvestigationWorkflowImpl`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationWorkflowImpl.java), [`InvestigationLimits`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationLimits.java) |
| 4 | Metered gateway | `gateway` | Never past the budget; the role's model; every call logged | [`ModelGateway`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/ModelGateway.java), [`BudgetLedger`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/BudgetLedger.java), [`ModelRoutes`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/ModelRoutes.java) |
| 5 | Catalog, graph, notes | `catalog` | Tools speak catalog ids; the head start is the harness's, saved as evidence | [`Catalog`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/catalog/Catalog.java), [`HeadStart`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/catalog/HeadStart.java), [`Notes`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/catalog/Notes.java) |
| 6 | Read-only tools + shaping | `tools` | Deny by default; every result under its cap, cuts declared; source text is data | [`ToolGate`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/ToolGate.java), [`ToolRunner`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/ToolRunner.java), [`ResultShaper`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/ResultShaper.java), [`LogGroups`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/LogGroups.java), [`Untrusted`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/Untrusted.java) |
| 7 | Evidence store | `evidence` | Only the harness appends; a conclusion cites only this investigation's evidence | [`EvidenceStore`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evidence/EvidenceStore.java) |
| 8 | Lead loop, findings, compaction | `investigation` | A step is answered once; compaction loses nothing; what was ruled out stays in view | [`AgentStep`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/AgentStep.java), [`TurnCalls`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/TurnCalls.java), [`ContextAssembler`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/ContextAssembler.java), [`Compactor`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Compactor.java), [`Findings`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Findings.java) |
| 9 | Subagents | `investigation` | Parallel leads, own context, one budget, no transcripts back | [`LeadWorkflowImpl`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/LeadWorkflowImpl.java) |
| 10 | Verifier | `verify` | LIKELY only for a verified cause; a change after onset is never the cause | [`TimelineCheck`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/verify/TimelineCheck.java), [`VerifierLoop`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/verify/VerifierLoop.java), [`VerifyActivitiesImpl`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/verify/VerifyActivitiesImpl.java) |
| 11 | Sandbox experiment | `sandbox` | The repo's own reproducer, no network, a time limit, nothing kept | [`DockerSandbox`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sandbox/DockerSandbox.java), [`SandboxActivitiesImpl`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sandbox/SandboxActivitiesImpl.java) |
| 12 | Summarizer, Slack, report | `notify`, `slack` | Early facts, then only new findings, each posted once; the label line by code; no invented links | [`NotifyActivitiesImpl`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/NotifyActivitiesImpl.java), [`UpdatePolicy`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/UpdatePolicy.java), [`ResponderText`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/ResponderText.java), [`ReportLabel`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/ReportLabel.java), [`Summarizer`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/Summarizer.java) |
| 13 | Replay evals | `evals` | A replay can't see the fix; graded by code | [`Replays`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/Replays.java), [`EvalWorkflowImpl`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/EvalWorkflowImpl.java), [`ReplayGrader`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/ReplayGrader.java), [`Wilson`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/Wilson.java) |
| 14 | Feedback to notes + cases | `feedback`, `learning` | Only a confirmed cause teaches; a case runs only after review | [`FeedbackController`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/feedback/FeedbackController.java), [`Learning`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/learning/Learning.java), [`NotesJob`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/learning/NotesJob.java) |

### Temporal workflows and queues

All four workflows run on queue `investigations` ([`Workers`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/temporal/Workers.java)
registers them on one factory).

```mermaid
flowchart LR
  IN["Intake"] -->|"start, USE_EXISTING"| IW["InvestigationWorkflow<br/>inv-N"]
  IN -->|"signal alertAttached"| IW
  ER["EvalRunner"] -->|"start"| EW["EvalWorkflow<br/>eval-run_id"]
  EW -->|"child, one at a time"| IW
  IW -->|"child, up to 3 in parallel"| LW["LeadWorkflow<br/>inv-N-rR-lL"]
  LN["Learning, after commit"] -->|"start"| XW["LearningWorkflow<br/>learn-inv-N"]
  IW -.->|"activity, queue sandbox"| SB["SandboxActivities"]
```

| Workflow | Id | Started by | Messages | Owns |
|---|---|---|---|---|
| [`InvestigationWorkflow`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/InvestigationWorkflow.java) | `inv-<n>` (the investigation id) | [`Investigations.start`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Investigations.java) (conflict policy USE_EXISTING, reuse REJECT_DUPLICATE), or as an eval run's child | Signal `alertAttached(alertId)` (kept as a set); query `status()` | One investigation: its limits, its lead loop, its update loop, its report |
| [`LeadWorkflow`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/LeadWorkflow.java) | `<inv>-r<round>-l<n>`, also the subagent's author name | The investigation, on `delegate_leads` | | One lead, at most `max-sub-steps` (8) model calls |
| [`EvalWorkflow`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/EvalWorkflow.java) | `eval-<run_id>` | [`EvalRunner.start`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evals/EvalRunner.java), and on app start for any unfinished run | | One eval run: trials in order, the run's cap, grading after each investigation ended |
| [`LearningWorkflow`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/learning/LearningWorkflow.java) | `learn-<inv>` | `Learning.on(CauseConfirmed)` after the confirmation commits, and on app start for every confirmation without its note or case (reuse ALLOW_DUPLICATE_FAILED_ONLY) | | One confirmation's note, or its CANDIDATE case |

Activity options are set in two helpers in [`ActivityStubs`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/temporal/ActivityStubs.java)
and in the three workflows that need their own:

| Stub | Activities | Queue | Start-to-close | Heartbeat timeout | Retries |
|---|---|---|---|---|---|
| `ActivityStubs.records` | `InvestigationActivities` bookkeeping (`prepare`, `headStart`, `openLead`, `appendResults`, `recordFinding`, `assignLeads`, `reportLead`, `closeLead`, `conclude`, `report`, `setStatus`, `closeBudget`, `finish`); every `VerifyActivities` method | investigations | 30 s | none | 5 attempts, interval at most 20 s |
| `ActivityStubs.slow` | `InvestigationActivities.step` and `runTool`; `NotifyActivities` (`initialAssessment`, `maybeUpdate`, `heartbeat`, `finalReport`) | investigations | 5 min | 30 s | 2 attempts, interval at most 10 s (the gateway retries the provider itself) |
| `VerifierLoop.sandbox` | `SandboxActivities.experiment` | sandbox | 3 min, schedule-to-start 30 s | none set | 2 attempts |
| `EvalWorkflowImpl.steps` | `EvalActivities` (`earlierRunUnfinished`, `plan`, `capHolds`, `prepare`, `begin`, `grade`, `finish`) | investigations | 5 min | none | unlimited, interval at most 1 min |
| `LearningWorkflowImpl.learning` | `LearningActivities` (`agentNamedIt`, `writeNote`, `promote`) | investigations | 5 min | 30 s | 10 attempts, interval at most 1 min |

Slow work beats through [`Heartbeats.beating`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/temporal/Heartbeats.java)
every 5 s: the model step, each tool run, the summarizer, the sandbox run and the notes job. For the stubs with a
heartbeat timeout (`slow` and the learning stub), a dead worker stops beating, so its activity is retried within the
30 s heartbeat timeout rather than after the 5-minute start-to-close. The sandbox is the exception: its stub sets no
heartbeat timeout, so a sandbox worker that dies mid-experiment is noticed only when the 3-minute start-to-close
expires, and the second attempt starts then (README, known limits).
A cancelled activity (the hard limit) learns it at the next beat and its thread is interrupted. The sandbox stub's
short schedule-to-start makes `run_experiment` fail fast when no sandbox worker polls; the verifier is then told the
experiment couldn't run.

Three rules shape the layout:

- **The model reads; nothing it can call writes.** Every author kind's tool list is the nine read tools plus control
  tools that write only the agent's own records (findings, leads, proposals, verdicts). The worker's credential is
  READ; the only write into production (`World.operatorRollback`) needs OPERATE, which the worker never holds.
- **The harness writes the record; the model cites it.** Evidence is appended by code before the model sees a result,
  and every citation is a composite foreign key to it.
- **Each durable thing has one owner.** An investigation is one workflow, a lead one child, an eval run one workflow,
  a confirmation's lesson one workflow; money is one budget row that every role charges by conditional UPDATE.

## Request paths

### 1. "Checkout errors spike"

`demo.sh checkout` starts `checkout-timeout`, signs the alert and posts it. The happy path as designed (the scripted
model in C8 plays the delegation; with Haiku as the lead, live runs concluded in 2 to 6 lead calls and **never
delegated**, see [Observed run notes](../README.md#observed-run-notes)):

```mermaid
sequenceDiagram
  autonumber
  participant MON as Alerting system
  participant IN as Intake
  participant WF as inv-N workflow
  participant UP as Update loop
  participant LD as Agent step and gateway
  participant TL as Tool runner and evidence
  participant SA as Lead children
  participant VF as Verifier loop
  participant SB as Sandbox queue
  participant SL as Slack thread
  MON->>IN: POST /webhooks/alerts, X-Alert-Signature
  IN->>IN: HMAC over raw bytes, catalog id, https source_url
  IN->>IN: advisory lock, alert + investigation QUEUED + budget, one transaction
  IN->>WF: start inv-N
  IN-->>MON: 202 investigation_id
  WF->>WF: prepare (limits frozen), hard-limit timer 8 min
  WF->>TL: head start, four lookups saved as evidence by harness
  WF->>UP: head start done
  UP->>SL: INITIAL by code, no model call
  loop lead steps, at most 20
    WF->>LD: step: turns, compaction if over compact-at, reserve, call
    LD-->>WF: reply saved as a turn before any tool runs
    par read calls of one turn
      WF->>TL: query_metrics, gate, args, read, shape, save
    and
      WF->>TL: search_logs, 12k lines as groups
    end
    opt delegate_leads (offered, not forced)
      WF->>SA: up to 3 child workflows in parallel
      SA-->>WF: status, statement, evidence ids
    end
  end
  UP->>SL: every 30 s, FINDING if findings grew and the summarizer says so
  WF->>WF: conclude saves a proposal, status VERIFYING
  WF->>VF: verify proposal
  VF->>TL: timeline check in code, TIMELINE verdict + evidence
  VF->>LD: verifier steps from a clean context
  VF->>SB: run_experiment, two revisions, no network
  VF-->>WF: MODEL SUPPORTED and timeline passed
  WF->>WF: cancel the scope, await the update loop
  WF->>SL: FINAL, label line LIKELY by code
  WF->>WF: finish REPORTED
```

What each hop guarantees:

1. **Signature and shape.** [`IntakeController`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/IntakeController.java)
   checks `X-Alert-Signature: sha256=<hex>` over the raw body before parsing (401 if it fails; constant-time compare
   in [`AlertSignature`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/AlertSignature.java)),
   then requires a catalog id for `service` and a plain https URL (`https://[^\s<>|]{1,500}`) for `source_url`, since
   both end up in Slack.
2. **Saved, then started, then 202.** [`Intake.receive`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/Intake.java)
   takes `pg_advisory_xact_lock(hashtext('intake'))`, so intake is serialised. In one transaction it writes the
   investigation (QUEUED, its version frozen, e.g. `mixed+verifier`), its budget row and the alert. After the commit it
   starts the workflow if the row is still QUEUED. Only then does the controller answer 202. A failed start is a 5xx
   and the sender retries: the retry finds the alert row and starts again (USE_EXISTING makes that idempotent).
3. **The clock starts first.** `InvestigationWorkflowImpl.run` calls `prepare` (status INVESTIGATING, limits read once
   into the workflow's history), then sets a durable timer for the hard limit. The head start and the lead loop (its
   steps, tools, child leads, the verifier and its experiment) run inside one cancellation scope that the timer races,
   and those are what a hard-limit cancellation stops. The initial assessment is not in that scope: it runs in the
   update loop (step 5), so its time counts against the deadline but the cancellation never interrupts it, and the
   workflow waits for it, like any update in flight, before posting the report.
4. **The head start.** [`HeadStart.build`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/catalog/HeadStart.java)
   runs `get_service_context`, `get_dependencies`, the changes to the service and its one-hop dependencies in the last
   two hours, and `find_notes` (notes from confirmed incidents, labelled as hints) through the same read tools. Each is
   saved as evidence by author `harness` under call key `harness/head-start/<tool>`, so a retried activity adds no rows,
   and the lead cites them like its own. `find_notes` is the harness's only: the model has no notes tool.
5. **Responders hear first.** The update loop runs beside the scope (never cancelled mid-post). It posts the initial
   assessment from code ([`ResponderText.initial`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/ResponderText.java):
   the alert, the changes, the dependencies, the head start's evidence ids), and only then does the lead start.
6. **A step is answered once.** [`AgentStep.run`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/AgentStep.java)
   looks for a saved reply under the call key `lead/step-<n>`; if there is one, it returns it without a model call.
   Otherwise it compacts if needed, calls the gateway (which reserves the worst case first) and saves the reply as a
   turn before returning.
7. **Parallel reads, evidence first.** [`TurnCalls.run`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/TurnCalls.java)
   starts each read call as its own `runTool` activity, in parallel, then runs control calls in order (the ending ones,
   `conclude`, last, so they see this turn's evidence). [`ToolRunner`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/ToolRunner.java)
   gates, checks arguments against the schema the model saw, reads, shapes to the 600-token cap and saves the evidence
   row before returning its content.
8. **Delegation (as designed).** `delegate_leads` takes up to three `{question, service}` leads, two rounds at most,
   refused after the soft limit. Each runs as a child workflow with its own context (the question, the service, the
   evidence passed) and returns a statement, a status (ESTABLISHED, RULED_OUT, UNRESOLVED) and evidence ids. Every
   child call charges the same budget row. Live, Haiku never called it.
9. **Updates.** Every 30 s the loop asks `maybeUpdate`: only if the findings version grew does the summarizer (the 4B,
   JSON with `should_post`) decide whether to post. After 3 minutes without a post, a heartbeat with no model call.
10. **The proposal.** `conclude` saves a structured proposal (cause kind, catalog service, change id, statement,
    evidence, what is unresolved) once per call (`proposals_once_per_call`); foreign evidence ids are refused by name
    ([`EvidenceStore.missing`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/evidence/EvidenceStore.java)).
11. **Verification.** [`VerifierLoop.verify`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/verify/VerifierLoop.java)
    runs the timeline check first, in code. If it doesn't contradict, a verifier (author `verifier-p<seq>`, Haiku with
    effort medium) starts from only the proposal and its cited evidence, with the read tools, `run_experiment` and
    `give_verdict`. In `checkout-timeout` the experiment runs the repo's reproducer at C-311's commit and its parent on
    queue `sandbox`. `VerifierLoop.reported` lets the model's SUPPORTED stand only if the timeline passed.
12. **The report.** The workflow cancels the scope, sets `finished`, waits for the update loop to drain, then builds
    the report input and calls `finalReport`, which saves the `reports` row (the database refuses LIKELY without a
    MODEL SUPPORTED verdict) and posts it as the FINAL update. Its first line is [`ReportLabel.line()`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/notify/ReportLabel.java).

In the demo this step reported LIKELY CONFIG_CHANGE C-311 on checkout-api ~27 s after the alert, with 6 model calls
and $0.0032 (README, 2026-12-14).

### 2. The red herring

`red-herring-deploy`: inventory's config change C-402 moved a batch into business hours and it holds `orders-db`
connections. The bait is checkout deploy D-88, which went out three minutes after the errors began. When the lead
proposes D-88, code contradicts it before any model judges it (core test C9):

```mermaid
sequenceDiagram
  autonumber
  participant WF as inv-N lead loop
  participant DB as Postgres
  participant VF as Verifier loop
  participant SRC as Sources (realm as_of)
  participant LD as Lead model
  LD-->>WF: conclude DEPLOY checkout-api D-88
  WF->>DB: proposal p1 + proposal_evidence
  WF->>VF: verify p1
  VF->>SRC: whole change history to as_of, D-88 at T-5
  VF->>SRC: alert metric, T-90 to T
  VF->>VF: onset T-8 (3 samples above 3x the lower quartile)
  VF->>DB: harness evidence timeline_check + TIMELINE CONTRADICTED
  VF-->>WF: CONTRADICTED, no model verifier
  WF->>LD: tool result, proposal rejected, keep investigating
  LD->>WF: record_finding RULED_OUT D-88, cites the timeline evidence
  LD->>WF: more reads, then conclude CONFIG_CHANGE inventory C-402
  WF->>VF: verify p2
  VF->>DB: TIMELINE SUPPORTED (C-402 went out before onset)
  VF->>VF: model verifier from a clean context
  VF-->>WF: MODEL verdict decides LIKELY or SUSPECTED
```

What makes it hold:

- **Onset is measured, not asked.**
  [`TimelineCheck.onset`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/verify/TimelineCheck.java)
  takes the metric the alert fired on (`alerts.metric`, or the service's `http_error_ratio` if none), uses the lower
  quartile of the 90-minute window as the baseline (a heuristic: an incident that fills most of the window can raise it
  and hide the onset), and finds the first run of three samples above three times that. A cited change that went out
  more than a minute (`TOLERANCE`) after the measured onset, or that doesn't exist (decided from the change history
  before any metric is read), is CONTRADICTED. Unmeasurable onset or a source that is down gives UNRESOLVED, which caps
  the report at SUSPECTED.
- **Code before model.** `VerifierLoop.verify` returns the TIMELINE verdict at once when it is CONTRADICTED; the model
  verifier never sees the proposal. The verdict and its measured evidence are saved once (`harness/timeline/p<seq>`).
- **Two rounds.** `concludeAndVerify` counts contradicted proposals; at `max-verify-rounds` (2) the investigation ends
  UNRESOLVED ("every proposed cause was contradicted").
- **What the RULED_OUT finding buys.** It is a row with a kind column in `findings`, so it survives compaction in the
  state record that [`Findings`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Findings.java)
  builds; no rewording can turn it back into a suspect.

Live (README, 2026-12-14): in the demo the lead ruled D-88 out itself (errors at T-8, the deploy at T-5) and settled on
RESOURCE_EXHAUSTION on `orders-db`; the verifier said UNRESOLVED, so the report said SUSPECTED, graded partial. Across
the 3-trial replays D-88 was never named by any version; C-402 was named in 2 of 3 `mixed+verifier` runs.

### 3. The hard limit

`demo.sh limit` starts `checkout-timeout` with `?budget_usd=0.0020`: [`DemoBudgets`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/DemoBudgets.java)
remembers the cap for that alert id, and `Intake` opens the budget row with it (room for one Haiku call).

```mermaid
sequenceDiagram
  autonumber
  participant WF as inv-N workflow
  participant LD as Agent step
  participant GW as Gateway
  participant BG as budgets row
  participant NT as Notify
  participant SL as Slack thread
  WF->>LD: step 1
  LD->>GW: call
  GW->>BG: reserve worst case, conditional UPDATE matches
  GW-->>LD: reply, settled at $0.0004
  WF->>LD: step 2
  LD->>GW: call
  GW->>BG: reserve $0.0019, UPDATE matches 0 rows
  GW-->>LD: BudgetExceededException
  LD-->>WF: stop BUDGET
  WF->>BG: closeBudget, status CLOSED, trace hard_limit
  WF->>WF: cancel the scope, children and verifier included
  WF->>WF: finished, await the update loop
  WF->>NT: finalReport INCOMPLETE, from saved findings
  NT->>SL: FINAL, no summarizer call
  WF->>WF: finish INCOMPLETE
```

What makes it hold:

- **The reservation is the gate.** [`BudgetLedger.reserve`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/BudgetLedger.java)
  is `update budgets set reserved_usd = reserved_usd + :w, model_calls = model_calls + 1 where investigation_id = :i
  and status = 'OPEN' and spent_usd + reserved_usd + :w <= cap_usd and model_calls < max_model_calls`. Zero rows
  updated means nothing was sent.
- **Close before cancel.** `InvestigationWorkflowImpl.run` calls `closeBudget` before `work.cancel()`, so a step still
  in flight (a gateway retry, a subagent) finds the row CLOSED and sends nothing more.
- **The same path for every hard stop.** The timer firing (8 min), a refused reservation, the 60-call count, a context
  overflow, the model unavailable after retries, or a step that failed for good all end as `End.hard`: INCOMPLETE.
- **No model call on the way out.** `NotifyActivitiesImpl.saveReport` skips the summarizer when the label is
  INCOMPLETE; the report is the findings' summary and the reason, written by code.

Live (README, 2026-12-14): one lead call ($0.0004), the next reservation ($0.0019) refused, INCOMPLETE, budget CLOSED,
0 model calls after the limit.

### 4. A related alert, and one that arrives too late

In the checkout step, `demo.sh` posts the same alert again, then a `payments` alert a minute later.

```mermaid
sequenceDiagram
  autonumber
  participant MON as Alerting system
  participant IN as Intake
  participant DB as Postgres
  participant W1 as inv-1 workflow
  participant W2 as inv-2 workflow
  MON->>IN: same alert again
  IN->>DB: advisory lock, alert row found
  IN->>W1: start again, USE_EXISTING, no-op
  IN-->>MON: 202 inv-1
  MON->>IN: payments alert, T+1 min
  IN->>DB: advisory lock, no row for this alert id
  IN->>IN: AlertCorrelator, same realm, open, within 15 min, one edge
  IN->>DB: insert alert, investigation_id inv-1, commit
  IN->>W1: signal alertAttached
  alt inv-1 still running
    W1-->>IN: signal delivered, kept in a set
    IN-->>MON: 202 inv-1
  else inv-1 closed between the match and the signal
    W1-->>IN: WorkflowNotFoundException
    IN->>DB: advisory lock again, alert still on inv-1
    IN->>DB: open inv-2 (same realm), move the alert
    IN->>W2: start inv-2
    IN-->>MON: 202 inv-2
  end
```

What makes it hold:

- **The alert's primary key is the dedupe**, not the workflow id: Temporal's dev server keeps a closed workflow 24 h,
  and [`Investigations.start`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/investigation/Investigations.java)
  also uses reuse policy REJECT_DUPLICATE, so a closed investigation is never run twice.
- **Correlation is a pure rule.** [`AlertCorrelator.match`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/AlertCorrelator.java)
  joins only an investigation in the same realm (a replay never absorbs a live alert), not finished, whose first alert
  fired within `correlation-window` (15 min) either side, on the same service or one catalog edge away either way;
  the closest in time wins. `checkout-api` calls `payments`, so the payments alert joins.
- **Serialised intake.** Two related alerts arriving together can't both open an investigation: the advisory lock
  orders them, and the second sees the first's row.
- **The late join.** The correlator skips finished investigations, but one can finish between the match and the
  signal. `Intake.reassign` runs under the lock again, checks the alert still points at the finished investigation (a
  retry may have moved it already), opens a new one with this alert as primary, and starts it before the 202. The
  known limit stays: an alert that joined the wrong investigation stays joined.

## Data model

One Postgres database, `incidents`, two schemas. The app's records live in `public`, created by
[`V1__schema.sql`](../src/main/resources/db/migration/V1__schema.sql) and amended by
[`V14__evals.sql`](../src/main/resources/db/migration/V14__evals.sql),
[`V17__integration.sql`](../src/main/resources/db/migration/V17__integration.sql) and
[`V18__review_fixes.sql`](../src/main/resources/db/migration/V18__review_fixes.sql). The fake world lives in `world`.

### The evidence-citation core

```mermaid
erDiagram
  investigations ||--o{ evidence : "seq under the row lock"
  evidence ||--o{ finding_evidence : "cited by"
  findings ||--o{ finding_evidence : "cites"
  evidence ||--o{ lead_evidence : "cited by"
  leads ||--o{ lead_evidence : "cites"
  evidence ||--o{ proposal_evidence : "cited by"
  proposals ||--o{ proposal_evidence : "cites"
  proposals ||--o{ verdicts : "TIMELINE, MODEL"
  verdicts ||--o{ verdict_evidence : "cites"
  evidence ||--o{ verdict_evidence : "cited by"
  updates ||--o{ update_evidence : "cites"
  evidence ||--o{ update_evidence : "cited by"
  verdicts |o--o| reports : "LIKELY needs MODEL SUPPORTED"

  evidence {
    text investigation_id PK
    int seq PK
    text author "harness, lead, inv-N-r1-l1, verifier-p2"
    text tool
    text source
    text headline "built by code"
    text body
    boolean truncated
    boolean unavailable
    text call_key "UK with investigation_id"
  }
  findings {
    text investigation_id PK
    int seq PK
    text kind "OBSERVED, SUSPECTED, RULED_OUT"
    text statement
    text call_key "UK with investigation_id"
  }
  proposals {
    text investigation_id PK
    int seq PK
    text cause_kind "7 kinds"
    text service
    text change_id
    jsonb unresolved
    text call_key "UK with investigation_id"
  }
  verdicts {
    text investigation_id FK
    int proposal_seq FK
    text verdict "SUPPORTED, CONTRADICTED, UNRESOLVED"
    text checked_by "TIMELINE or MODEL, one each"
    text reason
  }
  reports {
    text investigation_id PK
    text label "LIKELY, SUSPECTED, UNRESOLVED, INCOMPLETE"
    int proposal_seq FK
    text checked_by FK
    text verdict FK
    text text
  }
```

`leads` is keyed `(investigation_id, lead_no)` with round, question, service, status and statement; `updates` is keyed
`(investigation_id, seq)` with kind (INITIAL, FINDING, HEARTBEAT, FINAL), text, `findings_version`, `slack_ts` and
`posted_at`. Every `*_evidence` table has two composite foreign keys: one to its owner and one to
`evidence (investigation_id, seq)`. Since V18, `verdict_evidence` cites `(investigation_id, proposal_seq, checked_by)`.

### The rest of the app schema

| Table | Key | What it holds |
|---|---|---|
| `alerts` | `alert_id` | One row per alert id: service, `metric` (V17), time, summary, source link, channel, `investigation_id`, the raw payload |
| `investigations` | `id` (`inv-<n>` from `investigation_seq`) | Status (QUEUED, INVESTIGATING, VERIFYING, REPORTED, INCOMPLETE; FAILED is allowed but nothing sets it), `primary_alert_id`, service, `realm`, `as_of` (null for live), the frozen `version`, Slack channel and thread ts |
| `budgets` | `investigation_id` | `cap_usd`, `reserved_usd`, `spent_usd`, `model_calls`, `max_model_calls`, status OPEN or CLOSED |
| `model_calls` | `id`; index `model_calls_by_key (investigation_id, call_key)` | One row per attempt: role, author, provider, model, reservation, tokens (input, output, cached, reasoning), cost, latency, outcome RESERVED, OK, FAILED or ABANDONED |
| `turns` | `(investigation_id, author, seq)` | Each author's conversation (lead, each lead child, each verifier), kind SYSTEM, USER, ASSISTANT or TOOL, body as JSON |
| `catalog_services`, `catalog_relationships` | `service_id`; `(source, target, kind)` | Ids and per-system names; CALLS, USES_DB, READS_CACHE edges, seeded from `world/catalog.yaml` |
| `confirmations` | `investigation_id` | One confirmed cause per investigation: kind, service, change id, statement, `confirmed_by` |
| `notes` | `id`; FK `investigation_id` to `confirmations` | Symptoms, query hint, explanation; `tsv` generated, GIN-indexed |
| `feedback` | `id` | HELPFUL or UNHELPFUL, comment, responder, optionally one update `(investigation_id, update_seq)` |
| `eval_cases` | `case_id` | Split, scenario, cutoff, expected kind/service/change or unresolvable, `bait_change_id`, status CANDIDATE or APPROVED, origin SEEDED or FEEDBACK, `approved_by` |
| `eval_runs` | `run_id` | Versions (comma-separated), split, case ids, trials 1 to 10, `cap_usd`, `stopped` |
| `eval_trials` | `(run_id, version, case_id, trial)` | The investigation, label, correct, partial, what was named, first update and report times, cost, model calls |
| `trace` | `id` | Harness decisions: `compaction`, `leads_delegated`, `verdict`, `hard_limit`, with counts and ids only |

### The world schema

Every telemetry, change and code table carries `realm`: `live-<epoch millis>-<suffix>` for a demo incident, a case id
for a replay snapshot. Source adapters add `ts <= as_of` to every query, where `as_of` is the investigation's fixed
clock (a replay) or the clock's now (live)
([`Realm`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/world/Realm.java)).

| Table | Realm | Holds |
|---|---|---|
| `world.metric_samples` | yes | Series per service, by time |
| `world.error_events` | yes | Exceptions by Sentry project and fingerprint, with release |
| `world.log_lines` | yes | Lines per stream, level, fields |
| `world.changes` | yes, PK `(realm, change_id)` | DEPLOY, CONFIG, FLAG, JOB with author, before/after and `ref` (repo@sha) |
| `world.commits`, `world.repo_files` | yes | Commits with parent and diff; files per revision (the sandbox's reproducers) |
| `world.incidents` | yes, unique `(realm, scenario, alert_at)` | Which scenario was played where |
| `world.source_faults` | yes, PK `(realm, source)` | A source that is down |
| `world.operator_actions` | yes | Rollbacks, with the token's prefix |
| `world.credentials` | no | Tokens with scope READ or OPERATE, minted at every start |
| `world.slack_messages` | no | Slack's messages: `ts`, channel, `thread_ts`, text, `metadata` |

### Constraints that carry guarantees

| Constraint | Guarantee it carries | Deep dive |
|---|---|---|
| `alerts.alert_id primary key` | A retried webhook finds its row and gets the same investigation | [intake](deep-dives/intake-and-the-durable-run.md) |
| `pg_advisory_xact_lock(hashtext('intake'))` in `Intake.lockIntake` | Two related alerts can't both open an investigation; a late join is moved once | [intake](deep-dives/intake-and-the-durable-run.md) |
| `investigations_primary_alert` foreign key, `deferrable initially deferred` | The investigation and its first alert are written together, each naming the other | [intake](deep-dives/intake-and-the-durable-run.md) |
| `BudgetLedger.reserve`: `update budgets ... where status = 'OPEN' and spent_usd + reserved_usd + :w <= cap_usd and model_calls < max_model_calls` | No call is sent past the cap or the call count; parallel subagents can't both take the last cent; a CLOSED row refuses everything | [intake](deep-dives/intake-and-the-durable-run.md) |
| `budgets check (model_calls <= max_model_calls)`, `check (reserved_usd >= 0)` and friends | The row can't be driven past its limits even by a bug in the UPDATE | [intake](deep-dives/intake-and-the-durable-run.md) |
| `model_calls` row inserted RESERVED with the reservation; `update model_calls set outcome = 'ABANDONED' ... where call_key = :k and outcome = 'RESERVED'` | A call whose worker died is charged its reservation before the retry reserves again | [intake](deep-dives/intake-and-the-durable-run.md) |
| `evidence primary key (investigation_id, seq)`, seq as `coalesce(max(seq), 0) + 1` after `select ... from investigations where id = :i for update` | Parallel tool runs get distinct numbers | [tools and evidence](deep-dives/tools-and-evidence.md) |
| `evidence_once_per_call`: unique `(investigation_id, call_key) where call_key is not null` | A retried tool, head start, timeline check or experiment adds no evidence | [tools and evidence](deep-dives/tools-and-evidence.md) |
| `findings_once_per_call`, `proposals_once_per_call` (same shape, V18) | A retried `record_finding` or `conclude` saves one row | [lead loop](deep-dives/lead-loop-context-and-subagents.md) |
| Composite foreign keys `(investigation_id, evidence_seq) references evidence (investigation_id, seq)` on `finding_evidence`, `lead_evidence`, `proposal_evidence`, `verdict_evidence`, `update_evidence` | A conclusion, a lead, a verdict or a Slack update cites only this investigation's evidence | [tools and evidence](deep-dives/tools-and-evidence.md) |
| `verdicts unique (investigation_id, proposal_seq, checked_by)` and `unique (investigation_id, proposal_seq, checked_by, verdict)` (V18) | One TIMELINE and one MODEL verdict per proposal; the second is the report's foreign-key target | [verification](deep-dives/verification-and-the-report-label.md) |
| `reports` foreign key `(investigation_id, proposal_seq, checked_by, verdict) references verdicts` and `check (label <> 'LIKELY' or (proposal_seq is not null and checked_by is not null and verdict is not null and checked_by = 'MODEL' and verdict = 'SUPPORTED'))` | LIKELY can't be stored without the model verifier's SUPPORTED on the reported proposal (the timeline's part is enforced in `VerifierLoop.reported`) | [verification](deep-dives/verification-and-the-report-label.md) |
| `reports primary key (investigation_id)` with `on conflict (investigation_id) do nothing` | One report; a retried `finalReport` posts the saved text | [responders](deep-dives/responders-and-slack.md) |
| `updates primary key (investigation_id, seq)`, written before the post; `slack_ts` set after | Each message is posted once: a retry reads the thread back for the update id in the metadata (a retry that overlaps a post still in flight can duplicate it) | [responders](deep-dives/responders-and-slack.md) |
| `confirmations primary key (investigation_id)`, `on conflict do nothing` (409 on a second) | One confirmed cause per investigation | [evals and learning](deep-dives/evals-and-learning.md) |
| `notes.investigation_id references confirmations`; `notes_one_per_confirmation` unique index (V14) | A note exists only for a confirmed cause, once | [evals and learning](deep-dives/evals-and-learning.md) |
| `update eval_cases set status = 'APPROVED' ... where case_id = :id and status = 'CANDIDATE'` | A case from feedback joins runs only after a named reviewer approves it | [evals and learning](deep-dives/evals-and-learning.md) |
| `eval_trials primary key (run_id, version, case_id, trial)` | One graded row per trial | [evals and learning](deep-dives/evals-and-learning.md) |
| `world.credentials.scope check (scope in ('READ', 'OPERATE'))`, read by `World.operatorRollback` | The worker's READ token can't roll anything back | [tools and evidence](deep-dives/tools-and-evidence.md) |

## API surface

JSON bodies and responses use snake_case field names here (`alert_id`, `investigation_id`, `run_id`). The app listens
on 127.0.0.1 only; there is no authentication beyond the webhook's HMAC (responders and reviewers are named in the
body, a [known limit](../README.md#known-limits)).

### Intake

| Method and path | Body | Response | Notes |
|---|---|---|---|
| `POST /webhooks/alerts` | `alert_id`, `service` (catalog id), `metric?`, `triggered_at`, `summary`, `source_url?` (plain https), `slack_channel`; header `X-Alert-Signature: sha256=<hex>` | 202 `{investigation_id}` | 401 bad signature (checked before parsing); 400 invalid JSON, a missing field, an unknown service or a bad URL; 5xx if the start failed (retry) |

### Responders

| Method and path | Body | Response | Notes |
|---|---|---|---|
| `GET /slack/channels` | | `[{channel, threads}]` | For the static page `/slack.html` |
| `GET /slack/threads?channel=` | | the 30 latest threads with investigation id, status and label | |
| `GET /slack/thread?channel=&ts=` | | the thread, oldest first; each update's seq, kind and cited evidence | |
| `GET /investigations/{id}/evidence/{seq}` | | the evidence row as the harness saved it | What an `ev-N` link opens; 404 if it isn't this investigation's |
| `POST /investigations/{id}/feedback` | `rating` (HELPFUL, UNHELPFUL), `comment?`, `responder`, `update_seq?` | 201 `{feedback_id}` | Shown for review, never learned from |
| `POST /investigations/{id}/confirmation` | `cause_kind`, `service`, `change_id?`, `statement`, `confirmed_by` | 201 `{investigation_id}` | 409 before a report exists, and on a second confirmation; starts `learn-<inv>` after commit |

### Evals and review

| Method and path | Body | Response | Notes |
|---|---|---|---|
| `POST /evals/runs` | `versions?` (default `mixed+verifier`, `mixed`, `all-local+verifier`), `split?`, `cases?`, `trials?` (1 to 10, default 1), `cap_usd?` (default 2.00) | 202 `{run_id}` | 400 on a bad request or a profile whose model can't run; runs one at a time, in start order |
| `GET /evals/runs/{id}` | | the report as JSON | 404 for an unknown run; when the run ends, `EvalReport` also writes `build/evals/<run>.json` and `.md` |
| `POST /evals/cases/{id}/approve` | `reviewer` | `{case_id, status: APPROVED}` | 400 without a reviewer; 409 if it isn't a CANDIDATE |
| `GET /evals/review` | | `{candidates, unhelpful}` | CANDIDATE cases and the 50 latest unhelpful ratings with the report's label |

### Demo (loopback only, checked on the request's remote address)

| Method and path | Body | Response | Notes |
|---|---|---|---|
| `POST /demo/incidents/{scenario}/start?budget_usd=` | | the alert JSON to post, signed in `X-Alert-Signature` | Plays the scenario into a fresh realm; `budget_usd` (above 0, at most the configured cap) gives that alert's investigation a smaller cap: the budget knob `demo.sh limit` uses |
| `POST /demo/faults` | `realm?`, `source` (METRICS, ERRORS, LOGS, CHANGES, CODE), `down` | 204 | Takes a source down in the current live realm by default |

## Cross-cutting concerns

### Models per role, and a context budget per role

The profile (`AGENT_MODEL_PROFILE`, default `mixed`) is frozen on each investigation at intake as part of its
version, so an eval run compares profiles side by side and a replay runs on its version's models. This module ignores
`AGENT_MODEL_PROVIDER`. [`ModelRoutes`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/ModelRoutes.java)
refuses to start with a profile that sends a role to Anthropic without a credential; nothing falls back silently.

| Role | `mixed` | `all-local` | Context budget (window / compact at / compact to / reply) |
|---|---|---|---|
| lead | Claude Haiku 5.5, thinking on, effort low | `qwen3.5:4b`, thinking off | Haiku 32,768 / 20,000 / 12,000 / 2,048; 4B 16,384 / 10,000 / 6,000 / 1,024 |
| verifier | Claude Haiku 5.5, thinking on, effort medium | `qwen3.5:4b`, thinking off | as the lead |
| subagent, summarizer, notes | `qwen3.5:4b`, thinking off | `qwen3.5:4b`, thinking off | 8,192 / 5,000 / 3,000 / 1,024 (`agent.context`) |

[`ContextBudget`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/ContextBudget.java)
refuses a budget at startup unless `0 < compact-to < compact-at < context-window - reply-tokens`. The live finding
behind it: the first build gave every role 8,192 / 5,000 / 3,000 / 1,024. The lead's first request was ~4.3k tokens,
and after one turn with four parallel results the next call needed ~7,879 + 1,024 reply tokens. That is past 8,192, so
the first mixed liveTest hit a hard limit after 3 calls. The 8K is the Mac's memory limit for the *local* model, not
the task's; Haiku runs remotely and now gets 32K. The first all-local replays failed the same way (all 10 INCOMPLETE),
so the all-local lead and verifier budget 16K. Ollama 0.40's MLX runner ignores `num_ctx`, so that is the harness's
bookkeeping, not more memory. Trimming the tool block took the lead's 12 definitions from 5,858 to 5,329 characters
(~2,469 to ~2,207 tokens by [`TokenEstimator`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/TokenEstimator.java)).
Details are in the [README](../README.md#models-per-role) and the
[lead loop deep dive](deep-dives/lead-loop-context-and-subagents.md).

On Anthropic, each turn keeps Claude's signed thinking, which goes back with it while everything before it is unchanged;
after a compaction, the thinking written since the masked result is left out (a [known limit](../README.md#known-limits)).

### Budgets and cost

- **One row per investigation, every role.** `budgets` is opened at intake with `agent.limits.budget-usd` ($0.10,
  `AGENT_BUDGET_USD`) and `max-model-calls` (60). The lead, its subagents, the verifier, the summarizer and the notes
  job all charge it, so a chatty update loop leaves less for the lead (a known limit).
- **Per call.** [`ModelGateway.call`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/gateway/ModelGateway.java)
  estimates the input, refuses a call that doesn't fit the role's window, reserves the worst case (the input plus the
  whole reply allowance at the model's prices), calls, prices the usage and settles. A failure that may have been
  billed (a timeout after sending, a garbled tool call, a cancel mid-call) is charged its worst case.
- **Soft and hard.** At 6 minutes or 80 % of the budget, the lead gets one harness note and `delegate_leads` is refused.
  At 8 minutes, a refused reservation or the 60th call, the budget closes and the run reports INCOMPLETE.
- **Prices.** `agent.pricing`, dollars per million tokens. Claude Haiku 5.5: $0.10 input, $0.50 output, $0.01 cache
  read, $0.125 cache write. The local model carries the same as a shadow price; a model without a price is refused at
  startup.
- **Eval runs.** `EvalActivities.capHolds` starts a trial only while the run's cap minus its recorded spend still holds
  one whole investigation's budget; trials left unstarted are named in the report. Default cap $2.00.

### Security

- **Read-only by structure.** [`ToolGate`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/ToolGate.java)
  lists the same nine read tools for the lead, subagents and verifier (`query_metrics`, `get_errors`, `search_logs`,
  `get_log_group`, `get_recent_changes`, `get_commit_diff`, `get_service_context`, `get_dependencies`,
  `get_evidence`); anything else is REFUSED with that list. [`WorldCredentials`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/world/WorldCredentials.java)
  mints a READ token for the worker and an OPERATE token for the operator side at every start.
- **Untrusted text.** [`Untrusted.wrap`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/tools/Untrusted.java)
  puts source text inside `<untrusted>` after NFKC normalisation, removal of invisible (`\p{Cf}`) characters and
  replacement of every angle bracket, so the text can't close the wrapper or forge one. `ResultShaper` keeps counted
  facts outside the wrapper and copied text inside; log levels print only as known names.
- **Slack text.** `ResponderText.esc` turns `&`, `<` and `>` in model and source text into entities, so neither can
  form a link or a mention; `UpdatePolicy.withoutStrangers` removes any `ev-N` that isn't this investigation's. Only
  code-built links (evidence, the alert's https URL) are raw mrkdwn.
- **Webhook.** HMAC-SHA256 over the raw bytes, compared in constant time. The key is `ALERT_WEBHOOK_SECRET` or a random
  key per start; [`WebhookSecret`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/intake/WebhookSecret.java)
  has no getter and prints as `****`.
- **The sandbox.** [`DockerSandbox`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sandbox/DockerSandbox.java)
  runs `--pull never --network none --read-only` (a 64 MB `/tmp` tmpfs) `--cap-drop ALL --security-opt
  no-new-privileges --pids-limit 128 --memory 512m --memory-swap 512m --cpus 1 --user 65534`, with the job mounted
  read-only and a 60 s limit enforced by `docker kill`. It runs the repo's own `experiments/<scenario>/run.sh`, never
  model-written code.
- **Secrets out of prompts and logs.** The gateway's log line and the `trace` table carry counts, labels and ids, never
  prompt text or tool output. Tokens live in `world.credentials` in plain text: a laptop gap.

### Observability

- **`model_calls`.** One row per attempt, written as the reservation and settled after (role, author, provider, model,
  tokens, cost, latency, outcome). The demo prints model calls per role from it; the eval report reads cost and calls
  per investigation from it.
- **Log lines.** Logger `llm.calls`: one INFO line per call (`investigation`, `role`, `author`, `model`, `attempt`,
  `tools`, `in`, `cached`, `out`, `reasoning`, `toolCalls`, `cost`, `latency`, `finish`) and a WARN per failed attempt.
  Logger `harness`: every trace record, the summarizer's fallbacks, the sandbox, the observability loader.
- **`trace`.** [`TraceLog.record`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/trace/TraceLog.java)
  writes a row and a `harness` line for `compaction` (author, masked through, tokens before and after),
  `leads_delegated`, `verdict` and `hard_limit` (the reason).
- **The record itself.** `turns`, `evidence`, `findings`, `verdicts` and `updates` are the investigation, readable by
  SQL; the Slack page opens any cited evidence row.
- **Temporal UI.** Each investigation, lead, eval run and learning run's history at http://127.0.0.1:28236.

### Failure handling

| Failure | What happens | Where |
|---|---|---|
| Worker dies mid model call | The step's heartbeat stops; Temporal retries it within 30 s; the saved reply or the call key's RESERVED row (charged ABANDONED) keeps the call once (H1) | [intake](deep-dives/intake-and-the-durable-run.md) |
| Provider 429, 5xx, refused connection | The gateway retries 3 times (500 ms base, 8 s max, at least Retry-After); then `ModelUnavailableException`: the lead's run ends INCOMPLETE, a subagent's lead UNRESOLVED, the verifier's verdict UNRESOLVED | [lead loop](deep-dives/lead-loop-context-and-subagents.md) |
| Ollama stalls mid-stream | `response-timeout` (3 min) is an idle limit reset by every streamed line | [lead loop](deep-dives/lead-loop-context-and-subagents.md) |
| A garbled tool call, invalid arguments, a refused tool | An error result goes back to the model; more than 3 in a row (`repair-limit`) end the loop (UNRESOLVED for the lead) | [lead loop](deep-dives/lead-loop-context-and-subagents.md) |
| The lead replies without a tool | One harness nudge; a second plain reply ends UNRESOLVED | [lead loop](deep-dives/lead-loop-context-and-subagents.md) |
| A source is down or times out | `SourceUnavailableException`: an UNAVAILABLE result flagged on its evidence row, never empty; the timeline check can't pass (H3) | [tools and evidence](deep-dives/tools-and-evidence.md) |
| A tool fails past its retries | The model gets "try another source or a narrower query" | [tools and evidence](deep-dives/tools-and-evidence.md) |
| Slack took the post, the ts was lost | The retry reads the thread (or the channel, for the first message) back for the update id before posting (H2) | [responders](deep-dives/responders-and-slack.md) |
| An update fails for good | Skipped; the next tick tries again; the lead isn't held up | [responders](deep-dives/responders-and-slack.md) |
| No sandbox worker, or no image | Fails within schedule-to-start (30 s), or the job says it couldn't run; the verifier judges from telemetry | [verification](deep-dives/verification-and-the-report-label.md) |
| A subagent child fails | Its lead is closed UNRESOLVED; the other leads' results still return | [lead loop](deep-dives/lead-loop-context-and-subagents.md) |
| The database is away during an eval run | Eval steps retry without an attempt limit: the run is delayed, never left RUNNING | [evals and learning](deep-dives/evals-and-learning.md) |
| The app restarts | Workflows resume from history; unfinished eval runs and unlearned confirmations are started again; the observability feed of a running incident stops (a known limit) | [evals and learning](deep-dives/evals-and-learning.md), [observability](deep-dives/observability-switch.md) |

### Configuration

All settings are under `agent.*` in [`application.yaml`](../src/main/resources/application.yaml), bound to
[`AgentProperties`](../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/AgentProperties.java).

| Key | Default | Meaning |
|---|---|---|
| `agent.model.profile` | `mixed` (`AGENT_MODEL_PROFILE`) | `mixed`, `all-local` or `scripted`; frozen per investigation |
| `agent.model.profiles.<p>.<role>` | see above | provider, model, think, effort, and optionally the four context sizes |
| `agent.model.verifier` | true | Whether the model verifier runs (part of the version) |
| `agent.ollama.base-url` | `http://localhost:11434` (`OLLAMA_BASE_URL`) | Native Ollama |
| `agent.connect-timeout`, `response-timeout` | 5s, 3m | Per model call; the response timeout is an idle limit |
| `agent.retry.*` | 3 attempts, 500 ms base, 8 s max | Gateway retries |
| `agent.sources.mode` | `fake` (`AGENT_SOURCES`) | Or `observability`: metrics from Prometheus, logs from Loki; also the compose profile |
| `agent.sources.timeout`, `feed-every` | 10s, 5s | One Prometheus or Loki call; how often due rows are pushed |
| `agent.limits.soft-time`, `hard-time` | 6m, 8m | Wrap up; stop |
| `agent.limits.budget-usd` | 0.10 (`AGENT_BUDGET_USD`) | Cap per investigation (laptop stand-in for the lesson's $20) |
| `agent.limits.soft-budget-fraction`, `max-model-calls` | 0.8, 60 | Soft limit share; calls on the budget row |
| `agent.limits.max-lead-steps`, `max-sub-steps`, `repair-limit` | 20, 8, 3 | Loop bounds |
| `agent.limits.max-leads-per-round`, `max-rounds`, `max-verify-rounds` | 3, 2, 2 | Delegation and verification bounds |
| `agent.notifications.update-interval`, `heartbeat` | 30s, 3m | The update loop's tick; a line without a model call |
| `agent.context.*` | 8192 / 5000 / 3000, `result-tokens` 600, `reply-tokens` 1024 | Default context budget; the cap on one tool result |
| `agent.intake.hmac-secret`, `correlation-window` | blank (`ALERT_WEBHOOK_SECRET`), 15m | Webhook key (random per start if blank); join window |
| `agent.sandbox.image`, `time-limit`, `worker-enabled` | `eclipse-temurin:25-jdk-alpine`, 60s, true | The experiment container; the `sandbox` worker |
| `agent.temporal.target`, `namespace` | `127.0.0.1:27236`, `default` | The dev server |
| `agent.world.seed`, `today` | true, blank (`AGENT_WORLD_TODAY`) | Seed catalog and credentials; pin the clock |

The limits reach a workflow through its `prepare` activity, so they are in its history: a running investigation keeps
the limits it started with.

### Measured latency and cost

From the README's [observed run notes](../README.md#observed-run-notes): 2026-12-14, Apple M1 Pro (32 GB), macOS
26.5.2, Ollama 0.40.22. Claude Haiku 5.5 (`claude-haiku-5-5`, Anthropic API) leads and verifies in `mixed`;
`qwen3.5:4b`, thinking off, does the rest. Ollama costs are shadow prices at Haiku 5.5's rates; Haiku's are real.

| Run | Result | Calls | Cost | Time |
|---|---|---|---|---|
| liveTest, `checkout-timeout` | LIKELY CONFIG_CHANGE C-311 on checkout-api (correct), verifier SUPPORTED | 5 (lead 2, verifier 2, summarizer 1) | $0.0045 | ~40 s |
| demo checkout | LIKELY C-311 (correct); timeline and model SUPPORTED | 6 | $0.0032 | report ~27 s after the alert |
| demo herring | SUSPECTED RESOURCE_EXHAUSTION on orders-db (partial) | 10 | $0.0053 | |
| demo limit ($0.0020) | INCOMPLETE, 0 calls after the limit | 1 | $0.0004 | |

Replay evals, 3 trials of 5 cases per split (runs `run-cbff8059` and `run-2eadb94f`, 90 investigations, $0.32 in all):

| Version | Split | Recall | Precision (LIKELY) | Report p50 | Cost / inv | Calls / inv |
|---|---|---|---|---|---|---|
| `mixed+verifier` | TUNING | 0.73 [0.48, 0.89] | 0.77 [0.50, 0.92] | 23.7 s | $0.0046 | 9.3 |
| `mixed` | TUNING | 0.67 [0.42, 0.85] | – | 14.5 s | $0.0019 | 5.3 |
| `all-local+verifier` | TUNING | 0.47 [0.25, 0.70] | 0.75 [0.30, 0.95] | 124.3 s | $0.0045 | 20.9 |
| `mixed+verifier` | HELD_OUT | 0.83 [0.55, 0.95] | 0.82 [0.52, 0.95] | 27.1 s | $0.0042 | 9.6 |
| `mixed` | HELD_OUT | 0.83 [0.55, 0.95] | – | 15.5 s | $0.0020 | 5.6 |
| `all-local+verifier` | HELD_OUT | 0.42 [0.19, 0.68] | 0.75 [0.30, 0.95] | 121.8 s | $0.0039 | 18.8 |

The first update reached the thread in ~0.2 s in every version. The verifier buys the label, not the hits: recall with
and without it differs by -0.07 [-0.36, +0.24] and +0.00 [-0.31, +0.31], at about 10 s and $0.002 more per incident.
The one difference these runs can tell apart is all-local against `mixed+verifier` on held-out cases, -0.42 [-0.67,
-0.03]. Prompt caching works on the stable prefix: the lead's cached input was 7,029 of 10,165 tokens in the demo's
checkout step.

## Deployment

### On the laptop

```mermaid
flowchart LR
  subgraph MAC["Laptop (macOS)"]
    CL["demo.sh, curl,<br/>/slack.html"]
    APP["incident-investigation-agent JVM<br/>127.0.0.1:8091<br/>workers: investigations, sandbox"]
    OLL["Ollama, native<br/>qwen3.5:4b, :11434"]
    DOCK["Docker engine<br/>sandbox containers"]
    subgraph DC["compose project asd-incident-investigation-agent"]
      PG[("postgres:18.7-alpine<br/>127.0.0.1:25439")]
      TMP["temporalio/temporal:1.10.2<br/>gRPC 27236, UI 28236"]
      PROM["prom/prometheus:v3.17.0<br/>29090, profile observability"]
      LOKI["grafana/loki:3.7.11<br/>23100, profile observability"]
    end
  end
  CL --> APP
  APP --> PG & TMP & OLL & DOCK
  APP -.->|"observability mode"| PROM & LOKI
  APP -->|"mixed profile"| ANT["Anthropic API"]
```

[`compose.yaml`](../compose.yaml) runs Postgres (records and the fake world, database/user/password `incidents`) and
Temporal's dev server (state in a SQLite file on a named volume at `/home/temporal`, so a running investigation
survives a container restart). Profile `observability` adds Prometheus, which takes OTLP pushes
(`--web.enable-otlp-receiver`, `out_of_order_time_window: 3h` in [`observability/prometheus.yml`](../observability/prometheus.yml)),
and Loki ([`observability/loki.yaml`](../observability/loki.yaml)). `spring.docker.compose.profiles.active` follows
`AGENT_SOURCES`. Ports follow the repo's "prefix with 2" rule and clash with nothing here or in the sibling repo.
Ollama runs natively so it can use the GPU. The sandbox shells out to the host's `docker` CLI, so the image must be
pulled first (`--pull never`).

[`demo.sh`](../demo.sh) builds the jar and runs a copy (a build rewrites the jar under a running app), with a webhook
secret made for the run and `caffeinate` on (laptop sleep counts as active time). Its steps: `up`, `checkout`,
`herring`, `injection`, `limit`, `responders`, and `evals` with `--evals`.

### In production

```mermaid
flowchart LR
  AR["Alert router<br/>PagerDuty, Alertmanager"] -->|"HMAC webhook"| API["Intake instances"]
  API --> TC["Temporal cluster"]
  API --> DB[("App database, HA")]
  subgraph WP["Investigation worker pool"]
    WK["Workflows + activities<br/>read-only service accounts"]
  end
  subgraph SBX["Sandbox hosts"]
    MV["MicroVMs<br/>Firecracker or gVisor"]
  end
  TC <--> WK
  TC <--> MV
  WK --> DB
  WK -->|"read only"| SRC["Prometheus, Loki, Sentry,<br/>deploy system, code host"]
  WK --> MET["Metering service"]
  WK --> HM["Hosted models"]
  WK --> SLK["Slack Web API"]
  SLK -->|"signed interactions"| API
```

| Concern | Laptop | Production | The gap that matters |
|---|---|---|---|
| Engine | Temporal dev server (SQLite on a volume), one namespace | A Temporal cluster | The dev server keeps closed workflows 24 h and has no authorization |
| Queues and workers | `investigations` and `sandbox`, both in the app's JVM | Separate worker pools; the sandbox queue on hosts of its own | A sandbox escape would land in the app's host |
| Sources | Fake tables, or Prometheus + Loki fed by the app; errors, changes, code fake | The real systems over their APIs | Real query latency, rate limits, retention and label cardinality |
| Credentials | READ and OPERATE tokens minted per start, in Postgres | Read-only service accounts per system, from a secrets manager | Tokens in plain text at rest |
| Sandbox | Hardened Docker (runc), `--network none`, 60 s | MicroVM (Firecracker) or gVisor | runc shares the host kernel |
| Slack | `FakeSlack` in `world.slack_messages` + a static page | `chat.postMessage`, `conversations.replies` with message metadata | Read-back by metadata comes from Slack's docs, not tried against Slack |
| Responders' identity | Named in the request body, loopback app | Slack user ids from signed interaction payloads, or SSO | Anyone on the machine can confirm a cause |
| Models | Haiku 5.5 lead + verifier, the 4B elsewhere | A stronger model for lead and verifier, small models for narrow jobs | Haiku never delegated in our runs |
| Budgets | $0.10, 60 calls, 6 / 8 min | Tens of dollars and longer, from a metering service per tenant | Caps sized to a laptop demo |
| Storage | One Postgres: app records + the fake world | App database + the real systems | Fake and real data share a database |
| Observability | `model_calls`, `trace`, log lines | Distributed traces, dashboards, cost reports | No cross-service traces |
| Eval data | Ten authored scenarios as snapshot realms | Archived telemetry of real incidents | Authored incidents are cleaner than real ones |

## Hotspots

The places where a guarantee depends on ordering, retries, races or a boundary being exactly right. Each has a deep
dive with its invariants, races and tests.

| Deep dive | Why it is a hotspot |
|---|---|
| [Intake and the durable run](deep-dives/intake-and-the-durable-run.md) | "202 means saved and started", correlation under a lock, the late join, the hard-limit timer racing a cancellation scope, and closing the budget before the cancel |
| [Tools and evidence](deep-dives/tools-and-evidence.md) | The read-only boundary, catalog ids, shaping to a cap with declared cuts, the untrusted wrapper, and evidence numbered under a row lock and saved once per call |
| [Lead loop, context and subagents](deep-dives/lead-loop-context-and-subagents.md) | A step answered once across retries, compaction as a view with hysteresis, the context budget per role that the first live run broke, and parallel children on one budget |
| [Verification and the report label](deep-dives/verification-and-the-report-label.md) | Onset measured in code, the timeline before the model, `VerifierLoop.reported`, and the foreign key + CHECK that keep LIKELY honest |
| [Responders and Slack](deep-dives/responders-and-slack.md) | Posted once without an idempotency key (the row first, metadata, read back), updates only when findings grew, and escaping model text |
| [Evals and learning](deep-dives/evals-and-learning.md) | Snapshots that hold nothing after the cutoff, an eval run as a workflow under a cap, grading by code, and only confirmations teach |
| [The observability switch](deep-dives/observability-switch.md) | The same guarantees over Prometheus and Loki: point-in-time queries, UNAVAILABLE on failure, an incident played in as it happens |

## Built in more depth in

- [agents-and-harnesses](../../../core-concepts/agents-and-harnesses/): the hardened sandbox, durable runs on
  Temporal, a read-only subagent as a child workflow, metered calls.
- [context-engineering](../../../core-concepts/context-engineering/): compaction (masking, state records,
  hysteresis), result limiting with evidence.
- [evals](../../../core-concepts/evals/): graders, intervals, version comparison, feedback to cases.
- [llm-fundamentals](../../../core-concepts/llm-fundamentals/): the gateway, tokens and cost, thinking, structured
  output.
- [support-agent](../../support-agent/): a workflow per case, idempotent side effects across crashes, a clean-slate
  judge.
- [personal-assistant](../../personal-assistant/): untrusted text from outside, approvals bound to what was approved.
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
- Temporal docs: [Activities](https://docs.temporal.io/activities),
  [Detecting activity failures](https://docs.temporal.io/encyclopedia/detecting-activity-failures) (heartbeats and
  timeouts), [Child workflows](https://docs.temporal.io/child-workflows).
- Slack API docs: [chat.postMessage](https://docs.slack.dev/reference/methods/chat.postMessage),
  [conversations.replies](https://docs.slack.dev/reference/methods/conversations.replies) and
  [message metadata](https://docs.slack.dev/messaging/message-metadata).
- Prometheus docs: [Using Prometheus as your OpenTelemetry backend](https://prometheus.io/docs/guides/opentelemetry/)
  and [Configuration](https://prometheus.io/docs/prometheus/latest/configuration/configuration/) (the TSDB's
  out-of-order window); Grafana Loki docs: [Loki HTTP API](https://grafana.com/docs/loki/latest/reference/loki-http-api/).
- OpenTelemetry: [OTLP specification](https://opentelemetry.io/docs/specs/otlp/).
- OWASP, [LLM01: Prompt Injection](https://genai.owasp.org/llmrisk/llm01-prompt-injection/).
- Newcombe, *Interval estimation for the difference between independent proportions* (Statistics in Medicine, 1998).
