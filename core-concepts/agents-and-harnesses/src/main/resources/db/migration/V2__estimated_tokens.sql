-- The gateway's pre-call estimate next to the provider's real count, per model call. The context builder uses the
-- ratio to calibrate its compaction decision: the estimate errs high on purpose (about 1.5x on Java code).
alter table trace_events add column estimated_tokens int not null default 0;
