package com.agenticsystemdesign.agentsandharnesses.context;

import static com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.JDBC;
import static com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.newRunId;
import static com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.properties;
import static com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.text;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Hardening, not the lesson (C14 tells that): the artifact threshold is exact, an artifact belongs to its run, and a
 * retried tool activity with a different result changes neither the artifact nor its excerpt.
 */
class ArtifactHardeningTest {

    private final RunRecord record = new RunRecord(JDBC);
    private final ToolResults results = new RecordedToolResults(record, new ArtifactStore(JDBC), properties());

    @Test
    void aResultOverTheThresholdBecomesAnArtifactWithAnExcerpt() {
        String runId = newRunId();
        String atThreshold = text(2_400);
        String testLog = IntStream.rangeClosed(1, 200)
                .mapToObj(i -> i == 120 ? "FAIL checkout.discount_save10: expected 90.00 but was -895.01"
                        : "ok   case " + i + " passed in 3 ms")
                .collect(Collectors.joining("\n"));

        String small = results.record(runId, 2, "call_1_1", "read_file", atThreshold);
        String excerpt = results.record(runId, 4, "call_2_1", "run_tests", testLog);
        String retried = results.record(runId, 4, "call_2_1", "run_tests", testLog.replace("FAIL", "ok  "));

        assertThat(small).isEqualTo(atThreshold);
        assertThat(results.record(runId, 6, "call_3_1", "read_file", "PK\0\0binary")).isEqualTo("PK\uFFFD\uFFFDbinary");
        assertThat(record.at(runId, 2).orElseThrow().artifactId()).isNull();

        String id = runId + ":4";
        assertThat(excerpt).startsWith("[artifact ref=\"" + id + "\": the run_tests result is 200 lines")
                .contains("1| ok   case 1 passed", "120| FAIL checkout.discount_save10", "200| ok   case 200")
                .doesNotContain("50| ok");
        assertThat(excerpt.length()).isLessThanOrEqualTo(1_200 + 200);
        assertThat(record.at(runId, 4).orElseThrow().artifactId()).isEqualTo(id);
        assertThat(results.artifact(runId, id)).contains(testLog);
        assertThat(results.artifact("someone-elses-run", id)).isEmpty();

        assertThat(retried).as("the first result stays, artifact and excerpt alike").isEqualTo(excerpt);
        assertThat(results.artifact(runId, id)).contains(testLog);
    }
}
