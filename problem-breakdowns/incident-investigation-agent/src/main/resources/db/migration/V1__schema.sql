-- The incident investigation agent's records (schema public) and the fake world it investigates (schema world).
-- Work packages amend this with V11 (tools), V12 (investigation), V13 (responders), V14 (evals), V15 (world),
-- V16 (observability); V1 is the frozen contract.

-- ── Intake ─────────────────────────────────────────────────────────────────────────────────────────────────────

create sequence investigation_seq;

-- One investigation per incident. Its id (inv-<n>) is also its Temporal workflow id.
create table investigations (
    id               text primary key,
    status           text        not null default 'QUEUED'
        check (status in ('QUEUED', 'INVESTIGATING', 'VERIFYING', 'REPORTED', 'INCOMPLETE', 'FAILED')),
    primary_alert_id text        not null,
    service          text        not null,
    realm            text        not null default 'live',  -- whose world it reads: live, or an eval case's snapshot
    as_of            timestamptz,                          -- a replay's fixed clock; null: live (the clock's now)
    version          text        not null,                 -- profile + flags, frozen at intake (e.g. mixed+verifier)
    slack_channel    text        not null,
    slack_thread_ts  text,
    created_at       timestamptz not null default now(),
    started_at       timestamptz,
    finished_at      timestamptz
);
create index investigations_open on investigations (service, created_at)
    where status in ('QUEUED', 'INVESTIGATING', 'VERIFYING');

-- One row per alert id: a retried webhook finds its row and its investigation (the primary key is the dedupe).
create table alerts (
    alert_id         text primary key,
    service          text        not null,
    triggered_at     timestamptz not null,
    summary          text        not null,
    source_url       text,
    slack_channel    text        not null,
    received_at      timestamptz not null default now(),
    investigation_id text        not null references investigations,
    payload          jsonb       not null
);
create index alerts_by_investigation on alerts (investigation_id);

-- The investigation and its first alert are inserted in one transaction, each naming the other.
alter table investigations
    add constraint investigations_primary_alert foreign key (primary_alert_id) references alerts
        deferrable initially deferred;

-- ── Gateway: one budget per investigation, every model call ────────────────────────────────────────────────────

-- Every role's calls charge this row. A call is sent only after its worst case is reserved here by a conditional
-- UPDATE (status OPEN, spent + reserved + worst case <= cap, model_calls < max_model_calls). The hard limit closes it.
create table budgets (
    investigation_id text primary key references investigations,
    cap_usd          numeric(12, 6) not null check (cap_usd >= 0),
    reserved_usd     numeric(12, 6) not null default 0 check (reserved_usd >= 0),
    spent_usd        numeric(12, 6) not null default 0 check (spent_usd >= 0),
    model_calls      int            not null default 0,
    max_model_calls  int            not null,
    status           text           not null default 'OPEN' check (status in ('OPEN', 'CLOSED')),
    check (model_calls <= max_model_calls)
);

-- One row per attempt: inserted RESERVED with the reservation, settled OK or FAILED with what it cost. A retried
-- activity (its worker died mid-call) finds its call key still RESERVED and charges it as ABANDONED: that send may
-- have been billed.
create table model_calls (
    id               bigserial primary key,
    investigation_id text           not null references investigations,
    call_key         text           not null,
    role             text           not null,
    author           text           not null,
    provider         text           not null,
    model            text           not null,
    reserved_usd     numeric(12, 6) not null,
    input_tokens     int,
    output_tokens    int,
    cached_tokens    int,
    reasoning_tokens int,
    cost_usd         numeric(12, 6),
    latency_ms       bigint,
    outcome          text           not null default 'RESERVED'
        check (outcome in ('RESERVED', 'OK', 'FAILED', 'ABANDONED')),
    created_at       timestamptz    not null default now()
);
create index model_calls_by_key on model_calls (investigation_id, call_key);

-- ── The agents' working records ────────────────────────────────────────────────────────────────────────────────

-- Each author's conversation (lead, inv-1-r1-l2, verifier), one row per message.
create table turns (
    investigation_id text        not null references investigations,
    author           text        not null,
    seq              int         not null,
    kind             text        not null check (kind in ('SYSTEM', 'USER', 'ASSISTANT', 'TOOL')),
    body             jsonb       not null,
    created_at       timestamptz not null default now(),
    primary key (investigation_id, author, seq)
);

-- What a tool returned, written by the harness only and never changed. Every citation below is a foreign key here,
-- so a conclusion can cite only this investigation's evidence.
create table evidence (
    investigation_id text        not null references investigations,
    seq              int         not null,
    author           text        not null,
    tool             text        not null,
    source           text        not null,
    query            jsonb       not null default '{}',
    range_start      timestamptz,
    range_end        timestamptz,
    headline         text        not null,
    body             text        not null,
    link             text,
    truncated        boolean     not null default false,
    unavailable      boolean     not null default false,
    created_at       timestamptz not null default now(),
    primary key (investigation_id, seq)
);

create table findings (
    investigation_id text        not null references investigations,
    seq              int         not null,
    author           text        not null,
    kind             text        not null check (kind in ('OBSERVED', 'SUSPECTED', 'RULED_OUT')),
    statement        text        not null,
    created_at       timestamptz not null default now(),
    primary key (investigation_id, seq)
);
create table finding_evidence (
    investigation_id text not null,
    finding_seq      int  not null,
    evidence_seq     int  not null,
    primary key (investigation_id, finding_seq, evidence_seq),
    foreign key (investigation_id, finding_seq) references findings (investigation_id, seq),
    foreign key (investigation_id, evidence_seq) references evidence (investigation_id, seq)
);

create table leads (
    investigation_id text not null references investigations,
    lead_no          int  not null,
    round            int  not null,
    question         text not null,
    service          text not null,
    status           text not null default 'ASSIGNED'
        check (status in ('ASSIGNED', 'ESTABLISHED', 'RULED_OUT', 'UNRESOLVED')),
    statement        text,
    primary key (investigation_id, lead_no)
);
create table lead_evidence (
    investigation_id text not null,
    lead_no          int  not null,
    evidence_seq     int  not null,
    primary key (investigation_id, lead_no, evidence_seq),
    foreign key (investigation_id, lead_no) references leads (investigation_id, lead_no),
    foreign key (investigation_id, evidence_seq) references evidence (investigation_id, seq)
);

-- The lead's conclusion: a structured cause (kind + catalog service + change id), so code can grade it.
create table proposals (
    investigation_id text        not null references investigations,
    seq              int         not null,
    author           text        not null,
    cause_kind       text        not null check (cause_kind in ('DEPLOY', 'CONFIG_CHANGE', 'FLAG_CHANGE', 'JOB',
                                                                'DEPENDENCY_FAILURE', 'RESOURCE_EXHAUSTION', 'EXTERNAL')),
    service          text        not null,
    change_id        text,
    statement        text        not null,
    unresolved       jsonb       not null default '[]',
    created_at       timestamptz not null default now(),
    primary key (investigation_id, seq)
);
create table proposal_evidence (
    investigation_id text not null,
    proposal_seq     int  not null,
    evidence_seq     int  not null,
    primary key (investigation_id, proposal_seq, evidence_seq),
    foreign key (investigation_id, proposal_seq) references proposals (investigation_id, seq),
    foreign key (investigation_id, evidence_seq) references evidence (investigation_id, seq)
);

create table verdicts (
    investigation_id text        not null,
    proposal_seq     int         not null,
    verdict          text        not null check (verdict in ('SUPPORTED', 'CONTRADICTED', 'UNRESOLVED')),
    checked_by       text        not null check (checked_by in ('TIMELINE', 'MODEL')),
    reason           text        not null,
    created_at       timestamptz not null default now(),
    unique (investigation_id, proposal_seq, verdict),
    foreign key (investigation_id, proposal_seq) references proposals (investigation_id, seq)
);
create table verdict_evidence (
    investigation_id text not null,
    proposal_seq     int  not null,
    verdict          text not null,
    evidence_seq     int  not null,
    primary key (investigation_id, proposal_seq, verdict, evidence_seq),
    foreign key (investigation_id, proposal_seq, verdict) references verdicts (investigation_id, proposal_seq, verdict),
    foreign key (investigation_id, evidence_seq) references evidence (investigation_id, seq)
);

-- ── Responders: updates and the report ─────────────────────────────────────────────────────────────────────────

-- The row is written before the Slack post; the post carries update_id in its metadata, so a retry reads the
-- thread back instead of posting twice.
create table updates (
    investigation_id text        not null references investigations,
    seq              int         not null,
    kind             text        not null check (kind in ('INITIAL', 'FINDING', 'HEARTBEAT', 'FINAL')),
    text             text        not null,
    findings_version int         not null default 0,
    slack_ts         text,
    posted_at        timestamptz,
    created_at       timestamptz not null default now(),
    primary key (investigation_id, seq)
);
create table update_evidence (
    investigation_id text not null,
    update_seq       int  not null,
    evidence_seq     int  not null,
    primary key (investigation_id, update_seq, evidence_seq),
    foreign key (investigation_id, update_seq) references updates (investigation_id, seq),
    foreign key (investigation_id, evidence_seq) references evidence (investigation_id, seq)
);

-- LIKELY only with a SUPPORTED verdict on the reported proposal: the foreign key says the verdict exists, the check
-- says it is SUPPORTED. (A foreign key with a null column isn't checked, so the check also requires both columns.)
create table reports (
    investigation_id text primary key references investigations,
    label            text        not null check (label in ('LIKELY', 'SUSPECTED', 'UNRESOLVED', 'INCOMPLETE')),
    proposal_seq     int,
    verdict          text,
    text             text        not null,
    created_at       timestamptz not null default now(),
    foreign key (investigation_id, proposal_seq, verdict) references verdicts (investigation_id, proposal_seq, verdict),
    check (label <> 'LIKELY' or (proposal_seq is not null and verdict is not null and verdict = 'SUPPORTED'))
);

-- ── Catalog, confirmations, notes, feedback ────────────────────────────────────────────────────────────────────

-- One id per service, and its name in each source system (Sentry project, log stream, repo, ...).
create table catalog_services (
    service_id    text primary key,
    display_name  text not null,
    sentry_project text,
    log_stream    text,
    repo          text,
    pipeline      text,
    metrics_job   text,
    owner_channel text
);
create table catalog_relationships (
    source text not null references catalog_services,
    target text not null references catalog_services,
    kind   text not null check (kind in ('CALLS', 'USES_DB', 'READS_CACHE')),
    primary key (source, target, kind)
);
create index catalog_relationships_by_target on catalog_relationships (target);

-- A responder's confirmed cause: the only thing a note can come from.
create table confirmations (
    investigation_id text primary key references investigations,
    cause_kind       text        not null,
    service          text        not null,
    change_id        text,
    statement        text        not null,
    confirmed_by     text        not null,
    confirmed_at     timestamptz not null default now()
);

-- What helped last time, as a hint: written by the notes job from a confirmation (the foreign key), found by full
-- text within a service, never newer than the investigation's clock.
create table notes (
    id               bigserial primary key,
    service          text        not null,
    symptoms         text        not null,
    query_hint       text,
    explanation      text        not null,
    investigation_id text        not null references confirmations,
    created_at       timestamptz not null default now(),
    tsv              tsvector generated always as (
        to_tsvector('english', symptoms || ' ' || coalesce(query_hint, '') || ' ' || explanation)) stored
);
create index notes_tsv on notes using gin (tsv);
create index notes_by_service on notes (service, created_at);

create table feedback (
    id               bigserial primary key,
    investigation_id text        not null references investigations,
    update_seq       int,
    rating           text        not null check (rating in ('HELPFUL', 'UNHELPFUL')),
    comment          text,
    responder        text        not null,
    created_at       timestamptz not null default now(),
    foreign key (investigation_id, update_seq) references updates (investigation_id, seq)
);

-- ── Evals ──────────────────────────────────────────────────────────────────────────────────────────────────────

create table eval_cases (
    case_id               text primary key,
    split                 text    not null check (split in ('TUNING', 'HELD_OUT')),
    scenario              text    not null,
    cutoff_offset_min     int     not null,
    expected_kind         text,
    expected_service      text,
    expected_change_id    text,
    expected_unresolvable boolean not null default false,
    status                text    not null default 'CANDIDATE' check (status in ('CANDIDATE', 'APPROVED')),
    origin                text    not null check (origin in ('SEEDED', 'FEEDBACK')),
    source_investigation  text references investigations
);

create table eval_runs (
    run_id      text primary key,
    version     text           not null,
    started_at  timestamptz    not null default now(),
    finished_at timestamptz,
    cap_usd     numeric(12, 6) not null
);
create table eval_trials (
    run_id           text    not null references eval_runs,
    case_id          text    not null references eval_cases,
    trial            int     not null,
    investigation_id text references investigations,
    label            text,
    correct          boolean,
    partial          boolean,
    first_update_ms  bigint,
    report_ms        bigint,
    cost_usd         numeric(12, 6),
    primary key (run_id, case_id, trial)
);

-- ── Trace ──────────────────────────────────────────────────────────────────────────────────────────────────────

-- What the harness decided and why (limits hit, compactions, refusals), beside the SLF4J line. Never prompt text.
create table trace (
    id               bigserial primary key,
    investigation_id text,
    kind             text        not null,
    data             jsonb       not null default '{}',
    created_at       timestamptz not null default now()
);
create index trace_by_investigation on trace (investigation_id, id);

-- ── The fake world (schema world) ──────────────────────────────────────────────────────────────────────────────
-- Every row has a realm: `live` (the demo's world, read with the clock's now) or an eval case's frozen snapshot.
-- Source adapters add ts <= as_of to every query, so an investigation can't read past its clock.

create schema world;

create table world.metric_samples (
    realm   text             not null,
    series  text             not null,
    service text             not null,
    ts      timestamptz      not null,
    value   double precision not null
);
create index metric_samples_lookup on world.metric_samples (realm, service, series, ts);

create table world.error_events (
    id          bigserial primary key,
    realm       text        not null,
    project     text        not null,
    fingerprint text        not null,
    exception   text        not null,
    message     text        not null,
    stack       text,
    release     text,
    ts          timestamptz not null
);
create index error_events_lookup on world.error_events (realm, project, ts);

create table world.log_lines (
    id      bigserial primary key,
    realm   text        not null,
    stream  text        not null,
    level   text        not null,
    ts      timestamptz not null,
    message text        not null,
    fields  jsonb       not null default '{}'
);
create index log_lines_lookup on world.log_lines (realm, stream, ts);

create table world.changes (
    realm     text        not null,
    change_id text        not null,
    kind      text        not null check (kind in ('DEPLOY', 'CONFIG', 'FLAG', 'JOB')),
    service   text        not null,
    ts        timestamptz not null,
    author    text        not null,
    summary   text        not null,
    ref       text,                      -- repo@sha of the commit behind it
    before    text,
    after     text,
    primary key (realm, change_id)
);
create index changes_by_time on world.changes (realm, ts);

create table world.commits (
    realm   text        not null,
    repo    text        not null,
    sha     text        not null,
    parent  text,
    ts      timestamptz not null,
    message text        not null,
    diff    text        not null,
    primary key (realm, repo, sha)
);

create table world.repo_files (
    realm   text not null,
    repo    text not null,
    sha     text not null,
    path    text not null,
    content text not null,
    primary key (realm, repo, sha, path)
);

create table world.incidents (
    id       bigserial primary key,
    realm    text        not null,
    scenario text        not null,
    alert_at timestamptz not null,
    unique (realm, scenario, alert_at)
);

-- Tokens for the source systems: READ for the investigation worker, OPERATE (rollbacks) for people only.
create table world.credentials (
    token  text primary key,
    scope  text not null check (scope in ('READ', 'OPERATE')),
    holder text not null
);
create table world.operator_actions (
    id       bigserial primary key,
    realm    text        not null,
    action   text        not null,
    target   text        not null,
    by_token text        not null,          -- the token's prefix (operate_1a2b3c...), as audit logs show keys
    at       timestamptz not null default now()
);

create table world.source_faults (
    realm  text    not null,
    source text    not null,
    down   boolean not null,
    primary key (realm, source)
);

create table world.slack_messages (
    ts         text primary key,          -- Slack's message id: seconds.micros, unique per workspace here
    channel    text        not null,
    thread_ts  text,
    text       text        not null,
    metadata   jsonb       not null default '{}',
    created_at timestamptz not null default now()
);
create index slack_messages_thread on world.slack_messages (channel, thread_ts, ts);
