package com.agenticsystemdesign.supportagent.judge;

import java.util.List;

/**
 * The judge's decision on one condition. UNDECIDED: the judge failed or cited evidence that isn't in the packet; the
 * Resolution Service sends the case to a person.
 */
public record JudgeVerdict(String reviewId, Verdict verdict, List<String> citedEvidenceIds, String reasoning) {

    public enum Verdict { MEETS, NOT_MEETS, NEEDS_EVIDENCE, UNDECIDED }
}
