-- Spend beyond a budget's limit (a call that cost more than its reserved worst case, or a send whose worker died before
-- it settled): kept, and counted when later calls ask to reserve, instead of being clamped away. budgets' own check
-- (reserved + spent <= limit) still holds; the overage sits beside it.
alter table budgets add column overage_usd numeric(12, 6) not null default 0 check (overage_usd >= 0);
