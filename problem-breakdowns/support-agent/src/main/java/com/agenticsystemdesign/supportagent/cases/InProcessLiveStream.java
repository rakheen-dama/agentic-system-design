package com.agenticsystemdesign.supportagent.cases;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import org.springframework.stereotype.Component;

/** The live hub, in one JVM. A listener that throws is dropped (its stream is gone). */
@Component
class InProcessLiveStream implements LiveStream {

    private final Map<String, Set<Listener>> listeners = new ConcurrentHashMap<>();

    @Override
    public void delta(String caseId, int turn, String text) {
        each(caseId, l -> l.delta(turn, text));
    }

    @Override
    public void deltaReset(String caseId, int turn) {
        each(caseId, l -> l.deltaReset(turn));
    }

    @Override
    public void committed(String caseId, long seq) {
        each(caseId, l -> l.committed(seq));
    }

    @Override
    public Subscription subscribe(String caseId, Listener listener) {
        listeners.computeIfAbsent(caseId, c -> new CopyOnWriteArraySet<>()).add(listener);
        return () -> listeners.computeIfPresent(caseId, (c, set) -> {
            set.remove(listener);
            return set.isEmpty() ? null : set;
        });
    }

    private void each(String caseId, java.util.function.Consumer<Listener> action) {
        Set<Listener> set = listeners.get(caseId);
        if (set == null) {
            return;
        }
        for (Listener l : set) {
            try {
                action.accept(l);
            } catch (RuntimeException e) {
                set.remove(l);
            }
        }
    }
}
