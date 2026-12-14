-- One user's database (user_<id>), owned by that user's role (cell_<id>). Everything the assistant knows about the
-- user lives here; another user's worker holds a role that can't connect to it. The `vector` extension is created
-- by the provisioner (cell.CellProvisioner) before these migrations run.

-- ── The conversation (one per user) ─────────────────────────────────────────────────────────────────────────────

-- The single row whose lock orders the event log: seq is taken with UPDATE ... RETURNING, held until commit, so seq
-- order is commit order and a stream reading "after seq N" never skips a late commit.
create table conversation (
    id       int primary key check (id = 1),
    last_seq bigint not null default 0
);
insert into conversation (id, last_seq) values (1, 0);

-- What the user's client sees, in order, and replays from Last-Event-ID. Reply text as it streams is not here (it is
-- ephemeral); the finished message is.
create table events (
    seq        bigint primary key,
    type       text        not null, -- see conversation.EventType
    task_id    text,
    dedupe_key text unique,
    payload    jsonb       not null,
    created_at timestamptz not null default now()
);

-- ── Tasks ───────────────────────────────────────────────────────────────────────────────────────────────────────

create table tasks (
    task_id    text primary key,
    goal       text        not null,
    summary    text        not null default '',
    status     text        not null check (status in ('RUNNING', 'WAITING_APPROVAL', 'WAITING_USER', 'DONE',
                                                      'STOPPED')),
    runs       int         not null default 0,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

-- The task's model history: every user message routed to it, every model reply with its tool calls, every tool
-- result. The checkpoints of the loop: a resumed task rebuilds its context from these rows. dedupe_key makes each
-- write idempotent (a retried activity finds its row).
create table task_messages (
    task_id      text        not null references tasks,
    seq          int         not null,
    run          int         not null,
    role         text        not null check (role in ('USER', 'ASSISTANT', 'TOOL')),
    content      text        not null,
    tool_calls   jsonb       not null default '[]',
    tool_call_id text,
    tool_name    text,
    dedupe_key   text        not null,
    created_at   timestamptz not null default now(),
    primary key (task_id, seq),
    unique (task_id, dedupe_key)
);

-- The page a task's browser is on: its numbered elements and what was typed into its fields.
create table browser_state (
    task_id      text primary key references tasks,
    url          text        not null,
    artifact_ref text        not null,
    elements     jsonb       not null default '[]',
    typed        jsonb       not null default '{}',
    updated_at   timestamptz not null default now()
);

-- Whole pages (and other big tool outputs), kept so the agent can read further than the excerpt it was given.
create table artifacts (
    ref        text primary key,
    task_id    text        not null,
    url        text,
    content    text        not null,
    created_at timestamptz not null default now()
);

-- ── Memory ──────────────────────────────────────────────────────────────────────────────────────────────────────

-- The profile: a few facts loaded into every call. A change closes the old row (valid_to) and opens a new one, so
-- history is kept but only current facts load. One current row per key.
create table profile_facts (
    fact_id        bigserial primary key,
    key            text        not null,
    value          text        not null,
    evidence       text        not null,
    source_task_id text,
    tokens         int         not null,
    valid_from     timestamptz not null default now(),
    valid_to       timestamptz
);
create unique index profile_current_key on profile_facts (key) where valid_to is null;

-- Notes: what happened and was learned, searchable by words (full text) and by meaning (vectors), each with its date
-- and the task it came from.
create table notes (
    note_id        bigserial primary key,
    title          text        not null,
    body           text        not null,
    happened_on    date,
    source_task_id text,
    created_at     timestamptz not null default now(),
    search         tsvector generated always as (to_tsvector('english', title || ' ' || body)) stored,
    embedding      vector(384)
);
create index notes_search on notes using gin (search);
create index notes_embedding on notes using hnsw (embedding vector_cosine_ops);

-- What the user asked the assistant to forget. The memory job's writes are checked against these, so a forgotten
-- fact isn't learned again from an old conversation.
create table tombstones (
    tombstone_id bigserial primary key,
    profile_key  text,
    text         text        not null,
    embedding    vector(384),
    created_at   timestamptz not null default now()
);

-- One memory job per finished task run: a retried job finds its row and does nothing twice.
create table memory_jobs (
    task_id    text        not null,
    run        int         not null,
    status     text        not null check (status in ('DONE')),
    result     jsonb       not null,
    created_at timestamptz not null default now(),
    primary key (task_id, run)
);
