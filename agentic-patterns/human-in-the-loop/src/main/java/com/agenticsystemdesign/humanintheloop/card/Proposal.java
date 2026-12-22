package com.agenticsystemdesign.humanintheloop.card;

import com.agenticsystemdesign.humanintheloop.card.Decision.Kind;
import com.agenticsystemdesign.humanintheloop.policy.Facts;
import com.agenticsystemdesign.humanintheloop.policy.Level;
import com.agenticsystemdesign.humanintheloop.policy.Verdict;
import java.util.Map;

/**
 * One version of something the agent wants to do. A version never changes: an edit, or new facts, make the next one. So
 * a yes to a number is a yes to what was on the card.
 *
 * @param facts  what the verdict was based on; the executor only runs the action while they still hold
 * @param why    the agent's reason, a claim
 * @param madeBy who made this version; a person keeps their role, so that the policy knows whom it needn't ask again
 * @param reason what the last person who changed it wrote, for the agent
 */
public record Proposal(String runId, String id, int version, String action, Map<String, String> params, Facts facts,
                       Verdict verdict, String why, Person madeBy, String reason) {

    /** Whether somebody has to look at this version: not if the person who made it could have said yes to it. */
    public boolean asks() {
        return verdict.level().asks() && !madeBy.covers(verdict.role());
    }

    /** The decision on a version that nobody is asked about. An editor comes first: a small edit is still theirs. */
    public Decision decidedWithoutCard() {
        if (verdict.level() == Level.NEVER) {
            return new Decision(id, version, Kind.FORBID, Person.POLICY, verdict.rule(), null);
        }
        return new Decision(id, version, Kind.APPROVE, madeBy.role() != null ? madeBy : Person.POLICY, null, null);
    }

    public Proposal judged(Verdict verdict) {
        return new Proposal(runId, id, version, action, params, facts, verdict, why, madeBy, reason);
    }

    /** The version a person made out of this one. */
    public Proposal edited(Map<String, String> params, Facts facts, Verdict verdict, Person editor, String reason) {
        return new Proposal(runId, id, version + 1, action, params, facts, verdict, why, editor, reason);
    }

    /** The same parameters on new facts. Nobody has said yes to those, so this version has no editor. */
    public Proposal reassessed(Facts facts, Verdict verdict) {
        return new Proposal(runId, id, version + 1, action, params, facts, verdict, why, Person.POLICY, reason);
    }
}
