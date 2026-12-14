-- Regression scenarios drafted from a rep's correction of a real case. A draft joins the suite only once a support
-- expert approves it (the customer's complaint alone doesn't make the agent wrong).
create table scenario_drafts (
    draft_id    text primary key,
    case_id     text        not null references cases,
    scenario    jsonb       not null,
    note        text        not null,
    created_by  text        not null,
    status      text        not null default 'DRAFT' check (status in ('DRAFT', 'APPROVED', 'REJECTED')),
    decided_by  text,
    created_at  timestamptz not null default now(),
    decided_at  timestamptz
);
