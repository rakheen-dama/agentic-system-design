package com.agenticsystemdesign.parallelization.vote;

import com.agenticsystemdesign.parallelization.vote.VoteOutcome.Decision;

/** The same ballots counted without the pattern, for the demo only: a majority of whoever came back. */
public final class NaiveVote {

    private NaiveVote() { }

    public static Decision amongSurvivors(int yes, int no) {
        return yes > no ? Decision.YES : no > yes ? Decision.NO : Decision.UNDECIDED;
    }
}
