package com.agenticsystemdesign.llmfundamentals.tokens;

import com.agenticsystemdesign.llmfundamentals.AgentProperties.KvProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * How much memory the server holds for one conversation's KV cache: for every token, every full-attention
 * layer keeps a key and a value vector per KV head.
 *
 * <pre>bytes per token = 2 (key and value) x full-attention layers x KV heads x head dim x bytes per value</pre>
 *
 * Hybrid models such as qwen3.5:4b use linear attention in most layers, whose state doesn't grow with the
 * conversation, so only the full-attention layers count.
 */
public class KvCacheEstimator {

    private final Map<String, KvProfile> profiles;

    public KvCacheEstimator(Map<String, KvProfile> profiles) {
        this.profiles = Map.copyOf(profiles);
    }

    public static long bytesPerToken(KvProfile p) {
        return 2L * p.fullAttentionLayers() * p.kvHeads() * p.headDim() * p.bytesPerValue();
    }

    public List<Row> table(List<Integer> tokenCounts) {
        List<Row> rows = new ArrayList<>();
        profiles.forEach((model, p) -> {
            for (int tokens : tokenCounts) {
                long bytes = bytesPerToken(p) * tokens;
                rows.add(new Row(model, tokens, bytesPerToken(p), bytes, bytes / 1_000_000.0, p.source()));
            }
        });
        rows.sort((a, b) -> a.model().equals(b.model()) ? Integer.compare(a.tokens(), b.tokens())
                : a.model().compareTo(b.model()));
        return rows;
    }

    /** One model at one conversation length. Megabytes are decimal (10^6), as in the lesson's table. */
    public record Row(String model, int tokens, long bytesPerToken, long bytes, double megabytes, String source) { }
}
