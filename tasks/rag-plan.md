# Plan: core-concepts/rag

Agreed 2026-12-13. Lesson: Hello Interview, Agentic System Design, Core Concepts, "RAG" (paid; summarised in the
chat, never copied). Branch `core-concepts/rag`.

## 0. Decisions (the user's, 2026-12-13)

- **Keyword engine:** ParadeDB `paradedb/paradedb:0.28.0-pg18` (pg_search 0.28.0 BM25 + pgvector 0.8.7 in one
  Postgres 18; AGPL-3.0). Checked in WP0 (below).
- **Reranker:** cross-encoder `cross-encoder/ms-marco-MiniLM-L6-v2` (Apache-2.0), ONNX, run in the JVM by
  `langchain4j-onnx-scoring`. Downloaded once by a Gradle task, pinned to HF commit
  `233902d25c440f23af6f7d6e94d2946bac0bee0a`, `onnx/model.onnx` SHA-256
  `5d3e70fd0c9ff14b9b5169a51e957b7a9c74897afd0a35ce4bd318150c1d4d4a` (91,011,230 bytes). Live runs and the demo
  only; core tests use a scripted reranker.
- **Ingest durability:** a level-triggered reconciler + compare-and-set publish, no Temporal. Reason (README): the
  slow work is a cache keyed by content hash (repeating it is harmless), publishing is one short transaction, and
  nothing waits on people. A crash leaves an unpublished build nobody reads; the next sweep redoes it.

## 1. Module

`core-concepts/rag`, `:core-concepts:rag`, package `com.agenticsystemdesign.rag`, app on 127.0.0.1:8086,
compose project `asd-rag`, Postgres (ParadeDB) on 127.0.0.1:25435.

Scenario: an internal engineering assistant for a fictional company. Corpus (~40 Markdown docs, our own words) in
`src/main/resources/corpus/`. The ledger service's rollback runbook with its `--skip-drain` warning, the error code
`ERR_LEDGER_LOCK`, a postmortem whose timeline never names the service, an outdated runbook as a distractor,
restricted on-call runbooks, and billing + payments docs for the investigation.

## 2. Components (request path) and the guarantee each owns

| # | Component | Package | Guarantee | Core test |
|---|---|---|---|---|
| 0 | Model gateway | `gateway` | No call past the run's budget or step cap; every call logged (tokens, cost, latency) | C10 |
| 1 | Source wiki + change feed | `source` | Every edit, share and retirement is a new monotonic revision; a webhook is only a hint | C1 |
| 2 | Ingest reconciler | `ingest` | The index never moves backwards, never shows half a build, and a retired doc leaves no row | C1, C2 |
| 3 | Chunker | `ingest` | A procedure stays with its warnings (parent sections); every embedding input fits the embedder | C3 |
| 4 | Contextualizer | `ingest` | A chunk that never names its subject still carries it into search | C4 |
| 5 | Indexer | `ingest` | An unchanged embedding input is never embedded again; chunks and parents belong to one build | C1 |
| 6 | Access scope | `access` | Only passages the asker can read *now* reach a prompt; an ACL change needs no reindex | C8 |
| 7 | Query preparer | `retrieve` | A follow-up is searched as a standalone question; the rewrite changes the search, nothing else | C6 |
| 8 | Hybrid retriever | `retrieve` | Both lists are filtered by scope and current build before ranking; RRF fuses them | C5 |
| 9 | Reranker | `retrieve` | Reranks only in-scope candidates; the cutoff comes after it | C7 |
| 10 | Context selector | `retrieve` | The prompt never exceeds its passage budget; each passage carries doc, revision and label | C7 |
| 11 | Grounded answerer | `answer` | A shown citation points to a passage that was in the prompt; quotes are checked verbatim; missing evidence is said | C9 |
| 12 | Agentic investigator | `investigate` | Stops at step, time and budget caps; every tool call runs with the asker's current scope; results are size-capped | C10 |
| 13 | Trace, timings, caches | `trace` | Every stage is timed; a cached query vector never replays old results; a cached passage is never stale | C11, C12 |
| 14 | Retrieval evals | `evals` | Tells a retrieval failure from a generation failure | C13 |

### Structure (how each guarantee holds whatever the model does)

- **Builds, not revisions, own chunks.** `documents(doc_id, indexed_revision, build_id, content_hash)` points at
  the live build. `chunks` and `parents` belong to a `build_id`. Search joins `chunks.build_id = documents.build_id`.
  A publish is one transaction: insert the new build's rows, compare-and-set `documents` forward
  (`indexed_revision < :new`), delete the old build's rows. Retiring sets `build_id = null` and deletes the rows.
- **An ACL-only change** (same content hash, new revision) replaces `doc_acl` rows and moves `indexed_revision`;
  the build and its chunks are untouched (shown by counts).
- **One snapshot per question.** Retrieval (both searches, the rerank input, the parent fetch) runs in one
  read-only REPEATABLE READ transaction, so a parent always matches the chunk that found it, even mid-publish.
- **A webhook carries only a doc id.** The reconciler always reads the source's latest revision, so an out-of-order
  or replayed webhook can't move the index backwards; a periodic sweep catches missed webhooks.
- **`AccessScope` can only be minted by `access.Directory`** (package-private constructor), from the directory's
  current groups. Every search method takes one. Tool arguments have no user field; the investigator's executor
  passes the scope itself, re-resolved per tool call.
- **The model emits labels (`S1`…), the server resolves them** against the `ContextSet` it built; anything else is
  dropped and reported.
- **Caches are keyed by what makes them true:** query vectors by (embedding model, query text) (results are never
  cached); passages by (build id, parent ordinal), which never changes meaning.

## 3. Contracts (frozen in WP0; only the integration package changes them)

See the code: `source.SourceDocument`, `ingest.Chunker` / `ChunkPlan` / `ParentSection` / `ChildChunk`,
`embed.Embedder`, `access.AccessScope` / `Directory`, `retrieve.*` records (`SearchRequest`, `Candidate`,
`Passage`, `ContextSet`), `retrieve.Reranker`, `retrieve.Retrieval`, `answer.Answer`, `gateway.ModelGateway`,
Flyway `V1__schema.sql`. Seams have `@Fallback` beans so packages build in parallel.

## 4. Tests

Core (`src/test`), one per lesson step, in order, camelCase sentences:

- C1 `anEditedRunbookIsSearchableAtItsNewRevisionAndUnchangedChunksAreNotEmbeddedAgain`
- C2 `aRetiredRunbookLeavesNothingSearchableAndAReplayedWebhookChangesNothing`
- C3 `fixedSizeChunksSplitTheRollbackFromItsWarningAndParentSectionsKeepThemTogether`
- C4 `aPostmortemTimelineIsFoundForLedgerIncidentsOnceItsContextIsAdded`
- C5 `hybridSearchFindsBothThePlainWordsQuestionAndTheExactErrorCode`
- C6 `aFollowUpIsRewrittenIntoAStandaloneSearchAndTheQuestionIsKept`
- C7 `theRerankerLiftsTheRunbookIntoTheCutoffAndThePromptStaysInsideItsBudget`
- C8 `someoneWhoLeftOnCallCannotRetrieveTheRunbookAndSharingNeedsNoReindex`
- C9 `everyCitationPointsToAPassageInThePromptAndMissingEvidenceIsSaid`
- C10 `theInvestigatorFollowsTheDependencyWithTheAskersPermissionsAndStopsAtItsCaps`
- C11 `aCachedQueryVectorNeverReusesResultsAndACachedPassageIsNeverStale`
- C12 `everyStageOfAnAnswerIsTimedInItsTrace`
- C13 `theRetrievalEvalTellsWhichStrategyPutTheEvidenceInThePrompt`

Hardening (`src/hardeningTest`) only where needed. Live (`@Tag("live")`): an answer and an investigation on
qwen3.5:4b, the cross-encoder ranking, the answer-level eval.

## 5. Model plan

qwen3.5:4b, `num_ctx` 8192, ~4,000 tokens of passages. Thinking off for rewrite, contextualize and answer.
Embeddings (bge-small-en-v1.5, 384 dims, 512-token window) and the reranker run in the JVM: Ollama holds one model.
Anthropic opt-in (Claude Haiku 5.5) for the answerer, the investigator and prompt-cached contextualizing; budget
cap $0.50. Malformed JSON: one repair, then "couldn't answer". Tool arguments: validated, error back to the model,
3 repairs; Ollama's 500 on garbled tool-call XML counts as a malformed call.

## 6. Work packages

- **WP0 (main checkout): contracts + skeleton.** Build, catalog entries, compose, application.yaml, Flyway V1,
  contracts, `@Fallback` seams, `BgeSmallEmbedder`, test support (Testcontainers on the same image), corpus
  fixtures (sub-agent), risk checks.
- **WP1 gateway** (port of context-engineering's, minus compaction and the ledger; plus agents-and-harnesses'
  garbled-tool-call recognition).
- **WP2 ingestion:** `source`, `ingest` (components 1–5), wiki endpoints.
- **WP3 retrieval:** `access`, `retrieve` (6–10), the cross-encoder Gradle task and adapter.
- **WP4 answer + investigator:** `answer`, `investigate` (11, 12), SSE.
- **WP5 trace, caches, evals:** `trace`, `evals` (13, 14).
- **WP6 integration (main checkout):** owns the contracts from here; wiring, core tests C1–C13, demo.sh / demo.http,
  live runs, README, root README, CLAUDE.md.

Size budget: ~5k lines of main code. Pure classes (no framework imports) for the rules: `StructureAwareChunker`,
`FixedSizeChunker`, `Rrf`, `ContextSelector`, `CitationResolver`, `PublishDecision`, `InvestigationBudget`.

## WP0 findings (2026-12-13)

- ParadeDB 0.28.0-pg18 preloads `pg_search` (also `pg_cron`, `pg_stat_statements`) and ships `vector` 0.8.7.
  Index syntax: `CREATE INDEX ... USING paradedb (id, (text::pdb.unicode_words('stemmer=english')), ...)`;
  query `col ||| 'words'` (match any) with `pdb.score(id)`. `unicode_words` keeps `ERR_LEDGER_LOCK` as one token
  (`err_ledger_lock`) and stems `rolling`→`roll`; `pdb.simple` splits it into `err, ledger, lock`. The BM25 scan
  joins with ordinary SQL filters (Hash Join over a "ParadeDB Base Scan").
- BM25 statistics (IDF) are computed over every row in the index, including other users' documents and a build
  being published: a scoring side channel and a small skew, noted as a known limit.
