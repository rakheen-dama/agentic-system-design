package com.agenticsystemdesign.personalassistant.conversation;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/** The live hub, in one JVM. A listener that throws is dropped (its stream is gone). */
@Component
class InProcessLiveStream implements LiveStream {

    private final Map<String, Set<Listener>> listeners = new ConcurrentHashMap<>();

    @Override
    public void delta(String userId, String taskId, String text) {
        each(userId, l -> l.delta(taskId, text));
    }

    @Override
    public void deltaReset(String userId, String taskId) {
        each(userId, l -> l.deltaReset(taskId));
    }

    @Override
    public void committed(String userId, long seq) {
        each(userId, l -> l.committed(seq));
    }

    @Override
    public Subscription subscribe(String userId, Listener listener) {
        listeners.computeIfAbsent(userId, u -> new CopyOnWriteArraySet<>()).add(listener);
        return () -> listeners.computeIfPresent(userId, (u, set) -> {
            set.remove(listener);
            return set.isEmpty() ? null : set;
        });
    }

    private void each(String userId, Consumer<Listener> action) {
        Set<Listener> set = listeners.get(userId);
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
