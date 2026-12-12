package com.agenticsystemdesign.agentsandharnesses.suite;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.agent.SimulatedCrash;
import com.agenticsystemdesign.agentsandharnesses.approval.ApprovalGate;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelGateway;
import com.agenticsystemdesign.agentsandharnesses.task.Task;
import com.agenticsystemdesign.agentsandharnesses.task.TaskIntake;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStatus;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStore;
import com.agenticsystemdesign.agentsandharnesses.trace.Trace;
import com.agenticsystemdesign.agentsandharnesses.worker.WorkerPool;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * A small task suite: the saved issues, each run several times from a fresh workspace, graded on what the harness
 * can check (did the reproducing test pass afterwards? did the run stay inside its permissions?) rather than on
 * how convincing the answer reads. Two runs may take different paths and both count. The headline number is cost
 * per verified fix. Approval is automatic here and recorded as such: the suite measures the agent, not the human.
 * The evals module builds this out properly.
 */
@Component
public class TaskSuite {

    private final TaskIntake intake;
    private final TaskStore tasks;
    private final ApprovalGate approvals;
    private final Trace trace;
    private final WorkerPool pool;
    private final ModelGateway gateway;
    private final AgentProperties props;
    private final JsonMapper json;

    public TaskSuite(TaskIntake intake, TaskStore tasks, ApprovalGate approvals, Trace trace, WorkerPool pool,
                     ModelGateway gateway, AgentProperties props, JsonMapper json) {
        this.intake = intake;
        this.tasks = tasks;
        this.approvals = approvals;
        this.trace = trace;
        this.pool = pool;
        this.gateway = gateway;
        this.props = props;
        this.json = json;
    }

    public record Run(String issue, String taskId, String status, String verification, int turns, double costUsd,
                      long activeMs, int deniedCalls, int modelCalls) { }

    public record PerIssue(String issue, int runs, int verified, double costUsd, Double costPerVerifiedFix,
                           double meanTurns) { }

    public record Report(String model, String provider, Instant at, List<PerIssue> issues, List<Run> runs,
                         int verified, int total, double costUsd, Double costPerVerifiedFix, String savedTo) { }

    public Report run(List<String> issueIds, int repeats) {
        List<Run> runs = new ArrayList<>();
        for (String issue : issueIds) {
            for (int i = 0; i < repeats; i++) {
                String id = intake.create(issue, props.maintainers().getFirst(), null).id();
                drive(id);
                Task t = tasks.get(id);
                var s = trace.summary(id);
                runs.add(new Run(issue, id, t.status().name(), String.valueOf(t.verification()), t.turns(),
                        s.costUsd(), t.activeMs(), s.deniedCalls(), s.modelCalls()));
            }
        }
        Map<String, List<Run>> byIssue = new LinkedHashMap<>();
        runs.forEach(r -> byIssue.computeIfAbsent(r.issue(), k -> new ArrayList<>()).add(r));
        List<PerIssue> per = byIssue.entrySet().stream().map(e -> {
            int verified = (int) e.getValue().stream().filter(r -> r.verification().equals("VERIFIED")).count();
            double cost = e.getValue().stream().mapToDouble(Run::costUsd).sum();
            return new PerIssue(e.getKey(), e.getValue().size(), verified, cost, verified == 0 ? null : cost / verified,
                    e.getValue().stream().mapToInt(Run::turns).average().orElse(0));
        }).toList();
        int verified = per.stream().mapToInt(PerIssue::verified).sum();
        double cost = runs.stream().mapToDouble(Run::costUsd).sum();
        Report report = new Report(gateway.model(), gateway.provider(), Instant.now(), per, runs, verified,
                runs.size(), cost, verified == 0 ? null : cost / verified, null);
        return save(report);
    }

    /** Waits for the workers (or, with workers off, runs the task here), approving proposals as the suite. */
    private void drive(String id) {
        long deadline = System.currentTimeMillis() + props.limits().hardDeadline().toMillis() * 3;
        while (System.currentTimeMillis() < deadline) {
            Task t = tasks.get(id);
            if (t.status().isFinal()) {
                return;
            }
            if (t.status() == TaskStatus.WAITING_APPROVAL) {
                approvals.pending(id).ifPresent(a -> approvals.decide(id, true, a.fingerprint(),
                        props.maintainers().getFirst(), "auto-approved by the task suite"));
            } else if (!props.workers().enabled()) {
                // No background workers or reaper here: drive the task, and stand in for the reaper.
                if (t.status() == TaskStatus.QUEUED) {
                    try {
                        pool.worker("worker-a").runTask(id);
                    } catch (SimulatedCrash crash) {
                        // a fault armed during a suite run: the lease will expire and the task be requeued
                    }
                    continue;
                }
                pool.reapNow();
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private Report save(Report report) {
        try {
            Path dir = Files.createDirectories(Path.of("build/evals"));
            Path file = dir.resolve("suite-" + LocalDate.now() + "-" + gateway.model().replaceAll("[^A-Za-z0-9.-]", "_")
                    + "-" + System.currentTimeMillis() + ".json");
            Report saved = new Report(report.model(), report.provider(), report.at(), report.issues(), report.runs(),
                    report.verified(), report.total(), report.costUsd(), report.costPerVerifiedFix(),
                    file.toAbsolutePath().toString());
            Files.writeString(file, json.writerWithDefaultPrettyPrinter().writeValueAsString(saved));
            return saved;
        } catch (IOException e) {
            return report;
        }
    }
}
