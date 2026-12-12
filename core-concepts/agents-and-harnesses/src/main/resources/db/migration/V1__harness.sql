-- Everything a worker needs to pick up a task another worker started: the task, every completed exchange,
-- the findings, the artifacts, the approval requests and the trace.

create table tasks (
    id                text primary key,
    issue_id          text        not null,
    requester         text        not null,
    audience          text        not null,          -- PRIVATE | PUBLIC: who will see the answer
    tools             text        not null,          -- the tool names in scope, fixed for the whole run
    status            text        not null,          -- QUEUED RUNNING WAITING_APPROVAL DONE INCOMPLETE FAILED
    verification      text,                          -- VERIFIED NOT_FIXED UNVERIFIED
    stop_reason       text,
    report            text,
    max_turns         int         not null,
    budget_usd        numeric     not null,
    soft_deadline_ms  bigint      not null,
    hard_deadline_ms  bigint      not null,
    turns             int         not null default 0,
    active_ms         bigint      not null default 0,
    wrap_up_sent      boolean     not null default false,
    lease_owner       text,
    lease_until       timestamptz,
    attempt           int         not null default 0, -- fencing token: bumped on every claim
    compacted_through int         not null default 0, -- messages up to this seq are replaced by progress_note
    progress_note     text,
    created_at        timestamptz not null default now(),
    updated_at        timestamptz not null default now()
);
create index tasks_queued on tasks (created_at) where status = 'QUEUED';
create index tasks_leased on tasks (lease_until) where status = 'RUNNING';

-- The run log: every message the model has seen or written, in order. The prompt is rebuilt from it.
create table run_messages (
    task_id      text        not null references tasks (id),
    seq          int         not null,
    role         text        not null,                -- SYSTEM USER ASSISTANT TOOL
    content      text        not null,
    tool_calls   text,                                -- JSON array on ASSISTANT messages
    tool_call_id text,                                -- on TOOL messages: the call this answers
    tool_name    text,
    attempt      int         not null,
    worker       text        not null,
    created_at   timestamptz not null default now(),
    primary key (task_id, seq)
);

create table findings (
    id         bigserial primary key,
    task_id    text        not null references tasks (id),
    text       text        not null,
    created_at timestamptz not null default now()
);

create table artifacts (
    id         bigserial primary key,
    task_id    text        not null references tasks (id),
    kind       text        not null,
    content    text        not null,
    lines      int         not null,
    created_at timestamptz not null default now()
);

create table approvals (
    id           bigserial primary key,
    task_id      text        not null references tasks (id),
    destination  text        not null,
    summary      text        not null,
    diff         text        not null,
    tests        text        not null,                -- the harness's own test run, shown to the approver
    fingerprint  text        not null,                -- sha256(destination + diff): what the user approves
    -- PENDING -> APPROVED | REJECTED (a maintainer decided) -> PUBLISHED | STALE | DECLINED (a worker acted on it)
    status       text        not null,
    decided_by   text,
    note         text,
    created_at   timestamptz not null default now(),
    decided_at   timestamptz
);
create unique index approvals_one_open on approvals (task_id) where status in ('PENDING', 'APPROVED', 'REJECTED');

-- The "remote": what publish_fix actually published, after approval.
create table published_changes (
    id           bigserial primary key,
    task_id      text        not null references tasks (id),
    approval_id  bigint      not null unique references approvals (id),
    destination  text        not null,
    diff         text        not null,
    fingerprint  text        not null,
    published_at timestamptz not null default now()
);

create table trace_events (
    id            bigserial primary key,
    task_id       text        not null references tasks (id),
    attempt       int         not null,
    worker        text        not null,
    agent         text        not null,               -- main | subagent | harness
    kind          text        not null,               -- MODEL TOOL EVENT
    name          text        not null,
    started_at    timestamptz not null,
    duration_ms   bigint      not null,
    input_tokens  int         not null default 0,
    cached_tokens int         not null default 0,
    output_tokens int         not null default 0,
    cost_usd      numeric     not null default 0,
    outcome       text        not null,               -- OK ERROR DENIED RETRY ...
    detail        text
);
create index trace_by_task on trace_events (task_id, id);
