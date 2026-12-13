package com.agenticsystemdesign.evals.online;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Which version a customer sees in an experiment: a hash, not a coin flip, so the same customer lands in the same
 * arm on every conversation (no state to store or lose), and a new experiment id reshuffles everyone.
 */
public final class Bucketing {

    public enum Arm { BASELINE, CANDIDATE }

    private Bucketing() {
    }

    /** CANDIDATE for about {@code candidatePct} percent of customers, always the same ones for one experiment. */
    public static Arm arm(String experimentId, String customerId, int candidatePct) {
        if (candidatePct < 0 || candidatePct > 100) {
            throw new IllegalArgumentException("candidatePct must be 0..100, not " + candidatePct);
        }
        return bucket(experimentId, customerId) < candidatePct ? Arm.CANDIDATE : Arm.BASELINE;
    }

    /** 0..99: the first 8 bytes of sha256(experimentId + ":" + key), unsigned, mod 100. */
    public static int bucket(String experimentId, String key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((experimentId + ":" + key).getBytes(StandardCharsets.UTF_8));
            return (int) Long.remainderUnsigned(ByteBuffer.wrap(digest, 0, 8).getLong(), 100);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
