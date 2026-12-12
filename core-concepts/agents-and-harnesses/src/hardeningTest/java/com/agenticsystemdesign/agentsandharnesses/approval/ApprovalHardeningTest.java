package com.agenticsystemdesign.agentsandharnesses.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.agenticsystemdesign.agentsandharnesses.agent.AgentLoop;
import com.agenticsystemdesign.agentsandharnesses.gateway.RunScope;
import com.agenticsystemdesign.agentsandharnesses.task.Issues;
import com.agenticsystemdesign.agentsandharnesses.task.LeaseLostException;
import com.agenticsystemdesign.agentsandharnesses.task.TaskIntake;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStatus;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolContext;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.Duration;

/**
 * Hardening, not the lesson: decisions only on a paused task, fenced publishing, publishing then stopping,
 * edits after publishing, approved changes that were all reverted. The lesson's path is in src/test.
 */
class ApprovalHardeningTest extends HarnessSmokeTest {

    @Autowired Issues issues;

    private String proposeFix() {
        String id = newTask("ISSUE-101", "ana");
        scriptDiscountFix();
        model.enqueueCalls("publish_fix", j("{'destination':'shop/fixes','summary':'SAVE10 rate as a fraction'}"));
        assertThat(run(id)).isEqualTo(AgentLoop.Outcome.PAUSED);
        return id;
    }

    @Test
    void aDecisionIsOnlyTakenOnceTheRunHasPaused() {
        String id = newTask("ISSUE-101", "ana");
        tasks.claim(id, "worker-a", Duration.ofSeconds(30)).orElseThrow(); // still RUNNING, saving its proposal
        db.sql("""
                insert into approvals (task_id, destination, summary, diff, tests, fingerprint, status)
                values (?, 'shop/fixes', 's', 'd', 't', 'f', 'PENDING')""").param(id).update();

        var decision = approvals.decide(id, true, "f", "ana", null);

        assertThat(decision).isInstanceOf(ApprovalGate.Decision.Refused.class);
        assertThat(((ApprovalGate.Decision.Refused) decision).reason()).contains("has not paused yet");
        assertThat(approvals.pending(id)).isPresent();
    }

    @Test
    void aWorkerThatLostTheTaskCannotPublish() {
        String id = proposeFix();
        approvals.decide(id, true, approvals.pending(id).orElseThrow().fingerprint(), "ana", null);
        var claimed = tasks.claim(id, "worker-a", Duration.ofSeconds(30)).orElseThrow();
        db.sql("update tasks set attempt = attempt + 1 where id = ?").param(id).update(); // taken over meanwhile
        var ctx = new ToolContext(claimed, new RunScope(id, claimed.attempt(), "worker-a", "main"),
                workspaces.dirs(id), issues.get("ISSUE-101"), null);

        assertThatThrownBy(() -> approvals.onResume(ctx))
                .isInstanceOf(LeaseLostException.class);

        assertThat(approvals.published(id)).isEmpty();
        assertThat(approvals.all(id)).extracting(Approval::status).containsExactly("APPROVED"); // still to act on
    }

    @Test
    void aRunStoppedAfterPublishingStillVerifiesWhatWasPublished() {
        String id = newTask("ISSUE-101", "ana", new TaskIntake.Limits(2, null, null, null));
        scriptDiscountFix(); // edit + run_tests: the 2 turns allowed
        model.enqueueCalls("publish_fix", j("{'destination':'shop/fixes','summary':'rate as a fraction'}"));
        // turn 1 edit, turn 2 run_tests: out of turns before publish_fix. Lower the cap to see the other path:
        run(id);
        assertThat(task(id).stopReason()).startsWith("turn limit");
        assertThat(task(id).report()).doesNotContain("Harness verification of what was published");

        String id2 = newTask("ISSUE-101", "ana", new TaskIntake.Limits(2, null, null, null));
        model.reset();
        model.enqueueCalls("edit_file", "{\"path\":\"src/shop/DiscountPolicy.java\",\"old_text\":\"" + FIX_OLD
                + "\",\"new_text\":\"" + FIX_NEW + "\"}");
        model.enqueueCalls("publish_fix", j("{'destination':'shop/fixes','summary':'rate as a fraction'}"));
        run(id2);
        approvals.decide(id2, true, approvals.pending(id2).orElseThrow().fingerprint(), "ana", null);
        run(id2, "worker-b"); // publishes, then has no turns left to call finish_task

        var t = task(id2);
        assertThat(approvals.published(id2)).hasSize(1);
        assertThat(t.stopReason()).startsWith("turn limit");
        assertThat(t.verification()).isEqualTo("VERIFIED");
        assertThat(t.report()).contains("Harness verification of what was published: VERIFIED");
    }

    @Test
    void afterPublishingTheWorkspaceIsFrozenAndOnlyThePublishedTreeIsVerified() throws Exception {
        String id = proposeFix();
        approvals.decide(id, true, approvals.pending(id).orElseThrow().fingerprint(), "ana", null);
        model.enqueueCalls("edit_file", j("{'path':'src/shop/Checkout.java','old_text':'subtract(','new_text':'add('}"));
        model.enqueue(r -> {
            try { // something else changes the workspace after the publish (a test the agent ran, a teammate)
                Files.writeString(workspace(id).resolve("src/shop/Money.java"), "// changed\n",
                        StandardOpenOption.APPEND);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            return com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel.toolCalls(
                    com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel.call("finish_task",
                            j("{'status':'done','answer':'fixed and published'}")));
        });

        run(id, "worker-b");

        assertThat(toolResults(model.received().getLast(), "edit_file").getLast()).contains("already published");
        var t = task(id);
        assertThat(t.verification()).isEqualTo("UNVERIFIED");
        assertThat(t.report()).contains("no longer matches C-");
        assertThat(t.status()).isEqualTo(TaskStatus.INCOMPLETE);
    }

    @Test
    void approvedChangesThatWereAllRevertedEndWithANoteNotAFailure() throws Exception {
        String id = proposeFix();
        var policy = "src/shop/DiscountPolicy.java";
        Files.copy(workspaces.dirs(id).base().resolve(policy), workspace(id).resolve(policy),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        approvals.decide(id, true, approvals.pending(id).orElseThrow().fingerprint(), "ana", null);
        model.enqueueCalls("finish_task", j("{'status':'blocked','answer':'my change was reverted'}"));

        run(id, "worker-b");

        assertThat(text(model.received().getLast())).contains("has no changes any more");
        assertThat(task(id).status()).isEqualTo(TaskStatus.INCOMPLETE);
        assertThat(approvals.all(id)).extracting(Approval::status).containsExactly("STALE");
        assertThat(approvals.published(id)).isEmpty();
    }
}
