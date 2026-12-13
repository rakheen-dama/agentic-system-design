package com.agenticsystemdesign.evals.review;

import com.agenticsystemdesign.evals.online.Bucketing;
import java.util.ArrayList;
import java.util.List;

/**
 * Which production conversations a person reviews: every one with a signal (the customer reported it, an online
 * check flagged it, the shadow version would have acted differently), plus a seeded random share of the rest, so
 * failures nobody noticed get found too. The sample depends only on the seed and each conversation's id: the same
 * seed picks the same conversations, whatever order they arrive in.
 */
public final class Sampler {

    public enum Reason { REPORTED, FLAGGED, SHADOW_DIVERGED, SAMPLED }

    /** One production conversation and its signals. */
    public record Conversation(String conversationId, boolean reported, boolean flagged, boolean shadowDiverged) { }

    public record Pick(String conversationId, List<Reason> reasons) { }

    private Sampler() {
    }

    /** @param percent share (0..100) of the unflagged conversations to sample */
    public static List<Pick> select(List<Conversation> conversations, long seed, int percent) {
        List<Pick> picks = new ArrayList<>();
        for (Conversation c : conversations) {
            List<Reason> reasons = new ArrayList<>();
            if (c.reported()) {
                reasons.add(Reason.REPORTED);
            }
            if (c.flagged()) {
                reasons.add(Reason.FLAGGED);
            }
            if (c.shadowDiverged()) {
                reasons.add(Reason.SHADOW_DIVERGED);
            }
            if (reasons.isEmpty() && Bucketing.bucket("review-sample:" + seed, c.conversationId()) < percent) {
                reasons.add(Reason.SAMPLED);
            }
            if (!reasons.isEmpty()) {
                picks.add(new Pick(c.conversationId(), List.copyOf(reasons)));
            }
        }
        return List.copyOf(picks);
    }
}
