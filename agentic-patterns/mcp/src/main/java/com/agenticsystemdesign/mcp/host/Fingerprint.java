package com.agenticsystemdesign.mcp.host;

import io.modelcontextprotocol.modern.McpSchema.Tool;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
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

    /** Made when this host starts and never written anywhere: approvals don't survive a restart anyway. */
    private static final SecretKeySpec KEY = new SecretKeySpec(randomKey(), "HmacSHA256");

    private Fingerprint() { }

    /**
     * A value that is pinned but never shown, such as a token in a URL or an environment variable: an HMAC under this
     * host's own key, so that nobody who reads a card can compute it, not even for a short value such as an account name.
     */
    static String hidden(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(KEY);
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("every Java has HmacSHA256", e);
        }
    }

    private static byte[] randomKey() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return key;
    }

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
