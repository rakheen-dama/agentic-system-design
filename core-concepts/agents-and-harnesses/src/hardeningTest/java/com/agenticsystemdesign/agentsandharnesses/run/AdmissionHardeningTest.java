package com.agenticsystemdesign.agentsandharnesses.run;

import static com.agenticsystemdesign.agentsandharnesses.run.RunFakes.call;
import static com.agenticsystemdesign.agentsandharnesses.run.RunFakes.calls;
import static com.agenticsystemdesign.agentsandharnesses.run.RunTestEnvironment.fix;
import static com.agenticsystemdesign.agentsandharnesses.run.RunTestEnvironment.investigation;
import static com.agenticsystemdesign.agentsandharnesses.run.RunTestEnvironment.limits;
import static com.agenticsystemdesign.agentsandharnesses.run.RunTestEnvironment.result;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome.Status;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView.Phase;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.enums.v1.EventType;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionRequest;
import io.temporal.client.WorkflowFailedException;
import io.temporal.client.WorkflowStub;
import io.temporal.failure.CanceledFailure;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** H12 and H13: requester slots held by a unique row in Postgres, taken and given back by real runs. */
class AdmissionHardeningTest {

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:18.7-alpine"));
    private static JdbcClient jdbc;

    private RunTestEnvironment env;

    @BeforeAll
    static void database() {
        POSTGRES.start();
        var dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
                POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).load().migrate();
        jdbc = JdbcClient.create(dataSource);
    }

    @AfterAll
    static void stopDatabase() {
        POSTGRES.stop();
    }

    @BeforeEach
    void runsWithRealAdmission() {
        jdbc.sql("delete from run_slots").update();
        env = new RunTestEnvironment(new AdmissionActivitiesImpl(jdbc, 2));
    }

    @AfterEach
    void close() {
        env.close();
    }

    private static int slotsHeld(String requester) {
        return jdbc.sql("select count(*) from run_slots where requester = ?").params(requester)
                .query(Integer.class).single();
    }

    @Test
    void concurrentSubmissionsNeverExceedTheRequestersSlots() throws Exception {
        env.model.script(new RunFakes.Hold());
        AtomicInteger mostHeld = new AtomicInteger();
        var sampler = Executors.newSingleThreadScheduledExecutor();
        sampler.scheduleAtFixedRate(() -> mostHeld.accumulateAndGet(slotsHeld("tom"), Math::max),
                0, 10, TimeUnit.MILLISECONDS);
        try {
            List<AgentRunWorkflow> runs = new ArrayList<>();
            for (int i = 1; i <= 4; i++) {
                runs.add(env.start(investigation("tom-" + i, limits(), ToolName.READ_FILE, ToolName.FINISH_TASK)));
            }

            // Two runs are in, holding their model call; the other two wait for a slot, retrying.
            await().atMost(Duration.ofSeconds(20)).until(() -> env.model.inFlight() == 2);
            await().atMost(Duration.ofSeconds(20)).until(() -> waitingAttempt(runs) >= 2);
            assertThat(runs).extracting(r -> r.view().phase())
                    .containsExactlyInAnyOrder(Phase.RUNNING, Phase.RUNNING, Phase.ADMITTING, Phase.ADMITTING);
            assertThat(slotsHeld("tom")).isEqualTo(2);

            // The first two finish and give their slots back; the waiting two get them.
            env.model.release();
            assertThat(runs).extracting(r -> result(r).status()).containsOnly(Status.DONE);
        } finally {
            sampler.shutdownNow();
        }
        assertThat(mostHeld.get()).isEqualTo(2);
        assertThat(slotsHeld("tom")).isZero();
    }

    /** The highest attempt of a pending slot request among the runs: a run waiting for a slot retries. */
    private int waitingAttempt(List<AgentRunWorkflow> runs) {
        int highest = 0;
        for (AgentRunWorkflow run : runs) {
            String id = WorkflowStub.fromTyped(run).getExecution().getWorkflowId();
            var description = env.client.getWorkflowServiceStubs().blockingStub().describeWorkflowExecution(
                    DescribeWorkflowExecutionRequest.newBuilder()
                            .setNamespace(env.client.getOptions().getNamespace())
                            .setExecution(WorkflowExecution.newBuilder().setWorkflowId(id))
                            .build());
            for (var pending : description.getPendingActivitiesList()) {
                if (pending.getActivityType().getName().equals("AdmissionAcquireSlot")) {
                    highest = Math.max(highest, pending.getAttempt());
                }
            }
        }
        return highest;
    }

    @Test
    void aSlotIsHeldOnlyWhileARunWorksAndFreesItselfAtItsHoldersDeadline() {
        env.model.script(calls(call("edit_file", "{}")), RunFakes.finishes("fixed"));
        AgentRunWorkflow run = env.start(fix("waiting"));
        await().atMost(Duration.ofSeconds(20)).until(() -> run.view().phase() == Phase.AWAITING_APPROVAL);
        assertThat(slotsHeld("ana")).as("waiting for a person holds no slot").isZero();
        WorkflowStub.fromTyped(run).cancel();

        // Two runs died without their cleanup (terminated): their rows outlive them, but only to their deadline.
        jdbc.sql("insert into run_slots (requester, slot, run_id, expires_at) values "
                + "('bob', 0, 'ghost-1', now() - interval '1 second'), ('bob', 1, 'ghost-2', now() + interval '1 day')")
                .update();
        var admission = new AdmissionActivitiesImpl(jdbc, 2);
        admission.acquireSlot("bob", "next", System.currentTimeMillis() + 60_000);
        assertThat(jdbc.sql("select run_id from run_slots where requester = 'bob' order by slot")
                .query(String.class).list()).containsExactly("next", "ghost-2");
        assertThatThrownBy(() -> admission.acquireSlot("bob", "after", System.currentTimeMillis() + 60_000))
                .hasMessageContaining("slots of bob are taken");
    }

    @Test
    void aCancelledRunReleasesItsSlotAndSavesItsFindings() {
        env.model.script(calls(call("read_file", "{\"path\":\"src/shop/Checkout.java\"}")), new RunFakes.Slow());
        AgentRunWorkflow run = env.start(fix("cancel-me"));
        await().atMost(Duration.ofSeconds(20)).until(() -> env.model.inFlight() == 1);
        assertThat(slotsHeld("ana")).isEqualTo(1);

        WorkflowStub.fromTyped(run).cancel();

        assertThatThrownBy(() -> result(run)).isInstanceOf(WorkflowFailedException.class)
                .hasCauseInstanceOf(CanceledFailure.class);
        RunOutcome saved = env.records.outcomes.get("cancel-me");
        assertThat(saved.status()).isEqualTo(Status.CANCELLED);
        assertThat(saved.findings().notes()).contains("read_file {\"path\":\"src/shop/Checkout.java\"}: ok");
        assertThat(slotsHeld("ana")).isZero();
        // The model call in flight was cancelled too, and the run is CANCELED in Temporal's terms.
        assertThat(env.model.inFlight()).isZero();
        assertThat(env.events("cancel-me", EventType.EVENT_TYPE_ACTIVITY_TASK_CANCEL_REQUESTED)).isNotEmpty();
        assertThat(env.history("cancel-me").getLast().getEventType())
                .isEqualTo(EventType.EVENT_TYPE_WORKFLOW_EXECUTION_CANCELED);
    }
}
