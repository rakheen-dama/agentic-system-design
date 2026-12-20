package com.agenticsystemdesign.parallelization.vote;

import com.agenticsystemdesign.parallelization.fanout.BranchResult;
import com.agenticsystemdesign.parallelization.fanout.BranchResult.Done;
import com.agenticsystemdesign.parallelization.fanout.Coverage;
import com.agenticsystemdesign.parallelization.vote.VoteOutcome.Decision;
import com.agenticsystemdesign.parallelization.vote.Voter.Ballot;
import java.util.List;

/**
 * Combines votes: they all answer the same question, so a missing one only makes the sample smaller, and the decision
 * can stand without it. What it can't do is vote: the majority is counted against the votes <em>asked for</em>. Counted
 * against the votes received, two calls that happened to survive would be "unanimous".
 *
 * <p>Compare {@code ReviewAggregator}, where a missing section is a hole nothing else can fill.
 */
public final class Majority {

    private Majority() { }

    /** @param asked the ids of the votes asked for, whatever came back */
    public static VoteOutcome decide(List<String> asked, List<BranchResult<Ballot>> results) {
        int yes = count(results, true);
        int no = count(results, false);
        int needed = asked.size() / 2 + 1;
        Decision decision = yes >= needed ? Decision.YES : no >= needed ? Decision.NO : Decision.UNDECIDED;
        return new VoteOutcome(decision, yes, no, Coverage.of(asked, results, needed).gaps(), asked.size());
    }

    private static int count(List<BranchResult<Ballot>> results, boolean yes) {
        int count = 0;
        for (BranchResult<Ballot> result : results) {
            if (result instanceof Done<Ballot> done && done.value().yes() == yes) {
                count++;
            }
        }
        return count;
    }
}
