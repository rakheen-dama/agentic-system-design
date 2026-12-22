package com.agenticsystemdesign.humanintheloop.desk;

import com.agenticsystemdesign.humanintheloop.card.Decision;
import com.agenticsystemdesign.humanintheloop.card.Proposal;
import io.temporal.activity.ActivityInterface;
import java.util.List;

/** What the workflow asks the rest of the app to do. Everything but the agent's turn may run again after a crash. */
public final class DeskSteps {

    private DeskSteps() { }

    @ActivityInterface
    public interface Agent {
        /** One model call. Never repeated by Temporal: a second one would be spent behind the budget's back. */
        Turn next(DeskRequest request, int turn, List<Turn.Told> soFar);
    }

    @ActivityInterface
    public interface Assess {
        Assessment assess(String runId, String proposalId, Turn.Call call);

        /** The next version: the same parameters on the facts as they are now. */
        Proposal reassess(Proposal proposal);
    }

    /** @param error what is wrong with the call, for the agent; the proposal is null then */
    public record Assessment(Proposal proposal, String error) { }

    @ActivityInterface
    public interface Execute {
        /** It is told which version, not what to do: that is read from the version that was decided on. */
        Execution execute(String proposalId, int version);
    }

    /** @param result what happened, or null; @param refused why the order's own records refused it */
    public record Execution(String result, String refused) { }

    @ActivityInterface
    public interface Records {
        /** @param expiresAt for a version that waits on a card, else null */
        void propose(Proposal proposal, Long expiresAt);

        void decide(Decision decision);

        /** @param reply the draft, or the reason if the run was stopped */
        void finish(String runId, boolean done, String reply);
    }
}
