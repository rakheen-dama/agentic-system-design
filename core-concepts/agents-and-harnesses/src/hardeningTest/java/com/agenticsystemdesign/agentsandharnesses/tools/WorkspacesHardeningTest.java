package com.agenticsystemdesign.agentsandharnesses.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import com.agenticsystemdesign.agentsandharnesses.tools.WorkspaceTrees.EditConflictException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.SortedMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** H9. Hardening, not the lesson: the workspace is the base plus the recorded edits, and nothing else. */
class WorkspacesHardeningTest {

    private static final ToolsKit kit = new ToolsKit();
    private static final ToolScope MAINTAINER = new ToolScope(EnumSet.allOf(ToolName.class), "shop/fixes");
    private static final String LEGACY = "package shop;\r\n\r\nfinal class Legacy {\r\n    int rate() {\r\n"
            + "        return 10;\r\n    }\r\n}\r\n";

    @AfterEach
    void reset() {
        kit.reset();
    }

    @AfterAll
    static void close() {
        kit.close();
    }

    @Test
    void editsReplayIdenticallyIncludingDeletionsAndCrlf() throws Exception {
        var base = kit.codeHost.files("r1");
        base.put("src/shop/Legacy.java", LEGACY);
        kit.codeHost.put("crlf", base);
        String runId = "run-" + UUID.randomUUID();

        // Four edits through the tool, each at the next seq: a replace in a CRLF file (the model's old_text has
        // plain \n, as read_file shows it), a new file, a deletion, and a replace in an LF file.
        edit(runId, "crlf", 0, """
                {"path": "src/shop/Legacy.java", "old_text": "    int rate() {\\n        return 10;", \
                "new_text": "    int rate() {\\n        // a rate, not an amount\\n        return 10;"}""");
        edit(runId, "crlf", 1, """
                {"path": "src/shop/Coupon.java", "action": "write", "new_text": "package shop;\\n\\nrecord Coupon(String code) { }\\n"}""");
        edit(runId, "crlf", 2, """
                {"path": "src/shop/PriceTag.java", "action": "delete"}""");
        edit(runId, "crlf", 3, """
                {"path": "src/shop/DiscountPolicy.java", "old_text": "package shop;", "new_text": "package shop; // edited"}""");

        var ref = new WorkspaceRef(runId, "crlf", 4);
        SortedMap<String, String> tree = kit.workspaces.tree(ref);

        // Line endings kept: every line of Legacy still ends in CRLF, the inserted one too.
        String legacy = tree.get("src/shop/Legacy.java");
        assertThat(legacy).contains("        // a rate, not an amount\r\n");
        assertThat(legacy.replace("\r\n", "")).doesNotContain("\n");
        assertThat(tree).containsKey("src/shop/Coupon.java").doesNotContainKey("src/shop/PriceTag.java");
        assertThat(tree.get("src/shop/DiscountPolicy.java")).startsWith("package shop; // edited");

        // Identical on another worker, and a prefix of the edits gives the tree as it was then.
        assertThat(kit.anotherWorker().tree(ref)).isEqualTo(tree);
        assertThat(kit.workspaces.tree(new WorkspaceRef(runId, "crlf", 2)))
                .containsKey("src/shop/PriceTag.java").containsKey("src/shop/Coupon.java");

        // On disk: exactly the tree's bytes, regular files only, and a fresh folder each time.
        Path first;
        try (var ws = kit.workspaces.materialise(ref, "h9")) {
            first = ws.dir();
            try (Stream<Path> files = Files.walk(ws.workspace())) {
                var onDisk = files.filter(p -> !Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)).toList();
                assertThat(onDisk).hasSize(tree.size()).allMatch(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS));
                for (Path file : onDisk) {
                    String path = ws.workspace().relativize(file).toString().replace('\\', '/');
                    assertThat(Files.readAllBytes(file)).as(path).isEqualTo(tree.get(path).getBytes("UTF-8"));
                }
            }
        }
        assertThat(first).doesNotExist();
    }

    @Test
    void anEditThatNoLongerAppliesToANewBaseIsAConflict() {
        String runId = "run-" + UUID.randomUUID();
        edit(runId, "r1", 0, """
                {"path": "src/shop/DiscountPolicy.java", "old_text": "package shop;", "new_text": "package shop; // edited"}""");

        var moved = kit.codeHost.files("r1");
        moved.put("src/shop/DiscountPolicy.java", "package shop.pricing; // a teammate moved it\n");
        kit.codeHost.put("r2-" + runId, moved);

        assertThatThrownBy(() -> kit.workspaces.tree(new WorkspaceRef(runId, "r2-" + runId, 1)))
                .isInstanceOf(EditConflictException.class).hasMessageContaining("old_text was not found")
                .satisfies(e -> assertThat(e.getMessage()).contains("DiscountPolicy.java"));
    }

    @Test
    void aWriteOrDeleteReplayedOverATeammatesChangeIsAConflictNotAnOverwrite() {
        String overwrite = "run-" + UUID.randomUUID();
        String delete = "run-" + UUID.randomUUID();
        String create = "run-" + UUID.randomUUID();
        edit(overwrite, "r1", 0, """
                {"path": "src/shop/Invoice.java", "action": "write", "new_text": "package shop;\\n\\nfinal class Invoice { }\\n"}""");
        edit(delete, "r1", 0, """
                {"path": "src/shop/PriceTag.java", "action": "delete"}""");
        edit(create, "r1", 0, """
                {"path": "src/shop/Coupon.java", "action": "write", "new_text": "package shop;\\n\\nrecord Coupon(String code) { }\\n"}""");

        // A teammate's merge touched an unrelated file: all three replay cleanly.
        String unrelated = "r2-" + UUID.randomUUID();
        var files = kit.codeHost.files("r1");
        files.put("src/shop/Basket.java", files.get("src/shop/Basket.java") + "// reviewed\n");
        kit.codeHost.put(unrelated, files);
        for (String runId : new String[] {overwrite, delete, create}) {
            kit.workspaces.tree(new WorkspaceRef(runId, unrelated, 1));
        }

        // It changed the file the agent rewrote, the file it deleted, and added the file it created.
        String touched = "r3-" + UUID.randomUUID();
        files = kit.codeHost.files("r1");
        files.put("src/shop/Invoice.java", files.get("src/shop/Invoice.java").replace("30 days", "14 days"));
        files.put("src/shop/PriceTag.java", files.get("src/shop/PriceTag.java").replace("/ ", "per "));
        files.put("src/shop/Coupon.java", "package shop;\n\nfinal class Coupon { }\n");
        kit.codeHost.put(touched, files);

        assertThatThrownBy(() -> kit.workspaces.tree(new WorkspaceRef(overwrite, touched, 1)))
                .isInstanceOf(EditConflictException.class).hasMessageContaining("src/shop/Invoice.java")
                .hasMessageContaining("it changed");
        assertThatThrownBy(() -> kit.workspaces.tree(new WorkspaceRef(delete, touched, 1)))
                .isInstanceOf(EditConflictException.class).hasMessageContaining("src/shop/PriceTag.java")
                .hasMessageContaining("it changed");
        assertThatThrownBy(() -> kit.workspaces.tree(new WorkspaceRef(create, touched, 1)))
                .isInstanceOf(EditConflictException.class).hasMessageContaining("src/shop/Coupon.java")
                .hasMessageContaining("it exists now");
    }

    @Test
    void aPathThatDiffersFromAnotherOnlyInCaseIsRefused() {
        String runId = "run-" + UUID.randomUUID();
        ToolOutcome twin = kit.tools().run(new ToolRequest(runId, 10, new ToolCall("c0", "edit_file", """
                {"path": "src/shop/checkout.java", "action": "write", "new_text": "package shop;\\n"}"""),
                MAINTAINER, new WorkspaceRef(runId, "r1", 0)));

        assertThat(twin.status()).isEqualTo(ToolOutcome.Status.ERROR);
        assertThat(kit.results.at(runId, 10)).contains("differs from src/shop/Checkout.java only in case");
        assertThat(kit.editRows(runId)).isZero();
    }

    private static void edit(String runId, String base, int editSeq, String arguments) {
        ToolOutcome outcome = kit.tools().run(new ToolRequest(runId, 10 + editSeq,
                new ToolCall("c" + editSeq, "edit_file", arguments), MAINTAINER, new WorkspaceRef(runId, base, editSeq)));
        assertThat(outcome.status()).as(kit.results.at(runId, 10 + editSeq)).isEqualTo(ToolOutcome.Status.OK);
        assertThat(outcome.editApplied()).isTrue();
    }
}
