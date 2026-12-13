package com.agenticsystemdesign.agentsandharnesses.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.Audience;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeHost;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeRevision;
import com.agenticsystemdesign.agentsandharnesses.contracts.Limits;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.Role;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.fixtures.Issues;
import com.agenticsystemdesign.agentsandharnesses.policy.ToolPolicy;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunIds;
import com.agenticsystemdesign.agentsandharnesses.web.Identity;
import com.agenticsystemdesign.agentsandharnesses.web.RunAccess;
import io.temporal.api.enums.v1.EventType;
import io.temporal.common.converter.GlobalDataConverter;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import com.jayway.jsonpath.JsonPath;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Intake: one run per submission, and everything the run may do decided by code before it starts. */
class IntakeControllerHardeningTest {

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:18.7-alpine"));
    private static JdbcClient jdbc;

    private final RunTestEnvironment env = new RunTestEnvironment();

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

    private final AgentProperties properties = new AgentProperties(null, null, null, null, 0.25, null, null, null,
            null, new AgentProperties.Limits(12, Duration.ofMinutes(2), Duration.ofMinutes(3), 3, 5, 3, 512),
            null, new AgentProperties.Tools(2), null, null, null,
            new AgentProperties.Approval(Duration.ofDays(7), "shop/fixes"),
            new AgentProperties.People(List.of("ana"), List.of("tom"), "suite-bot"),
            new AgentProperties.Subagent(6, 0.3, 1200), null);

    /** Maintainers on a private issue may edit; anything else reads. No proposals here, so a run ends at once. */
    private final ToolPolicy policy = (requester, audience) -> new ToolScope(
            requester.role() == Role.MAINTAINER && audience == Audience.PRIVATE
                    ? EnumSet.of(ToolName.READ_FILE, ToolName.EDIT_FILE, ToolName.FINISH_TASK)
                    : EnumSet.of(ToolName.READ_FILE, ToolName.FINISH_TASK), null);

    private final CodeHost codeHost = new CodeHost() {
        @Override
        public CodeRevision revision(String id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String head(String branch) {
            return branch.equals("shop/fixes") ? "r7" : null;
        }

        @Override
        public PublishResult publish(PublishRequest request) {
            throw new UnsupportedOperationException();
        }
    };

    private final MockMvc http = MockMvcBuilders.standaloneSetup(new IntakeController(env.client,
            new Submissions(jdbc), new Identity(properties), new RunAccess(new Identity(properties)), new Issues(), policy, codeHost,
            properties)).build();

    @AfterEach
    void close() {
        env.close();
    }

    private static String runId(ResultActions submitted) throws Exception {
        return JsonPath.read(submitted.andReturn().getResponse().getContentAsString(), "$.runId");
    }

    private ResultActions submit(String user, String key, String issueId) throws Exception {
        var request = post("/tasks").contentType(MediaType.APPLICATION_JSON)
                .content("{\"issueId\":\"" + issueId + "\"}");
        if (user != null) {
            request.header(Identity.HEADER, user);
        }
        if (key != null) {
            request.header(IntakeController.IDEMPOTENCY_KEY, key);
        }
        return http.perform(request);
    }

    @Test
    void aRetriedSubmissionFindsTheSameRunAndTheRunsLimitsAreFrozenAtIntake() throws Exception {
        env.model.script(new RunFakes.Hold());

        String runId = runId(submit("ana", "k1", "ISSUE-101").andExpect(status().isAccepted()));
        assertThat(runId).as("its own id: the key and a suffix fresh for this submission").startsWith("run-ana-k1.");
        submit("ana", "k1", "ISSUE-101").andExpect(status().isAccepted())      // while it runs: the same run
                .andExpect(jsonPath("$.runId").value(runId));
        await().atMost(Duration.ofSeconds(20)).until(() -> env.model.inFlight() == 1);
        http.perform(get("/runs/" + runId).header(Identity.HEADER, "ana")).andExpect(status().isOk())
                .andExpect(jsonPath("$.phase").value("RUNNING"))
                .andExpect(jsonPath("$.workspace.baseRevision").value("r7"));

        env.model.release();
        await().atMost(Duration.ofSeconds(20)).until(() -> env.records.outcomes.containsKey(runId));
        submit("ana", "k1", "ISSUE-101").andExpect(status().isAccepted())      // after it ended: still that run
                .andExpect(jsonPath("$.runId").value(runId));
        assertThat(env.records.tasks).filteredOn(t -> t.runId().equals(runId)).hasSize(1);
        assertThat(env.events(runId, EventType.EVENT_TYPE_WORKFLOW_EXECUTION_STARTED)).hasSize(1);

        // What the run got was decided here: policy scope, config limits, the destination's head.
        var input = env.history(runId).getFirst().getWorkflowExecutionStartedEventAttributes().getInput();
        TaskSpec spec = GlobalDataConverter.get().fromPayloads(0, Optional.of(input), TaskSpec.class,
                TaskSpec.class);
        assertThat(spec.requester().role()).isEqualTo(Role.MAINTAINER);
        assertThat(spec.scope().tools()).contains(ToolName.EDIT_FILE);
        assertThat(spec.limits()).isEqualTo(new Limits(12, 120, 180, 0.25, 3, 5, 3, 512, 2,
                Duration.ofDays(7).toSeconds(), new Limits.Subagent(6, 0.3, 1200)));
        assertThat(spec.baseRevision()).isEqualTo("r7");
        // Temporal closes the run by its longest possible life, so its slot row can expire then.
        assertThat(env.history(runId).getFirst().getWorkflowExecutionStartedEventAttributes()
                .getWorkflowExecutionTimeout().getSeconds())
                .isEqualTo(RunLimits.executionTimeout(spec.limits()).toSeconds());
        assertThat(spec.maintainers()).as("who may approve, frozen like the limits").containsExactly("ana");
        assertThat(spec.suiteBot()).isEqualTo("suite-bot");
        assertThat(spec.eval()).isFalse();
    }

    @Test
    void aKeyIsOneSubmissionForGoodAndANewSubmissionNeverSharesARunsRecords() throws Exception {
        env.model.script(new RunFakes.Hold());
        String first = runId(submit("ana", "k2", "ISSUE-101").andExpect(status().isAccepted()));

        // The same key for another issue is not that submission: refused, not answered with the first run.
        submit("ana", "k2", "ISSUE-102").andExpect(status().isConflict());
        // The submission is the record, not Temporal's history (kept 24 h on the dev server): it names the execution
        // it started, so a retry any time later starts nothing.
        String execution = jdbc.sql("select execution from submissions where run_id = ?").param(first)
                .query(String.class).single();
        assertThat(execution).isEqualTo(env.history(first).getFirst().getWorkflowExecutionStartedEventAttributes()
                .getOriginalExecutionRunId());
        // Another key, even for the same issue, is another run with its own id: nothing keyed by run id is shared.
        String second = runId(submit("ana", "k3", "ISSUE-101").andExpect(status().isAccepted()));
        assertThat(second).isNotEqualTo(first).startsWith("run-ana-k3.");
        // Another requester's same key is theirs.
        String toms = runId(submit("tom", "k2", "ISSUE-101").andExpect(status().isAccepted()));
        assertThat(toms).startsWith("run-tom-k2.");
        env.model.release();
    }

    @Test
    void strangersKeylessSubmissionsAndUnknownIssuesAreTurnedAway() throws Exception {
        submit("mallory", "k1", "ISSUE-101").andExpect(status().isForbidden());
        submit(null, "k1", "ISSUE-101").andExpect(status().isForbidden());
        submit("ana", null, "ISSUE-101").andExpect(status().isBadRequest());
        submit("ana", "has spaces", "ISSUE-101").andExpect(status().isBadRequest());
        submit("ana", "ops-x", "ISSUE-101").andExpect(status().isBadRequest());  // run-ana-ops-x would be ambiguous
        submit("ana", "k2", "ISSUE-999").andExpect(status().isNotFound());
        http.perform(get("/runs/run-nobody-k1").header(Identity.HEADER, "ana")).andExpect(status().isNotFound());
        // Only the run's requester or a maintainer may see or cancel it; a subagent counts as its parent run.
        http.perform(get("/runs/run-ana-k1")).andExpect(status().isForbidden());
        http.perform(get("/runs/run-ana-k1").header(Identity.HEADER, "tom")).andExpect(status().isForbidden());
        http.perform(get("/runs/run-ana-k1~investigate-1").header(Identity.HEADER, "tom"))
                .andExpect(status().isForbidden());
        http.perform(get("/runs/run-tom-k1").header(Identity.HEADER, "tom")).andExpect(status().isNotFound());
        // A subagent is seen and cancelled through its run, never on its own.
        http.perform(get("/runs/run-ana-k1~investigate-1").header(Identity.HEADER, "ana"))
                .andExpect(status().isNotFound());
        http.perform(post("/runs/run-ana-k1~investigate-1/cancel").header(Identity.HEADER, "ana"))
                .andExpect(status().isNotFound());
        http.perform(post("/runs/run-ana-k1/cancel").header(Identity.HEADER, "tom"))
                .andExpect(status().isForbidden());
        http.perform(post("/runs/run-tom-k1/cancel").header(Identity.HEADER, "tom"))
                .andExpect(status().isNotFound());  // allowed; there is just no such run
        assertThat(RunIds.requesterOf("run-dana-ops-k1")).isEqualTo("dana-ops");
        assertThat(RunIds.requesterOf("run-dana-ops-k1~investigate-2")).isEqualTo("dana-ops");
    }
}
