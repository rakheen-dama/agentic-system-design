-- Review fixes.

-- Findings and proposals are saved once per call, like evidence: a retried record_finding or conclude finds the row
-- its first attempt saved (key `<author>/<call id>`) and answers with that seq instead of adding another.
alter table findings add column call_key text;
create unique index findings_once_per_call on findings (investigation_id, call_key) where call_key is not null;
alter table proposals add column call_key text;
create unique index proposals_once_per_call on proposals (investigation_id, call_key) where call_key is not null;

-- The timeline check records every outcome on a proposal that names a change: SUPPORTED (the change went out before
-- the errors began), CONTRADICTED, or UNRESOLVED (it couldn't tell, and why). A proposal can then hold a TIMELINE and
-- a MODEL verdict of the same kind, so a verdict is one per check, and what cites it names the check. LIKELY needs the
-- MODEL's SUPPORTED here, and a timeline that passed in code (VerifierLoop.reported).
alter table reports drop constraint reports_investigation_id_proposal_seq_verdict_fkey,
                    drop constraint reports_check;
alter table verdict_evidence drop constraint verdict_evidence_investigation_id_proposal_seq_verdict_fkey,
                             drop constraint verdict_evidence_pkey;
alter table verdicts drop constraint verdicts_investigation_id_proposal_seq_verdict_key;

-- Before, two give_verdict calls in one turn left two MODEL rows; the first was the one used. Keep it.
with later as (
    select investigation_id, proposal_seq, verdict
    from (select *, row_number() over (partition by investigation_id, proposal_seq, checked_by order by created_at) n
          from verdicts) v
    where n > 1),
uncited as (
    delete from verdict_evidence e using later l
    where (e.investigation_id, e.proposal_seq, e.verdict) = (l.investigation_id, l.proposal_seq, l.verdict))
delete from verdicts v using later l
where (v.investigation_id, v.proposal_seq, v.verdict) = (l.investigation_id, l.proposal_seq, l.verdict);

alter table verdicts add unique (investigation_id, proposal_seq, checked_by),
                     add unique (investigation_id, proposal_seq, checked_by, verdict); -- the report's foreign key

alter table verdict_evidence add column checked_by text;
update verdict_evidence e set checked_by = v.checked_by from verdicts v
where (v.investigation_id, v.proposal_seq, v.verdict) = (e.investigation_id, e.proposal_seq, e.verdict);
alter table verdict_evidence alter column checked_by set not null,
                             drop column verdict,
                             add primary key (investigation_id, proposal_seq, checked_by, evidence_seq),
                             add foreign key (investigation_id, proposal_seq, checked_by)
                                 references verdicts (investigation_id, proposal_seq, checked_by);

alter table reports add column checked_by text;
update reports r set checked_by = v.checked_by from verdicts v
where (v.investigation_id, v.proposal_seq, v.verdict) = (r.investigation_id, r.proposal_seq, r.verdict);
alter table reports add foreign key (investigation_id, proposal_seq, checked_by, verdict)
                        references verdicts (investigation_id, proposal_seq, checked_by, verdict),
                    add check (label <> 'LIKELY' or (proposal_seq is not null and checked_by is not null
                                                     and verdict is not null and checked_by = 'MODEL'
                                                     and verdict = 'SUPPORTED'));
