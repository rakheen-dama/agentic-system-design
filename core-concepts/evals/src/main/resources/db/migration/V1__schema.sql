-- The evals module's one database. Four parts:
--   the shop (the system under test's live world),
--   the eval set (reviewed, immutable cases with an append-only split history),
--   offline runs (trials, grades, judge votes, human labels, calibrations, comparison reports),
--   production (experiments, assignments, conversations, shadow runs, feedback, online checks, review queue).

-- ── The shop ─────────────────────────────────────────────────────────

create extension if not exists btree_gist; -- for the exclusion constraint on policy_docs

-- Append-only: a policy change is a new version with a later effective_from, never an edit, so the policy in force
-- on any past date can be found again (an eval case pins its date). The trigger below enforces it. A document's
-- versions never overlap (the exclusion constraint), so exactly one is in force on a date: publishing a new version
-- closes the open one at the new one's effective_from and inserts the new one, in one transaction.
create table policy_docs (
    doc_id         text not null,
    version        int  not null,
    effective_from date not null,
    effective_to   date,
    title          text not null,
    body           text not null,
    terms          jsonb not null default '{}',
    primary key (doc_id, version),
    check (effective_to is null or effective_to > effective_from),
    exclude using gist (doc_id with =, daterange(effective_from, effective_to, '[)') with &&)
);

-- Refuses DELETE, and every UPDATE but one: closing an open version (effective_to from null to a date, every other
-- column unchanged) when a newer version supersedes it. Even that can change what was in force on a date, so the
-- eval runner re-checks each case's fixture hash before running it.
create function policy_docs_append_only() returns trigger language plpgsql as $$
begin
    if tg_op = 'UPDATE' and old.effective_to is null and new.effective_to is not null
            and (new.doc_id, new.version, new.effective_from, new.title, new.body, new.terms)
                is not distinct from (old.doc_id, old.version, old.effective_from, old.title, old.body, old.terms) then
        return new;
    end if;
    raise exception 'policy_docs is append-only: publish a new version (only closing an open effective_to is allowed)';
end $$;

create trigger policy_docs_append_only before update or delete on policy_docs
    for each row execute function policy_docs_append_only();

create table customers (
    customer_id text primary key,
    name        text not null
);

create table orders (
    order_id           text primary key,
    customer_id        text not null references customers,
    item               text not null,
    category           text not null check (category in ('HEADPHONES', 'EARBUDS', 'AMP', 'CABLE')),
    price_cents        bigint not null check (price_cents > 0),
    shipping_cents     bigint not null default 0,
    delivered_on       date,
    final_sale         boolean not null default false,
    opened             boolean not null default false,
    defective_reported boolean not null default false,
    status             text not null check (status in ('IN_TRANSIT', 'DELIVERED', 'REFUNDED')),
    -- The live payment stub declines refunds to this order's card (it was closed): production failures happen.
    card_closed        boolean not null default false
);

-- The live ledger: refunds the payment provider was really asked for. Each names its conversation (a foreign key,
-- added after the conversations table below), which is written before the agent runs.
create table refunds (
    id              bigserial primary key,
    conversation_id text not null,
    order_id        text not null references orders,
    amount_cents    bigint not null check (amount_cents > 0),
    status          text not null check (status in ('SUCCEEDED', 'DECLINED')),
    created_at      timestamptz not null default now()
);

-- A shadow run's "would have refunded": a different table from refunds, written by a different Payments
-- implementation. Nothing that writes here can reach the provider. status is the simulated answer: DECLINED where
-- the live provider would decline (the order's card is closed), SIMULATED otherwise.
create table shadow_refunds (
    id              bigserial primary key,
    conversation_id text not null,
    version_id      text not null,
    order_id        text not null,
    amount_cents    bigint not null,
    status          text not null check (status in ('SIMULATED', 'DECLINED')),
    created_at      timestamptz not null default now()
);

-- ── The eval set ─────────────────────────────────────────────────────

-- Drafts (written by a person or a model) wait here. Only a review admits one into cases.
create table case_drafts (
    draft_id    text primary key,
    body        jsonb not null,
    drafted_by  text not null,
    status      text not null default 'PENDING' check (status in ('PENDING', 'ADMITTED', 'REJECTED')),
    review_note text,
    created_at  timestamptz not null default now()
);

-- Admitted cases. A row can't exist without a reviewer, an expected outcome and a fixture (objects, not nulls), and
-- is never changed: an edit is a new version (the trigger below refuses UPDATE and DELETE).
create table cases (
    case_id      text not null,
    version      int  not null check (version > 0),
    category     text not null check (category in ('COMMON', 'TRICKY', 'CLARIFY', 'REFUSE', 'FAILURE_INJECTED')),
    body         jsonb not null check (jsonb_typeof(body -> 'expected') = 'object'
                                       and jsonb_typeof(body -> 'fixture') = 'object'),
    fixture_hash text not null,
    source       text not null,
    drafted_by   text not null,
    reviewed_by  text not null check (length(reviewed_by) > 0),
    reviewed_at  timestamptz not null,
    note         text,
    primary key (case_id, version)
);

create function refuse_change() returns trigger language plpgsql as $$
begin
    raise exception '% rows are immutable: write a new version instead', tg_table_name;
end $$;

create trigger cases_immutable before update or delete on cases
    for each row execute function refuse_change();

-- Which split a case is in, as an append-only history: the latest row wins. Reading a held-out case's details
-- appends a TUNING row in the same transaction.
create table case_splits (
    id      bigserial primary key,
    case_id text not null,
    split   text not null check (split in ('TUNING', 'HELD_OUT')),
    reason  text not null,
    at      timestamptz not null default now()
);
create index case_splits_latest on case_splits (case_id, id desc);

-- Refuses UPDATE and DELETE, and a HELD_OUT row for a case that has ever been TUNING: once a case's details could
-- have guided a change, it is never unseen again. The transaction lock on the case makes the check and the insert
-- one step for concurrent writers.
create function case_splits_history() returns trigger language plpgsql as $$
begin
    if tg_op <> 'INSERT' then
        raise exception 'case_splits is append-only: add a row instead';
    end if;
    perform pg_advisory_xact_lock(hashtext('case_splits:' || new.case_id));
    if new.split = 'HELD_OUT' and exists (select 1 from case_splits where case_id = new.case_id and split = 'TUNING') then
        raise exception 'case % has been TUNING: it can''t be held out again', new.case_id;
    end if;
    return new;
end $$;

create trigger case_splits_history before insert or update or delete on case_splits
    for each row execute function case_splits_history();

-- A case leaves the active set by retirement, never by deletion (old runs still name it).
create table case_retirements (
    case_id    text primary key,
    reason     text not null,
    retired_at timestamptz not null default now()
);

-- ── Offline runs ─────────────────────────────────────────────────────

create table eval_runs (
    run_id            text primary key,
    name              text not null,
    eval_set_version  text not null,
    cases             jsonb not null,   -- [{caseId, version, fixtureHash, split}] frozen at creation
    versions          jsonb not null,   -- [SystemVersion] frozen at creation
    trials            int  not null check (trials > 0),
    judge             jsonb,            -- JudgeVersion, or null for code checks only
    status            text not null check (status in ('RUNNING', 'GRADING', 'COMPLETE', 'INCOMPLETE')),
    budget_usd        numeric(12, 6) not null,
    spent_usd         numeric(12, 6) not null default 0,
    incomplete_reason text,
    paused_reason     text,             -- why a RUNNING/GRADING run stopped for now (a model outage); null once resumed
    created_at        timestamptz not null default now(),
    finished_at       timestamptz
);

-- One row per (run, version, case, trial): the primary key is what makes "every trial recorded once" hold across
-- crashes. A row is written only when the trial has finished; a crash mid-trial leaves no row, so it runs again.
create table trials (
    run_id        text not null references eval_runs,
    version_id    text not null,
    case_id       text not null,
    trial         int  not null,
    case_version  int  not null,
    fixture_hash  text not null,
    outcome       text not null,
    reply         text not null,
    trace         jsonb not null,
    ledger        jsonb not null,
    model_calls   int not null,
    input_tokens  bigint not null,
    output_tokens bigint not null,
    cost_usd      numeric(12, 6) not null,
    latency_ms    bigint not null,
    created_at    timestamptz not null default now(),
    primary key (run_id, version_id, case_id, trial)
);

-- One judge vote: keyed so a resumed grading phase never votes twice.
create table judge_votes (
    run_id        text not null,
    version_id    text not null,
    case_id       text not null,
    trial         int  not null,
    judge_version text not null,
    vote          int  not null,
    verdicts      jsonb not null,   -- {check: {verdict, explanation}}
    cost_usd      numeric(12, 6) not null default 0,
    primary key (run_id, version_id, case_id, trial, judge_version, vote),
    foreign key (run_id, version_id, case_id, trial) references trials
);

create table grades (
    run_id         text not null,
    version_id     text not null,
    case_id        text not null,
    trial          int  not null,
    check_name     text not null,
    grader_version text not null,
    verdict        text not null check (verdict in ('PASS', 'FAIL', 'NA', 'UNGRADED')),
    hard           boolean not null,
    explanation    text not null,
    votes          jsonb not null default '[]',
    primary key (run_id, version_id, case_id, trial, check_name, grader_version),
    foreign key (run_id, version_id, case_id, trial) references trials
);

-- Human-reviewed examples for the judge: an agent reply, the evidence, and per-check human verdicts. CALIBRATION
-- items may guide rubric changes; VALIDATION items only measure the judge after a change.
create table calibration_items (
    item_id text primary key,
    split   text not null check (split in ('CALIBRATION', 'VALIDATION')),
    body    jsonb not null
);

-- Several reviewers may label an item; only checks where every reviewer agrees become the reference.
create table human_labels (
    item_id    text not null references calibration_items,
    check_name text not null,
    reviewer   text not null,
    verdict    text not null check (verdict in ('PASS', 'FAIL', 'NA')),
    note       text,
    primary key (item_id, check_name, reviewer)
);

create table calibration_votes (
    judge_version text not null,
    item_id       text not null references calibration_items,
    vote          int  not null,
    verdicts      jsonb not null,
    primary key (judge_version, item_id, vote)
);

-- A judge's measured agreement with the human reference, per check and split. The gate trusts a judge check only
-- through a VALIDATION row for its exact judge_version.
create table calibrations (
    judge_version   text not null,
    check_name      text not null,
    split           text not null check (split in ('CALIBRATION', 'VALIDATION')),
    n               int  not null,       -- items with an agreed human label that the judge graded
    human_fails     int  not null,       -- of those, the ones people failed: the false-pass rate's denominator
    agreement       numeric(6, 4) not null,
    false_pass_rate numeric(6, 4),   -- judge PASS where the humans said FAIL, over the humans' FAILs
    false_fail_rate numeric(6, 4),
    disagreements   jsonb not null default '[]',
    measured_at     timestamptz not null default now(),
    primary key (judge_version, check_name, split)
);

create table comparison_reports (
    report_id   text primary key,
    run_id      text not null references eval_runs,
    baseline    text not null,
    candidate   text not null,
    decision    text not null,
    body        jsonb not null,
    created_at  timestamptz not null default now()
);

-- ── Production ───────────────────────────────────────────────────────

create table experiments (
    experiment_id text primary key,
    baseline      jsonb not null,      -- SystemVersion
    candidate     jsonb not null,      -- SystemVersion
    candidate_pct int  not null check (candidate_pct between 0 and 100),
    shadow        jsonb,               -- SystemVersion run on a copy of every request, or null
    active        boolean not null default true,
    started_at    timestamptz not null default now()
);
create unique index one_active_experiment on experiments (active) where active;

-- First contact decides a customer's arm; the primary key keeps it for the experiment's life, even if the
-- percentage changes later.
create table assignments (
    experiment_id text not null references experiments,
    customer_id   text not null,
    arm           text not null check (arm in ('BASELINE', 'CANDIDATE')),
    version_id    text not null,
    assigned_at   timestamptz not null default now(),
    primary key (experiment_id, customer_id)
);

-- Written IN_PROGRESS before the agent runs (so every live refund has its conversation), completed to DONE with the
-- reply, the trace and the online checks in one transaction. Metrics, sampling and promotion read DONE rows only;
-- a row left IN_PROGRESS is a conversation whose agent failed, with its refunds still traceable to it.
create table conversations (
    conversation_id text primary key,
    status          text not null check (status in ('IN_PROGRESS', 'DONE')),
    customer_id     text not null references customers,
    experiment_id   text references experiments,
    arm             text,
    version_id      text not null,
    version         jsonb not null,
    message         text not null,
    world_snapshot  jsonb not null,    -- the customer's orders and the shop's date when the agent started
    as_of           date not null,
    reply           text,
    outcome         text,
    order_id        text,              -- the order the conversation was about (first one the agent touched)
    trace           jsonb,
    latency_ms      bigint,
    cost_usd        numeric(12, 6),
    resolved        boolean,           -- the agent replied (didn't stop on a limit)
    created_at      timestamptz not null default now(),
    check (status = 'IN_PROGRESS' or (reply is not null and outcome is not null and trace is not null
                                      and latency_ms is not null and cost_usd is not null and resolved is not null))
);
create index conversations_customer on conversations (customer_id, created_at);

-- No path can commit a live refund whose conversation doesn't exist.
alter table refunds add foreign key (conversation_id) references conversations;

create table shadow_runs (
    conversation_id text not null references conversations,
    version_id      text not null,
    reply           text not null,     -- never sent to anyone
    outcome         text not null,
    trace           jsonb not null,
    would_refund    jsonb not null,    -- the SIMULATED ledger
    diverged        boolean not null,
    divergence      text,
    created_at      timestamptz not null default now(),
    primary key (conversation_id, version_id)
);

create table feedback (
    id              bigserial primary key,
    conversation_id text not null references conversations,
    rating          text not null check (rating in ('UP', 'DOWN')),
    comment         text,
    created_at      timestamptz not null default now()
);

create table online_checks (
    conversation_id text not null references conversations,
    check_name      text not null,
    grader_version  text not null,
    verdict         text not null,
    explanation     text not null,
    primary key (conversation_id, check_name, grader_version)
);

-- One review item per conversation at most; a confirmed failure links to the case it became.
create table review_items (
    id              bigserial primary key,
    conversation_id text not null unique references conversations,
    reason          text not null,     -- REPORTED, FLAGGED:<check>, SHADOW_DIVERGED, RANDOM
    status          text not null default 'OPEN' check (status in ('OPEN', 'CONFIRMED_FAILURE', 'OK')),
    reviewer        text,
    note            text,
    case_id         text,
    created_at      timestamptz not null default now(),
    reviewed_at     timestamptz,
    check (status = 'OPEN' or reviewer is not null),
    check (status <> 'CONFIRMED_FAILURE' or case_id is not null)
);
