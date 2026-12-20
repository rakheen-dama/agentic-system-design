package com.agenticsystemdesign.planning.desk;

import com.agenticsystemdesign.planning.desk.Backlog.Score;
import com.agenticsystemdesign.planning.desk.Job.Closed;
import com.agenticsystemdesign.planning.desk.Job.NeedsPlan;
import com.agenticsystemdesign.planning.desk.Job.Working;
import com.agenticsystemdesign.planning.gateway.ModelException;
import com.agenticsystemdesign.planning.plan.Finished;
import com.agenticsystemdesign.planning.plan.Step;
import com.agenticsystemdesign.planning.plan.Tool;
import com.agenticsystemdesign.planning.plan.Tool.Result;
import com.agenticsystemdesign.planning.plan.ValidPlan;
import com.agenticsystemdesign.planning.planner.Planner;
import com.agenticsystemdesign.planning.planner.Planner.Round;
import com.agenticsystemdesign.planning.run.LimitException;
import com.agenticsystemdesign.planning.run.Run;
import com.agenticsystemdesign.planning.run.Runs;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The one worker for all jobs. A tick does one thing for one job: a round of planning, or one step. Between ticks a job
 * is only data, so it can be put down for a more pressing one and picked up again where it was.
 *
 * <p>One lock, one process: a request that arrives during a round of planning waits for it. A restart loses every job,
 * but not what its steps did to the world.
 */
public final class Desk {

    private final Map<String, Tool> tools;
    private final Labeller labeller;
    private final Planner planner;
    private final Backlog backlog;
    private final Runs runs;
    private final int maxReplans;
    private final Map<String, Job> jobs = new LinkedHashMap<>();
    private int ticks;

    public Desk(List<Tool> tools, Labeller labeller, Planner planner, Backlog backlog, Runs runs, int maxReplans) {
        this.tools = tools.stream().collect(Collectors.toMap(Tool::name, Function.identity()));
        this.labeller = labeller;
        this.planner = planner;
        this.backlog = backlog;
        this.runs = runs;
        this.maxReplans = maxReplans;
    }

    /**
     * Labels the job and puts it in the backlog; planning waits for its turn.
     *
     * @param supplied  a first plan to check instead of asking for one, or null
     * @param budgetUsd a lower budget for this job, or null
     * @throws IllegalArgumentException for a budget that isn't finite and above zero
     */
    public JobView submit(String request, List<Step> supplied, Double budgetUsd) {
        Run run = runs.start(budgetUsd, null);
        Labels labels = labeller.label(run, request); // a model call: not under the lock
        synchronized (this) {
            Job job = new Job("job-" + (jobs.size() + 1), request, supplied, labels, run, maxReplans);
            jobs.put(job.id(), job);
            backlog.add(job, ticks + 1);
            return JobView.of(job);
        }
    }

    /** Does the next thing for the job whose turn it is. Empty when no job is open. */
    public synchronized Optional<Tick> tick() {
        return backlog.pick(ticks + 1).map(pick -> {
            ticks++;
            return switch (pick.job().state()) {
                case NeedsPlan _ -> plan(pick.job(), pick.scores());
                case Working(ValidPlan plan) -> work(pick.job(), plan.next(), pick.scores());
                case Closed _ -> throw new IllegalStateException("the backlog picked a closed job");
            };
        });
    }

    private Tick plan(Job job, List<Score> scores) {
        boolean first = job.finished().isEmpty();
        String did = first ? "first plan" : "new plan";
        List<List<String>> refused = List.of();
        try {
            Round round = first ? planner.firstPlan(job.run(), job.request(), job.supplied())
                    : planner.newPlan(job.run(), job.request(), job.finished(), job.nextStepId());
            refused = round.refused();
            did += round.by().equals("supplied") ? " (supplied)" : "";
            if (round.plan() != null) {
                job.adopt(round);
            } else {
                job.handOver(refused.isEmpty() ? "nobody was asked for one"
                        : "the last answer was refused too: " + String.join("; ", refused.getLast()));
            }
        } catch (ModelException | LimitException e) {
            job.handOver(e.getMessage());
        }
        return new Tick(ticks, job.id(), did, refused, JobView.describe(job.state()), scores);
    }

    private Tick work(Job job, Step step, List<Score> scores) {
        Result result = tools.get(step.tool()).action()
                .apply(new Tool.Input(step.batch(), Finished.shopsOf(job.finished(), step.batch())));
        job.finish(result);
        job.run().record("STEP", Map.of("id", step.id(), "tool", step.tool(), "batch", step.batch(),
                "expected", step.expect(), "outcome", result.outcome()));
        return new Tick(ticks, job.id(), "%s: %s. %s".formatted(step.label(), result.outcome(), result.text()),
                List.of(), JobView.describe(job.state()), scores);
    }

    public synchronized Optional<JobView> find(String id) {
        return Optional.ofNullable(jobs.get(id)).map(JobView::of);
    }
}
