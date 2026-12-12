package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.context.RunRecord.Entry;
import java.util.List;

/**
 * When older exchanges are folded into a progress note. A fold rewrites the prompt after the prefix, so the
 * provider's cache misses from there once: it has to pay for itself. All three must hold:
 * <ol>
 *   <li>the prompt (estimate x calibration) is past {@code compactAt} of the window;</li>
 *   <li>at least {@code minTurnsLeft} turns remain (this one included) to earn the cache miss back;</li>
 *   <li>folding frees at least {@code minGain} of the window (a small fold would recur next turn).</li>
 * </ol>
 * The newest {@code keepRecent} exchanges always stay verbatim, and a fold boundary sits just before an assistant
 * message, so a tool call and its results are never split. Pure: the same inputs give the same answer anywhere.
 */
record FoldRule(double compactAt, int minTurnsLeft, double minGain, int keepRecent, int window, int maxTurns) {

    /** The seq through which a fold would go now: just before the oldest kept exchange, or 0 if none qualifies. */
    int boundary(List<Entry> history) {
        List<Integer> replies = history.stream().filter(e -> e.role() == RunRecord.Role.ASSISTANT)
                .map(Entry::seq).toList();
        return replies.size() <= keepRecent ? 0 : replies.get(replies.size() - keepRecent) - 1;
    }

    boolean worthFolding(int tokensNow, int tokensFolded, double calibration, int turn) {
        boolean overThreshold = tokensNow * calibration > compactAt * window;
        boolean turnsToEarnItBack = maxTurns - turn + 1 >= minTurnsLeft;
        boolean gainsEnough = (tokensNow - tokensFolded) * calibration >= minGain * window;
        return overThreshold && turnsToEarnItBack && gainsEnough;
    }
}
