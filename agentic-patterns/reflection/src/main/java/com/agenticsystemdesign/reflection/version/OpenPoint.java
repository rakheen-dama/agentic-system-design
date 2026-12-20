package com.agenticsystemdesign.reflection.version;

import com.agenticsystemdesign.reflection.critic.Criterion;

/**
 * Something that judgement left open about a version. The quote isn't part of it: two quotes of one fault are one
 * point, and faults against two facts are two.
 */
public record OpenPoint(Kind kind, Criterion criterion, String factId) {

    public enum Kind { FINDING, UNPROVEN, NOT_REVIEWED }

    static final OpenPoint NOT_REVIEWED = new OpenPoint(Kind.NOT_REVIEWED, null, null);

    @Override
    public String toString() {
        return switch (kind) {
            case FINDING -> criterion + "(" + factId + ")";
            case UNPROVEN -> "UNPROVEN " + criterion + "(" + factId + ")";
            case NOT_REVIEWED -> "NOT_REVIEWED";
        };
    }
}
