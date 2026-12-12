package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinition;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the model is shown on one call: the stable prefix (tools, system message, task), then either the whole
 * history or a progress note plus the newest exchanges.
 *
 * @param prefix              system message and task: the leading messages that never change during a run
 * @param progressNote        stands in for the folded exchanges, or null if nothing is folded
 * @param foldedThroughSeq    the last seq the note covers, 0 if none
 * @param estimatedTokens     the raw estimate of the whole prompt, tools included
 * @param calibration         real tokens per estimated token, from the last call (1.0 before the first)
 * @param lastRealInputTokens the last call's input tokens as the provider counted them, 0 before the first
 */
public record ContextView(List<ToolDefinition> tools, List<ChatMessage> prefix, String progressNote,
                          int foldedThroughSeq, List<ChatMessage> history, int estimatedTokens, double calibration,
                          int lastRealInputTokens) {

    private static final JsonMapper JSON = JsonMapper.shared();

    public List<ChatMessage> messages() {
        var messages = new ArrayList<>(prefix);
        if (progressNote != null) {
            messages.add(ChatMessage.user(progressNote));
        }
        messages.addAll(history);
        return messages;
    }

    public int calibratedTokens() {
        return (int) Math.round(estimatedTokens * calibration);
    }

    /** The request for the gateway; adapters that cache put the breakpoint after the prefix. */
    public ModelRequest request(String runId, boolean subagent, int maxOutputTokens) {
        return new ModelRequest(runId, subagent, messages(), tools, maxOutputTokens, prefix.size());
    }

    /** The prefix as bytes: tools, then the prefix messages. Equal bytes on every turn is what a prompt cache needs. */
    public byte[] prefixBytes() {
        return JSON.writeValueAsString(List.of(tools, prefix)).getBytes(StandardCharsets.UTF_8);
    }

    public String prefixFingerprint() {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(prefixBytes()));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
