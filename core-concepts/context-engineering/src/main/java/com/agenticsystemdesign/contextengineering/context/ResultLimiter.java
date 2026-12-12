package com.agenticsystemdesign.contextengineering.context;

import com.agenticsystemdesign.contextengineering.memory.CaseRecords;
import com.agenticsystemdesign.contextengineering.tokens.TokenEstimator;
import java.util.ArrayList;
import java.util.List;

/**
 * Keeps a big tool result from swamping the context. Cutting it before it enters the conversation is cheaper than
 * masking it later: it is never carried through later calls, and the cached prefix is never edited.
 *
 * <p>Over the limit, the result keeps its first lines and (mostly) its last lines, where logs say what went wrong,
 * and the whole output is parked as evidence under an id the model can pass to {@code get_evidence}. Nothing is
 * lost; it just isn't in every request.
 */
public class ResultLimiter {

    /** What went into the conversation, and where the rest is. */
    public record Limited(String text, String evidenceId, int originalTokens, int keptTokens) {

        public boolean cut() {
            return evidenceId != null;
        }
    }

    private final CaseRecords records;
    private final int maxTokens;

    public ResultLimiter(CaseRecords records, int maxTokens) {
        this.records = records;
        this.maxTokens = maxTokens;
    }

    public int maxTokens() {
        return maxTokens;
    }

    public Limited limit(String sessionId, String toolName, String result) {
        int tokens = TokenEstimator.estimate(result);
        if (tokens <= maxTokens) {
            return new Limited(result, null, tokens, tokens);
        }
        String id = records.saveEvidence(sessionId, toolName, result, tokens);
        String[] lines = result.split("\n"); // as get_evidence counts them: no empty line after the last newline
        List<String> head = take(lines, 0, 1, maxTokens / 4);
        List<String> tail = take(lines, lines.length - 1, -1, maxTokens * 3 / 4 - 60).reversed();
        int omitted = lines.length - head.size() - tail.size();
        String text = String.join("\n", head)
                + "\n[... %d of %d lines cut (%d tokens). The whole output is evidence %s: call get_evidence with that id to read it.]\n"
                .formatted(omitted, lines.length, tokens, id)
                + String.join("\n", tail);
        return new Limited(text, id, tokens, TokenEstimator.estimate(text));
    }

    private static List<String> take(String[] lines, int start, int step, int budget) {
        List<String> out = new ArrayList<>();
        int used = 0;
        for (int i = start; i >= 0 && i < lines.length; i += step) {
            int t = TokenEstimator.estimate(lines[i]) + 1;
            if (used + t > budget) {
                break;
            }
            out.add(lines[i]);
            used += t;
        }
        return out;
    }
}
