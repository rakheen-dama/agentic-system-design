package com.agenticsystemdesign.personalassistant.gateway;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Decides which turns go back to Claude with their signed thinking.
 *
 * <p>While a tool loop goes on, Claude should get the thinking of its earlier turns back, or it finishes the work
 * without its own reasoning. But each block is bound to what came before it: if the instructions, a tool or an earlier
 * message has changed since, the API refuses the request. Leaving thinking out is always allowed. So a turn keeps its
 * thinking only if everything sent before it is what was sent when Claude wrote it. A loop that only appends keeps all
 * of it; one that shortens its history or refreshes a status keeps what is still true, and never sends a request that
 * would be refused.
 *
 * @param messages the conversation to send, without the thinking that no longer fits
 * @param prefix   the fingerprint the answer's own thinking will be bound to
 */
record SignedThinking(List<Message> messages, String prefix) {

    static SignedThinking of(ModelRequest request) {
        MessageDigest sofar = sha256();
        for (ToolDefinition t : request.tools()) {
            add(sofar, t.name(), t.description(), String.valueOf(t.parameters()));
        }
        List<Message> messages = new ArrayList<>();
        for (Message m : request.messages()) {
            boolean fits = m.replay() != null && m.replay().prefix().equals(hex(sofar));
            Message sent = fits ? m : m.withReplay(null);
            messages.add(sent);
            add(sofar, m.role().name(), m.content(), m.toolCallId(), fits ? m.replay().content() : null);
            for (ToolCall c : m.toolCalls()) {
                add(sofar, c.id(), c.name(), c.rawArguments() != null ? c.rawArguments() : String.valueOf(c.arguments()));
            }
        }
        return new SignedThinking(List.copyOf(messages), hex(sofar));
    }

    /** Each part with its length, so that two different conversations can't read the same. */
    private static void add(MessageDigest digest, String... parts) {
        for (String part : parts) {
            byte[] bytes = part == null ? new byte[0] : part.getBytes(StandardCharsets.UTF_8);
            digest.update(ByteBuffer.allocate(4).putInt(part == null ? -1 : bytes.length).array());
            digest.update(bytes);
        }
    }

    private static String hex(MessageDigest digest) {
        try {
            return HexFormat.of().formatHex(((MessageDigest) digest.clone()).digest());
        } catch (CloneNotSupportedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
