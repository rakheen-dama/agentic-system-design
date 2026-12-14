-- Fixes from the PR's code reviews.

-- One reservation per model call (purpose, turn, step), so a call retried after its worker died reuses the
-- reservation its first attempt made instead of leaving it held for ever. budgets.reserved_usd is their sum.
create table budget_reservations (
    budget_key text           not null,
    call_key   text           not null,
    usd        numeric(12, 6) not null check (usd >= 0),
    created_at timestamptz    not null default now(),
    primary key (budget_key, call_key)
);

-- The judge's packet exactly as it was hashed: jsonb would reorder keys and drop whitespace, and the stored hash
-- could no longer be checked against it.
alter table judge_reviews alter column packet type text using packet::text;

-- REVIEW blocks the item too: the refund may have happened, so no second one opens until a person has looked.
drop index one_open_refund_per_item;
create unique index one_open_refund_per_item on actions (order_id, item_id)
    where status in ('AWAITING_CONFIRMATION', 'AWAITING_REP_APPROVAL', 'SUBMITTING', 'PENDING', 'REVIEW');
