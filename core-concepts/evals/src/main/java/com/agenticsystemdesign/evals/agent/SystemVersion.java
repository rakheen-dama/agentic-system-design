package com.agenticsystemdesign.evals.agent;

import com.agenticsystemdesign.evals.gateway.ModelRef;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * One version of the support agent: everything that changes its behaviour. Its id is a hash of all of it, the
 * prompt's text included, so editing a prompt file makes a new version and results never mix silently.
 *
 * @param name       a label (v1-baseline, v2-payment-result, ...); the id, not the name, identifies results
 * @param promptText the system prompt, read from {@code prompts/<promptId>.md}
 * @param policyTopK how many policy documents {@code search_policy} returns
 * @param think      whether the model may reason before answering
 */
public record SystemVersion(String name, String description, ModelRef model, String promptId, String promptText,
                            int policyTopK, boolean think) {

    /** {@code name@hash}, e.g. {@code v1-baseline@3f9a0c1e}. */
    public String id() {
        String canonical = String.join("\n", model.provider(), model.model(), promptId, promptText,
                Integer.toString(policyTopK), Boolean.toString(think));
        return name + "@" + sha256(canonical).substring(0, 8);
    }

    static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
