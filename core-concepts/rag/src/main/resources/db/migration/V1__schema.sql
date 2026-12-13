-- The rag module's schema. Two pipelines share one database:
--   offline: source_documents (the wiki) -> builds, parents, chunks (the index) -> documents (what is live)
--   online:  directory (who may read what, now) + documents + chunks -> one snapshot per question
-- pg_search is preloaded by the ParadeDB image; both extensions live in this database.
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_search;

-- ── 1. The source: a stand-in for the company wiki ──────────────────────────────────────────────────────────────
-- Every edit, share and retirement bumps `revision` (the wiki's own counter, never ours). The index reads the
-- latest row; a webhook only says "look at this doc", so an old or replayed webhook can't carry stale content.
CREATE TABLE source_documents (
    doc_id        text PRIMARY KEY,
    revision      bigint      NOT NULL CHECK (revision > 0),
    title         text        NOT NULL,
    kind          text        NOT NULL,
    groups        text[]      NOT NULL,
    contextualize boolean     NOT NULL DEFAULT false,
    body          text        NOT NULL,
    retired       boolean     NOT NULL DEFAULT false,
    updated_at    timestamptz NOT NULL DEFAULT now()
);

-- ── 6. The directory: who is in which group *now* ───────────────────────────────────────────────────────────────
CREATE TABLE directory_users (
    user_id text PRIMARY KEY,
    name    text NOT NULL
);

CREATE TABLE directory_memberships (
    user_id    text NOT NULL REFERENCES directory_users ON DELETE CASCADE,
    group_name text NOT NULL,
    PRIMARY KEY (user_id, group_name)
);

-- ── 2-5. The index ──────────────────────────────────────────────────────────────────────────────────────────────
-- A build is one indexing of one revision's content. Chunks and parents belong to a build, never to a revision:
-- an ACL-only change (same content) keeps its build and touches no chunk.
CREATE TABLE builds (
    build_id     bigserial PRIMARY KEY,
    doc_id       text        NOT NULL,
    revision     bigint      NOT NULL,
    content_hash text        NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX builds_doc ON builds (doc_id);

-- What the index serves: one row per document, pointing at its live build. Search joins on this row, so moving
-- it is the publish. A compare-and-set only moves `indexed_revision` forward; retiring sets `build_id` to null.
CREATE TABLE documents (
    doc_id           text PRIMARY KEY,
    indexed_revision bigint      NOT NULL,
    build_id         bigint      REFERENCES builds,
    content_hash     text,
    title            text        NOT NULL,
    kind             text        NOT NULL,
    published_at     timestamptz NOT NULL DEFAULT now()
);

-- Who may read a document: one row per group, joined at query time (never copied onto chunks).
CREATE TABLE doc_acl (
    doc_id     text NOT NULL REFERENCES documents ON DELETE CASCADE,
    group_name text NOT NULL,
    PRIMARY KEY (doc_id, group_name)
);

-- The text the model reads: a section (structured) or a window (fixed), fetched by (build, scheme, ordinal).
CREATE TABLE parents (
    build_id bigint  NOT NULL REFERENCES builds ON DELETE CASCADE,
    scheme   text    NOT NULL CHECK (scheme IN ('structured', 'fixed')),
    ordinal  int     NOT NULL,
    heading  text    NOT NULL,
    text     text    NOT NULL,
    tokens   int     NOT NULL,
    PRIMARY KEY (build_id, scheme, ordinal)
);

-- What search matches: small chunks, each with its document context, indexed twice (BM25 and HNSW).
CREATE TABLE chunks (
    chunk_id             bigserial PRIMARY KEY,
    build_id             bigint      NOT NULL REFERENCES builds ON DELETE CASCADE,
    doc_id               text        NOT NULL,
    scheme               text        NOT NULL CHECK (scheme IN ('structured', 'fixed')),
    ordinal              int         NOT NULL,
    parent_ordinal       int         NOT NULL,
    title                text        NOT NULL,
    heading              text        NOT NULL,
    context              text        NOT NULL DEFAULT '',
    text                 text        NOT NULL,
    tokens               int         NOT NULL,
    embedding_input_hash text        NOT NULL,
    embedding            vector(384) NOT NULL,
    UNIQUE (build_id, scheme, ordinal),
    FOREIGN KEY (build_id, scheme, parent_ordinal) REFERENCES parents (build_id, scheme, ordinal)
);
CREATE INDEX chunks_build ON chunks (build_id);

-- BM25 over four fields, so a query can match the chunk's own words, its title and heading, or its generated
-- context (the enrichment demo picks which). unicode_words keeps an identifier like ERR_LEDGER_LOCK as one token
-- and the English stemmer folds "rolling" into "roll".
CREATE INDEX chunks_bm25 ON chunks USING paradedb (
    chunk_id,
    (text::pdb.unicode_words('stemmer=english')),
    (heading::pdb.unicode_words('stemmer=english')),
    (title::pdb.unicode_words('stemmer=english')),
    (context::pdb.unicode_words('stemmer=english')),
    scheme,
    build_id
);

-- Cosine distance over bge-small-en-v1.5's unit vectors.
CREATE INDEX chunks_hnsw ON chunks USING hnsw (embedding vector_cosine_ops);

-- ── Caches of the slow, repeatable work (4, 5) ──────────────────────────────────────────────────────────────────
-- Keyed by content, so recomputing is harmless and an edit reuses whatever didn't change.
CREATE TABLE embedding_cache (
    model      text        NOT NULL,
    input_hash text        NOT NULL,
    embedding  vector(384) NOT NULL,
    PRIMARY KEY (model, input_hash)
);

CREATE TABLE context_cache (
    model      text NOT NULL,
    doc_hash   text NOT NULL,
    chunk_hash text NOT NULL,
    context    text NOT NULL,
    PRIMARY KEY (model, doc_hash, chunk_hash)
);

-- ── 12. Live data behind the investigator's tools (stand-ins for the deploy and payments APIs) ──────────────────
CREATE TABLE deploys (
    service     text        NOT NULL,
    tag         text        NOT NULL,
    deployed_at timestamptz NOT NULL,
    health      text        NOT NULL,
    migration   text        NOT NULL,
    PRIMARY KEY (service, tag)
);

CREATE TABLE payment_deliveries (
    invoice_id text  PRIMARY KEY,
    charge     text  NOT NULL,
    event      text  NOT NULL,
    state      text  NOT NULL,
    attempts   jsonb NOT NULL
);

-- ── 7, 13. Conversations (history for follow-ups) and traces ────────────────────────────────────────────────────
CREATE TABLE conversation_turns (
    conversation_id text        NOT NULL,
    seq             int         NOT NULL,
    user_id         text        NOT NULL,
    role            text        NOT NULL CHECK (role IN ('user', 'assistant')),
    text            text        NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (conversation_id, seq)
);

CREATE TABLE traces (
    trace_id     text PRIMARY KEY,
    kind         text        NOT NULL,
    user_id      text        NOT NULL,
    question     text        NOT NULL,
    search_query text,
    stages       jsonb       NOT NULL,
    context      jsonb,
    outcome      jsonb,
    input_tokens  int        NOT NULL DEFAULT 0,
    output_tokens int        NOT NULL DEFAULT 0,
    cost_usd     numeric(12, 6) NOT NULL DEFAULT 0,
    created_at   timestamptz NOT NULL DEFAULT now()
);
