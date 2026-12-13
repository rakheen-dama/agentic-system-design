package com.agenticsystemdesign.rag.retrieve;

import com.agenticsystemdesign.rag.RagProperties;
import com.agenticsystemdesign.rag.access.AccessScope;
import com.agenticsystemdesign.rag.gateway.ModelGateway;
import com.agenticsystemdesign.rag.trace.Stages;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Components 8 to 10 on the request path:
 * <ol>
 *   <li><b>search</b>: BM25 and vector search, in parallel, on two connections that share one snapshot
 *       ({@link SharedSnapshot}); each list is already filtered by the asker's scope and the live builds;</li>
 *   <li><b>fuse</b>: reciprocal rank fusion ({@link Rrf}), keeping the top {@code candidates};</li>
 *   <li><b>parents</b>: the parent sections of those candidates, from {@link PassageCache} or, for the misses,
 *       from the same snapshot, so a parent always matches the chunk that found it, even mid-publish;</li>
 *   <li><b>rerank</b>: the reranker reads every candidate next to the question, after the snapshot is closed
 *       (all reads are done; a model holds no transaction open);</li>
 *   <li><b>select</b>: the cutoff and the budget ({@link ContextSelector}).</li>
 * </ol>
 */
@Component
public class HybridRetriever implements Retrieval {

    private final DataSource dataSource;
    /**
     * Each question holds two pooled connections. Without this gate, a burst bigger than half the pool could leave
     * every request holding its first connection while it waits for a second that never frees up.
     */
    private final Semaphore snapshots;
    private final ChunkSearch search = new ChunkSearch();
    private final Rrf rrf;
    private final Reranker reranker;
    private final ContextSelector selector;
    private final PassageCache passages;

    public HybridRetriever(DataSource dataSource, @Value("${spring.datasource.hikari.maximum-pool-size:10}") int pool,
                           RagProperties props, Reranker reranker, ModelGateway gateway, PassageCache passages) {
        this.dataSource = dataSource;
        if (pool < 2) { // each question holds two connections (SharedSnapshot); with one, every retrieval times out
            throw new IllegalStateException("spring.datasource.hikari.maximum-pool-size must be at least 2, not "
                    + pool + ": each question reads on two connections sharing one snapshot");
        }
        this.snapshots = new Semaphore(pool / 2);
        this.rrf = new Rrf(props.retrieval().rrfK());
        this.reranker = reranker;
        this.selector = new ContextSelector(gateway::estimateTokens);
        this.passages = passages;
    }

    @Override
    public ContextSet retrieve(AccessScope scope, PreparedQuery query, SearchOptions options, Stages stages) {
        if (options.vector() && query.vector() == null) {
            throw new IllegalArgumentException("vector search is on but the query was not embedded");
        }
        Found found = searchOneSnapshot(scope, query, options, stages);
        List<Candidate> ranked = found.fused();
        if (options.rerank()) {
            ranked = stages.time("rerank", () -> reranker.rerank(query.searchText(), found.fused()));
            stages.note("rerank", "reranker", reranker.id());
        }
        List<Candidate> finalRanking = ranked;
        ContextSet context = stages.time("select", () -> selector.select(finalRanking, found.parents(), options));
        stages.note("select", "passages", context.passages().size());
        stages.note("select", "tokens", context.tokens());
        return context;
    }

    /** Everything that reads the index, in one snapshot: both searches in parallel, the fusion, the parents. */
    private Found searchOneSnapshot(AccessScope scope, PreparedQuery query, SearchOptions options, Stages stages) {
        snapshots.acquireUninterruptibly();
        try (SharedSnapshot snapshot = SharedSnapshot.open(dataSource);
             ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            // JoinScan can't serve these queries (documents and doc_acl have no BM25 index); saying so up front
            // keeps ParadeDB from warning about it on every question.
            snapshot.setLocal("paradedb.enable_join_custom_scan", "off");
            // A filtered HNSW scan keeps walking the graph until it has enough rows that pass the filters.
            snapshot.setLocal("hnsw.iterative_scan", "strict_order");
            Future<List<Candidate>> keyword = threads.submit(() -> options.keyword()
                    ? counted(stages, "keyword", () -> search.keyword(snapshot.first(), scope, query.searchText(),
                    options)) : List.of());
            Future<List<Candidate>> vector = threads.submit(() -> options.vector()
                    ? counted(stages, "vector", () -> search.vector(snapshot.second(), scope, query.vector(),
                    options)) : List.of());
            List<Candidate> k = join(keyword);
            List<Candidate> v = join(vector);
            List<Candidate> fused = stages.time("fuse", () -> rrf.fuse(k, v, options.candidates()));
            stages.note("fuse", "candidates", fused.size());
            return new Found(fused, options.expandParents() ? parents(snapshot, fused, options, stages) : Map.of());
        } finally {
            snapshots.release();
        }
    }

    /** Cached parents first; the misses are read in the question's snapshot, then cached. */
    private Map<ParentKey, ParentKey.Text> parents(SharedSnapshot snapshot, List<Candidate> fused,
                                                   SearchOptions options, Stages stages) {
        long start = System.nanoTime();
        Set<ParentKey> keys = new LinkedHashSet<>(fused.stream().map(ParentKey::of).toList());
        Map<ParentKey, ParentKey.Text> found = new HashMap<>(passages.getAll(keys));
        int cached = found.size();
        keys.removeAll(found.keySet());
        Map<ParentKey, ParentKey.Text> fetched = search.parents(snapshot.first(), options.scheme(), keys);
        passages.putAll(fetched);
        found.putAll(fetched);
        stages.record("parents", (System.nanoTime() - start) / 1_000_000,
                Map.of("cached", cached, "fetched", fetched.size()));
        return found;
    }

    private static List<Candidate> counted(Stages stages, String name, Supplier<List<Candidate>> work) {
        List<Candidate> found = stages.time(name, work);
        stages.note(name, "found", found.size());
        return found;
    }

    private static <T> T join(Future<T> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while searching", e);
        } catch (ExecutionException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        }
    }

    private record Found(List<Candidate> fused, Map<ParentKey, ParentKey.Text> parents) { }
}
