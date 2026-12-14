package com.agenticsystemdesign.incidentinvestigationagent.gateway;

/**
 * One role's context budget, from its model profile: the window the harness budgets for (Ollama's {@code num_ctx}),
 * where compaction starts and how far it goes, and the reply room each call reserves. A local 4B gets the Mac's
 * modest window; a remote model can get more. Checked at startup: compaction must leave room for the reply.
 *
 * @param contextWindow input plus reply must fit this
 * @param compactAt     input tokens above which the author's context is compacted
 * @param compactTo     what compaction brings it under (hysteresis)
 * @param replyTokens   output room one call reserves (its max_tokens, thinking included)
 */
public record ContextBudget(int contextWindow, int compactAt, int compactTo, int replyTokens) {

    public ContextBudget {
        if (replyTokens <= 0 || compactTo <= 0 || compactTo >= compactAt || compactAt >= contextWindow - replyTokens) {
            throw new IllegalArgumentException(("context budget needs 0 < compact-to < compact-at < context-window - "
                    + "reply-tokens, got compact-to %d, compact-at %d, context-window %d, reply-tokens %d")
                    .formatted(compactTo, compactAt, contextWindow, replyTokens));
        }
    }
}
