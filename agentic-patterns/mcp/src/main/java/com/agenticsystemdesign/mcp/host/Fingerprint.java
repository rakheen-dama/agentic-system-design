package com.agenticsystemdesign.mcp.host;

import io.modelcontextprotocol.modern.McpSchema.Tool;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * One exact tool definition on one server, as a SHA-256. Every field of the SDK's {@code Tool} goes in, also what the
 * model never reads: the person who approved it saw it. (Fields that the SDK doesn't know are dropped as it reads them.) Only the order of keys doesn't count, because a server may
 * list them in another order each time it starts.
 */
public final class Fingerprint {

    private static final JsonMapper CANONICAL = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(JsonWriteFeature.ESCAPE_NON_ASCII) // plain ASCII, so encoding it can't make two texts the same
            .build();

    private Fingerprint() { }

    /**
     * @param id     our own id for the server, so that two servers at one address never share an approval
     * @param server how we reach it: its URL or command line, never the name that it gives itself
     */
    public static String of(String id, String server, Tool tool) {
        String json = CANONICAL.writeValueAsString(Map.of("id", id, "server", server, "tool", tool));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(json.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java has SHA-256", e);
        }
    }
}
