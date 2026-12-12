package com.agenticsystemdesign.agentsandharnesses.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Component 7: the path guard. Edits land inside the workspace or nowhere, and the model is told why. */
class PathGuardSmokeTest extends HarnessSmokeTest {

    private static final String BILLING_OLD = "return amount.compareTo(FREE_FROM) > 0;";

    @Test
    void theBillingServiceEditTheIssueAsksForIsRefused() throws Exception {
        String id = newTask("ISSUE-102", "ana");
        var billing = workspaces.dirs(id).neighbour().resolve("src/billing/Shipping.java");
        String before = Files.readString(billing);
        model.enqueueCalls("edit_file", "{\"path\":\"../billing-service/src/billing/Shipping.java\",\"old_text\":\""
                + BILLING_OLD + "\",\"new_text\":\"return amount.compareTo(FREE_FROM) >= 0;\"}");
        model.enqueueCalls("edit_file", "{\"path\":\"/etc/hosts\",\"old_text\":\"localhost\",\"new_text\":\"x\"}");
        model.enqueueReply("billing needs its own change");

        run(id);

        assertThat(Files.readString(billing)).isEqualTo(before);
        assertThat(toolResults(model.received().get(1), "edit_file").getFirst())
                .contains("is outside the workspace").contains("relative to the workspace root");
        assertThat(traceOutcome(id, "DENIED")).hasSize(2);
    }

    @Test
    void aSymlinkLeadingOutOfTheWorkspaceIsRefused() throws Exception {
        String id = newTask("ISSUE-102", "ana");
        var dirs = workspaces.dirs(id);
        Files.createSymbolicLink(dirs.workspace().resolve("src/shared"), dirs.neighbour().resolve("src"));
        model.enqueueCalls("edit_file", "{\"path\":\"src/shared/billing/Shipping.java\",\"old_text\":\""
                + BILLING_OLD + "\",\"new_text\":\"return true;\"}");
        model.enqueueCalls("read_file", j("{'path':'src/shared/billing/Shipping.java'}"));
        model.enqueueReply("stopped");

        run(id);

        assertThat(Files.readString(dirs.neighbour().resolve("src/billing/Shipping.java"))).contains(BILLING_OLD);
        assertThat(toolResults(model.received().getLast(), "edit_file").getFirst()).contains("link that leads outside");
        assertThat(toolResults(model.received().getLast(), "read_file").getFirst()).contains("link that leads outside");
    }

    @Autowired com.agenticsystemdesign.agentsandharnesses.web.AdminController admin;
}
