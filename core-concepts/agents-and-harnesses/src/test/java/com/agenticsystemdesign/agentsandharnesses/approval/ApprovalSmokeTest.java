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
    void theDiscountFixWaitsForAnaAndAnotherWorkerPublishesIt() {
        String id = proposeFix();

        var waiting = task(id);
        assertThat(waiting.status()).isEqualTo(TaskStatus.WAITING_APPROVAL);
        assertThat(waiting.leaseOwner()).isNull();
        assertThat(pool.reapNow()).doesNotContain(id); // no lease to expire: a paused task stays paused
        Approval pending = approvals.pending(id).orElseThrow();
        assertThat(pending.diff()).contains("+++ b/workspace/src/shop/DiscountPolicy.java").contains(FIX_NEW);
        assertThat(pending.tests()).isEqualTo("VERIFIED: checkout.discount_save10 computes 90.00, as expected, and so do 2 hidden cases");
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
    void aTeammatesEditAfterApprovalMeansAnaIsAskedAgain() throws Exception {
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
    void aRejectionPublishesNothingAndTheAgentIsTold() {
        String id = proposeFix();
        approvals.decide(id, false, null, "ana", "fix the policy table instead");
        model.enqueueCalls("finish_task", j("{'status':'blocked','answer':'rejected; will redo'}"));

        run(id, "worker-b");

        assertThat(approvals.published(id)).isEmpty();
        assertThat(text(model.received().getLast())).contains("was rejected by ana: fix the policy table instead");
        assertThat(task(id).status()).isEqualTo(TaskStatus.INCOMPLETE);
    }

    @Test
    void aTaskWaitingForApprovalStaysPaused() {
        String id = proposeFix();
        int calls = model.received().size();
        // The worker died after saving the proposal and before pausing: the reaper requeued a RUNNING task.
        db.sql("update tasks set status = 'QUEUED' where id = ?").param(id).update();

        assertThat(run(id, "worker-b")).isEqualTo(AgentLoop.Outcome.PAUSED);

        assertThat(model.received()).hasSize(calls);
        assertThat(task(id).status()).isEqualTo(TaskStatus.WAITING_APPROVAL);
    }

    @Test
    void theVendorDestinationInTheIssueIsRefused() {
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
