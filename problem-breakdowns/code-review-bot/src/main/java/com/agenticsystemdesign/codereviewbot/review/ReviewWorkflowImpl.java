package com.agenticsystemdesign.codereviewbot.review;

import com.agenticsystemdesign.codereviewbot.review.ReviewActivities.State;
import com.agenticsystemdesign.codereviewbot.sandbox.Experiment;
import com.agenticsystemdesign.codereviewbot.sandbox.ExperimentActivities;
import com.agenticsystemdesign.codereviewbot.sandbox.ExperimentResult;
import com.agenticsystemdesign.codereviewbot.sandbox.Run;
import com.agenticsystemdesign.codereviewbot.snapshot.Side;
import com.agenticsystemdesign.codereviewbot.temporal.ActivityStubs;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.CanceledFailure;
import io.temporal.workflow.Async;
import io.temporal.workflow.CancellationScope;
import io.temporal.workflow.Promise;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.List;

/**
 * Prepare, investigate, verify every finding side by side, publish.
 *
 * <p>Guarantee: every review ends in a posted outcome. The investigation runs in a scope with a deadline; whatever
 * happens inside it (a limit, a failure, the deadline), the lines after it settle what was verified and publish, and
 * keep trying through an outage.
 * A crash repeats at most the step it interrupted: Temporal replays the finished ones.
 */
public class ReviewWorkflowImpl implements ReviewWorkflow {

    private final ReviewActivities work = ActivityStubs.slow(ReviewActivities.class);
    private final ReviewActivities records = ActivityStubs.records(ReviewActivities.class);
    private final ReviewActivities ending = ActivityStubs.persistent(ReviewActivities.class);
    private final PublishActivities publisher = ActivityStubs.persistent(PublishActivities.class);

    private final ExperimentActivities sandbox = ActivityStubs.sandboxed(ExperimentActivities.class,
            ExperimentActivities.TASK_QUEUE);

    private Limits limits;
    private long startedAt;

    @Override
    public Outcome review(String reviewId, Limits given) {
        limits = given;
        startedAt = Workflow.currentTimeMillis();
        boolean[] complete = {false};
        CancellationScope investigation = Workflow.newCancellationScope(() -> {
            work.prepare(reviewId);
            complete[0] = investigate(reviewId);
        });
        CancellationScope deadline = Workflow.newCancellationScope(() -> Workflow.newTimer(limits.hardTime())
                .thenApply(fired -> {
                    investigation.cancel("the review's time is up");
                    return null;
                }));
        deadline.run();
        try {
            investigation.run();
        } catch (ActivityFailure | CanceledFailure cutShort) {
            complete[0] = false;
        }
        deadline.cancel();
        ending.closeBudget(reviewId);
        return publisher.publish(reviewId, Outcome.of(complete[0], ending.settleVerdicts(reviewId)));
    }

    /** @return whether the reviewer and every verifier came to a conclusion */
    private boolean investigate(String reviewId) {
        boolean concluded = loop(reviewId, 0, limits.maxReviewerSteps());
        List<Promise<Boolean>> verifiers = records.findings(reviewId).stream()
                .map(finding -> Async.function(() -> loop(reviewId, finding, limits.maxVerifierSteps()))).toList();
        for (Promise<Boolean> verifier : verifiers) {
            try {
                concluded &= verifier.get();
            } catch (ActivityFailure | CanceledFailure broken) {
                concluded = false;     // the other verifiers' findings still count: wait for them
            }
        }
        return concluded;
    }

    /**
     * The agent loop: a model call, the tools it asked for, again, until it concludes. Near its last step, or past the
     * soft time limit, it is told to conclude; at the limit it ends whatever the model wants.
     */
    private boolean loop(String reviewId, int finding, int maxSteps) {
        int mistakes = 0;
        for (int step = 1; step <= maxSteps; step++) {
            boolean conclude = step >= maxSteps - 1 || elapsed().compareTo(limits.softTime()) > 0;
            State state = work.step(reviewId, finding, step, conclude);
            if (state == State.DONE || state == State.STOPPED) {
                return state == State.DONE;
            }
            if (state == State.EXPERIMENT) {
                records.recordExperiment(reviewId, finding, step, tryOut(reviewId, finding, step));
            }
            mistakes = state == State.MISTAKE ? mistakes + 1 : 0;
            if (mistakes >= limits.repairLimit()) {
                return false;
            }
        }
        return false;
    }

    /** No sandbox, or one that breaks, leaves the question open. It never ends the review. */
    private ExperimentResult tryOut(String reviewId, int finding, int step) {
        try {
            Experiment experiment = records.experiment(reviewId, finding, step);
            Promise<Run> base = Async.function(sandbox::run, experiment, Side.BASE);
            Promise<Run> head = Async.function(sandbox::run, experiment, Side.HEAD);
            Promise.allOf(base, head).get();
            return new ExperimentResult(base.get(), head.get());
        } catch (ActivityFailure e) {
            if (e.getCause() instanceof CanceledFailure) {
                throw e;   // the review's time is up
            }
            return ExperimentResult.notRun("the sandbox didn't answer");
        }
    }

    private Duration elapsed() {
        return Duration.ofMillis(Workflow.currentTimeMillis() - startedAt);
    }
}
