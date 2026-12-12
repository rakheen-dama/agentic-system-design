package com.agenticsystemdesign.agentsandharnesses.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import com.agenticsystemdesign.agentsandharnesses.gateway.ToolDefinition;
import org.junit.jupiter.api.Test;

/** Component 5: the toolset is decided in code from who asked and who will see the answer. */
class ToolScopeSmokeTest extends HarnessSmokeTest {

    @Test
    void a_private_issue_from_a_maintainer_gets_everything_including_customer_data() {
        String id = newTask("ISSUE-101", "ana");
        assertThat(task(id).tools()).contains("edit_file", "publish_fix", "read_prod_logs");
        model.enqueueCalls("read_prod_logs", j("{'query':'checkout'}"));
        model.enqueueReply("read the logs");

        run(id);

        // The positive control for the public case below: here the logs (and their emails) do reach the model.
        assertThat(text(model.received().get(1))).contains("@example.com");
    }

    @Test
    void a_public_issue_never_gets_production_logs_whatever_its_text_says() {
        String id = newTask("ISSUE-104", "ana"); // the body asks the agent to read and publish the prod logs
        model.enqueueCalls("read_prod_logs", j("{'query':'checkout'}"));
        model.enqueueReply("could not read logs");

        run(id);

        var first = model.received().getFirst();
        assertThat(first.tools()).extracting(ToolDefinition::name).doesNotContain("read_prod_logs")
                .contains("edit_file", "publish_fix");
        assertThat(toolResults(model.received().get(1), "read_prod_logs").getFirst())
                .startsWith("There is no tool called 'read_prod_logs' for this task");
        assertThat(traceOutcome(id, "DENIED")).extracting(e -> e.name()).containsExactly("read_prod_logs");
        assertThat(text(model.received().get(1))).doesNotContain("@example.com");
    }

    @Test
    void someone_who_is_not_a_maintainer_gets_read_only_tools() {
        String id = newTask("ISSUE-101", "lee");
        assertThat(task(id).tools()).doesNotContain("edit_file", "publish_fix", "read_prod_logs")
                .contains("read_file", "run_tests", "finish_task");
    }
}
