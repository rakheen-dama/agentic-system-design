-- From the PR review:
-- At most one created return per order, whatever the app does: the database refuses a second one.
create unique index return_attempt_one_created on return_attempt (order_id) where outcome = 'CREATED';

-- The portal's processing log, kept with its attempt (it was in memory, and lost on a restart).
alter table return_attempt add column log text;
