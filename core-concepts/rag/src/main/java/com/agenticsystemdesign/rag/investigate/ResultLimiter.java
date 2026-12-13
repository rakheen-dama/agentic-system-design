package com.agenticsystemdesign.rag.investigate;

import com.agenticsystemdesign.rag.tokens.TokenEstimator;

/**
 * Caps each tool result before it enters the conversation. An investigation's context grows by every result and
 * is re-sent on every turn, so one long document could crowd out the rest of the evidence (or the window). The
 * result keeps its first lines up to the cap and says how much was left out, so the model knows to search
 * narrower rather than assume it saw everything.
 */
final class ResultLimiter {

    private ResultLimiter() { }

    static String limit(String text, int maxTokens) {
        int total = TokenEstimator.estimate(text);
        if (total <= maxTokens) {
            return text;
        }
        String[] lines = text.split("\n");
        StringBuilder kept = new StringBuilder();
        int used = 0;
        int keptLines = 0;
        int room = maxTokens - 40; // for the note
        for (String line : lines) {
            int t = TokenEstimator.estimate(line) + 1;
            if (used + t > room) {
                break;
            }
            kept.append(line).append('\n');
            used += t;
            keptLines++;
        }
        return kept + "[... %d of %d lines left out (about %d of %d tokens). Search for the part you need.]"
                .formatted(lines.length - keptLines, lines.length, total - used, total);
    }
}
