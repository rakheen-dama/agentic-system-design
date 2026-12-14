-- WP-D: replay evals and learning from responders.

-- A case's bait (the change a hasty investigator blames) for partial credit when a finding rules it out; who approved
-- a CANDIDATE case and when (only APPROVED cases join runs).
alter table eval_cases
    add column bait_change_id text,
    add column approved_by    text,
    add column approved_at    timestamptz,
    add column created_at     timestamptz not null default now();

-- One run compares several versions on the same cases and trials (eval_runs.version holds them, comma-separated).
alter table eval_runs
    add column split    text check (split in ('TUNING', 'HELD_OUT')),
    add column case_ids text,          -- comma-separated, or null: every APPROVED case of the split
    add column trials   int  not null default 1 check (trials between 1 and 10),
    add column stopped  text;          -- why trials were left unstarted (the run's cap), or null

alter table eval_trials
    add column version     text not null,
    add column model_calls int,
    add column named       text;       -- what the report named (kind service change), or null
alter table eval_trials drop constraint eval_trials_pkey;
alter table eval_trials add primary key (run_id, version, case_id, trial);

-- One note per confirmation: the notes job can run again (a restart, a second event) and write nothing new.
create unique index notes_one_per_confirmation on notes (investigation_id);
