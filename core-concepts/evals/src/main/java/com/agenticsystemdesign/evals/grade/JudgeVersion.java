package com.agenticsystemdesign.evals.grade;

import com.agenticsystemdesign.evals.gateway.ModelRef;
import com.agenticsystemdesign.evals.seed.Hashes;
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
        return "judge:" + rubricId + "@" + Hashes.sha256(canonical).substring(0, 8);
    }
}
