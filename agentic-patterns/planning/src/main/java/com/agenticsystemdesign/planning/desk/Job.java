package com.agenticsystemdesign.planning.desk;

import com.agenticsystemdesign.planning.plan.Finished;
import com.agenticsystemdesign.planning.plan.Step;
import com.agenticsystemdesign.planning.plan.Tool.Due;
import com.agenticsystemdesign.planning.plan.Tool.Result;
import com.agenticsystemdesign.planning.plan.ValidPlan;
import com.agenticsystemdesign.planning.planner.Planner.Round;
import com.agenticsystemdesign.planning.run.Run;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One job: what has been done, which only grows, and what is still to come, which is one of three things. After a
 * surprise it is {@link NeedsPlan}, and that has no steps in it. So there is no old plan to fall back on, and the way
 * on is a new accepted plan or a person.
 *
 * <p>Not thread-safe: the desk uses it under its lock.
 */
public final class Job {

    public sealed interface State { }

    public record NeedsPlan(String why) implements State { }

    public record Working(ValidPlan toCome) implements State { }

    public record Closed(Ending ending, String why) implements State { }

    /** {@code DONE}: every step of the last plan ended as expected. Not that the request was understood. */
    public enum Ending { DONE, NEEDS_A_PERSON }

    private static final Pattern STEP_ID = Pattern.compile("s(\\d+)");

    private final String id;
    private final String request;
    private final List<Step> supplied;
    private final Labels labels;
    private final Run run;
    private final int maxReplans;
    private final List<Finished> finished = new ArrayList<>();
    private final List<PlanVersion> versions = new ArrayList<>();
    private State state = new NeedsPlan("first plan");

    /** @param supplied a first plan that came with the request, unchecked, or null */
    public Job(String id, String request, List<Step> supplied, Labels labels, Run run, int maxReplans) {
        this.id = id;
        this.request = request;
        this.supplied = supplied;
        this.labels = labels;
        this.run = run;
        this.maxReplans = maxReplans;
    }

    /** Sets what is still to come. What was done isn't part of a plan, so no plan can change it. */
    public void adopt(Round round) {
        if (!(state instanceof NeedsPlan(String why))) {
            throw new IllegalStateException(id + " isn't waiting for a plan");
        }
        versions.add(new PlanVersion(versions.size() + 1, round.by(), why, round.goal(), round.plan().steps(),
                List.of()));
        state = round.plan().isEmpty() ? new Closed(Ending.DONE, "nothing left to do") : new Working(round.plan());
    }

    /** The plan's next step has been done, and this is how it ended. */
    public void finish(Result result) {
        if (!(state instanceof Working(ValidPlan plan))) {
            throw new IllegalStateException(id + " has no step to finish");
        }
        Step step = plan.next();
        ValidPlan rest = plan.rest();
        finished.add(new Finished(step, result));
        String surprise = surprise(step, result, rest);
        if (surprise == null) {
            state = rest.isEmpty() ? new Closed(Ending.DONE, "every step ended as planned") : new Working(rest);
            return;
        }
        versions.add(versions.removeLast().endedWith(rest.steps()));
        state = versions.size() <= maxReplans ? new NeedsPlan(surprise) : new Closed(Ending.NEEDS_A_PERSON,
                surprise + "; that was plan " + versions.size() + ", and there are no more tries");
    }

    /** What the plan didn't count on, or null: another outcome, or an outcome that calls for something it lacks. */
    private String surprise(Step step, Result result, ValidPlan rest) {
        if (!result.outcome().equals(step.expect())) {
            return "%s was expected to end in %s, but ended in %s"
                    .formatted(step.id(), step.expect(), result.outcome());
        }
        Due next = result.next();
        return next == null || next.isMetBy(finished, rest.steps()) ? null
                : "%s found that %s is the batch to check".formatted(step.id(), next.batch());
    }

    /** No usable plan came. Nothing is left to run, so the safe ending needs no model. */
    public void handOver(String whyNoPlan) {
        if (!(state instanceof NeedsPlan(String why))) {
            throw new IllegalStateException(id + " isn't waiting for a plan");
        }
        state = new Closed(Ending.NEEDS_A_PERSON, why + "; no usable plan: " + whyNoPlan);
    }

    /**
     * One above every step id used so far, so that a reference to a finished step stays clear. Every id the validator
     * accepts is counted, however many digits it has; ids of another shape can't clash with this one.
     */
    BigInteger nextStepId() {
        return versions.stream().flatMap(version -> version.steps().stream())
                .map(step -> STEP_ID.matcher(step.id())).filter(Matcher::matches)
                .map(id -> new BigInteger(id.group(1))).max(BigInteger::compareTo).orElse(BigInteger.ZERO)
                .add(BigInteger.ONE);
    }

    public String id() {
        return id;
    }

    public String request() {
        return request;
    }

    List<Step> supplied() {
        return supplied;
    }

    public Labels labels() {
        return labels;
    }

    public Run run() {
        return run;
    }

    public State state() {
        return state;
    }

    public boolean isOpen() {
        return !(state instanceof Closed);
    }

    public List<Finished> finished() {
        return List.copyOf(finished);
    }

    public List<PlanVersion> versions() {
        return List.copyOf(versions);
    }
}
