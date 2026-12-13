package com.agenticsystemdesign.supportagent.resolution;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * What the customer's confirmation is bound to: SHA-256 of the action, the order, the item, the amount and the policy
 * version. The card the customer confirms carries it; a confirmation with any other hash (a stale card, a changed
 * amount, another item) moves nothing. Pure.
 */
public final class BindingHash {

    private BindingHash() {
    }

    public static String of(String actionId, String orderId, String itemId, BigDecimal amountUsd, String policyId,
                            int policyVersion) {
        String bound = String.join("|", actionId, orderId, itemId,
                amountUsd.setScale(2, RoundingMode.UNNECESSARY).toPlainString(), policyId,
                Integer.toString(policyVersion));
        return HexFormat.of().formatHex(sha256(bound.getBytes(StandardCharsets.UTF_8)));
    }

    /** Exact match, compared in constant time. */
    public static boolean matches(String expected, String given) {
        return expected != null && given != null && MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
    }

    static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every JVM has SHA-256
        }
    }
}
