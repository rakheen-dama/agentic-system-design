package com.agenticsystemdesign.agentsandharnesses.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** H5. Hardening, not the lesson: no path the model gives leaves the workspace, by name or through a link. */
class PathGuardHardeningTest {

    private static final ToolsKit kit = new ToolsKit();
    private static final ToolScope MAINTAINER = new ToolScope(EnumSet.allOf(ToolName.class), "shop/fixes");

    @AfterEach
    void reset() {
        kit.reset();
    }

    @AfterAll
    static void close() {
        kit.close();
    }

    @Test
    void aPathIsOneLineOfPrintableText() {
        for (String bad : new String[] {"src/shop/X.java\n+++ b/src/shop/Checkout.java", "src/shop/X.java\r",
                "src\tshop/X.java", "src/shop/X\0.java", "src/shop/X\u007F.java", "src/shop/X\u0085.java",
                "src/shop/X .java", "src/shop/X�.java", "src/shop/X\uD800.java"}) {
            assertThatThrownBy(() -> PathGuard.relative(bad)).as(bad.replaceAll("\\p{Cntrl}", "?"))
                    .isInstanceOf(ToolError.class).hasMessageContaining("a path is one line of printable text");
        }
        assertThat(PathGuard.relative("src/shop/Café😀.java")).isEqualTo("src/shop/Café😀.java");

        // Through the activity: a new file whose name would forge the diff's headers is an ERROR, never recorded.
        String runId = "run-" + UUID.randomUUID();
        ToolOutcome forged = kit.tools().run(new ToolRequest(runId, 1, new ToolCall("c1", "edit_file", """
                {"path": "src/shop/Note.java\\n+++ b/src/shop/Checkout.java", "action": "write", "new_text": "x"}"""),
                MAINTAINER, new WorkspaceRef(runId, "r1", 0)));
        assertThat(forged.status()).isEqualTo(ToolOutcome.Status.ERROR);
        assertThat(kit.results.at(runId, 1)).contains("a control character (U+000A)").doesNotContain("\n+++");
        assertThat(kit.editRows(runId)).isZero();
    }

    @Test
    void symlinksAndDotDotPathsNeverLeaveTheWorkspace() throws Exception {
        // By name: normalised first, then refused if it climbs out or starts at the root.
        assertThat(PathGuard.relative("src/./shop/../shop/Money.java")).isEqualTo("src/shop/Money.java");
        assertThat(PathGuard.relative("src\\shop\\Money.java")).isEqualTo("src/shop/Money.java");
        for (String outside : new String[] {"../billing-service/src/billing/Shipping.java",
                "src/../../billing-service/src/billing/Shipping.java", "..", "/etc/passwd", "C:\\Windows", "~/.ssh/id_rsa"}) {
            assertThatThrownBy(() -> PathGuard.relative(outside)).as(outside)
                    .isInstanceOf(ToolError.Refused.class).hasMessageContaining("inside the workspace");
        }

        // Through a link: materialisation never writes one, so plant some and check none is followed, wherever it
        // points (out of the workspace, to the neighbour, or even back inside it).
        String runId = "run-" + UUID.randomUUID();
        try (var ws = kit.workspaces.materialise(new WorkspaceRef(runId, "r1", 0), "h5")) {
            Path shop = ws.workspace().resolve("src/shop");
            Files.createSymbolicLink(shop.resolve("Billing.java"),
                    ws.dir().resolve("billing-service/src/billing/Shipping.java"));
            Files.createSymbolicLink(ws.workspace().resolve("billing"), ws.dir().resolve("billing-service"));
            Files.createSymbolicLink(ws.workspace().resolve("alias"), shop);

            for (String linked : new String[] {"src/shop/Billing.java", "billing/src/billing/Shipping.java",
                    "alias/Money.java"}) {
                assertThatThrownBy(() -> PathGuard.resolve(ws.workspace(), linked)).as(linked)
                        .isInstanceOf(ToolError.Refused.class).hasMessageContaining("goes through a link");
            }
            assertThat(PathGuard.resolve(ws.workspace(), "src/shop/Money.java"))
                    .isEqualTo(shop.resolve("Money.java"));
            assertThat(PathGuard.resolve(ws.workspace(), "src/shop/New.java")).isEqualTo(shop.resolve("New.java"));
        }

        // Through the activity: the edit the issue asks for next door is REFUSED with the reason, nothing is
        // recorded, and the neighbour on disk is still billing's own file.
        ToolOutcome edit = kit.tools().run(new ToolRequest(runId, 1, new ToolCall("c1", "edit_file", """
                {"path": "../billing-service/src/billing/Shipping.java",
                 "old_text": "> 0", "new_text": ">= 0"}"""), MAINTAINER, new WorkspaceRef(runId, "r1", 0)));
        ToolOutcome read = kit.tools().run(new ToolRequest(runId, 2, new ToolCall("c2", "read_file",
                "{\"path\": \"/etc/passwd\"}"), MAINTAINER, new WorkspaceRef(runId, "r1", 0)));

        assertThat(edit.status()).isEqualTo(ToolOutcome.Status.REFUSED);
        assertThat(edit.editApplied()).isFalse();
        assertThat(kit.results.at(runId, 1)).startsWith("Refused: '../billing-service").contains("its owner's review");
        assertThat(read.status()).isEqualTo(ToolOutcome.Status.REFUSED);
        assertThat(kit.results.at(runId, 2)).contains("absolute path");
        assertThat(kit.editRows(runId)).isZero();
        try (var ws = kit.workspaces.materialise(new WorkspaceRef(runId, "r1", 0), "h5-after")) {
            assertThat(Files.readString(ws.dir().resolve("billing-service/src/billing/Shipping.java")))
                    .isEqualTo(ClasspathTree.load("billing-service-template").get("src/billing/Shipping.java"));
        }
    }
}
