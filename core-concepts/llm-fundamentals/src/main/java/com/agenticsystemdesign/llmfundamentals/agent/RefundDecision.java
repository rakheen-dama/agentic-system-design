package com.agenticsystemdesign.llmfundamentals.agent;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.List;

/** The model's reply, as the schema in {@code schemas/refund-decision.schema.json} shapes it. */
public record RefundDecision(@NotNull Decision decision, @NotBlank String answer, String citedClauseId,
                             String quote) {

    public enum Decision { APPROVE, DENY, ESCALATE }

    /** A decision needs evidence; an escalation doesn't. */
    static List<String> check(RefundDecision d) {
        List<String> errors = new ArrayList<>();
        if (d.decision() != Decision.ESCALATE) {
            if (d.citedClauseId() == null || d.citedClauseId().isBlank()) {
                errors.add("citedClauseId is required for " + d.decision());
            }
            if (d.quote() == null || d.quote().isBlank()) {
                errors.add("quote is required for " + d.decision());
            }
        }
        return errors;
    }
}
