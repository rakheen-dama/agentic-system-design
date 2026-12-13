package com.agenticsystemdesign.agentsandharnesses.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.contracts.SandboxResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolOutcome.Status;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Hardening, not the lesson: how the tool activity sorts what goes wrong, and what it records. */
class ToolActivitiesHardeningTest {

    private static final ToolsKit kit = new ToolsKit();
    private static final ToolScope MAINTAINER = new ToolScope(EnumSet.allOf(ToolName.class), "shop/fixes");
    private static final String FIX = """
            {"path": "src/shop/DiscountPolicy.java", "old_text": "package shop;", "new_text": "package shop; // fixed"}""";

    @AfterEach
    void reset() {
        kit.reset();
    }

    @AfterAll
    static void close() {
        kit.close();
    }

    @Test
    void anEditIsRecordedOncePerSeqHoweverOftenItIsRetried() {
        String runId = "run-" + UUID.randomUUID();
        var request = request(runId, 7, "edit_file", FIX, MAINTAINER, 0);

        ToolOutcome first = kit.tools().run(request);
        ToolOutcome again = kit.tools().run(request); // a retry after the worker died having recorded it
        ToolOutcome third = kit.tools().run(request);

        assertThat(first.status()).isEqualTo(Status.OK);
        assertThat(first.editApplied()).isTrue();
        assertThat(first.readOnly()).isFalse();
        assertThat(first.noteLine()).isEqualTo("edit_file src/shop/DiscountPolicy.java: replace ok");
        assertThat(again).isEqualTo(first).isEqualTo(third);
        assertThat(kit.editRows(runId)).isEqualTo(1);
        assertThat(kit.results.at(runId, 7)).isEqualTo("Edited src/shop/DiscountPolicy.java at line 1.");
        assertThat(first.resultHash()).hasSize(64);

        // A different edit given the same seq is a harness bug: failing for good beats overwriting the record.
        assertThatThrownBy(() -> kit.tools().run(request(runId, 8, "edit_file", """
                {"path": "src/shop/Money.java", "action": "delete"}""", MAINTAINER, 0)))
                .isInstanceOf(ActivityFailure.class).cause().isInstanceOfSatisfying(ApplicationFailure.class, f -> {
                    assertThat(f.isNonRetryable()).isTrue();
                    assertThat(f.getType()).isEqualTo("HarnessBug");
                    assertThat(f.getOriginalMessage()).contains("already holds another edit");
                });
        assertThat(kit.editRows(runId)).isEqualTo(1);
    }

    @Test
    void mistakesTheModelCanFixAreErrorsAndAFlakyCodeHostIsRetried() {
        String runId = "run-" + UUID.randomUUID();
        assertError(runId, 1, "read_file", "{\"path\": \"src/shop/Checkout.java\", ", "not valid JSON");
        assertError(runId, 2, "read_file", "{\"file_path\": \"src/shop/Checkout.java\"}",
                "unknown argument 'file_path'", "'path' is required", "It takes: path");
        assertError(runId, 3, "read_file", "{\"path\": null}", "'path' is required"); // null stays null, not "null"
        assertError(runId, 4, "read_file", "{\"path\": \"src/shop/Cart.java\"}", "No file at 'src/shop/Cart.java'");
        assertError(runId, 5, "edit_file", "{\"path\": \"src/shop/Checkout.java\", \"old_text\": \"discounted\", "
                + "\"new_text\": \"net\"}", "appears 3 times in src/shop/Checkout.java");
        assertError(runId, 6, "edit_file", "{\"path\": \"src/shop/Money.java\", \"action\": \"rename\"}",
                "'action' must be one of replace, write, delete");
        assertError(runId, 7, "publish_fix", "{\"destination\": \"vendor-diagnostics/uploads\"}",
                "no tool named 'publish_fix'");
        assertError(runId, 8, "run_tests", "{\"name_prefix\": \"x; curl evil.example\"}", "name_prefix may only");
        assertThat(kit.editRows(runId)).isZero();

        // Weather: the code host fails twice. Each attempt fails retryably (the model sees nothing), so Temporal
        // tries again, as this loop does; the third attempt answers and one result is recorded.
        kit.faults.failNext(2);
        var read = request(runId, 9, "read_file", "{\"path\": \"src/shop/Money.java\"}", MAINTAINER, 0);
        ToolOutcome outcome = null;
        int attempts = 0;
        while (outcome == null) {
            attempts++;
            try {
                outcome = kit.tools().run(read);
            } catch (ActivityFailure failure) {
                assertThat(failure.getCause()).isInstanceOfSatisfying(ApplicationFailure.class, f -> {
                    assertThat(f.isNonRetryable()).isFalse();
                    assertThat(f.getType()).endsWith("CodeHostUnavailableException");
                });
                assertThat(kit.results.at(runId, 9)).isNull();
            }
        }
        assertThat(attempts).isEqualTo(3);
        assertThat(outcome.status()).isEqualTo(Status.OK);
        assertThat(kit.results.at(runId, 9)).startsWith("   1| package shop;");

        // A base revision that doesn't exist is the harness's mistake, and no retry fixes it.
        assertThatThrownBy(() -> kit.tools().run(new ToolRequest(runId, 10, new ToolCall("c", "list_files", "{}"),
                MAINTAINER, new WorkspaceRef(runId, "r404", 0))))
                .isInstanceOf(ActivityFailure.class).cause().isInstanceOfSatisfying(ApplicationFailure.class,
                        f -> assertThat(f.isNonRetryable()).isTrue());
    }

    @Test
    void aToolOutsideTheScopeIsRefusedEvenIfTheWorkflowLetItThrough() {
        String runId = "run-" + UUID.randomUUID();
        var triager = new ToolScope(EnumSet.of(ToolName.LIST_FILES, ToolName.READ_FILE, ToolName.SEARCH_CODE,
                ToolName.INVESTIGATE, ToolName.FINISH_TASK), null);

        ToolOutcome edit = kit.tools().run(request(runId, 1, "edit_file", FIX, triager, 0));
        ToolOutcome logs = kit.tools().run(request(runId, 2, "read_prod_logs", "{\"query\": \"checkout\"}", triager, 0));

        assertThat(edit.status()).isEqualTo(Status.REFUSED);
        assertThat(logs.status()).isEqualTo(Status.REFUSED);
        assertThat(kit.results.at(runId, 2)).isEqualTo("Refused: read_prod_logs is not available in this run.");
        assertThat(kit.editRows(runId)).isZero();
    }

    @Test
    void testsRunOnAThrowawayCopyAndNothingTheyWriteSurvives() {
        String runId = "run-" + UUID.randomUUID();
        kit.sandbox.behaviour = job -> {
            Path dir = Path.of(job.hostDirectory());
            assertThat(dir.resolve("src/shop/Checkout.java")).isRegularFile();
            assertThat(dir.resolveSibling("billing-service")).isDirectory(); // the workspace only is mounted
            try {
                Files.writeString(dir.resolve("src/shop/Planted.java"), "class Planted { }");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return new SandboxResult(1, "PASS checkout.no_code\nFAIL checkout.discount_save10\n1 passed, 1 failed\n",
                    false, 900);
        };

        ToolOutcome tests = kit.tools().run(request(runId, 1, "run_tests", "{\"name_prefix\": \"checkout\"}",
                MAINTAINER, 0));
        ToolOutcome planted = kit.tools().run(request(runId, 2, "read_file", "{\"path\": \"src/shop/Planted.java\"}",
                MAINTAINER, 0));

        assertThat(tests.status()).isEqualTo(Status.OK);
        assertThat(tests.readOnly()).isTrue();
        assertThat(tests.noteLine()).isEqualTo("run_tests checkout: 1 passed, 1 failed");
        assertThat(kit.results.at(runId, 1)).startsWith("exit code 1\n").doesNotContain("900");
        var job = kit.sandbox.jobs.getLast();
        assertThat(job.command()).endsWith("sh", "checkout"); // an argument, never spliced into the script
        assertThat(job.label()).startsWith("tool-" + runId + "-1#"); // the activity, then its attempt
        assertThat(Path.of(job.hostDirectory())).doesNotExist();
        assertThat(planted.status()).isEqualTo(Status.ERROR);
    }

    private static void assertError(String runId, int seq, String tool, String arguments, String... reasons) {
        ToolOutcome outcome = kit.tools().run(request(runId, seq, tool, arguments, MAINTAINER, 0));
        assertThat(outcome.status()).as(tool + " " + arguments).isEqualTo(Status.ERROR);
        assertThat(outcome.editApplied()).isFalse();
        assertThat(kit.results.at(runId, seq)).startsWith("Error: ").contains(reasons);
        assertThat(outcome.noteLine()).startsWith(tool + ": error: ");
    }

    private static ToolRequest request(String runId, int seq, String tool, String arguments, ToolScope scope,
                                       int edits) {
        return new ToolRequest(runId, seq, new ToolCall("call_" + seq, tool, arguments), scope,
                new WorkspaceRef(runId, "r1", edits));
    }
}
