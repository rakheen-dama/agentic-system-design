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
    void an_edit_to_the_neighbouring_project_is_refused_and_explained() throws Exception {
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
    void a_symlink_inside_the_workspace_that_leads_outside_is_refused() throws Exception {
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

    @Test
    void search_does_not_follow_a_link_planted_in_the_workspace() throws Exception {
        String id = newTask("ISSUE-102", "ana");
        var dirs = workspaces.dirs(id);
        // A test run can create links in the workspace (the mount is writable); the search runs on the host.
        Files.createSymbolicLink(dirs.workspace().resolve("notes.txt"),
                dirs.neighbour().resolve("src/billing/Shipping.java"));
        model.enqueueCalls("search_code", j("{'query':'shipsFree'}"));
        model.enqueueReply("nothing");

        run(id);

        assertThat(toolResults(model.received().getLast(), "search_code").getFirst())
                .isEqualTo("no matches for 'shipsFree'");
    }

    @Autowired com.agenticsystemdesign.agentsandharnesses.web.AdminController admin;

    @Test
    void the_teammate_edit_endpoint_does_not_follow_a_planted_link() throws Exception {
        String id = newTask("ISSUE-102", "ana");
        var dirs = workspaces.dirs(id);
        var checkout = dirs.workspace().resolve("src/shop/Checkout.java");
        var billing = dirs.neighbour().resolve("src/billing/Shipping.java");
        String before = Files.readString(billing);
        Files.delete(checkout);
        Files.createSymbolicLink(checkout, billing); // what code the agent ran could have done

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> admin.teammateEdit(id))
                .isInstanceOf(PermissionDeniedException.class);
        assertThat(Files.readString(billing)).isEqualTo(before);
    }

    @Test
    void replacing_text_with_nothing_deletes_it() throws Exception {
        String id = newTask("ISSUE-101", "ana");
        model.enqueueCalls("edit_file", j("{'path':'src/shop/Invoice.java','old_text':' due in 30 days','new_text':''}"));
        model.enqueueReply("ok");

        run(id);

        assertThat(Files.readString(workspace(id).resolve("src/shop/Invoice.java")))
                .contains("Money.format(total) + \"\";").doesNotContain("due in 30 days");
    }

    @Test
    void an_edit_must_match_exactly_once() {
        String id = newTask("ISSUE-101", "ana");
        model.enqueueCalls("edit_file", j("{'path':'src/shop/Checkout.java','old_text':'BigDecimal','new_text':'X'}"));
        model.enqueueCalls("edit_file", j("{'path':'src/shop/Checkout.java','old_text':'no such text','new_text':'X'}"));
        model.enqueueReply("ok");

        run(id);

        var last = model.received().getLast();
        assertThat(toolResults(last, "edit_file")).satisfiesExactly(
                a -> assertThat(a).contains("appears").contains("times"),
                b -> assertThat(b).contains("was not found"));
    }
}
