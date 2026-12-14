package com.agenticsystemdesign.incidentinvestigationagent.investigation;

/**
 * What ran an investigation, frozen at intake ({@code investigations.version}): the model profile and whether the
 * verifier step runs. The evals compare versions on the same cases. Written {@code mixed+verifier} or {@code mixed}.
 */
public record InvestigationVersion(String profile, boolean verifier) {

    private static final String VERIFIER = "+verifier";

    public static InvestigationVersion parse(String text) {
        return text.endsWith(VERIFIER)
                ? new InvestigationVersion(text.substring(0, text.length() - VERIFIER.length()), true)
                : new InvestigationVersion(text, false);
    }

    @Override
    public String toString() {
        return verifier ? profile + VERIFIER : profile;
    }
}
