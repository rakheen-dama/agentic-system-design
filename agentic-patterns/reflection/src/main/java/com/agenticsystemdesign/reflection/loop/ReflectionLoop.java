package com.agenticsystemdesign.reflection.loop;

import com.agenticsystemdesign.reflection.brief.Brief;
import com.agenticsystemdesign.reflection.check.CodeChecks;
import com.agenticsystemdesign.reflection.check.CodeFailure;
import com.agenticsystemdesign.reflection.critic.Critic;
import com.agenticsystemdesign.reflection.critic.Review;
import com.agenticsystemdesign.reflection.critic.ReviewPacket;
import com.agenticsystemdesign.reflection.gateway.ModelException;
import com.agenticsystemdesign.reflection.run.LimitException;
import com.agenticsystemdesign.reflection.run.Run;
import com.agenticsystemdesign.reflection.version.StopReason;
import com.agenticsystemdesign.reflection.version.StopRule;
import com.agenticsystemdesign.reflection.version.VersionHistory;
import com.agenticsystemdesign.reflection.write.Reviser;
import com.agenticsystemdesign.reflection.write.RevisionOrder;
import com.agenticsystemdesign.reflection.write.Writer;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Draft, check, criticise, revise, until {@link StopRule} says stop. Three model roles, none of which decides anything:
 * code checks first, code picks the best version, code writes the instructions, and code ends the run.
 */
@Component
public class ReflectionLoop {

    private final Writer writer;
    private final Critic critic;
    private final Reviser reviser;

    public ReflectionLoop(Writer writer, Critic critic, Reviser reviser) {
        this.writer = writer;
        this.critic = critic;
        this.reviser = reviser;
    }

    /**
     * Returns the best version, never just the last one. From the first draft on there is always something to return,
     * so a refused or failed call ends the run instead of failing it.
     *
     * @param startDraft the first draft, or null to have it written
     * @throws LimitException when the call for the first draft was refused
     * @throws ModelException when the call for the first draft failed
     */
    public RunReport run(Run run, Brief brief, String startDraft) {
        String draft = startDraft != null ? startDraft : writer.write(run, brief);
        VersionHistory history = new VersionHistory();
        StopReason stop;
        try {
            stop = improve(run, brief, history, draft);
        } catch (LimitException e) {
            stop = StopReason.LIMIT;
        } catch (ModelException e) {
            stop = StopReason.MODEL_FAILED;
        }
        run.record("STOPPED", Map.of("reason", stop, "kept", history.best().number()));
        return RunReport.of(run, "REFLECT", history, history.best(), stop);
    }

    private StopReason improve(Run run, Brief brief, VersionHistory history, String draft) {
        judge(run, brief, history, draft);
        for (int revision = 1; revision <= StopRule.MAX_REVISIONS; revision++) {
            Optional<StopReason> stop = StopRule.check(history);
            if (stop.isPresent()) {
                return stop.get();
            }
            judge(run, brief, history, reviser.revise(run, RevisionOrder.of(brief, history)));
        }
        return StopRule.check(history).orElseThrow();
    }

    /** Code first: the critic is asked only about a version that code has nothing against. */
    private void judge(Run run, Brief brief, VersionHistory history, String text) {
        Set<CodeFailure> failures = CodeChecks.check(brief, text);
        Review review = Review.NONE;
        try {
            if (failures.isEmpty()) {
                review = critic.review(run, ReviewPacket.of(brief, text));
            }
        } finally { // a version whose review failed is still a version: it counts as not reviewed
            history.add(text, failures, review);
            run.record("VERSION", Map.of("number", history.versions().size(), "failures", failures.toString(),
                    "findings", review.findings().size(), "best", history.best().number()));
        }
        if (review.failure() != null) {
            throw review.failure();
        }
    }
}
