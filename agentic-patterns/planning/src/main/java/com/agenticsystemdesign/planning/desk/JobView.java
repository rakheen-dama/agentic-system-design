package com.agenticsystemdesign.planning.desk;

import com.agenticsystemdesign.planning.desk.Job.Closed;
import com.agenticsystemdesign.planning.desk.Job.NeedsPlan;
import com.agenticsystemdesign.planning.desk.Job.Working;
import com.agenticsystemdesign.planning.plan.Finished;
import com.agenticsystemdesign.planning.plan.Step;
import com.agenticsystemdesign.planning.plan.ValidPlan;
import java.util.List;
import java.util.stream.Collectors;

/**
 * A job as the endpoints show it.
 *
 * @param toCome the steps that will run if everything ends as expected; empty while the job waits for a plan
 * @param report what was done and what was not, written by code: a model isn't asked what it did
 */
public record JobView(String id, String request, Labels labels, String state, String why, List<PlanVersion> plans,
                      List<Done> done, List<Step> toCome, String report, String runId) {

    public record Done(String id, String tool, String batch, String outcome, String text) { }

    static JobView of(Job job) {
        List<Done> done = job.finished().stream().map(f -> new Done(f.step().id(), f.step().tool(), f.step().batch(),
                f.result().outcome(), f.result().text())).toList();
        List<Step> toCome = job.state() instanceof Working(ValidPlan plan) ? plan.steps() : List.of();
        return new JobView(job.id(), job.request(), job.labels(), name(job.state()), describe(job.state()),
                job.versions(), done, toCome, report(job, done, toCome), job.run().id());
    }

    private static String name(Job.State state) {
        return switch (state) {
            case NeedsPlan _ -> "NEEDS_PLAN";
            case Working _ -> "WORKING";
            case Closed closed -> closed.ending().name();
        };
    }

    static String describe(Job.State state) {
        return switch (state) {
            case NeedsPlan(String why) -> "needs a plan: " + why;
            case Working(ValidPlan plan) -> "steps to come: " + plan.steps().size();
            case Closed(Job.Ending ending, String why) -> ending + ": " + why;
        };
    }

    private static String report(Job job, List<Done> done, List<Step> toCome) {
        List<Step> dropped = job.versions().stream().flatMap(version -> version.dropped().stream())
                // a later plan may have done the same thing under another id
                .filter(step -> Finished.last(job.finished(), step.tool(), step.batch()).isEmpty())
                .toList();
        return describe(job.state())
                + section("Done", done.stream()
                        .map(d -> "%s %s %s: %s".formatted(d.id(), d.tool(), d.batch(), d.text())).toList())
                + section("Still to come", toCome.stream().map(Step::label).toList())
                + section("Dropped, never done", dropped.stream().map(Step::label).toList());
    }

    private static String section(String title, List<String> lines) {
        return lines.isEmpty() ? "" : lines.stream().map(line -> "\n- " + line)
                .collect(Collectors.joining("", "\n" + title + ":", ""));
    }
}
