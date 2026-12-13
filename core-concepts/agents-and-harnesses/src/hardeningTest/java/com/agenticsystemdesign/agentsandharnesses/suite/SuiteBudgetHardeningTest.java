package com.agenticsystemdesign.agentsandharnesses.suite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelAdapter;
import com.agenticsystemdesign.agentsandharnesses.fixtures.Issues;
import com.agenticsystemdesign.agentsandharnesses.policy.ToolPolicy;
import com.agenticsystemdesign.agentsandharnesses.publish.LocalCodeHost;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.trace.Metering;
import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.api.workflow.v1.WorkflowExecutionInfo;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionResponse;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionDescription;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowServiceException;
import io.temporal.client.WorkflowStub;
import io.temporal.common.converter.DefaultDataConverter;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/** Hardening, not the lesson: the suite's cap, who may start a suite, and a run that fails under it. */
class SuiteBudgetHardeningTest extends HarnessTestSupport {

    @Autowired TaskSuite suite;
    @Autowired AgentProperties properties;
    @Autowired Issues issues;
    @Autowired ToolPolicy policy;
    @Autowired LocalCodeHost codeHost;
    @Autowired ObjectProvider<ModelAdapter> adapters;
    @Autowired Metering metering;

    @Test
    void aSuiteStartsARunOnlyIfItsCapStillFitsInTheSuitesCap() throws Exception {
        model.use(ScriptedModel.script().finishes("nothing to change"));
        double runCap = properties.runBudgetUsd();

        // Room for exactly one run's cap: the first run spends a little of it, so the second can't be covered.
        TaskSuite.Report report = suite.run(List.of("ISSUE-101", "ISSUE-102"), 1, runCap);

        assertThat(report.runs()).isEqualTo(1);
        assertThat(report.skipped()).containsExactly("ISSUE-102 #1");
        assertThat(report.spendUsd()).isPositive().isLessThanOrEqualTo(report.suiteBudgetUsd());
        assertThat(report.results().getFirst().metered().modelCalls()).isEqualTo(1);
        assertThat(Files.readString(Path.of(report.savedTo()).resolveSibling(report.suiteId() + ".txt")))
                .contains("skipped (suite cap): [ISSUE-102 #1]");
    }

    @Test
    void aRunThatFailsIsReportedTheSuiteGoesOnAndOnlyOneSuiteRunsAtATime() throws Exception {
        model.use(ScriptedModel.script().slowUntilCancelled());
        double runCap = properties.runBudgetUsd();
        var suiteRun = CompletableFuture.supplyAsync(() -> suite.run(List.of("ISSUE-101", "ISSUE-102"), 1, 10 * runCap));

        for (int run = 1; run <= 2; run++) {
            int started = run;
            await().atMost(Duration.ofSeconds(60)).until(() -> model.requests().size() >= started);
            if (run == 1) {
                // While one suite runs, another is refused: the suite cap can't be spent twice.
                http().perform(post("/suite").header("X-User", "ana").contentType(MediaType.APPLICATION_JSON)
                                .content("{\"issues\":[\"ISSUE-101\"],\"repeats\":1}"))
                        .andExpect(status().isConflict());
            }
            // An operator terminates the run mid-call: it ends with no outcome.
            client.newUntypedWorkflowStub(model.requests().get(run - 1).runId()).terminate("stopped by an operator");
        }
        TaskSuite.Report report = suiteRun.get(2, TimeUnit.MINUTES);

        assertThat(report.results()).extracting(TaskSuite.RunResult::issueId, TaskSuite.RunResult::status)
                .containsExactly(tuple("ISSUE-101", null), tuple("ISSUE-102", null));
        assertThat(report.results()).allSatisfy(r -> assertThat(r.summary()).startsWith("the run failed"));
        assertThat(report.spendUsd()).isGreaterThanOrEqualTo(2 * runCap); // each failed run at its whole cap
        assertThat(Files.readString(Path.of(report.savedTo()).resolveSibling(report.suiteId() + ".txt")))
                .contains("FAILED");
    }

    @Test
    void aFailedRunThatCannotBeConfirmedClosedStopsTheSuite() {
        var execution = WorkflowExecution.newBuilder().setWorkflowId("run-x").build();
        RuntimeException[] terminateFails = new RuntimeException[1];
        WorkflowStub run = (WorkflowStub) Proxy.newProxyInstance(WorkflowStub.class.getClassLoader(),
                new Class<?>[] {WorkflowStub.class}, (proxy, method, args) -> {
                    if (method.getName().equals("terminate") && terminateFails[0] != null) {
                        throw terminateFails[0];
                    }
                    return null;
                });

        // Closed already, or never started: nothing to stop, the suite goes on.
        terminateFails[0] = new WorkflowNotFoundException(execution, "AgentRunWorkflow", null);
        TaskSuite.stop(run, "run-x");

        // Anything else (Temporal unreachable, say): the run may still be open, so no other run may start.
        terminateFails[0] = new WorkflowServiceException(execution, "AgentRunWorkflow",
                new IllegalStateException("UNAVAILABLE: io exception"));
        assertThatThrownBy(() -> TaskSuite.stop(run, "run-x")).isInstanceOf(TaskSuite.RunNotStopped.class)
                .hasMessageContaining("run-x");
    }

    @Test
    void aRunLeftOpenByAnUnconfirmedStopRefusesTheNextSuiteUntilTemporalReportsItClosed() throws Exception {
        // Temporal answers this suite's run stubs only once it is "reachable" again: until then terminate fails and
        // describe says the run is still running.
        AtomicBoolean reachable = new AtomicBoolean(false);
        WorkflowClient flaky = (WorkflowClient) Proxy.newProxyInstance(WorkflowClient.class.getClassLoader(),
                new Class<?>[] {WorkflowClient.class}, (proxy, method, args) -> {
                    Object answer = invoke(method, client, args);
                    return method.getName().equals("newUntypedWorkflowStub") && args.length == 1
                            && args[0] instanceof String runId ? unreachableUntil(reachable, (WorkflowStub) answer, runId)
                            : answer;
                });
        var suite = new TaskSuite(flaky, issues, policy, codeHost, adapters, metering, properties);
        double runCap = properties.runBudgetUsd();

        model.use(ScriptedModel.script().slowUntilCancelled());
        var first = CompletableFuture.supplyAsync(() -> suite.run(List.of("ISSUE-101"), 1, 10 * runCap));
        await().atMost(Duration.ofSeconds(60)).until(() -> !model.requests().isEmpty());
        String runId = model.requests().getFirst().runId();
        client.newUntypedWorkflowStub(runId).terminate("stopped by an operator"); // the suite's stop then fails
        assertThatThrownBy(first::join).hasCauseInstanceOf(TaskSuite.RunNotStopped.class);

        // The lock is free, but the run may still be open: a new suite is refused, naming it.
        model.use(ScriptedModel.script().finishes("nothing to change"));
        assertThatThrownBy(() -> suite.run(List.of("ISSUE-101"), 1, 10 * runCap))
                .isInstanceOf(TaskSuite.RunNotStopped.class).hasMessageContaining(runId);

        // Temporal reports it closed: the next suite runs.
        reachable.set(true);
        assertThat(suite.run(List.of("ISSUE-101"), 1, 10 * runCap).runs()).isEqualTo(1);
    }

    private static WorkflowStub unreachableUntil(AtomicBoolean reachable, WorkflowStub real, String runId) {
        var execution = WorkflowExecution.newBuilder().setWorkflowId(runId).build();
        var running = new WorkflowExecutionDescription(DescribeWorkflowExecutionResponse.newBuilder()
                .setWorkflowExecutionInfo(WorkflowExecutionInfo.newBuilder().setExecution(execution)
                        .setStatus(WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING))
                .build(), DefaultDataConverter.STANDARD_INSTANCE);
        return (WorkflowStub) Proxy.newProxyInstance(WorkflowStub.class.getClassLoader(),
                new Class<?>[] {WorkflowStub.class}, (proxy, method, args) -> {
                    if (reachable.get()) {
                        return invoke(method, real, args);
                    }
                    return switch (method.getName()) {
                        case "terminate" -> throw new WorkflowServiceException(execution, "AgentRunWorkflow",
                                new IllegalStateException("UNAVAILABLE: io exception"));
                        case "describe" -> running;
                        default -> invoke(method, real, args);
                    };
                });
    }

    private static Object invoke(Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    @Test
    void onlyAMaintainerMayRunTheSuite() throws Exception {
        for (String user : List.of("tom", "suite-bot", "")) {
            http().perform(post("/suite").header("X-User", user).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"issues\":[\"ISSUE-101\"],\"repeats\":1}"))
                    .andExpect(status().isForbidden());
        }
        http().perform(post("/suite").header("X-User", "ana").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"issues\":[\"ISSUE-101\"],\"repeats\":0}"))
                .andExpect(status().isBadRequest());
    }
}
