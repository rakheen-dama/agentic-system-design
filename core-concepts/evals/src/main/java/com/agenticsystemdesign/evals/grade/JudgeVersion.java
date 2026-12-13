package com.agenticsystemdesign.evals.grade;

import com.agenticsystemdesign.evals.gateway.ModelRef;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Exactly which judge produced a grade. Calibration is recorded against {@link #id()}: change the model, the
 * rubric's text, the temperature or the number of votes, and the id changes, so the judge is uncalibrated again
 * until it is checked against the human labels (the lesson: "if you change the judge model or its rubric later,
 * check that agreement again").
 */
public record JudgeVersion(ModelRef model, String rubricId, String rubricText, double temperature, int votes) {

    /** {@code judge:<rubricId>@<hash>}. */
    public String id() {
        String canonical = String.join("\n", model.provider(), model.model(), rubricId, rubricText,
                String.format(Locale.ROOT, "%.3f", temperature), Integer.toString(votes));
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return "judge:" + rubricId + "@" + HexFormat.of().formatHex(d).substring(0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
