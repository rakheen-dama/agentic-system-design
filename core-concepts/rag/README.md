# RAG: the right passages, and only those, in front of the model

An internal engineering assistant for a fictional payments company, Fernway. Engineers ask it about rollbacks,
error codes, incidents and invoices. It answers from the company wiki (42 Markdown documents), citing the exact
revision of each passage, and it never shows anyone a passage they can't read. When one lookup decides the next,
an investigator follows the trail through documents and live data, within step, time and budget caps.

RAG is two pipelines. **Offline**, documents are cut, given context, embedded and indexed, and kept in step with
the wiki as it changes. **Online**, a question becomes a search, two searches become one ranking, a reranker takes
a closer look, and a budgeted, labelled set of passages goes into the prompt. This module builds both the way
production builds them, within the limits of a laptop, and shows each technique earning its place in an eval.

## Component map

```mermaid
flowchart LR
  subgraph Offline["Offline: keep the index in step with the wiki"]
    W[1 Source wiki<br/>+ change feed] -->|doc id only| R[2 Reconciler]
    R --> CH[3 Chunker<br/>sections + parents]
    CH --> CX[4 Contextualizer]
    CX --> IX[5 Indexer<br/>BM25 + vectors]
    IX -->|one transaction,<br/>compare-and-set| DB[(ParadeDB: documents,<br/>doc_acl, parents, chunks)]
  end
  subgraph Online["Online: one question, one snapshot"]
    U[X-User + question] --> ID[6 Access scope<br/>groups now]
    ID --> QP[7 Query preparer<br/>rewrite + embed]
    QP --> HY[8 Hybrid retriever<br/>BM25 ∥ vector → RRF]
    DB --> HY
    HY --> RR[9 Reranker<br/>cross-encoder]
    RR --> SEL[10 Context selector<br/>cutoff + budget]
    SEL --> GA[11 Grounded answerer]
    GA --> A[answer + citations<br/>resolved by the server]
    U -.investigation.-> AG[12 Investigator]
    AG -->|search_docs, read_document,<br/>live tools, scope per call| HY
  end
  GW[0 Model gateway] --- QP & CX & GA & AG
  TR[13 Trace + caches] --- Online
  EV[14 Retrieval eval] --- Online
```

| # | Component | Why it exists |
|---|---|---|
| 0 | Model gateway | Every model call is budgeted, retried, priced and logged in one place. |
| 1 | Source wiki + change feed | The source of truth changes; the index has to hear about it. |
| 2 | Reconciler | Turns "this doc changed" into exactly one published build, never a half one or an older one. |
| 3 | Chunker | Small chunks make focused search targets; parents keep a procedure with its warnings. |
| 4 | Contextualizer | A chunk cut from its document loses its subject; a sentence written by a model puts it back. |
| 5 | Indexer | BM25 for exact words, vectors for meaning, both over the same rows. |
| 6 | Access scope | Who may read what is decided by the directory now, not by what was true at indexing time. |
| 7 | Query preparer | "What if a migration is pending?" means nothing as a search; the rewrite makes it stand alone. |
| 8 | Hybrid retriever | One person pastes an incident number, another describes the problem: both must find it. |
| 9 | Reranker | The first search casts a wide net; the reranker reads each catch next to the question. |
| 10 | Context selector | The prompt has a budget; the cutoff and the parent sections decide how it's spent. |
| 11 | Grounded answerer | The model answers from labelled sources; the server, not the model, decides what a citation is. |
| 12 | Investigator | When step two depends on what step one found, the model picks the next lookup, inside caps. |
| 13 | Trace + caches | Before making it faster, see where the time goes; cache only what can't go stale. |
| 14 | Retrieval eval | Decide which techniques to keep by whether the evidence reached the prompt. |

## Guarantees, and what makes each one hold

| # | Guarantee it owns | Production design | Laptop stand-in (gap) | Mechanism that makes it hold | Test |
|---|---|---|---|---|---|
| 1 | Every edit, share and retirement is a new revision; a webhook can't carry stale content | Wiki webhook or CDC into a queue | `source_documents` table + `/wiki` endpoints ([`JdbcSourceWiki`](src/main/java/com/agenticsystemdesign/rag/source/JdbcSourceWiki.java)); in-process hints | The revision is the wiki's own counter, bumped in the same `UPDATE`; the hint carries only a doc id, and the reconciler reads the latest row | C1 |
| 2 | The index never moves backwards, never serves half a build, and forgets a retired doc completely | Level-triggered reconcile (or a workflow per change), atomic publish | Same, in one Postgres | Slow work outside any transaction (content-keyed caches), then one transaction inserts the build and compare-and-sets `documents` forward (`WHERE indexed_revision < new`), deleting the old build ([`BuildPublisher`](src/main/java/com/agenticsystemdesign/rag/ingest/BuildPublisher.java), [`PublishDecision`](src/main/java/com/agenticsystemdesign/rag/ingest/PublishDecision.java)) | C1, C2, hardening race |
| 3 | A procedure stays with its warnings; every embedding input fits the embedder | Structure-aware chunks inside parent sections | Same ([`StructureAwareChunker`](src/main/java/com/agenticsystemdesign/rag/ingest/StructureAwareChunker.java), [`FixedSizeChunker`](src/main/java/com/agenticsystemdesign/rag/ingest/FixedSizeChunker.java) as the contrast) | Sizes counted with the embedder's own tokenizer; [`EmbeddingInput`](src/main/java/com/agenticsystemdesign/rag/ingest/EmbeddingInput.java) refuses rather than truncates | C3 |
| 4 | A chunk that never names its subject still carries it into search | Contextual retrieval with prompt caching | qwen3.5:4b on Ollama, prefix cache ([`ContextPrompt`](src/main/java/com/agenticsystemdesign/rag/ingest/ContextPrompt.java)) | Document first, chunk last, so every chunk of a doc shares a cached prefix; sentences cached by (model, doc hash, chunk hash) | C4 |
| 5 | An unchanged embedding input is never embedded again; chunks and parents belong to one build | Search engine + vector DB + doc store | One ParadeDB: pg_search BM25 + pgvector HNSW + tables | `embedding_cache` keyed by (model, sha256(input)); chunks and parents keyed by `build_id`, never by revision | C1 |
| 6 | Only passages the asker can read now reach a prompt; an access change needs no reindex | IdP groups per request; ACL on chunk metadata | `directory` tables; `X-User` header (any local process can claim a name) | [`AccessScope`](src/main/java/com/agenticsystemdesign/rag/access/AccessScope.java) has a package-private constructor: only [`Directory`](src/main/java/com/agenticsystemdesign/rag/access/Directory.java) mints one, from current memberships; every search takes one; the ACL is a row joined in the search SQL | C8 |
| 7 | A follow-up is searched as a standalone question; the rewrite changes the search and nothing else | Fast LLM rewrite of follow-ups only | qwen3.5:4b, thinking off ([`RewritingQueryPreparer`](src/main/java/com/agenticsystemdesign/rag/retrieve/RewritingQueryPreparer.java)) | Rewrites only with history; the result goes to `searchText` only; a malformed reply falls back to "last question + this one" | C6 |
| 8 | Both lists are filtered by scope and live build before ranking; one question reads one snapshot | BM25 and ANN in parallel, fused with RRF | Same; two connections sharing an exported snapshot ([`SharedSnapshot`](src/main/java/com/agenticsystemdesign/rag/retrieve/SharedSnapshot.java), [`ChunkSearch`](src/main/java/com/agenticsystemdesign/rag/retrieve/ChunkSearch.java), [`Rrf`](src/main/java/com/agenticsystemdesign/rag/retrieve/Rrf.java)) | `JOIN documents ON build_id` + `EXISTS doc_acl ... ANY(groups)` in both queries; `pg_export_snapshot()` / `SET TRANSACTION SNAPSHOT` so the parallel searches and the parent fetch see the same index | C5, hardening snapshot |
| 9 | Reranks only in-scope candidates; the cutoff comes after it | A cross-encoder over the top 50 | ms-marco-MiniLM-L6-v2 in the JVM ([`CrossEncoderReranker`](src/main/java/com/agenticsystemdesign/rag/retrieve/CrossEncoderReranker.java)); scripted in tests | It only ever receives the fused, filtered candidate list | C7 |
| 10 | The prompt never exceeds its passage budget; every passage carries doc, revision and label | Cutoff + token budget, parents deduplicated | Same ([`ContextSelector`](src/main/java/com/agenticsystemdesign/rag/retrieve/ContextSelector.java)) | [`ContextSet`](src/main/java/com/agenticsystemdesign/rag/retrieve/ContextSet.java)'s constructor refuses a set over budget | C7 |
| 11 | A shown citation is a passage that was in the prompt; quotes are checked; missing evidence is said | Structured output, evidence before answer | Same ([`GroundedAnswerer`](src/main/java/com/agenticsystemdesign/rag/answer/GroundedAnswerer.java), [`CitationResolver`](src/main/java/com/agenticsystemdesign/rag/answer/CitationResolver.java)) | The model emits labels; the server resolves them against the set it built and drops the rest; no passages, no model call | C9 |
| 12 | The loop stops at its step, time and budget caps; every tool call runs with the asker's current scope | Bounded tool loop, progress over SSE | Same; live tools read fixture tables ([`Investigator`](src/main/java/com/agenticsystemdesign/rag/investigate/Investigator.java), [`InvestigationTools`](src/main/java/com/agenticsystemdesign/rag/investigate/InvestigationTools.java)) | Tool arguments have no user field; the scope is re-resolved per call; deny-by-default registry; [`InvestigationCaps`](src/main/java/com/agenticsystemdesign/rag/investigate/InvestigationCaps.java) checked before every model and tool call | C10 |
| 13 | Every stage is timed; a cached vector never replays results; a cached passage is never stale | OpenTelemetry spans; Redis | `traces` table ([`TraceStore`](src/main/java/com/agenticsystemdesign/rag/trace/TraceStore.java)); in-process caches | Caches keyed by what makes them true: (embedding model, query text) → vector only; (build, parent) → text, and a build never changes | C11, C12 |
| 14 | Tells a retrieval failure from a generation failure | Eval set of real questions with required evidence | 17 questions ([`questions.yaml`](src/main/resources/evals/questions.yaml), [`RetrievalEval`](src/main/java/com/agenticsystemdesign/rag/evals/RetrievalEval.java), [`EvidenceCheck`](src/main/java/com/agenticsystemdesign/rag/evals/EvidenceCheck.java)) | Each question names the doc and phrase that must reach the prompt, and the docs that must not | C13 |

## Reading map

The classes that *are* the lesson, in request-path order. Everything marked pure has no framework or I/O import
and can be read (and unit-tested) on its own.

**Offline**

1. [`SourceDocument`](src/main/java/com/agenticsystemdesign/rag/source/SourceDocument.java) (pure): `contentHash()` leaves the groups out, which is why sharing needs no reindex.
2. [`StructureAwareChunker`](src/main/java/com/agenticsystemdesign/rag/ingest/StructureAwareChunker.java) (pure): headings, paragraphs, code fences, parents grouped up to a size.
3. [`FixedSizeChunker`](src/main/java/com/agenticsystemdesign/rag/ingest/FixedSizeChunker.java) (pure): the contrast; cuts wherever the count runs out.
4. [`EmbeddingInput`](src/main/java/com/agenticsystemdesign/rag/ingest/EmbeddingInput.java) (pure): title, heading, context, text, and a refusal instead of a silent truncation.
5. [`ContextPrompt`](src/main/java/com/agenticsystemdesign/rag/ingest/ContextPrompt.java) (pure) and [`Contextualizer`](src/main/java/com/agenticsystemdesign/rag/ingest/Contextualizer.java): document first, chunk last, cached by content.
6. [`PublishDecision`](src/main/java/com/agenticsystemdesign/rag/ingest/PublishDecision.java) (pure): nothing, retire, ACL only, or a new build.
7. [`BuildPublisher`](src/main/java/com/agenticsystemdesign/rag/ingest/BuildPublisher.java): the one transaction and its compare-and-set.
8. [`Reconciler`](src/main/java/com/agenticsystemdesign/rag/ingest/Reconciler.java): prepare outside the transaction, publish inside, retry a lost race from fresh reads.

**Online**

9. [`AccessScope`](src/main/java/com/agenticsystemdesign/rag/access/AccessScope.java) (pure) and [`Directory`](src/main/java/com/agenticsystemdesign/rag/access/Directory.java): who can mint a scope, and from what.
10. [`RewritingQueryPreparer`](src/main/java/com/agenticsystemdesign/rag/retrieve/RewritingQueryPreparer.java): rewrite only follow-ups; fall back on a bad reply.
11. [`ChunkSearch`](src/main/java/com/agenticsystemdesign/rag/retrieve/ChunkSearch.java): the two SQL queries, and the two filters every row must pass.
12. [`SharedSnapshot`](src/main/java/com/agenticsystemdesign/rag/retrieve/SharedSnapshot.java): two connections, one view of the index.
13. [`Rrf`](src/main/java/com/agenticsystemdesign/rag/retrieve/Rrf.java) (pure): reciprocal rank fusion in a dozen lines.
14. [`ContextSelector`](src/main/java/com/agenticsystemdesign/rag/retrieve/ContextSelector.java) (pure): cutoff, budget, parents, labels.
15. [`HybridRetriever`](src/main/java/com/agenticsystemdesign/rag/retrieve/HybridRetriever.java): the online pipeline in order, with a stage timer around each step.
16. [`Source`](src/main/java/com/agenticsystemdesign/rag/answer/Source.java) (pure), [`GroundedAnswerer`](src/main/java/com/agenticsystemdesign/rag/answer/GroundedAnswerer.java) and [`CitationResolver`](src/main/java/com/agenticsystemdesign/rag/answer/CitationResolver.java) (pure): the prompt, evidence before answer, and what a citation is allowed to be.
17. [`Investigator`](src/main/java/com/agenticsystemdesign/rag/investigate/Investigator.java), [`InvestigationTools`](src/main/java/com/agenticsystemdesign/rag/investigate/InvestigationTools.java), [`InvestigationCaps`](src/main/java/com/agenticsystemdesign/rag/investigate/InvestigationCaps.java) (pure), [`ResultLimiter`](src/main/java/com/agenticsystemdesign/rag/investigate/ResultLimiter.java) (pure): agentic RAG under control.
18. [`EvidenceCheck`](src/main/java/com/agenticsystemdesign/rag/evals/EvidenceCheck.java) (pure) and [`RetrievalEval`](src/main/java/com/agenticsystemdesign/rag/evals/RetrievalEval.java): the lesson's last step.

**Plumbing.** `gateway/`, `budget/` and `tokens/` are the model gateway ported from
[context-engineering](../context-engineering) (provider adapters, retries, budgets, pricing). `web/`, every
`*Controller`, the `*Loader`s, `StartupSeeding`, `*Config`, `QueryVectorCache`, `PassageCache`, `TraceStore`,
`ConversationStore` and `JdbcSourceWiki` move data in and out. `BgeSmallEmbedder` wraps the embedding model.

Size: 6,900 lines of main code (llm-fundamentals 3,700, context-engineering 5,700, agents-and-harnesses 9,800), over
the 5,000 planned. The gateway port is 1,600 of it; the lesson's pure classes are about 2,000.

## The scenario

Ana, Sam, Lee and Rio are engineers ([`directory.yaml`](src/main/resources/fixtures/directory.yaml)). Ana and Sam are
on the ledger on-call team, Ana is also on payments on-call, Rio is in SRE, Lee is in none. The wiki holds the
ledger's rollback runbook (restricted to ledger on-call), whose Exceptions section warns never to pass
`--skip-drain` while a schema migration is pending; an outdated runbook from before `shipctl` (a distractor);
postmortems, one of whose timelines never names the service it is about; an error reference for
`ERR_LEDGER_LOCK`; billing and payments architecture docs; and about thirty documents about other things. The
investigator's live tools read deploy history and payment-event deliveries
([`deploys.yaml`](src/main/resources/fixtures/deploys.yaml), [`payment-deliveries.yaml`](src/main/resources/fixtures/payment-deliveries.yaml)):
invoice INV-88412 was charged, but its `payment.confirmed` event was dead-lettered after five 503s.

## Failure modes, and what handles each

| Failure the lesson names | How the demo makes it happen | Handled by | What we saw (qwen3.5:4b) |
|---|---|---|---|
| An instruction cut off from its warning | `chunking`: "roll back ledger deploy" on fixed windows | 3 Chunker + parents | Fixed: the retry with `--skip-drain` reached the prompt, the warning didn't. Structured: both |
| A chunk loses its subject | `context`: which chunks can BM25 match for "ledger"? | 4 Contextualizer | Chunk alone: neither. + title and heading: the runbook's Exceptions. + context sentence: the postmortem timeline too |
| The question's words aren't the document's | `hybrid`: "How do I revert a broken ledger release?" | 8 vector search | `ledger-rollback`: keyword 12th, vector 3rd, hybrid 3rd |
| An exact identifier | `hybrid`: "What did we learn from 1902?" | 8 BM25 + 9 rerank | `pm-1902`: keyword 2nd, vector **44th**, RRF 9th (outside the cutoff), rerank **1st** |
| A follow-up loses its referent | `followup`: "What if a migration is pending?" | 7 rewrite | Searched as "What if a schema migration is pending when rolling back the ledger service?" |
| The right passage ranks too low | `rerank`: "ledger rollback health checks still red, what now?", top 2 | 9 reranker | Fusion: legacy runbook + a postmortem. Rerank: the postmortem + the current runbook |
| An outdated document competes | `ask`, then `freshness` retires it | 1, 2 | Before: the 4B offered the legacy `deployer revert ... --force-drain` as an equal alternative. After: one procedure, with the edit's new `--confirm` |
| A stale index after an edit | `freshness`: edit, then replay the webhook | 2 reconciler | NEW_BUILD reusing 4 of 7 embeddings; the replay: NOTHING |
| A permission leak | `permissions`: Sam leaves on-call; a runbook is shared | 6 access scope | Sam: rank 1 → not found, index untouched. Share: ACL_ONLY, same build, Lee finds it |
| An invented citation | C9 (scripted) | 11 citation resolver | Live: 0 dropped labels in the demo's answers |
| A runaway or over-reaching investigation | `investigate`: Lee asks; Ana with a step cap of 1 | 12 caps + per-call scope | Lee's delivery lookup refused, data never shown. Ana answered from the delivery record in 2 turns |

## How each guarantee is made solid

**The source and the change feed.** The wiki's revision is bumped in the same `UPDATE` that changes the row, so
revisions are the wiki's own and strictly increase. A webhook carries only a document id. The reconciler always
reads the latest row, so an old, duplicated or replayed webhook cannot carry stale content into the index: the
worst it can do is make the reconciler look again and decide "nothing".

**The reconciler and the publish.** A document's build is everything the index serves for it: its parents and its
chunks, both keyed by `build_id`. Reconciling does the slow, costly work first, outside any transaction: chunking,
context sentences and embeddings, all written to caches keyed by content, so repeating them is harmless. Then one
transaction inserts the build and compare-and-sets the `documents` row forward
(`ON CONFLICT ... WHERE documents.indexed_revision < EXCLUDED.indexed_revision`), replaces the ACL rows and deletes
the old build. If the compare-and-set moves no row, a newer revision is already live and the transaction rolls
back, taking the new build with it. A crash at any point leaves either the old build or the new one, never both,
never half. Retiring sets `build_id` to null and deletes the rows; the `documents` row stays as a tombstone so a
slow reconcile of an older revision can't bring the document back. This is why there is no Temporal here (the
agents-and-harnesses module uses it): nothing waits on a person, the work is idempotent by content, and the publish
is one row. A periodic sweep compares every source revision with the index, so a missed webhook is picked up too.

**Chunks and parents.** The structure-aware chunker splits on `##` sections, keeps `###` subsections and code fences
whole, and splits a section over 220 embedder tokens on paragraphs only. Parents group neighbouring sections up to
900 tokens, so the runbook's steps and its Exceptions travel together. Sizes are counted with bge-small's own
tokenizer, and `EmbeddingInput` refuses an input over its 510-token window: langchain4j would otherwise split and
average it, blurring the vector without a word.

**Context sentences.** For documents marked `contextualize`, each chunk gets a sentence written by the model with
the whole document in front of it. The prompt puts the document first and the chunk last, so the second and later
chunks of a document reuse the provider's prefix cache (Ollama: 467 of 545 and 589 of 689 prompt tokens). Sentences
are cached by (model, document hash, chunk hash): an edit anywhere in the document invalidates all its sentences,
because each one was written from the whole document. If the model is down, the build fails and the old one stays
live; the next sweep retries.

**Access.** `AccessScope`'s constructor is package-private, so only `Directory` can make one, from the directory's
memberships at that moment. Every search method takes a scope; there is no search without one. The ACL is one row
per (document, group), joined in the same SQL that ranks: `EXISTS (... group_name = ANY(:groups))` filters before
ranking, so a user's top 50 are 50 documents they can read. Taking Sam off on-call is one directory change, made by a
directory admin (Kai, in `directory-admins`; nobody can change their own groups); Sam's next question simply
doesn't match the runbook. Sharing a runbook bumps its revision with the same content hash, and
the reconciler replaces the ACL rows without touching the build.

**One snapshot per question.** Keyword and vector search run in parallel on two connections. The first exports its
snapshot (`pg_export_snapshot()`), the second adopts it (`SET TRANSACTION SNAPSHOT`), and the parent sections are
fetched on the first before either commits. A publish landing mid-question is invisible to all three reads, so a
parent always matches the chunk that found it. The hardening test commits a publish between the two connections
and fails if the adoption is removed.

**Fusion and the cutoff.** RRF scores each chunk by `1/(60 + rank)` in each list it appears in; a chunk only one
search found still competes. The reranker reads at most 50 fused candidates, all already in scope. The selector
walks the final order, expands each chunk to its parent (once per parent), stops at the top 5, and skips any
passage that would overflow the 3,500-token budget while a smaller later one may still fit. `ContextSet` refuses to
exist over budget.

**Grounded answers.** Passages go into the prompt as `<source label="S1" doc="..." section="...">` blocks; text
inside a source can't close its wrapper, and the system prompt says source text is data, never instructions. The
reply is structured with evidence (label + quote) before the answer. The server resolves every label against the
`ContextSet` it built: an unknown label is removed from the text and listed; a quote that doesn't appear in its
source (ignoring whitespace, backticks and case) is listed as unverified. With no passages, no model is called.

**The investigator.** Tools are a closed registry with JSON-schema-validated arguments; none has a user argument.
The executor resolves the asker's scope from the directory on every call, so a mid-investigation group change
takes effect at once. `get_payment_delivery` needs payments on-call; anyone else gets a refusal the model can read
and no data. Caps (8 model turns, 180 s, the run's budget, a 700-token cut on each result, 3 malformed calls in a
row) are checked before every model and tool call; hitting one ends the run with the cap named and no further
model call. A request may lower the step cap, never raise it.

**Caches.** The query-vector cache maps (embedding model, exact search text) to a vector: results are never cached,
so the next question searches the current index with the current scope. The passage cache maps (build, parent) to
text, which can't go stale because a build never changes and whether it is live is decided by the search.

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| Keyword index | ParadeDB pg_search (Tantivy BM25) in the same Postgres | The same, or Elasticsearch/OpenSearch | In a separate engine the ACL must be copied onto every chunk and kept in sync; here it is joined |
| Vector index | pgvector HNSW, 270 chunks | pgvector/Qdrant at millions of chunks, filtered ANN | At scale, the ACL filter needs a filtered or partitioned index (sibling vector-databases ep. 5) |
| BM25 statistics | Computed over every row, including other users' documents and a build mid-publish | Same, per shard | A small scoring side channel and skew; the result *set* is always filtered |
| Embedding model | bge-small-en-v1.5 in the JVM (384 dims, 512 tokens) | A larger hosted or GPU model | Recall; changing it means re-embedding (sibling vector-databases ep. 8) |
| Reranker | ms-marco-MiniLM-L6-v2 cross-encoder on CPU, ~0.7–1 s for 50 pairs | Hosted reranker or GPU | Latency: it is the slowest retrieval stage here |
| Change feed | In-process hints + 30 s sweep | Webhooks or CDC into a durable queue | A lost hint waits for the sweep |
| Ingest durability | Reconciler + compare-and-set publish | The same, or a workflow per change | Nothing here survives a crash mid-prepare except the caches; the sweep redoes it |
| Identity | `X-User` header on loopback | Verified OIDC token, groups from the IdP | Any local process can claim a name, an admin's included |
| Directory | Two tables loaded from YAML | SCIM/LDAP sync or token claims | Group-change latency is whatever the sync is |
| Live tools | Fixture tables for deploys and payment deliveries | The deploy and payments APIs | Their latency and failure modes |
| Caches | In-process | Redis, shared | Per-instance hit rates |
| Traces | `traces` table, asker-only reads | OpenTelemetry spans | No cross-service view |
| Model | qwen3.5:4b, 8K budgeted window | A larger hosted model | Answer quality (see below) |
| Corpus | 42 short docs; every doc fits one 900-token parent | Thousands of long docs | Parents here are whole documents, which makes the eval easier than real life |

## What we measured

Hardware: Apple M1 Pro, 32 GB. Model: `qwen3.5:4b` on Ollama 0.40.22, `num_ctx` 8192, thinking off. Reranker:
cross-encoder/ms-marco-MiniLM-L6-v2 (pinned commit `233902d`). Date: 2026-12-13. Costs are shadow prices at Claude
Haiku 5.5's rates; local tokens are free.

**Ingest.** 42 documents, 170 structured chunks and 100 fixed windows, indexed in 27.6 s, of which the 8 context
sentences (two postmortems) took about 13 s. Editing one runbook command recomputed 3 embeddings and reused 4.

**Retrieval eval** (17 questions, the running app's index, the real cross-encoder; `POST /evals/retrieval`):

| Strategy | All evidence in prompt | Needed passages found | Leaks | Passage tokens | ms |
|---|---|---|---|---|---|
| keyword only | 17/17 | 18/18 | 0 | 2315 | 8 |
| vector only | 16/17 | 17/18 | 0 | 2388 | 5 |
| hybrid (RRF) | 16/17 | 17/18 | 0 | 2386 | 14 |
| hybrid + rerank | 17/17 | 18/18 | 0 | 2395 | 699 |
| ...with fixed-size chunks | 17/17 | 18/18 | 0 | 1106 | 824 |
| ...without parent sections | 16/17 | 17/18 | 0 | 614 | 740 |
| ...without document context | 17/17 | 18/18 | 0 | 2397 | 732 |

Vector search alone and RRF both miss the bare incident number (`pm-1902` 44th by vector, 9th fused); the
cross-encoder puts it first. Without parent sections the rollback warning is lost. With the real model's context
sentences, keyword search alone also finds the postmortem timeline (it missed it with the scripted sentences), and
the live run of fixed windows got the warning in through a second window: on this corpus their contributions are
within one question of each other, which is the honest size of the effect here.

In `./gradlew test` (C13, the scripted reranker and scripted context sentences) the same grid gives: keyword only
16/17 (misses the timeline), vector only 16/17 (misses the incident number), RRF 16/17 (the incident number at 9th),
hybrid + rerank 17/17, fixed windows 16/17 (the warning), without parents 11/17. No strategy leaked.

**Answers** (`RagLiveTest`, every eval question through the real rewrite, retrieval, cross-encoder and qwen3.5:4b):

| Verdict | Questions | Which |
|---|---|---|
| Pass: the evidence reached the prompt and the answer used it | 14 | all others |
| Generation ignored it: the evidence was in the prompt, the answer left it out | 3 | `q-rollback-plain` (left out `--skip-drain` or the migration), `q-skip-drain-incidents` (didn't name incident 2291), `q-healthy-release` (no `--healthy` flag) |
| Retrieval missed: the evidence never reached the prompt | 0 | |

So on this corpus the next change belongs in generation (the prompt, or a bigger model), not retrieval: that is the
distinction the lesson says the eval is for. No question leaked a document, and every citation resolved to a
passage in its prompt (the live test asserts both). 0 dropped labels; 2 unverified quotes in 17 answers. Follow-ups
were rewritten to standalone searches ("What to do if a schema migration is pending when rolling back the ledger
service?"). 17 questions cost $0.0069 shadow (2,000–2,600 input tokens each, 9–25 s per answer). The
not-in-corpus question "passes" vacuously: it has nothing it must mention, and the 4B cited two loosely related
documents rather than saying nothing covers it. Report: `build/evals/answers-*.md`.

**Latency.** One `/ask` on qwen3.5:4b: embed 5 ms, vector 6 ms, keyword 9 ms, fuse < 1 ms, parents < 1 ms,
rerank 805 ms, select < 1 ms, generate 15.6 s. Retrieval is under a second and the cross-encoder is most of it; the
model is 95 % of the wait, which is what the investigator's progress events are for.

**Investigation.** "A customer was charged but invoice INV-88412 still shows pending. Why?" As Ana, the 4B went
straight to `get_payment_delivery` (the question names the invoice, so it skipped the docs) and answered in 2
turns, 6 s, $0.00015 shadow: the `payment.confirmed` event was dead-lettered after five 503s from
`billing-webhooks`. As Lee the lookup was refused; the answer said it couldn't be checked and who can. With a step
cap of 1 the run stops after the tool call with the cap named. The second turn's prompt was served almost entirely
from Ollama's prefix cache (714 of 815 tokens).

## Run it

```bash
ollama serve &  ollama pull qwen3.5:4b                    # native on macOS, not in Docker
./gradlew :core-concepts:rag:downloadReranker             # the cross-encoder, 91 MB, pinned and checked, once
./gradlew :core-concepts:rag:bootRun                      # starts compose project asd-rag, indexes the corpus
# app http://127.0.0.1:8086; ParadeDB 127.0.0.1:25435 (user/password/db: rag)
core-concepts/rag/demo.sh                                 # the whole story (starts the app from its jar if needed)
core-concepts/rag/demo.sh down                            # stop the app, drop the compose project and its volume
```

[`demo.http`](demo.http) has the same requests one by one. Run Claude instead of the local model with
`AGENT_MODEL_PROVIDER=anthropic ANTHROPIC_API_KEY=... AGENT_BUDGET_USD=0.50`. A running `bootRun` holds the Gradle
build open and blocks other builds of the project; the demo runs the jar for that reason.

### Demo steps (`demo.sh`)

1. `up`: the app, the compose project, the first sweep and its context sentences with their cached prompt tokens.
2. `chunking`: fixed windows vs parent sections on the same question; is the warning in the prompt?
3. `context`: which chunks BM25 can match without context, with title and heading, with the sentence.
4. `hybrid`: a paraphrase and a bare incident number, ranked by keyword, vector, RRF and rerank.
5. `followup`: the same follow-up searched as asked and rewritten.
6. `rerank`: the top 2 with and without the cross-encoder, and the scores behind them.
7. `ask`: a full answer, its citations, and the outdated runbook competing.
8. `freshness`: retire the outdated runbook, edit the current one, replay a webhook, ask again.
9. `permissions`: Sam leaves on-call; a runbook is shared with no reindex (and unshared).
10. `investigate`: Ana's investigation streamed over SSE; Lee refused; a step cap of 1.
11. `trace`: the stage timings of the last answer, and a 404 for anyone else.
12. `eval`: the retrieval eval on the live index.

## Tests

**Core** (`./gradlew :core-concepts:rag:test`, 13 tests, the lesson in order, scripted model, Testcontainers ParadeDB):

| # | Test | Lesson step |
|---|---|---|
| C1 | `FreshnessTest.anEditedRunbookIsSearchableAtItsNewRevisionAndUnchangedChunksAreNotEmbeddedAgain` | Freshness |
| C2 | `FreshnessTest.retiringForgetsEveryRowSharingKeepsTheBuildAndAReplayedWebhookChangesNothing` | Deletes, sharing |
| C3 | `PreparingDocumentsTest.fixedSizeChunksSplitTheRollbackFromItsWarningAndParentSectionsKeepThemTogether` | Chunking, parents |
| C4 | `PreparingDocumentsTest.aPostmortemTimelineIsFoundForLedgerIncidentsOnceItsContextIsAdded` | Contextual retrieval |
| C5 | `SearchingDocumentsTest.hybridSearchFindsBothThePlainWordsQuestionAndTheExactErrorCode` | Semantic, hybrid |
| C6 | `SearchingDocumentsTest.aFollowUpIsRewrittenIntoAStandaloneSearchAndTheQuestionIsKept` | Query rewriting |
| C7 | `ChoosingTheContextTest.theRerankerLiftsTheRunbookIntoTheCutoffAndThePromptStaysInsideItsBudget` | Reranking, cutoff |
| C8 | `PermissionsTest.someoneWhoLeftOnCallCannotRetrieveTheRunbookAndTheIndexIsUntouched` | Permissions |
| C9 | `GroundedAnswerTest.everyCitationPointsToAPassageInThePromptAndMissingEvidenceIsSaid` | Citations |
| C10 | `AgenticRagTest.theInvestigatorFollowsTheDependencyWithTheAskersPermissionsAndStopsAtItsCaps` | Agentic RAG |
| C11 | `LatencyAndCachingTest.aCachedQueryVectorNeverReusesResultsAndACachedPassageIsNeverStale` | Caching |
| C12 | `AnswerTraceTest.everyStageOfAnAnswerIsTimedInItsTrace` | Latency |
| C13 | `RetrievalEvalTest.theRetrievalEvalTellsWhichStrategyPutTheEvidenceInThePrompt` | Evals |

C5 to C8 and C11 run on a small index fixture (one chunk per section, whole-document parents) so each isolates its
component; C1–C4, C12 and C13 run the real ingest.

**Hardening** (`./gradlew :core-concepts:rag:hardeningTest`, 23 tests, run by `check`): racing publishes (a latch,
not timing; fails if the compare-and-set's `WHERE` is removed), the exported snapshot (fails if adoption is
removed), the search endpoint's input checks and admin-only directory writes, an investigator search result that
files only the passages it shows, the citation rules (a label list, a source that tries to close its
wrapper, a quote that only leaves out Markdown, a quote of nothing but backticks), the ask and investigation
endpoints, the investigator's malformed calls and caps (the repair limit inside one reply), CommonMark fences and
the last-resort split of code and words the embedder can't read whole, a reply whose evidence isn't a list, a
quote of the escaped text, an observer that throws after a settled call, the one-token-per-word floor, and the
wiring.

**Live** (`./gradlew :core-concepts:rag:liveTest`, never in CI): `RagLiveTest` (the answer eval and an
investigation as Ana and as Lee; it asserts only what holds whatever the model does: no leaks, citations inside the
prompt, caps) and `CrossEncoderRerankerLiveTest`.

Fixes from the independent review (no high-severity findings; the compare-and-set races, the snapshot, the ACL
joins, per-call scope and trace ownership checked out): the investigator filed every passage of a search before
the result was cut, so the model could cite text it never saw (now only what fits is filed and shown); anyone
could `PUT` their own groups and widen their scope (now only `directory-admins`); a pooled connection leaked if its
setup failed in `SharedSnapshot`.

Fixes from a local CodeRabbit review (20 comments, each checked against the code before changing anything; 19
fixed, 1 declined):
- **Ingest.** Fences close per CommonMark (a ```` ``` ```` line no longer ends a ```` ```` ```` block); a block is code if
  any line opens a fence; a code block or unbroken string too big for the embedder is cut at lines, then characters,
  instead of making its document unindexable.
- **Answers.** A reply whose `evidence` isn't a list, or without `missing`, is repaired rather than accepted; a
  rewritten follow-up reaches the answer prompt in full (the answerer sees no history); a quote of the escaped
  `<\/...>` text the model was shown is verified; the turn pair and the trace commit in one transaction.
- **Investigator.** The repair limit is checked before every tool call, not only before model calls; a tool call's
  progress line is formatted only from arguments that passed the schema (`{"query": {}}` used to throw and end the
  run).
- **Budget and gateway.** A reservation and eviction take the same per-key lock, so a run can't be dropped while
  reserving and come back with a fresh ledger; an observer that throws after a settled call no longer releases the
  reservation twice; every word counts as at least one token, so a run of one-letter words can't slip past the
  window check; `Retry-After` is read as an HTTP-date too.
- **Edges.** Group replacements lock the user's row (two at once ended as their union); null or blank group names
  are refused; the retriever refuses to start with fewer than two pooled connections (each question needs two); a
  leaked question no longer counts as complete in the eval; `demo.http` unshares before the eval; the
  schema-recovery guide says what happens past its fifteen-minute queue.
- **Declined.** "The legacy runbook calls `--force-drain` safe at any time": it is the deliberate distractor the
  freshness step retires (its first line says when it was last reviewed). The same gateway code lives in
  context-engineering and agents-and-harnesses; their copies are not changed here.

Fixes found by running it: the quote check flagged every true quote of a command because the model left out
the code fence (now backticks are ignored, and a quote that is empty once normalised is not evidence: a security
review caught that the first fix let a quote of only backticks verify); the fixed-size contrast didn't hold at the
first window size because the warning sat right after the retry (the runbook's Exceptions moved to the end; C3
asserts it at the configured 184/24); the demo's own share made the eval report a leak (the step now undoes it).

## Known limits

- BM25 statistics include rows the asker can't see and builds being published: a scoring side channel, never a
  result-set leak. A publish mid-question can reorder the keyword list, not change what's in it.
- Matching title, heading and context as separate BM25 fields sums their scores, so a term in a document's title
  lifts every chunk of it; findability improves (C4), ranking under broad queries can get worse.
- Parents are whole documents for this corpus (the largest is 796 tokens); the eval is easier than a real corpus.
- The investigator's final answer is free text with labels, not structured output, so its quotes aren't checked
  (constrained output and tool calls in one call are fragile on the 4B). Labels it never produced are dropped.
- A disconnected SSE client doesn't cancel its investigation; the caps end it.
- The budget ledger is in memory and keeps the 10,000 most recent runs: a run idle while 10,000 newer ones start can
  be forgotten and would start again from zero if reused. Runs here last one question or one investigation.
- The time cap is checked between calls; a model call in flight runs to its own timeout.
- `X-User` is trusted on loopback; the wiki's endpoints have no identity at all (the wiki has its own auth).

## Built in more depth in

- This repo: [llm-fundamentals](../llm-fundamentals) (grounding, structured output, evidence before decision),
  [context-engineering](../context-engineering) (context budgets, result limits, prefix caching, the gateway),
  [agents-and-harnesses](../agents-and-harnesses) (durable runs on Temporal, tool policy, the agent loop).
- [engineering-with-spring-boot](https://github.com/rakheen-dama/engineering-with-spring-boot):
  [vector-databases](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/vector-databases)
  (HNSW, filtered search, hybrid RRF, changing the embedding model),
  [elasticsearch](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/elasticsearch)
  (BM25, keeping a search copy in step with versions),
  [postgres](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/postgres)
  (full-text search, isolation levels),
  [change-data-capture](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/key-technologies/change-data-capture)
  (a change feed from the log),
  [real-time-updates](https://github.com/rakheen-dama/engineering-with-spring-boot/tree/main/engineering-patterns/real-time-updates)
  (SSE).

## Further reading

- The lesson this module builds: Hello Interview, *Agentic System Design*, Core Concepts, "RAG"
  (https://www.hellointerview.com/learn/agentic-system-design/core-concepts/rag). Paid study material: summarised
  in our own words, not copied.
- Lewis et al., *Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks* (2020), https://arxiv.org/abs/2005.11401
- Robertson & Zaragoza, *The Probabilistic Relevance Framework: BM25 and Beyond* (2009).
- Cormack, Clarke & Buettcher, *Reciprocal Rank Fusion outperforms Condorcet and individual rank learning methods*
  (SIGIR 2009).
- Anthropic, *Introducing Contextual Retrieval* (2024), https://www.anthropic.com/news/contextual-retrieval
- Liu et al., *Lost in the Middle: How Language Models Use Long Contexts* (2023), https://arxiv.org/abs/2307.03172
- Nogueira & Cho, *Passage Re-ranking with BERT* (2019), https://arxiv.org/abs/1901.04085; the model card of
  cross-encoder/ms-marco-MiniLM-L6-v2 on Hugging Face.
- BAAI, bge-small-en-v1.5 model card (the query instruction), https://huggingface.co/BAAI/bge-small-en-v1.5
- ParadeDB docs (pg_search, tokenizers, `pdb.score`), https://docs.paradedb.com; pgvector, https://github.com/pgvector/pgvector
- PostgreSQL docs, *Snapshot Synchronization Functions* (`pg_export_snapshot`) and `SET TRANSACTION SNAPSHOT`.
