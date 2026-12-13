package com.agenticsystemdesign.rag;

import com.agenticsystemdesign.rag.access.DirectoryLoader;
import com.agenticsystemdesign.rag.gateway.Message;
import com.agenticsystemdesign.rag.gateway.ModelAdapter;
import com.agenticsystemdesign.rag.gateway.ModelRequest;
import com.agenticsystemdesign.rag.gateway.ModelResponse;
import com.agenticsystemdesign.rag.gateway.ScriptedModel;
import com.agenticsystemdesign.rag.ingest.Reconciler;
import com.agenticsystemdesign.rag.investigate.LiveDataLoader;
import com.agenticsystemdesign.rag.source.CorpusLoader;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The whole demo world, built the production way: the directory, the live data, every corpus document through the
 * real ingest (both chunkings, real embeddings). Context sentences come from the scripted model: the document's
 * title and its first sentence, the kind of sentence a real model writes, so the eval and the tests need no model.
 */
@Component
public class SeededWorld {

    private final JdbcClient jdbc;
    private final DirectoryLoader directory;
    private final LiveDataLoader liveData;
    private final CorpusLoader corpus;
    private final Reconciler reconciler;
    private final ScriptedModel model;

    public SeededWorld(JdbcClient jdbc, DirectoryLoader directory, LiveDataLoader liveData, CorpusLoader corpus,
                       Reconciler reconciler, ModelAdapter adapter) {
        this.jdbc = jdbc;
        this.directory = directory;
        this.liveData = liveData;
        this.corpus = corpus;
        this.reconciler = reconciler;
        this.model = (ScriptedModel) adapter;
    }

    /** Indexes the corpus once per test JVM's database; later calls only reset the directory and the model. */
    public synchronized void seed() {
        model.reset();
        directory.load();
        liveData.load();
        boolean indexed = jdbc.sql("SELECT count(*) FROM documents WHERE build_id IS NOT NULL")
                .query(Long.class).single() >= CorpusLoader.corpus().size();
        if (!indexed) {
            jdbc.sql("TRUNCATE source_documents, documents, doc_acl, builds, parents, chunks").update();
            corpus.load();
            model.respondWith(SeededWorld::contextSentence);
            reconciler.sweep();
            model.reset();
        }
    }

    /** "From <title>: <first sentence of the document>." */
    static ModelResponse contextSentence(ModelRequest request) {
        String doc = request.messages().stream().filter(m -> m.role() == Message.Role.USER)
                .map(Message::content).filter(c -> c.startsWith("<document")).findFirst().orElse("");
        String title = doc.replaceAll("(?s)^<document title=\"([^\"]*)\".*", "$1");
        String firstSentence = doc.lines().filter(l -> !l.isBlank() && !l.startsWith("<") && !l.startsWith("#"))
                .findFirst().orElse("").replaceAll("(?<=[.!?]) .*", "").strip();
        return ScriptedModel.reply("From " + title + ": " + firstSentence);
    }
}
