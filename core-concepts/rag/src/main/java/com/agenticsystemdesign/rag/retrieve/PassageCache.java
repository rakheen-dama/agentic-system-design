package com.agenticsystemdesign.rag.retrieve;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Parent texts, keyed by (build id, scheme, ordinal), so a popular runbook section isn't read again for every
 * question. It can never serve a stale passage, by construction rather than by expiry:
 * <ul>
 *   <li>a build's rows never change; an edit makes a new build with new ids, so an old key is simply never asked
 *       for again;</li>
 *   <li>whether a build is live is decided by the search, in the question's snapshot, before the cache is asked;</li>
 *   <li>who may read it is decided by the search's ACL filter, on every question: the cache only answers for
 *       candidates that filter already let through.</li>
 * </ul>
 * In memory and bounded (least recently used out); production would put it in Redis with the same key.
 */
@Component
public class PassageCache {

    static final int MAX_ENTRIES = 5_000;

    private final Map<ParentKey, ParentKey.Text> entries = Collections.synchronizedMap(
            new LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<ParentKey, ParentKey.Text> eldest) {
                    return size() > MAX_ENTRIES;
                }
            });

    /** @return the cached texts among {@code keys}; the caller fetches the rest */
    public Map<ParentKey, ParentKey.Text> getAll(Collection<ParentKey> keys) {
        Map<ParentKey, ParentKey.Text> found = new HashMap<>();
        for (ParentKey key : keys) {
            ParentKey.Text text = entries.get(key);
            if (text != null) {
                found.put(key, text);
            }
        }
        return found;
    }

    public void putAll(Map<ParentKey, ParentKey.Text> texts) {
        entries.putAll(texts);
    }
}
