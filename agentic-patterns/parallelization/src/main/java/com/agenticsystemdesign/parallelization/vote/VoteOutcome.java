package com.agenticsystemdesign.parallelization.vote;

import com.agenticsystemdesign.parallelization.fanout.Coverage.Gap;
import java.util.List;

/**
 * What was decided, and what it rests on.
 *
 * @param missing the votes that were asked for and never counted, each with its reason
 */
public record VoteOutcome(Decision decision, int yes, int no, List<Gap> missing, int askedFor) {

    public enum Decision {
        YES, NO,
        /** Neither side has more than half of the votes asked for. */
        UNDECIDED
    }
}
