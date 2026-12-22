-- The box office: its orders, and what the desk proposed, decided and did. The keys are guarantees; each comment says
-- which one.

create table orders (
    id             text    primary key,
    customer       text    not null,
    seats          integer not null,
    performance_id text    not null,
    paid_pence     bigint  not null,
    refunded_pence bigint  not null default 0,
    row_version    integer not null default 1,   -- up with every change: facts hold only for one version of the row
    -- The order's own refusal: the executor ends with a no when this is violated, instead of trying again for ever
    constraint refund_within_paid check (refunded_pence between 0 and paid_pence)
);

insert into orders (id, customer, seats, performance_id, paid_pence)
values ('BW-3107', 'Imogen Hale', 6, 'GO-16A', 19200);

create table runs (
    id         text        primary key,          -- also the id of the Temporal workflow
    order_id   text        not null references orders,
    message    text        not null,
    mode       text        not null check (mode in ('ACT_ALL', 'ASK_ALL', 'BY_RISK')),
    status     text        not null default 'RUNNING' check (status in ('RUNNING', 'DONE', 'STOPPED')),
    reply      text,                             -- the agent's draft; for a stopped run, why it stopped
    calls      integer     not null default 0,
    cost_usd   numeric(12, 8) not null default 0,
    created_at timestamptz not null default now()
);

create table run_events (
    run_id    text        not null references runs,
    event_key text        not null,
    kind      text        not null,
    data      jsonb       not null,
    at        timestamptz not null,
    primary key (run_id, event_key)
);

-- Insert-only: a version number always means the same content. That is why a yes to a number is enough.
create table proposal_versions (
    proposal_id text        not null,
    version     integer     not null,
    run_id      text        not null references runs,
    action      text        not null,
    params      jsonb       not null,
    facts       jsonb       not null,
    level       text        not null,
    rule        text        not null,
    made_by     text        not null,
    reason      text,
    why         text        not null,
    expires_at  timestamptz,                     -- only for a version that waits on a card
    created_at  timestamptz not null default now(),
    primary key (proposal_id, version)
);

create table decisions (
    proposal_id text        not null,
    version     integer     not null,
    outcome     text        not null check (outcome in ('RUN', 'STOP', 'REPLACED')),
    decided_by  text        not null,
    reason      text,
    at          timestamptz not null default now(),
    primary key (proposal_id, version),          -- one decision per version
    unique (proposal_id, version, outcome),      -- what executions point at
    foreign key (proposal_id, version) references proposal_versions
);

create table executions (
    proposal_id text        primary key,         -- at most once, however often the step is retried
    version     integer     not null,
    outcome     text        not null default 'RUN' check (outcome = 'RUN'),
    result      text        not null,
    at          timestamptz not null default now(),
    -- Nothing runs without a decision to run exactly this version.
    foreign key (proposal_id, version, outcome) references decisions (proposal_id, version, outcome)
);
