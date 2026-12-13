package com.agenticsystemdesign.rag.retrieve;

import com.agenticsystemdesign.rag.RagProperties;
import com.agenticsystemdesign.rag.RagTest;
import com.agenticsystemdesign.rag.access.Directory;
import com.agenticsystemdesign.rag.access.DirectoryLoader;
import com.agenticsystemdesign.rag.embed.Embedder;
import com.agenticsystemdesign.rag.gateway.ModelAdapter;
import com.agenticsystemdesign.rag.gateway.ScriptedModel;
import com.agenticsystemdesign.rag.trace.Stages;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * What every retrieval test starts from: the whole corpus indexed (one chunk per section, real embeddings), the
 * directory's four people with their fixture groups, the scripted model and reranker with nothing queued.
 */
@RagTest
abstract class IndexedCorpusTest {

    @Autowired JdbcClient jdbc;
    @Autowired Embedder embedder;
    @Autowired PlatformTransactionManager transactions;
    @Autowired DirectoryLoader directoryLoader;
    @Autowired Directory directory;
    @Autowired QueryPreparer preparer;
    @Autowired Retrieval retrieval;
    @Autowired RagProperties props;
    @Autowired ModelAdapter adapter;
    @Autowired Reranker reranker;

    IndexFixture index;
    ScriptedModel model;
    ScriptedReranker scriptedReranker;

    @BeforeEach
    void indexTheCorpus() {
        directoryLoader.load();
        index = new IndexFixture(jdbc, embedder, transactions);
        index.clear();
        index.publishCorpus();
        model = (ScriptedModel) adapter;
        model.reset();
        scriptedReranker = (ScriptedReranker) reranker;
        scriptedReranker.reset();
    }

    SearchOptions defaults() {
        return SearchOptions.defaults(props.retrieval());
    }

    /** One question through the online pipeline, as {@code user} and with no conversation before it. */
    ContextSet search(String user, String question, SearchOptions options) {
        return search(user, question, List.of(), options, new Stages());
    }

    ContextSet search(String user, String question, List<Turn> history, SearchOptions options, Stages stages) {
        PreparedQuery query = preparer.prepare("test-run", question, history, options, stages);
        return retrieval.retrieve(directory.scopeFor(user), query, options, stages);
    }

    /** Where a document's best chunk ranked (1-based), or 0 if none of its chunks was found. */
    static int rankOf(String docId, List<Candidate> ranking) {
        for (int i = 0; i < ranking.size(); i++) {
            if (ranking.get(i).docId().equals(docId)) {
                return i + 1;
            }
        }
        return 0;
    }

    /** The documents of the passages that reach the prompt, in prompt order. */
    static List<String> promptDocs(ContextSet context) {
        return context.passages().stream().map(Passage::docId).toList();
    }

    static Stages.Stage stage(Stages stages, String name) {
        return stages.list().stream().filter(s -> s.name().equals(name)).reduce((a, b) -> b).orElseThrow();
    }
}
