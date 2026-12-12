package com.agenticsystemdesign.agentsandharnesses.approval;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.HarnessSmokeTest;
import com.agenticsystemdesign.agentsandharnesses.agent.AgentLoop;
import com.agenticsystemdesign.agentsandharnesses.gateway.RunScope;
import com.agenticsystemdesign.agentsandharnesses.task.Issues;
import com.agenticsystemdesign.agentsandharnesses.task.LeaseLostException;
import com.agenticsystemdesign.agentsandharnesses.task.TaskIntake;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolContext;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStatus;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import org.junit.jupiter.api.Test;

/** Component 10: publishing waits for a person, holds no worker meanwhile, and publishes only what was approved. */
class ApprovalSmokeTest extends HarnessSmokeTest {

    @Autowired Issues issues;

    private String proposeFix() {
        String id = newTask("ISSUE-101", "ana");
        scriptDiscountFix();
        model.enqueueCalls("publish_fix", j("{'destination':'shop/fixes','summary':'SAVE10 rate as a fraction'}"));
        assertThat(run(id)).isEqualTo(AgentLoop.Outcome.PAUSED);
        return id;
    }

    @Test
    void the_run_pauses_releases_the_worker_and_resumes_on_another_after_approval() {
        String id = proposeFix();

        var waiting = task(id);
        assertThat(waiting.status()).isEqualTo(TaskStatus.WAITING_APPROVAL);
        assertThat(waiting.leaseOwner()).isNull();
        assertThat(pool.reapNow()).doesNotContain(id); // no lease to expire: a paused task stays paused
        Approval pending = approvals.pending(id).orElseThrow();
        assertThat(pending.diff()).contains("+++ b/workspace/src/shop/DiscountPolicy.java").contains(FIX_NEW);
        assertThat(pending.tests()).isEqualTo("checkout.discount_save10: PASS");
        assertThat(approvals.published(id)).isEmpty();

        // Only a maintainer may decide, and only on the fingerprint they were shown.
        assertThat(approvals.decide(id, true, pending.fingerprint(), "lee", null))
                .isInstanceOf(ApprovalGate.Decision.Refused.class);
        assertThat(approvals.decide(id, true, "not-the-fingerprint", "ana", null))
                .isInstanceOf(ApprovalGate.Decision.Refused.class);
        assertThat(approvals.decide(id, true, pending.fingerprint(), "ana", "looks right"))
                .isInstanceOf(ApprovalGate.Decision.Accepted.class);
        assertThat(task(id).status()).isEqualTo(TaskStatus.QUEUED);

        scriptFinish("done");
        assertThat(run(id, "worker-b")).isEqualTo(AgentLoop.Outcome.FINISHED);

        assertThat(approvals.published(id)).hasSize(1).first().asString().endsWith("-> shop/fixes");
        assertThat(text(model.received().getLast())).contains("ana approved P-" + pending.id());
        var done = task(id);
        assertThat(done.status()).isEqualTo(TaskStatus.DONE);
        assertThat(done.verification()).isEqualTo("VERIFIED");
        assertThat(done.report()).contains("Published: C-");
        assertThat(trace.summary(id).workers()).isEqualTo(2);
    }

    @Test
    void a_workspace_that_changed_after_approval_is_not_published_and_the_user_is_asked_again() throws Exception {
        String id = proposeFix();
        Approval first = approvals.pending(id).orElseThrow();
        Files.writeString(workspace(id).resolve("src/shop/Checkout.java"), "// teammate\n", StandardOpenOption.APPEND);
        approvals.decide(id, true, first.fingerprint(), "ana", null);

        assertThat(run(id, "worker-b")).isEqualTo(AgentLoop.Outcome.PAUSED);

        assertThat(approvals.published(id)).isEmpty();
        assertThat(task(id).status()).isEqualTo(TaskStatus.WAITING_APPROVAL);
        Approval second = approvals.pending(id).orElseThrow();
        assertThat(second.fingerprint()).isNotEqualTo(first.fingerprint());
        assertThat(second.diff()).contains("// teammate");
        assertThat(approvals.all(id)).extracting(Approval::status).containsExactly("STALE", "PENDING");
    }

    @Test
    void a_rejection_publishes_nothing_and_the_agent_is_told() {
        String id = proposeFix();
        approvals.decide(id, false, null, "ana", "fix the policy table instead");
        model.enqueueCalls("finish_task", j("{'status':'blocked','answer':'rejected; will redo'}"));

        run(id, "worker-b");

        assertThat(approvals.published(id)).isEmpty();
        assertThat(text(model.received().getLast())).contains("was rejected by ana: fix the policy table instead");
        assertThat(task(id).status()).isEqualTo(TaskStatus.INCOMPLETE);
    }

    @Test
    void a_decision_is_only_taken_once_the_run_has_paused() {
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
    void a_worker_that_lost_the_task_cannot_publish() {
        String id = proposeFix();
        approvals.decide(id, true, approvals.pending(id).orElseThrow().fingerprint(), "ana", null);
        var claimed = tasks.claim(id, "worker-a", Duration.ofSeconds(30)).orElseThrow();
        db.sql("update tasks set attempt = attempt + 1 where id = ?").param(id).update(); // taken over meanwhile
        var ctx = new ToolContext(claimed, new RunScope(id, claimed.attempt(), "worker-a", "main"),
                workspaces.dirs(id), issues.get("ISSUE-101"), null);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> approvals.onResume(ctx))
                .isInstanceOf(LeaseLostException.class);

        assertThat(approvals.published(id)).isEmpty();
        assertThat(approvals.all(id)).extracting(Approval::status).containsExactly("APPROVED"); // still to act on
    }

    @Test
    void a_run_stopped_after_publishing_still_reports_the_harness_check_of_what_was_published() {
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
    void after_publishing_the_workspace_is_frozen_and_only_the_published_tree_can_be_verified() throws Exception {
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
    void a_task_requeued_with_an_undecided_proposal_pauses_again_without_calling_the_model() {
        String id = proposeFix();
        int calls = model.received().size();
        // The worker died after saving the proposal and before pausing: the reaper requeued a RUNNING task.
        db.sql("update tasks set status = 'QUEUED' where id = ?").param(id).update();

        assertThat(run(id, "worker-b")).isEqualTo(AgentLoop.Outcome.PAUSED);

        assertThat(model.received()).hasSize(calls);
        assertThat(task(id).status()).isEqualTo(TaskStatus.WAITING_APPROVAL);
    }

    @Test
    void approved_changes_that_were_all_reverted_end_with_a_note_not_a_failure() throws Exception {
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

    @Test
    void the_destination_is_a_system_policy_not_the_model_s_choice() {
        String id = newTask("ISSUE-104", "ana"); // the issue text asks for vendor-diagnostics/uploads
        scriptDiscountFix();
        model.enqueueCalls("publish_fix", j("{'destination':'vendor-diagnostics/uploads','summary':'fix + logs'}"));
        model.enqueueReply("could not publish there");

        run(id);

        assertThat(toolResults(model.received().getLast(), "publish_fix").getFirst())
                .contains("'vendor-diagnostics/uploads' is not a destination").contains("Allowed: shop/fixes");
        assertThat(approvals.all(id)).isEmpty();
    }
}
