package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.context.RunRecord.Entry;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Where the tool activity puts its results (the {@link ToolResults} seam).
 *
 * <p>Guarantee: one result per (run, seq), the first one, and a long result never reaches the prompt whole. A
 * result over {@code agent.context.artifact-threshold-chars} is stored as an artifact first, and the record's
 * excerpt is cut from the <i>stored</i> artifact, so a retry with a different result (a flaky test run) can never
 * leave an excerpt that disagrees with its artifact.
 */
@Component
public class RecordedToolResults implements ToolResults {

    private final RunRecord record;
    private final ArtifactStore artifacts;
    private final int thresholdChars;

    public RecordedToolResults(RunRecord record, ArtifactStore artifacts, AgentProperties properties) {
        this.record = record;
        this.artifacts = artifacts;
        this.thresholdChars = properties.context().artifactThresholdChars();
    }

    @Override
    public String record(String runId, int seq, String callId, String toolName, String output) {
        String result = output.replace('\0', '\uFFFD'); // Postgres text can't hold NUL (a binary file read)
        Entry entry;
        if (result.length() > thresholdChars) {
            String stored = artifacts.saveIfAbsent(runId, seq, result);
            String id = ArtifactStore.idFor(runId, seq);
            entry = Entry.toolResult(seq, callId, ArtifactStore.excerpt(id, toolName, stored, thresholdChars / 2), id);
        } else {
            entry = Entry.toolResult(seq, callId, result, null);
        }
        return record.append(runId, entry).content();
    }

    @Override
    public Optional<String> artifact(String runId, String artifactId) {
        return artifacts.find(runId, artifactId);
    }
}
