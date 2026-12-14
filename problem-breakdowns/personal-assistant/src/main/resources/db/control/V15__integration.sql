-- Fixes from integration and review.

-- One action per tool call: a tool activity retried after a crash proposes again with the same call id, and finds the
-- first proposal (one card, one key) instead of making a second.
create unique index actions_one_per_call on actions (user_id, task_id, call_id) where call_id is not null;
