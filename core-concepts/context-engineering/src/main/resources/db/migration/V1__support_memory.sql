-- What the support agent keeps between requests and between sessions. The model sees none of this directly:
-- the application decides which rows go back into a prompt, and in what form.

-- One support conversation. Its active context is: the stable system prompt, then the compaction summary
-- (if any), then every turn from context_start_seq on. The transcript before that stays below, never deleted.
create table support_session (
    id                text primary key,
    customer_id       text        not null,
    options           jsonb       not null,
    -- Tool definitions the model loaded with find_tools (definitions: ON_DEMAND).
    loaded_tools      jsonb       not null default '[]',
    context_start_seq int         not null default 0,
    summary_kind      text,       -- STATE_RECORD | HANDOFF | PROVIDER
    summary_text      text,
    summary_signature text,       -- a provider compaction block must go back exactly as it came
    created_at        timestamptz not null default now(),
    ended_at          timestamptz
);

-- The full transcript, in order: what was sent and what came back.
create table conversation_turn (
    session_id         text        not null references support_session (id),
    seq                int         not null,
    role               text        not null,   -- SYSTEM | USER | ASSISTANT | TOOL
    section            text        not null,   -- preload, customer, reply, tool-call, tool-result, case-update, ...
    content            text        not null,
    tool_calls         jsonb,
    tool_call_id       text,
    tool_name          text,
    -- Set when compaction masked this tool result: the placeholder points at the evidence row.
    masked_evidence_id text,
    created_at         timestamptz not null default now(),
    primary key (session_id, seq)
);

-- Structured facts the store's own systems recorded (a damage-report form), separate from anything the model said.
create table customer_report (
    id          bigserial primary key,
    session_id  text        not null,
    customer_id text        not null,
    order_id    text        not null,
    kind        text        not null,   -- DAMAGED_ON_ARRIVAL
    details     text        not null,
    created_at  timestamptz not null default now()
);

-- The returns portal's answer to every attempt: the only source for "a return was created".
create table return_attempt (
    id          bigserial primary key,
    session_id  text        not null,
    customer_id text        not null,
    order_id    text        not null,
    outcome     text        not null check (outcome in ('CREATED', 'FAILED')),
    rule        text        not null,
    detail      text        not null,
    created_at  timestamptz not null default now()
);

-- Whole tool outputs, kept outside the prompt. The prompt carries a short version and the id.
create table evidence (
    id          text primary key,
    session_id  text        not null,
    tool_name   text        not null,
    content     text        not null,
    tokens      int         not null,
    created_at  timestamptz not null default now()
);

-- Sparse memory: one note per finished case, written at the end of a session. Code writes the verified fields,
-- the model writes the goal and what is still open.
create table case_note (
    id                 bigserial primary key,
    customer_id        text        not null,
    order_id           text        not null,
    case_ref           text        not null,   -- the session the note came from; its transcript is the archive
    goal               text        not null,
    last_verified_step text        not null,
    unresolved         text        not null,
    written_by         text        not null,   -- e.g. "code + model"
    created_at         timestamptz not null default now()
);

create index case_note_customer on case_note (customer_id, created_at desc);
create index return_attempt_order on return_attempt (order_id, created_at);
