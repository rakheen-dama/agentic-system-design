package com.agenticsystemdesign.agentsandharnesses.publish;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.SortedMap;

/**
 * The one definition of a snapshot's hash, shared by the snapshot store (WP5) and the verifier (WP4), which
 * recomputes it before it trusts a snapshot. Each field is length-prefixed, so no two trees share a hash by
 * concatenation.
 */
public final class SnapshotHash {

    private SnapshotHash() {
    }

    public static String of(String baseRevision, SortedMap<String, String> files) {
        MessageDigest sha256;
        try {
            sha256 = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        field(sha256, baseRevision);
        files.forEach((path, content) -> {
            field(sha256, path);
            field(sha256, content);
        });
        return HexFormat.of().formatHex(sha256.digest());
    }

    private static void field(MessageDigest sha256, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        sha256.update((bytes.length + ":").getBytes(StandardCharsets.US_ASCII));
        sha256.update(bytes);
    }
}
