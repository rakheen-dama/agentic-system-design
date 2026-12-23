-- The review bot's records. The constraints here carry guarantees; the comments say which.

create sequence review_seq;

-- One requested review, tied to the exact commits it is about.
create table reviews (
    id          text primary key,             -- rev-<n>; also its Temporal workflow id
    repo        text        not null,
    pr_number   int         not null,
    requester   text        not null,
    base_sha    text        not null,
    head_sha    text        not null,
    mode        text        not null default 'LIVE' check (mode in ('LIVE', 'SHADOW', 'EVAL')),
    version     text        not null,         -- profile + flags, frozen at intake
    status      text        not null default 'QUEUED' check (status in ('QUEUED', 'RUNNING', 'DONE')),
    outcome     text check (outcome in ('FINDINGS', 'NO_BUGS', 'INCOMPLETE', 'SUPERSEDED')),
    cut_short   text,                         -- why a loop stopped early, for the trace
    created_at  timestamptz not null default now(),
    finished_at timestamptz,
    check ((status = 'DONE') = (outcome is not null)),   -- a finished review always says how it ended
    unique (id, mode)
);

-- One review per delivery: a redelivered webhook keeps its X-GitHub-Delivery id and finds this row.
create table deliveries (
    delivery_id text primary key,
    review_id   text        not null references reviews,
    received_at timestamptz not null default now()
);

-- Two pots per review. A call is sent only after its worst case is reserved here by a conditional UPDATE.
create table budgets (
    review_id       text           not null references reviews,
    pot             text           not null check (pot in ('REVIEW', 'VERIFICATION')),
    cap_usd         numeric(12, 6) not null check (cap_usd >= 0),
    reserved_usd    numeric(12, 6) not null default 0 check (reserved_usd >= 0),
    spent_usd       numeric(12, 6) not null default 0 check (spent_usd >= 0),
    model_calls     int            not null default 0,
    max_model_calls int            not null,
    status          text           not null default 'OPEN' check (status in ('OPEN', 'CLOSED')),
    primary key (review_id, pot),
    check (model_calls <= max_model_calls)
);

-- One row per attempt. A retried activity finds its call key still RESERVED and charges it as ABANDONED.
create table model_calls (
    id               bigserial primary key,
    review_id        text           not null,
    pot              text           not null,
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
    created_at       timestamptz    not null default now(),
    foreign key (review_id, pot) references budgets
);
create index model_calls_by_key on model_calls (review_id, call_key);

-- Each author's conversation (reviewer, verifier/<finding>), one row per message.
create table turns (
    review_id  text        not null references reviews,
    author     text        not null,
    seq        int         not null,
    kind       text        not null check (kind in ('SYSTEM', 'USER', 'ASSISTANT', 'TOOL')),
    body       jsonb       not null,
    created_at timestamptz not null default now(),
    primary key (review_id, author, seq)
);

-- The code the harness showed an author. A finding or a verdict may cite only lines inside one of these.
create table shown_code (
    review_id  text not null references reviews,
    author     text not null,
    side       text not null check (side in ('BASE', 'HEAD')),
    path       text not null,
    start_line int  not null check (start_line > 0),
    end_line   int  not null,
    check (end_line >= start_line),
    primary key (review_id, author, side, path, start_line, end_line)
);

create table findings (
    review_id   text not null references reviews,
    seq         int  not null,
    path        text not null,
    line        int  not null check (line > 0),          -- a changed line of the head revision
    severity    text not null check (severity in ('LOW', 'MEDIUM', 'HIGH')),
    explanation text not null,
    evidence    jsonb not null,
    primary key (review_id, seq)
);

-- One verdict per finding.
create table verdicts (
    review_id   text not null,
    finding_seq int  not null,
    verdict     text not null check (verdict in ('SUPPORTED', 'DISPROVED', 'UNRESOLVED')),
    reason      text not null,
    evidence    jsonb not null default '[]',
    primary key (review_id, finding_seq),
    unique (review_id, finding_seq, verdict),            -- what a posted finding points at
    foreign key (review_id, finding_seq) references findings
);

-- A check the verifier wrote, run on both revisions. Whether it reproduced the bug is worked out here, from the two
-- results: nobody can claim it.
create table experiments (
    review_id   text not null,
    finding_seq int  not null,
    step        int  not null,
    code        text not null,
    base_result text not null,
    head_result text not null,
    base_output text not null,
    head_output text not null,
    reproduced  boolean generated always as (base_result = 'PASSED' and head_result = 'FAILED') stored,
    primary key (review_id, finding_seq, step),
    foreign key (review_id, finding_seq) references findings
);

-- What was posted, once per review, and only for a LIVE one: a shadow or eval run has no row it could insert.
create table publications (
    review_id        text primary key,
    mode             text        not null default 'LIVE' check (mode = 'LIVE'),
    github_review_id bigint      not null,
    posted_at        timestamptz not null default now(),
    foreign key (review_id, mode) references reviews (id, mode)
);

-- A finding can be posted only with a SUPPORTED verdict: the check and the foreign key leave no other way.
create table posted_findings (
    review_id   text not null references publications,
    finding_seq int  not null,
    verdict     text not null default 'SUPPORTED' check (verdict = 'SUPPORTED'),
    primary key (review_id, finding_seq),
    foreign key (review_id, finding_seq, verdict) references verdicts (review_id, finding_seq, verdict)
);

-- ── The code graph ─────────────────────────────────────────────────────────────────────────────────────────────

-- A layer is either a base revision's whole graph, shared by every pull request on it, or one pull request's overlay.
-- Layers are only ever inserted: two pull requests that change the same method write two layers.
create table graph_layers (
    layer      text primary key,          -- base:<repo>@<sha> or pr:<repo>@<base>..<head>
    created_at timestamptz not null default now()
);

create table graph_files (
    layer       text   not null references graph_layers,
    path        text   not null,
    depends_on  text[] not null,
    identifiers text[] not null,
    primary key (layer, path)
);

-- The base paths an overlay replaces, deleted files included.
create table graph_replaced (
    layer text not null references graph_layers,
    path  text not null,
    primary key (layer, path)
);

create table graph_declarations (
    layer     text   not null references graph_layers,
    path      text   not null,
    symbol    text   not null,
    name      text   not null,
    kind      text   not null,
    line      int    not null,
    overrides text[] not null
);
create index graph_declarations_by_symbol on graph_declarations (layer, symbol);
create index graph_declarations_by_place on graph_declarations (layer, path, line);

create table graph_references (
    layer  text not null references graph_layers,
    path   text not null,
    symbol text not null,
    name   text not null,
    line   int  not null
);
create index graph_references_by_symbol on graph_references (layer, symbol);
create index graph_references_by_place on graph_references (layer, path, line);

-- ── The fake GitHub ────────────────────────────────────────────────────────────────────────────────────────────

create schema github;
create table github.collaborators (
    repo text not null, login text not null,
    permission text not null check (permission in ('admin', 'write', 'read', 'none')),
    primary key (repo, login)
);
create table github.pulls (
    repo text not null, number int not null, title text not null, author text not null,
    base_sha text not null, head_sha text not null,
    primary key (repo, number)
);
create table github.pull_reviews (
    id bigserial primary key,
    repo text not null, number int not null, author text not null, commit_id text not null, body text not null,
    submitted_at timestamptz not null default now(),
    foreign key (repo, number) references github.pulls
);
create table github.review_comments (
    id bigserial primary key, pull_review_id bigint not null references github.pull_reviews,
    path text not null, line int not null, body text not null
);

-- ── Benchmark, feedback, audits ────────────────────────────────────────────────────────────────────────────────

create table eval_runs (
    id         text primary key,
    split      text           not null check (split in ('TUNING', 'HELD_OUT')),
    versions   text[]         not null,
    trials     int            not null check (trials between 1 and 10),
    cap_usd    numeric(12, 6) not null,
    stopped    text,                                     -- why trials were left out, or null
    status     text           not null default 'RUNNING' check (status in ('RUNNING', 'DONE')),
    created_at timestamptz    not null default now()
);

create table eval_trials (
    run_id    text not null references eval_runs,
    version   text not null,
    case_id   text not null,
    trial     int  not null,
    review_id text not null unique references reviews,
    primary key (run_id, version, case_id, trial)
);

-- A person's word on a finding the answers didn't foresee.
create table judgments (
    review_id   text        not null,
    finding_seq int         not null,
    real_bug    boolean     not null,
    judged_by   text        not null,
    note        text        not null,
    judged_at   timestamptz not null default now(),
    primary key (review_id, finding_seq),
    foreign key (review_id, finding_seq) references findings
);

-- What developers say about posted comments: only a posted finding can get any.
create table feedback (
    review_id   text        not null,
    finding_seq int         not null,
    login       text        not null,
    says        text        not null check (says in ('USEFUL', 'WRONG', 'WONT_FIX')),
    note        text        not null,
    created_at  timestamptz not null default now(),
    primary key (review_id, finding_seq, login),
    foreign key (review_id, finding_seq) references posted_findings
);

-- A whole review read by an engineer, silent ones included: the only way to learn what the bot missed.
create table audits (
    review_id text        primary key references publications,
    audited_by text       not null,
    missed    boolean     not null,
    audited_at timestamptz not null default now()
);

-- A lesson from production. It joins the benchmark only when someone else has confirmed it.
create table candidate_cases (
    id          bigserial primary key,
    review_id   text        not null references reviews,
    kind        text        not null check (kind in ('FALSE_ALARM', 'MISSED_BUG')),
    path        text        not null,
    shows_in    text[]      not null,
    note        text        not null,
    reported_by text        not null,
    status      text        not null default 'CANDIDATE' check (status in ('CANDIDATE', 'APPROVED', 'REJECTED')),
    decided_by  text,
    created_at  timestamptz not null default now(),
    check ((status = 'CANDIDATE') = (decided_by is null)),
    check (decided_by <> reported_by),
    unique (review_id, kind, path, note)
);
