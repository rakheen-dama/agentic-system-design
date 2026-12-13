-- The Resolution Service's additions to `actions` (WP-A).

alter table actions
    -- Set, and committed, before a submission leaves for commerce. On the legacy endpoint (no dedupe, no lookup by
    -- key) a SUBMITTING action with sent_at set and no operation id has an unknown outcome: it goes to REVIEW, never
    -- a second send.
    add column sent_at         timestamptz,
    -- The month (YYYY-MM) of refund_exposure this action reserved, or null. Cleared when the reservation is released
    -- (the action FAILED), in the same transaction, so it is released once.
    add column exposure_period text,
    -- Why the action is in its current status, when that isn't the check's decision (a commerce refusal, REVIEW, a
    -- rep's rejection). The decision's own reason stays in decision_detail.
    add column status_detail   text;
