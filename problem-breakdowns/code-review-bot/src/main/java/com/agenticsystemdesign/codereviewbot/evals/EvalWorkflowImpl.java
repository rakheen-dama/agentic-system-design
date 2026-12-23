package com.agenticsystemdesign.codereviewbot.evals;

import com.agenticsystemdesign.codereviewbot.review.Outcome;
import com.agenticsystemdesign.codereviewbot.review.ReviewWorkflow;
import com.agenticsystemdesign.codereviewbot.temporal.ActivityStubs;
import io.temporal.failure.ChildWorkflowFailure;
import io.temporal.workflow.Async;
import io.temporal.workflow.ChildWorkflowOptions;
import io.temporal.workflow.Promise;
import io.temporal.workflow.Workflow;
import java.util.ArrayList;
import java.util.List;

public class EvalWorkflowImpl implements EvalWorkflow {

    private final EvalActivities evals = ActivityStubs.records(EvalActivities.class);

    @Override
    public void run(String runId, int parallel, ReviewWorkflow.Limits limits) {
        while (true) {
            List<String> batch = evals.nextTrials(runId, parallel);
            if (batch.isEmpty()) {
                break;
            }
            List<Promise<Outcome>> reviews = new ArrayList<>();
            for (String review : batch) {
                var child = Workflow.newChildWorkflowStub(ReviewWorkflow.class,
                        ChildWorkflowOptions.newBuilder().setWorkflowId(review).build());
                reviews.add(Async.function(child::review, review, limits));
            }
            for (int i = 0; i < reviews.size(); i++) {
                try {
                    reviews.get(i).get();
                } catch (ChildWorkflowFailure e) {
                    evals.giveUp(batch.get(i));     // counted as incomplete, and never tried again
                }
            }
        }
        evals.finish(runId);
    }
}
