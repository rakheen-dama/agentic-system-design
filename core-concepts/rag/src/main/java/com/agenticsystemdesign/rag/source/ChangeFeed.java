package com.agenticsystemdesign.rag.source;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * The wiki's webhook. It carries only a document id: a hint that says "look at this doc again", never the content
 * or the revision. Whoever receives it reads the latest revision from the wiki itself, so a hint that arrives late,
 * twice or out of order can't carry stale content into the index. A hint that never arrives is caught by the
 * reconciler's periodic sweep.
 *
 * <p>Delivery is asynchronous (a virtual thread per hint), like an HTTP webhook: the wiki's write returns without
 * waiting for the index.
 */
@Component
public class ChangeFeed implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ChangeFeed.class);

    private final List<Consumer<String>> subscribers = new CopyOnWriteArrayList<>();
    private final ExecutorService delivery = Executors.newVirtualThreadPerTaskExecutor();

    /** The ingest side registers here, so the wiki never depends on the index. */
    public void subscribe(Consumer<String> subscriber) {
        subscribers.add(subscriber);
    }

    public void notify(String docId) {
        for (Consumer<String> subscriber : subscribers) {
            delivery.execute(() -> {
                try {
                    subscriber.accept(docId);
                } catch (RuntimeException e) {
                    log.warn("webhook for {} failed; the next sweep retries it: {}", docId, e.toString());
                }
            });
        }
    }

    @Override
    public void destroy() {
        delivery.shutdownNow();
    }
}
