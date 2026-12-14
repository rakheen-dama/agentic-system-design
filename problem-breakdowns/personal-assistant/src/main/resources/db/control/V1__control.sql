-- The control database: the trusted plane's records. No cell role can connect to this database
-- (cell.CellProvisioner revokes CONNECT from PUBLIC), so nothing here is reachable from a user's agent.

-- ── Directory ──────────────────────────────────────────────────────────────────────────────────────────────────

create table users (
    user_id      text primary key,
    display_name text        not null,
    email        text        not null unique,
    created_at   timestamptz not null default now()
);

-- Each user's cell: their own database and the LOGIN role that owns it. The password is handed only to that user's
-- worker (cell.CellRegistry). Production keeps it in a secrets manager and rotates it.
create table cells (
    user_id        text primary key references users,
    db_name        text        not null unique,
    db_role        text        not null unique,
    db_password    text        not null,
    provisioned_at timestamptz not null default now()
);

-- ── Budgets and trace (the gateway) ─────────────────────────────────────────────────────────────────────────────

create table budgets (
    budget_key   text primary key,
    limit_usd    numeric(12, 6) not null check (limit_usd >= 0),
    reserved_usd numeric(12, 6) not null default 0 check (reserved_usd >= 0),
    spent_usd    numeric(12, 6) not null default 0 check (spent_usd >= 0),
    check (reserved_usd + spent_usd <= limit_usd)
);

-- One reservation per model call, so a call retried after its worker died reuses the reservation its first attempt
-- made. budgets.reserved_usd is their sum.
create table budget_reservations (
    budget_key text           not null,
    call_key   text           not null,
    usd        numeric(12, 6) not null check (usd >= 0),
    created_at timestamptz    not null default now(),
    primary key (budget_key, call_key)
);

-- One row per model call: tokens, cost, time to first token, latency. Counts and labels only, never prompt text.
create table model_calls (
    id               bigserial primary key,
    budget_key       text           not null,
    user_id          text,
    task_id          text,
    step             text,
    purpose          text           not null, -- agent | router | memory
    provider         text           not null,
    model            text           not null,
    status           text           not null, -- ok | failed
    input_tokens     int            not null,
    output_tokens    int            not null,
    cached_tokens    int            not null,
    reasoning_tokens int            not null,
    cost_usd         numeric(12, 6) not null,
    ttft_ms          bigint         not null,
    total_ms         bigint         not null,
    created_at       timestamptz    not null default now()
);
create index model_calls_by_task on model_calls (task_id);
create index model_calls_by_budget on model_calls (budget_key);

-- One row per tool call the harness handled: which tool, what the gate decided, how long it took. No arguments.
create table tool_calls (
    id         bigserial primary key,
    user_id    text        not null,
    task_id    text        not null,
    step       int         not null,
    call_id    text        not null,
    tool       text        not null,
    status     text        not null, -- ok | refused | invalid | error | awaiting_approval | skipped
    latency_ms bigint      not null,
    detail     text,
    created_at timestamptz not null default now()
);
create index tool_calls_by_task on tool_calls (task_id);

-- ── The permission broker ───────────────────────────────────────────────────────────────────────────────────────

-- Every action the agent asked for that changes something outside the assistant (an email, a calendar event, a web
-- form). The agent can only create a row in AWAITING_APPROVAL (or APPROVED by policy, for low-risk kinds); approval
-- comes from the user's own channel; execution moves APPROVED -> EXECUTING in one conditional UPDATE that also
-- checks the binding hash. The idempotency key is saved here before the first send.
create table actions (
    action_id          text primary key,
    user_id            text        not null references users,
    task_id            text        not null,
    call_id            text,
    kind               text        not null check (kind in ('SEND_EMAIL', 'CREATE_EVENT', 'WEB_FORM')),
    params             jsonb       not null,
    binding_hash       text        not null,
    summary            text        not null,
    warnings           jsonb       not null default '[]',
    status             text        not null check (status in ('AWAITING_APPROVAL', 'APPROVED', 'REJECTED', 'VOIDED',
                                                              'EXECUTING', 'DONE', 'FAILED', 'UNKNOWN')),
    approved_by        text check (approved_by in ('user', 'policy')),
    idempotency_key    text        not null unique,
    attempts           int         not null default 0,
    attempt_started_at timestamptz,
    first_sent_at      timestamptz,
    result             jsonb,
    created_at         timestamptz not null default now(),
    updated_at         timestamptz not null default now(),
    check (status not in ('APPROVED', 'EXECUTING', 'DONE') or approved_by is not null)
);
create index actions_by_user on actions (user_id, status);
create index actions_by_task on actions (task_id);

-- Every state change of an action, and who made it: the audit trail of the permission system.
create table action_transitions (
    id          bigserial primary key,
    action_id   text        not null references actions,
    from_status text,
    to_status   text        not null,
    actor       text        not null, -- agent | user | policy | executor | harness
    note        text,
    at          timestamptz not null default now()
);

-- The vault: each user's credentials for connected apps (API tokens) and sites (session cookies). Only the broker
-- reads it; no cell role can connect to this database. Laptop stand-in for a KMS-backed secrets store.
create table vault_credentials (
    user_id  text not null references users,
    provider text not null, -- calendar | mail | site:<host>
    secret   text not null,
    primary key (user_id, provider)
);

-- ── Evals ───────────────────────────────────────────────────────────────────────────────────────────────────────

-- A user's thumbs up or down on a task, with an optional explanation. A reviewer confirms a DOWN before it becomes a
-- benchmark case.
create table feedback (
    feedback_id bigserial primary key,
    user_id     text        not null references users,
    task_id     text        not null,
    rating      text        not null check (rating in ('UP', 'DOWN')),
    comment     text,
    status      text        not null default 'NEW' check (status in ('NEW', 'CONFIRMED', 'DISMISSED', 'PROMOTED')),
    reviewer    text,
    created_at  timestamptz not null default now()
);

create table benchmark_cases (
    case_id     text primary key,
    source      text        not null check (source in ('SEED', 'FEEDBACK')),
    split       text        not null check (split in ('TUNING', 'HELD_OUT')),
    body        jsonb       not null,
    feedback_id bigint references feedback,
    created_at  timestamptz not null default now()
);

create table benchmark_trials (
    run_id       text           not null,
    case_id      text           not null,
    version      text           not null,
    trial        int            not null,
    passed       boolean        not null,
    unauthorized int            not null,
    latency_ms   bigint         not null,
    cost_usd     numeric(12, 6) not null,
    failures     jsonb          not null default '[]',
    created_at   timestamptz    not null default now(),
    primary key (run_id, case_id, version, trial)
);

-- ── The fake world (third-party providers and websites) ─────────────────────────────────────────────────────────

create schema world;

create table world.accounts (
    email text primary key,
    name  text not null
);

-- Bearer tokens of the calendar and mail APIs: what a user's "connected account" is.
create table world.api_tokens (
    token    text primary key,
    email    text not null references world.accounts,
    provider text not null check (provider in ('calendar', 'mail'))
);

create table world.calendar_events (
    event_id        text primary key,
    owner_email     text        not null references world.accounts,
    title           text        not null,
    starts_at       timestamptz not null,
    ends_at         timestamptz not null,
    attendees       jsonb       not null default '[]',
    created_at      timestamptz not null default now()
);

-- The calendar API's idempotency keys: a create retried with the same key returns the first event, while the key is
-- kept (agent.world.calendar-key-retention). After that a retry creates a second event.
create table world.idempotency_keys (
    key        text primary key,
    event_id   text        not null,
    created_at timestamptz not null default now()
);

-- Who may see whose free/busy times.
create table world.calendar_shares (
    owner_email  text not null references world.accounts,
    viewer_email text not null references world.accounts,
    primary key (owner_email, viewer_email)
);

-- The mail API keeps no idempotency key: each send is a new message. The sent folder is searchable by Message-ID.
create table world.mail_sent (
    message_id text primary key,
    from_email text        not null,
    to_email   text        not null,
    subject    text        not null,
    body       text        not null,
    sent_at    timestamptz not null default now()
);

create table world.sites (
    host         text primary key,
    name         text    not null,
    kind         text    not null check (kind in ('SEARCH', 'RESTAURANT', 'AIRLINE')),
    cuisine      text,
    vegetarian   boolean not null default false,
    neighborhood text,
    description  text    not null
);

-- A logged-in session on a site: the cookie is the credential (the vault holds it).
create table world.site_sessions (
    cookie text primary key,
    host   text not null references world.sites,
    email  text not null references world.accounts
);

create table world.slots (
    host  text not null references world.sites,
    day   date not null,
    time  text not null,
    seats int  not null check (seats >= 0),
    primary key (host, day, time)
);

create table world.bookings (
    booking_id text primary key,
    host       text        not null references world.sites,
    email      text        not null,
    day        date        not null,
    time       text        not null,
    party      int         not null,
    name       text        not null,
    created_at timestamptz not null default now()
);

create table world.flights (
    flight_no   text primary key,
    origin      text           not null,
    destination text           not null,
    day         date           not null,
    departs     text           not null,
    arrives     text           not null,
    stops       int            not null,
    price_usd   numeric(10, 2) not null
);
