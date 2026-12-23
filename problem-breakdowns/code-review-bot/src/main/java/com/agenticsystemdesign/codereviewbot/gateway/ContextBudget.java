package com.agenticsystemdesign.codereviewbot.gateway;

/**
 * One role's context budget, from its model profile. There is no compaction here: a loop that nears its window is told
 * to conclude, which keeps the prompt's prefix stable and cached (context-engineering builds compaction in depth).
 *
 * @param contextWindow input plus reply must fit this (Ollama's {@code num_ctx})
 * @param replyTokens   output room one call reserves (its max_tokens, thinking included)
 */
public record ContextBudget(int contextWindow, int replyTokens) {

    public ContextBudget {
        if (replyTokens <= 0 || replyTokens >= contextWindow) {
            throw new IllegalArgumentException("context budget needs 0 < reply-tokens < context-window, got %d and %d"
                    .formatted(replyTokens, contextWindow));
        }
    }
}
