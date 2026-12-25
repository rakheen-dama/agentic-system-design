package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** The last {@value #KEPT} chains. In memory: a restart of the app forgets them. */
@Component
public class Chains {

    private static final int KEPT = 200;

    private final Map<String, ChainRecord> recent = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, ChainRecord> eldest) {
            return size() > KEPT;
        }
    };

    public ChainRecord start(Exhibit exhibit) {
        String id = "chain-" + UUID.randomUUID();
        ChainRecord record = new ChainRecord(id, exhibit);
        synchronized (recent) {
            recent.put(id, record);
        }
        return record;
    }

    public Optional<ChainRecord> find(String id) {
        synchronized (recent) {
            return Optional.ofNullable(recent.get(id));
        }
    }
}
