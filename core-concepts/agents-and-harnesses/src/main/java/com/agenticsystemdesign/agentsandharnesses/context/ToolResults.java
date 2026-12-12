package com.agenticsystemdesign.agentsandharnesses.context;

import java.util.Optional;

/**
 * Seam between the tool activity (tools package, WP3) and the run record (WP2): where tool results go. Results never
 * travel through workflow history; the workflow only sees a {@code ToolOutcome}.
 */
public interface ToolResults {

    /**
     * Records a tool result at its seq. Idempotent: a retry with the same (runId, seq) changes nothing and returns
     * what was recorded the first time. A result longer than {@code agent.context.artifact-threshold-chars} is stored
     * as an artifact (id {@code runId:seq}); the record holds an excerpt and the reference.
     *
     * @return the text the model will see for this result
     */
    String record(String runId, int seq, String callId, String toolName, String result);

    /** An artifact's full content, only if it belongs to {@code runId}. */
    Optional<String> artifact(String runId, String artifactId);
}
