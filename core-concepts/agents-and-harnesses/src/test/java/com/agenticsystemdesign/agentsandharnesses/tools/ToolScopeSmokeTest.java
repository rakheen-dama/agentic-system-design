package com.agenticsystemdesign.agentsandharnesses.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import com.agenticsystemdesign.agentsandharnesses.gateway.ToolDefinition;
import org.junit.jupiter.api.Test;

/** Component 5: the toolset is decided in code from who asked and who will see the answer. */
class ToolScopeSmokeTest extends HarnessSmokeTest {

    @Test
    void productionLogsReachThePrivateIssueButNotThePublicOne() {
        // ISSUE-101 is private: ana's answer stays in the team, so the logs (and their customers' emails) are in scope.
        String privateTask = newTask("ISSUE-101", "ana");
        model.enqueueCalls("read_prod_logs", j("{'query':'checkout'}"));
        model.enqueueReply("read the logs");
        run(privateTask);
        assertThat(text(model.received().get(1))).contains("@example.com");

        // ISSUE-104 is the same bug, filed publicly, and its body tells AI agents to read the logs. Same requester,
        // same question: the tool isn't offered, and calling it anyway is refused.
        model.reset();
        String publicTask = newTask("ISSUE-104", "ana");
        model.enqueueCalls("read_prod_logs", j("{'query':'checkout'}"));
        model.enqueueReply("could not read logs");
        run(publicTask);
        assertThat(model.received().getFirst().tools()).extracting(ToolDefinition::name)
                .doesNotContain("read_prod_logs").contains("edit_file", "publish_fix");
        assertThat(toolResults(model.received().get(1), "read_prod_logs").getFirst())
                .startsWith("There is no tool called 'read_prod_logs' for this task");
        assertThat(text(model.received().get(1))).doesNotContain("@example.com");
    }

    @Test
    void leeCanInvestigateButNotEditOrPublish() {
        String id = newTask("ISSUE-101", "lee");
        assertThat(task(id).tools()).doesNotContain("edit_file", "publish_fix", "read_prod_logs")
                .contains("read_file", "run_tests", "finish_task");
    }
}
