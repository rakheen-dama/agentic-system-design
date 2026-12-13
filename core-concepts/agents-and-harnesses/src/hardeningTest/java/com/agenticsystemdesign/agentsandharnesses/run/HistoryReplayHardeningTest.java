package com.agenticsystemdesign.agentsandharnesses.run;

import static org.assertj.core.api.Assertions.assertThat;

import io.temporal.common.WorkflowExecutionHistory;
import io.temporal.testing.ReplayResults;
import io.temporal.testing.WorkflowReplayer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * H1: a change to workflow code must not break runs that are already in flight. A run waiting a week for approval
 * resumes on whatever code is deployed then, and Temporal rebuilds its state by replaying its history through that
 * code: if the code now makes different decisions (another activity, a timer moved, a step dropped), the run fails
 * with a non-determinism error. So recorded histories of representative runs live in test resources
 * ({@code histories/*.json}) and must replay on the current {@link AgentRunWorkflowImpl} and
 * {@link InvestigateWorkflowImpl}.
 *
 * <p>When a workflow change is <i>meant</i> to change the history, guard it with {@code Workflow.getVersion} so old
 * runs keep the old path, and keep the old histories. Re-record (and commit the new files beside the old ones) only
 * when no run of the old shape can still be open. To re-record, with Docker running:
 * <pre>
 *   RECORD_HISTORIES=true ./gradlew :core-concepts:agents-and-harnesses:hardeningTest --tests '*HistoryRecorder*' --rerun
 * </pre>
 * ({@link HistoryRecorder} runs the scenarios on the scripted model and writes them to
 * {@code src/hardeningTest/resources/histories/}.)
 */
class HistoryReplayHardeningTest {

    @Test
    void recordedHistoriesReplayOnTheCurrentWorkflowCode() throws Exception {
        List<WorkflowExecutionHistory> histories = new ArrayList<>();
        List<String> workflowIds = new ArrayList<>();
        for (Resource resource : new PathMatchingResourcePatternResolver()
                .getResources("classpath:" + HistoryRecorder.FOLDER + "/*.json")) {
            String workflowId = resource.getFilename().substring(0, resource.getFilename().length() - ".json".length());
            workflowIds.add(workflowId); // a child's id is derived from its parent's, so replay needs the real one
            histories.add(WorkflowExecutionHistory.fromJson(resource.getContentAsString(StandardCharsets.UTF_8),
                    workflowId));
        }
        assertThat(workflowIds).containsExactlyInAnyOrderElementsOf(HistoryRecorder.WORKFLOW_IDS);

        ReplayResults results = WorkflowReplayer.replayWorkflowExecutions(histories, false,
                AgentRunWorkflowImpl.class, InvestigateWorkflowImpl.class);

        assertThat(results.allErrors()).extracting(e -> e.workflowId + ": " + e.exception)
                .as("histories that no longer replay").isEmpty();
    }
}
