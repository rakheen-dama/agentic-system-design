package com.agenticsystemdesign.rag;

import com.agenticsystemdesign.rag.access.DirectoryLoader;
import com.agenticsystemdesign.rag.ingest.IngestReport;
import com.agenticsystemdesign.rag.ingest.Reconciler;
import com.agenticsystemdesign.rag.investigate.LiveDataLoader;
import com.agenticsystemdesign.rag.source.CorpusLoader;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Brings the demo's world up when the app starts ({@code rag.ingest.seed-on-startup}): the directory, the live data
 * behind the investigator's tools, the wiki's documents, then the first sweep that indexes them, and only then the
 * scheduled sweep. Every step is idempotent, so a restart re-runs it and changes nothing that is already in step.
 * Tests seed what they need themselves.
 */
@Component
class StartupSeeding {

    private static final Logger LOG = LoggerFactory.getLogger(StartupSeeding.class);

    private final RagProperties props;
    private final DirectoryLoader directory;
    private final LiveDataLoader liveData;
    private final CorpusLoader corpus;
    private final Reconciler reconciler;

    StartupSeeding(RagProperties props, DirectoryLoader directory, LiveDataLoader liveData, CorpusLoader corpus,
                   Reconciler reconciler) {
        this.props = props;
        this.directory = directory;
        this.liveData = liveData;
        this.corpus = corpus;
        this.reconciler = reconciler;
    }

    @EventListener(ApplicationReadyEvent.class)
    void seed() {
        if (!props.ingest().seedOnStartup()) {
            return;
        }
        directory.load();
        liveData.load();
        int added = corpus.load();
        long start = System.nanoTime();
        List<IngestReport> reports = reconciler.sweep();
        LOG.info("seeded: {} new wiki docs; first sweep reconciled {} docs in {} ms", added, reports.size(),
                (System.nanoTime() - start) / 1_000_000);
        reconciler.enableScheduledSweep();
    }
}
