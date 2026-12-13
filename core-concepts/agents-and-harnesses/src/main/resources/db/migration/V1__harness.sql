-- The harness's own state. Temporal owns the run (its history); these tables hold what activities write.
-- Every write an activity makes is keyed by something the workflow chose (run id + seq, a content hash, an
-- idempotency key), so a retried activity re-inserts the same key and changes nothing.

-- The run record: every message the model was shown or sent, append-only, never rewritten. Compaction builds a
-- different *view* of it (context package); the record itself keeps everything.
create table run_messages (
    run_id        text        not null,
    seq           int         not null,             -- chosen by the workflow
    role          text        not null,             -- system | user | assistant | tool | harness
    content       text        not null,
    tool_calls    jsonb,                            -- assistant turns: [{id, name, argumentsJson}]
    tool_call_id  text,                             -- tool results: the call they answer
    artifact_id   text,                             -- tool results stored as an artifact (content is the excerpt)
    created_at    timestamptz not null default now(),
    primary key (run_id, seq)
);

-- Tool results too long for the prompt. Production would keep these in object storage.
create table artifacts (
    id          text        primary key,            -- run_id:seq
    run_id      text        not null,
    seq         int         not null,
    content     text        not null,
    chars       int         not null,
    created_at  timestamptz not null default now()
);

-- The workspace is derived state: a base revision from the code host plus these edits, replayed in order.
-- Any worker rebuilds the same tree from them.
create table workspace_edits (
    run_id      text        not null,
    edit_seq    int         not null,               -- 0, 1, 2...: the run's WorkspaceRef.editCount when it was made
    path        text        not null,               -- normalised, relative to the workspace root
    op          text        not null,               -- REPLACE (old_text -> new_text) | WRITE (new_text) | DELETE
    old_text    text,
    new_text    text,
    prior_hash  text,                               -- WRITE, DELETE: sha256 of the file when the edit was made, or
                                                    -- 'absent'; replayed on a base where it differs: a conflict
    created_at  timestamptz not null default now(),
    primary key (run_id, edit_seq)
);

-- A frozen tree: sha256 of the base revision + every file, so the verifier and the approver see the same bytes.
create table snapshots (
    hash           text        primary key,
    run_id         text        not null,
    base_revision  text        not null,
    edit_count     int         not null,
    files          jsonb       not null,            -- {path: content} for the whole tree
    diff           text        not null,            -- unified diff against the base revision
    created_at     timestamptz not null default now()
);

-- What a maintainer is asked to approve: one snapshot hash on one base.
create table proposals (
    run_id         text        not null,
    snapshot_hash  text        not null references snapshots (hash),
    base_revision  text        not null,
    destination    text        not null,
    verdict        jsonb       not null,
    status         text        not null default 'PENDING', -- PENDING | APPROVED | REJECTED | SUPERSEDED | PUBLISHED
    decided_by     text,
    comment        text,
    created_at     timestamptz not null default now(),
    decided_at     timestamptz,
    primary key (run_id, snapshot_hash)
);

-- The local code host (production: GitHub). Revisions are immutable trees; a branch is a pointer moved by
-- compare-and-set on its head.
create table code_revisions (
    id          text        primary key,            -- r1, r2... or a content hash
    parent      text        references code_revisions (id),
    files       jsonb       not null,               -- {path: content}
    message     text        not null,
    author      text        not null,
    created_at  timestamptz not null default now()
);

create table branches (
    name        text        primary key,
    head        text        not null references code_revisions (id),
    updated_at  timestamptz not null default now()
);

-- At most one publication per idempotency key (runId:snapshotHash): a retried publish finds its own row.
create table publications (
    idempotency_key  text        primary key,
    run_id           text        not null,
    snapshot_hash    text        not null,
    branch           text        not null,
    base_revision    text        not null,
    revision         text        not null references code_revisions (id),
    approved_by      text        not null,
    published_at     timestamptz not null default now()
);

-- Intake's dedupe of record: one row per (requester, Idempotency-Key), kept for good. The same key with the same
-- request finds its run; with another request it is refused. run_id is fresh per submission, so a new run never
-- shares an id (and so never a record) with an old one; execution is the Temporal run that submission started.
create table submissions (
    requester        text        not null,
    idempotency_key  text        not null,
    request_hash     text        not null,          -- sha256 of what was asked (the issue)
    run_id           text        not null unique,   -- run-<requester>-<key>.<fresh suffix>
    execution        text,                          -- Temporal's run id, once started
    created_at       timestamptz not null default now(),
    primary key (requester, idempotency_key)
);

-- Admission: a requester holds at most N slots; a run holds at most one, only while it works (not while it waits
-- for approval). A row past expires_at (the run's execution deadline, after which Temporal has closed it) is free:
-- a run killed without its cleanup blocks its slot until then, not for good.
create table run_slots (
    requester    text        not null,
    slot         int         not null,              -- 0 .. slots-per-requester - 1
    run_id       text        not null unique,
    acquired_at  timestamptz not null default now(),
    expires_at   timestamptz not null,
    primary key (requester, slot)
);

-- Every model and tool call, with what it cost. Temporal's history is the execution trace; this is the metering.
create table trace_events (
    id                bigserial   primary key,
    run_id            text        not null,
    kind              text        not null,         -- MODEL_CALL | TOOL_CALL | VERIFY | PUBLISH | NOTE
    name              text        not null,         -- model name or tool name
    seq               int,
    attempt           int         not null default 1,
    status            text        not null,
    latency_ms        bigint      not null default 0,
    input_tokens      int         not null default 0,
    output_tokens     int         not null default 0,
    cached_tokens     int         not null default 0, -- read from the provider's prompt cache
    cache_write_tokens int        not null default 0, -- written to it (priced apart on Anthropic)
    estimated_tokens  int         not null default 0,
    -- Unrounded per call (a local call costs ~$0.0001): rows rounded to the micro-dollar drift from the budget's own
    -- sum by up to half a micro-dollar per call, and a run's metered spend would no longer match what it reserved.
    cost_usd          numeric(18, 12) not null default 0,
    detail            text,
    created_at        timestamptz not null default now()
);
create index trace_events_run on trace_events (run_id, id);

-- How each run ended, written once by the workflow (in a detached scope, so a cancelled run still records it).
create table run_outcomes (
    run_id       text        primary key,
    task_id      text        not null,
    issue_id     text        not null,
    requester    text        not null,
    status       text        not null,
    summary      text        not null,
    findings     jsonb       not null,
    spend_usd    numeric(12, 6) not null,          -- metered: the run's and its subagents' trace rows
    reserved_usd numeric(12, 6) not null,          -- what the budget cap counted (a lost call at its cap)
    turns        int         not null,
    eval         boolean     not null default false,
    finished_at  timestamptz not null default now()
);
