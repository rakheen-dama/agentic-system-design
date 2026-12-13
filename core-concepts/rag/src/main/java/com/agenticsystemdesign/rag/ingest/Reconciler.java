package com.agenticsystemdesign.rag.ingest;

import com.agenticsystemdesign.rag.ingest.PublishDecision.Live;
import com.agenticsystemdesign.rag.source.ChangeFeed;
import com.agenticsystemdesign.rag.source.SourceDocument;
import com.agenticsystemdesign.rag.source.SourceWiki;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Component 2: makes the index match the source, one document at a time. Level-triggered: it never asks what
 * changed, only compares the latest source revision with the live row ({@link PublishDecision}) and does what
 * closes the gap. A webhook and the periodic sweep both just call {@link #reconcile}, so a lost webhook is caught
 * by the sweep and a duplicate one finds nothing to do.
 *
 * <p>A new build does its slow work (chunk, contextualize, embed) outside any transaction, since it only fills
 * content-keyed caches, then publishes in one short transaction ({@link BuildPublisher}). Two reconciles of the
 * same document may race (a webhook and a sweep, two replicas): the compare-and-set lets only the higher revision
 * win, and the loser looks again from fresh reads, so the index never moves backwards and never holds two builds.
 * No workflow engine: nothing here waits on people, and redoing the work after a crash is cheap and harmless.
 */
@Component
public class Reconciler implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(Reconciler.class);
    private static final int MAX_ATTEMPTS = 3;

    private final SourceWiki wiki;
    private final Indexer indexer;
    private final BuildPublisher publisher;
    private final ChangeFeed feed;
    private final Map<String, IngestReport> lastReports = new ConcurrentHashMap<>();
    private final AtomicBoolean scheduledSweep = new AtomicBoolean();

    public Reconciler(SourceWiki wiki, Indexer indexer, BuildPublisher publisher, ChangeFeed feed) {
        this.wiki = wiki;
        this.indexer = indexer;
        this.publisher = publisher;
        this.feed = feed;
    }

    @Override
    public void afterPropertiesSet() {
        feed.subscribe(this::reconcile); // the webhook: a doc id, nothing else
    }

    public IngestReport reconcile(String docId) {
        long start = System.nanoTime();
        for (int attempt = 1; ; attempt++) {
            SourceDocument source = wiki.latest(docId)
                    .orElseThrow(() -> new NoSuchElementException("the wiki has no document " + docId));
            Live live = publisher.live(docId).orElse(null);
            PublishDecision decision = PublishDecision.decide(source, live);
            Optional<IngestReport> done = apply(decision, source, live, attempt - 1, start);
            if (done.isPresent()) {
                return finish(done.get());
            }
            if (attempt == MAX_ATTEMPTS) { // lost every race: leave it to the next webhook or sweep
                return finish(report(source, decision, null, null, attempt, start));
            }
        }
    }

    private IngestReport finish(IngestReport report) {
        lastReports.merge(report.docId(), report,
                (old, now) -> now.sourceRevision() >= old.sourceRevision() ? now : old);
        log.info("ingest {}", report);
        return report;
    }

    /** @return empty when a compare-and-set lost to another reconcile: the caller decides again */
    private Optional<IngestReport> apply(PublishDecision decision, SourceDocument source, Live live, int lost,
                                         long start) {
        return switch (decision) {
            case NOTHING -> Optional.of(report(source, decision, live.buildId(), null, lost, start));
            case RETIRE -> publisher.retire(source)
                    ? Optional.of(report(source, decision, null, null, lost, start)) : Optional.empty();
            case ACL_ONLY -> publisher.shareOnly(source, live.buildId())
                    ? Optional.of(report(source, decision, live.buildId(), null, lost, start)) : Optional.empty();
            case NEW_BUILD -> {
                PreparedBuild build = indexer.prepare(source);
                yield publisher.publish(build).map(id -> report(source, decision, id, build, lost, start));
            }
        };
    }

    /** Reconciles every document the wiki has ever held; one failure doesn't stop the others. */
    public List<IngestReport> sweep() {
        List<IngestReport> reports = new ArrayList<>();
        for (String docId : wiki.docIds()) {
            try {
                reports.add(reconcile(docId));
            } catch (RuntimeException e) {
                log.warn("ingest {} failed; the old build stays live and the next sweep retries: {}", docId,
                        e.toString());
            }
        }
        return reports;
    }

    /** Off until whoever seeds the wiki at startup turns it on; tests never do, so they decide when to sweep. */
    public void enableScheduledSweep() {
        scheduledSweep.set(true);
    }

    @Scheduled(fixedDelayString = "${rag.ingest.sweep-interval}")
    void scheduledSweep() {
        if (scheduledSweep.get()) {
            sweep();
        }
    }

    public Optional<IngestReport> lastReport(String docId) {
        return Optional.ofNullable(lastReports.get(docId));
    }

    private static IngestReport report(SourceDocument source, PublishDecision decision, Long buildId,
                                       PreparedBuild build, int lostRaces, long start) {
        var work = build == null ? new PreparedBuild.Work(0, 0, 0, 0, 0) : build.work();
        return new IngestReport(source.docId(), decision, source.revision(), buildId,
                build == null ? 0 : build.chunks(Scheme.STRUCTURED), build == null ? 0 : build.chunks(Scheme.FIXED),
                work.embeddingsComputed(), work.embeddingsReused(), work.contextsComputed(), work.contextsReused(),
                work.cachedPromptTokens(), lostRaces, (System.nanoTime() - start) / 1_000_000);
    }
}
