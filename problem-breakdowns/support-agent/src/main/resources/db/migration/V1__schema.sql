-- The support agent's schema: the support side (cases, events, actions), the policy store and its derived index,
-- and a fake commerce system in its own schema. Constraints here are guarantees, not documentation: each comment
-- names the one it carries.

create extension if not exists vector;

-- ── Cases and their event log ──────────────────────────────────────────────────────────────────────────────────

-- One support request. The case workflow (Temporal) is the only writer after creation; `owner` and `rep_id` are its
-- projection, so a restarted workflow (or continue-as-new) loads them back.
create table cases (
    case_id                 text primary key,
    customer_id             text        not null,
    -- A retried first POST (same client message id) finds the case it created instead of opening a second one.
    first_client_message_id text        not null,
    owner                   text        not null default 'AI' check (owner in ('AI', 'QUEUED', 'REP')),
    rep_id                  text,
    -- The last event sequence number handed out. Allocating the next one takes this row's lock, so two writers of
    -- one case commit in seq order: a reader that has seen seq n has seen every event before it.
    last_seq                bigint      not null default 0,
    status                  text        not null default 'OPEN' check (status in ('OPEN', 'RESOLVED', 'CLOSED')),
    created_at              timestamptz not null default now(),
    unique (customer_id, first_client_message_id),
    check ((owner = 'REP') = (rep_id is not null))
);
create index cases_by_customer on cases (customer_id, created_at desc);

-- Everything that happened on a case, append-only. The model's context is rebuilt from here every turn, the SSE
-- stream replays from here on reconnect, and a rep reads the same history.
create table case_events (
    case_id    text        not null references cases,
    seq        bigint      not null,
    type       text        not null,  -- see cases.EventType
    author     text        not null,  -- customer:<id> | agent | rep:<id> | system
    -- CUSTOMER events go to the customer's stream; INTERNAL ones (tool calls, results, compaction) only to reps.
    visibility text        not null check (visibility in ('CUSTOMER', 'INTERNAL')),
    -- A retried activity appends the same event once (turn/step/kind, or the client's message id).
    dedupe_key text        not null,
    payload    jsonb       not null,
    created_at timestamptz not null default now(),
    primary key (case_id, seq),
    unique (case_id, dedupe_key)
);

-- Customer-filed evidence for a claim (what the item is like, what arrived). The judge reads every row for the item,
-- not a selection: the agent can't author evidence or choose which the judge sees.
create table evidence (
    evidence_id text primary key,
    case_id     text        not null references cases,
    customer_id text        not null,
    order_id    text        not null,
    item_id     text        not null,
    text        text        not null check (length(text) between 1 and 1000),
    created_at  timestamptz not null default now()
);
create index evidence_by_item on evidence (customer_id, order_id, item_id);

-- ── Budgets ────────────────────────────────────────────────────────────────────────────────────────────────────

-- Money per budget key (a case id, or a suite run). The gateway reserves a call's worst case with a conditional
-- UPDATE before sending and settles the real cost after: the check constraint makes overspending unrepresentable.
create table budgets (
    budget_key   text primary key,
    limit_usd    numeric(12, 6) not null check (limit_usd >= 0),
    reserved_usd numeric(12, 6) not null default 0 check (reserved_usd >= 0),
    spent_usd    numeric(12, 6) not null default 0 check (spent_usd >= 0),
    check (reserved_usd + spent_usd <= limit_usd)
);

-- ── Actions (the Resolution Service's records) ─────────────────────────────────────────────────────────────────

-- A refund check, and the refund it may become. The amount comes from the order line, never from the model; the
-- check is bound to the customer, the case, the item and the policy version it was decided under.
create table actions (
    action_id       text primary key,
    case_id         text           not null references cases,
    customer_id     text           not null,
    kind            text           not null default 'REFUND' check (kind in ('REFUND')),
    order_id        text           not null,
    item_id         text           not null,
    reason          text           not null,
    decision        text           not null check (decision in
                        ('ELIGIBLE', 'INELIGIBLE', 'RETURN_REQUIRED', 'NEEDS_EVIDENCE', 'NEEDS_PERSON')),
    decision_detail text           not null,
    amount_usd      numeric(10, 2) check (amount_usd > 0),
    policy_id       text,
    policy_version  int,
    risk            text check (risk in ('LOW', 'HIGH')),
    risk_reasons    text,
    status          text           not null check (status in (
                        'CHECKED', 'INELIGIBLE', 'EXPIRED',
                        'AWAITING_CONFIRMATION', 'DECLINED',
                        'AWAITING_REP_APPROVAL', 'REJECTED',
                        'SUBMITTING', 'PENDING', 'SUCCEEDED', 'FAILED', 'REVIEW')),
    -- H(action, order, item, amount, policy version): what the customer's confirmation must match.
    binding_hash    text,
    -- Sent to commerce with the submission; commerce keeps it unique, so a retry finds the first refund.
    idempotency_key text unique,
    operation_id    text,
    judge_review_id text,
    expires_at      timestamptz    not null,
    created_at      timestamptz    not null default now(),
    updated_at      timestamptz    not null default now(),
    check (decision <> 'ELIGIBLE' or amount_usd is not null)
);
create index actions_by_case on actions (case_id, created_at);
create index actions_by_customer on actions (customer_id, created_at desc);
-- One refund in flight per item, across every case of every channel: two chats can't each refund the same item.
create unique index one_open_refund_per_item on actions (order_id, item_id)
    where status in ('AWAITING_CONFIRMATION', 'AWAITING_REP_APPROVAL', 'SUBMITTING', 'PENDING');

-- Every status change of an action, with who made it (customer, agent, rep, system): the audit trail.
create table action_transitions (
    action_id   text        not null references actions,
    at          timestamptz not null default now(),
    from_status text,
    to_status   text        not null,
    actor       text        not null,
    note        text
);
create index action_transitions_by_action on action_transitions (action_id, at);

-- Account-level exposure: refunds a customer may receive without a rep, per calendar month. Reserved with a
-- conditional UPDATE when a refund is confirmed, so concurrent cases (or a new chat) can't each spend the limit.
create table refund_exposure (
    customer_id text           not null,
    period      text           not null, -- YYYY-MM
    used_usd    numeric(10, 2) not null default 0 check (used_usd >= 0),
    limit_usd   numeric(10, 2) not null check (limit_usd >= 0),
    primary key (customer_id, period),
    check (used_usd <= limit_usd)
);

-- The policy judge's decisions, with the exact packet it saw (and its hash), so a decision can be audited and replayed.
create table judge_reviews (
    review_id   text primary key,
    action_id   text        not null,
    packet      jsonb       not null,
    packet_hash text        not null,
    verdict     text        not null check (verdict in ('MEETS', 'NOT_MEETS', 'NEEDS_EVIDENCE', 'UNDECIDED')),
    cited       jsonb       not null default '[]',
    reasoning   text        not null,
    model       text        not null,
    created_at  timestamptz not null default now()
);

-- ── The support platform (fake): the human queue ───────────────────────────────────────────────────────────────

create table support_tickets (
    ticket_id   text primary key,
    case_id     text        not null references cases,
    reason      text        not null,
    summary     text        not null,
    status      text        not null check (status in ('QUEUED', 'ASSIGNED', 'RELEASED')),
    rep_id      text,
    queued_at   timestamptz not null default now(),
    assigned_at timestamptz,
    released_at timestamptz
);
-- At most one open ticket per case: a second handoff finds the first.
create unique index one_open_ticket_per_case on support_tickets (case_id) where status in ('QUEUED', 'ASSIGNED');

-- ── Trace ──────────────────────────────────────────────────────────────────────────────────────────────────────

-- One row per model call: tokens, cost, time to first token, latency. Counts and labels only, never prompt text.
create table model_calls (
    id               bigserial primary key,
    budget_key       text           not null,
    case_id          text,
    turn             int,
    step             int,
    purpose          text           not null, -- agent | router | judge | compaction
    route            text,
    provider         text           not null,
    model            text           not null,
    status           text           not null, -- ok | failed
    input_tokens     int            not null default 0,
    cached_tokens    int            not null default 0,
    output_tokens    int            not null default 0,
    reasoning_tokens int            not null default 0,
    cost_usd         numeric(12, 6) not null default 0,
    ttft_ms          bigint,
    latency_ms       bigint         not null,
    created_at       timestamptz    not null default now()
);
create index model_calls_by_case on model_calls (case_id, id);

create table tool_calls (
    id         bigserial primary key,
    case_id    text        not null,
    turn       int         not null,
    step       int         not null,
    tool       text        not null,
    status     text        not null, -- OK | ERROR | REFUSED
    latency_ms bigint      not null,
    created_at timestamptz not null default now()
);
create index tool_calls_by_case on tool_calls (case_id, id);

-- ── Policy store (source of truth) and its derived index ───────────────────────────────────────────────────────

-- Human-authored, append-only: a change is a new version. Applicability says which purchases a version governs:
-- product categories, regions, purchases made in [effective_from, effective_to), and a promotion code if any.
-- `rule` is the structured part the Resolution Service decides with (null for prose-only policies).
create table policies (
    policy_id      text        not null,
    version        int         not null check (version > 0),
    title          text        not null,
    body           text        not null,
    categories     text[]      not null,
    regions        text[]      not null,
    promo_code     text,
    effective_from date        not null,
    effective_to   date,
    rule           jsonb,
    author         text        not null,
    published_at   timestamptz not null default now(),
    primary key (policy_id, version),
    check (effective_to is null or effective_to > effective_from)
);

-- Derived on publish from `policies`, never edited by hand: editing the index must not become a way to make policy.
create table policy_passages (
    passage_id     text primary key,
    policy_id      text         not null,
    version        int          not null,
    ordinal        int          not null,
    heading        text         not null,
    text           text         not null,
    tsv            tsvector     generated always as
                       (to_tsvector('english', heading || ' ' || text)) stored,
    embedding      vector(384)  not null,
    foreign key (policy_id, version) references policies,
    unique (policy_id, version, ordinal)
);
create index policy_passages_tsv on policy_passages using gin (tsv);
create index policy_passages_embedding on policy_passages using hnsw (embedding vector_cosine_ops);

-- ── The retailer's commerce system (fake, its own schema) ──────────────────────────────────────────────────────

create schema commerce;

create table commerce.customers (
    customer_id text primary key,
    name        text not null,
    region      text not null
);

create table commerce.orders (
    order_id     text primary key,
    customer_id  text        not null references commerce.customers,
    region       text        not null,
    placed_at    timestamptz not null,
    delivered_at timestamptz,
    promo_code   text
);
create index orders_by_customer on commerce.orders (customer_id, placed_at desc);

create table commerce.order_lines (
    order_id            text           not null references commerce.orders,
    item_id             text           not null,
    sku                 text           not null,
    name                text           not null,
    category            text           not null,
    listing_description text           not null,
    list_price_usd      numeric(10, 2) not null,
    paid_usd            numeric(10, 2) not null check (paid_usd >= 0),
    -- Commerce's own invariant: no line is ever refunded more than was paid for it, whoever asks, however often.
    refunded_usd        numeric(10, 2) not null default 0 check (refunded_usd >= 0),
    primary key (order_id, item_id),
    unique (item_id),
    check (refunded_usd <= paid_usd)
);

-- A refund operation. The idempotency key is unique (when the caller sends one), so a retried submission returns
-- the first operation instead of refunding again.
create table commerce.refunds (
    operation_id    text primary key,
    idempotency_key text unique,
    order_id        text           not null,
    item_id         text           not null,
    amount_usd      numeric(10, 2) not null check (amount_usd > 0),
    status          text           not null check (status in ('PENDING', 'SUCCEEDED', 'FAILED')),
    settles_at      timestamptz    not null,
    created_at      timestamptz    not null default now(),
    foreign key (order_id, item_id) references commerce.order_lines
);

create table commerce.carrier_events (
    order_id text        not null references commerce.orders,
    at       timestamptz not null,
    code     text        not null,
    note     text        not null
);
