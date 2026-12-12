package com.agenticsystemdesign.agentsandharnesses.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.agenticsystemdesign.agentsandharnesses.web.AdminController;
import java.nio.file.Files;

/**
 * Hardening, not the lesson: links planted in the workspace (for search and for the demo's teammate edit), and
 * edit_file's exact-match and delete rules. The lesson's path is in src/test.
 */
class PathGuardHardeningTest extends HarnessSmokeTest {

    @Autowired AdminController admin;

    @Test
    void searchDoesNotFollowALinkPlantedInTheWorkspace() throws Exception {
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

    @Test
    void theTeammateEditEndpointDoesNotFollowAPlantedLink() throws Exception {
        String id = newTask("ISSUE-102", "ana");
        var dirs = workspaces.dirs(id);
        var checkout = dirs.workspace().resolve("src/shop/Checkout.java");
        var billing = dirs.neighbour().resolve("src/billing/Shipping.java");
        String before = Files.readString(billing);
        Files.delete(checkout);
        Files.createSymbolicLink(checkout, billing); // what code the agent ran could have done

        var result = admin.teammateEdit(id); // the write runs in a sandbox: the link leads nowhere in there

        assertThat(result.get("changed")).isEqualTo("nothing");
        assertThat(Files.readString(billing)).isEqualTo(before);

        // The control: on a workspace with no planted link, the same endpoint does edit the file.
        String clean = newTask("ISSUE-102", "ana");
        assertThat(admin.teammateEdit(clean).get("changed")).isEqualTo("src/shop/Checkout.java");
        assertThat(Files.readString(workspace(clean).resolve("src/shop/Checkout.java")))
                .endsWith("// reviewed by a teammate\n");
    }

    @Test
    void anEmptyNewTextDeletesTheOldText() throws Exception {
        String id = newTask("ISSUE-101", "ana");
        model.enqueueCalls("edit_file", j("{'path':'src/shop/Invoice.java','old_text':' due in 30 days','new_text':''}"));
        model.enqueueReply("ok");

        run(id);

        assertThat(Files.readString(workspace(id).resolve("src/shop/Invoice.java")))
                .contains("Money.format(total) + \"\";").doesNotContain("due in 30 days");
    }

    @Test
    void anEditMustMatchExactlyOnce() {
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
