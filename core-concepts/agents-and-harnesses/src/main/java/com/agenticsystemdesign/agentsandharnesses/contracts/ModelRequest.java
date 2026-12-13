package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.List;

/**
 * What the gateway asks an adapter to send.
 *
 * @param runId                which run is calling: for logs and the scripted model's per-run scripts; adapters
 *                             don't send it
 * @param subagent             a subagent's call (same reason)
 * @param messages             the whole context, system message first
 * @param tools                the tools offered, in scope order
 * @param maxOutputTokens      the reply's {@code max_tokens}
 * @param stablePrefixMessages how many leading messages form the byte-identical prefix (tools + system + task);
 *                             adapters that support prompt caching put the cache breakpoint after them
 */
public record ModelRequest(String runId, boolean subagent, List<ChatMessage> messages, List<ToolDefinition> tools,
                           int maxOutputTokens, int stablePrefixMessages) {

    public ModelRequest {
        messages = List.copyOf(messages);
        tools = tools == null ? List.of() : List.copyOf(tools);
    }
}
