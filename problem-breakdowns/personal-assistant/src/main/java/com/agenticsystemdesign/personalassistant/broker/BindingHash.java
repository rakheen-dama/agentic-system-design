package com.agenticsystemdesign.personalassistant.broker;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/**
 * What an approval is bound to: SHA-256 over the action's kind and its exact parameters. The card shows it, the
 * user's decision names it, and the executor recomputes it from the stored parameters in the same conditional UPDATE
 * that starts the action, so an action whose parameters differ by one character from what the user saw never runs.
 *
 * <p>Canonical form: the kind, then each parameter in key order as {@code <len>:<key><len>:<value>}. The lengths make
 * it unambiguous: no choice of keys and values can make two different parameter sets read the same. Pure.
 */
public final class BindingHash {

    private BindingHash() {
    }

    public static String of(ActionKind kind, Map<String, String> params) {
        var canonical = new StringBuilder(kind.name());
        new TreeMap<>(params).forEach((key, value) -> canonical.append('\n')
                .append(key.length()).append(':').append(key)
                .append(value.length()).append(':').append(value));
        return HexFormat.of().formatHex(sha256(canonical.toString().getBytes(StandardCharsets.UTF_8)));
    }

    /** Exact match, compared in constant time. */
    public static boolean matches(String expected, String given) {
        return expected != null && given != null && MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every JVM has SHA-256
        }
    }
}
