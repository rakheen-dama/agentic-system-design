package com.agenticsystemdesign.agentsandharnesses.contracts;

import static org.assertj.core.api.Assertions.assertThat;

import io.temporal.common.converter.DefaultDataConverter;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Hardening, not the lesson. Every workflow and activity payload survives Temporal's default data converter
 * (Jackson 2, not Boot's Jackson 3) unchanged: what a worker reads back from history equals what was written.
 */
class HarnessPayloadsHardeningTest {

    private static final DefaultDataConverter CONVERTER = DefaultDataConverter.newDefaultInstance();

    static Stream<Object> payloads() {
        var scope = new ToolScope(EnumSet.of(ToolName.EDIT_FILE, ToolName.READ_FILE, ToolName.FINISH_TASK), "shop/fixes");
        var limits = new Limits(20, 180, 240, 0.5, 3, 5, 3, 1024, 4, 604_800, new Limits.Subagent(6, 0.3, 1200));
        var childLimits = new Limits(6, 90, 90, 0.12, 3, 5, 3, 1024, 4, 0, null);
        var requester = new Requester("ana", Role.MAINTAINER);
        var spec = new TaskSpec("task-1", "ISSUE-101", requester, Audience.PRIVATE, scope, limits, "r1",
                List.of("ana"), false, "suite-bot");
        var call = new ToolCall("call_1_1", "edit_file", "{\"path\":\"src/shop/Checkout.java\",\"new_text\":null}");
        var usage = new Usage(1200, 80, 1024, 150, 1800, 2300);
        var workspace = new WorkspaceRef("task-1", "r1", 2);
        var verdict = new Verdict(Verdict.Kind.NOT_FIXED, 3, 2, 0, "2 of 3 checks failed");
        var proposal = new Proposal("task-1", "ab12", "r1", "shop/fixes", verdict);
        var findings = new Findings(List.of("edit_file src/shop/Checkout.java: ok"), "done", verdict, 0.0123, 0.0203);
        var outcome = new RunOutcome(RunOutcome.Status.NOT_FIXED, "hidden cases failed", findings, 0.0123, 0.0203, 7);
        return Stream.of(
                spec,
                new ToolScope(Set.of(), null),
                new ModelTurnRequest("task-1", 3, 7, 2, 0.25,
                        List.of(new HarnessResult("call_2_1", "read_prod_logs", "Refused: not a tool of this run.")),
                        List.of("Wrap up: 1 minute left"), scope, limits, false),
                new ModelTurnRequest("task-1~investigate-1", 1, 1, 1, 0.12, List.of(), List.of(), scope, childLimits,
                        true),
                new ModelTurn(8, List.of(call), "", usage, 0.0012, 0.0021, 2),
                new ToolRequest("task-1", 9, call, scope, workspace),
                new ToolOutcome("call_1_1", ToolOutcome.Status.ERROR, "e3b0", false, false, "no such file"),
                new Snapshot("ab12", "r1", 2, "--- a/x\n+++ b/x\n@@ -1 +1 @@\n-a\r\n+b\n"),
                verdict,
                proposal,
                new Decision("ab12", requester, true, "ship it"),
                new PublishResult(PublishResult.Kind.BASE_MOVED, null, "r2"),
                new RebaseResult(RebaseResult.Kind.CLEAN, new WorkspaceRef("task-1", "r2", 2), null),
                findings,
                outcome,
                new InvestigateSpec("task-1", "ISSUE-101", "who calls apply?", workspace,
                        new ToolScope(EnumSet.of(ToolName.READ_FILE), null), childLimits, 1200),
                new RunView("task-1", RunView.Phase.AWAITING_APPROVAL, 7, 0.0123, 0.0203, 95, scope, limits, workspace,
                        proposal, null),
                new TaskRecord("task-1", "ISSUE-101", null, false),
                new ModelRequest("task-1", false, List.of(ChatMessage.system("sys"), ChatMessage.assistant("", List.of(call)),
                        ChatMessage.toolResult("call_1_1", "ok")), List.of(new ToolDefinition("read_file", "d", "{}")),
                        1024, 2),
                new ModelReply("", List.of(call), usage, "tool_use"),
                new SandboxJob("verify-ab12", "/tmp/x", List.of("java", "Probe"), 60_000),
                new SandboxResult(137, "spinning...", true, 60_010),
                new CodeRevision("r1", null, Map.of("src/shop/Money.java", "class Money {}")),
                new PublishRequest("task-1:ab12", "shop/fixes", "r1", Map.of("a", "b"), "fix", "ana", "ab12"),
                new TraceEvent("task-1", TraceEvent.Kind.MODEL_CALL, "qwen3.5:4b", 8, 2, "ok", usage, 0.0012, ""));
    }

    @ParameterizedTest
    @MethodSource("payloads")
    void everyPayloadRoundTripsThroughTemporalsDefaultConverter(Object payload) {
        var serialized = CONVERTER.toPayload(payload).orElseThrow();
        Object back = CONVERTER.fromPayload(serialized, payload.getClass(), payload.getClass());
        assertThat(back).isEqualTo(payload);
    }
}
