-- WP-E integration.

-- Evidence is saved once per call that produced it: a retried activity (a tool, the head start, the experiment, the
-- timeline check) finds the row its first attempt saved instead of adding another. The key is the harness's, e.g.
-- `lead/toolu_01...` (author / the model's call id) or `harness/head-start/get_dependencies`.
alter table evidence add column call_key text;
create unique index evidence_once_per_call on evidence (investigation_id, call_key) where call_key is not null;

-- The metric the alert fired on (e.g. http_p99_latency_ms): the timeline check measures the symptom's onset in it.
-- Null for an alert that doesn't name one; the check then reads the service's error ratio.
alter table alerts add column metric text;
