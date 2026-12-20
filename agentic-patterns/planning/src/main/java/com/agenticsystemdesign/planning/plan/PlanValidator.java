package com.agenticsystemdesign.planning.plan;

import com.agenticsystemdesign.planning.plan.Tool.Due;
import com.agenticsystemdesign.planning.plan.Tool.Fact;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Decides whether a list of steps can be carried out from where the job stands, and whether it goes to the end. It
 * doesn't ask a model, and it can't tell whether the plan is a good idea: a plan about the wrong batch passes.
 *
 * <p>It reports everything that is wrong at once, in words the planner can act on.
 */
public final class PlanValidator {

    public sealed interface Check { }

    public record Accepted(ValidPlan plan) implements Check { }

    public record Rejected(List<String> problems) implements Check { }

    private static final int MAX_STEPS = 8;
    private static final Pattern BATCH = Pattern.compile("B-\\d+");

    private final Map<String, Tool> tools = new LinkedHashMap<>();

    public PlanValidator(List<Tool> tools) {
        tools.forEach(tool -> this.tools.put(tool.name(), tool));
    }

    /** @param finished what the job has already done; empty for a first plan */
    public Check check(List<Step> steps, List<Finished> finished) {
        if (steps.isEmpty() && finished.isEmpty()) {
            return new Rejected(List.of("the plan has no steps"));
        }
        List<String> problems = new ArrayList<>();
        if (steps.size() > MAX_STEPS) {
            problems.add("the plan has %d steps; at most %d are allowed".formatted(steps.size(), MAX_STEPS));
        }
        Map<String, Step> byId = checkIds(steps, finished, problems);
        for (Step step : steps) {
            Tool tool = tools.get(step.tool());
            if (tool == null) {
                problems.add("%s: there is no tool named %s".formatted(step.id(), step.tool()));
                continue;
            }
            checkUsedOnce(step, steps, finished, problems);
            checkFields(step, tool, problems);
            checkWaits(step, byId, finished, problems);
            checkNeeds(step, tool, byId, finished, problems);
        }
        checkGoesToTheEnd(steps, finished, problems);
        checkForCycles(byId, problems);
        return problems.isEmpty() ? new Accepted(new ValidPlan(steps)) : new Rejected(List.copyOf(problems));
    }

    private static Map<String, Step> checkIds(List<Step> steps, List<Finished> finished, List<String> problems) {
        Map<String, Step> byId = new LinkedHashMap<>();
        for (Step step : steps) {
            if (!Step.ID.matcher(step.id()).matches()) { // quoted only in part: an id can be any length
                String shown = step.id().length() <= 12 ? step.id() : step.id().substring(0, 12) + "...";
                problems.add(shown + ": an id is s and a number of at most nine digits, such as s1");
                continue;
            }
            if (byId.put(step.id(), step) != null) {
                problems.add(step.id() + ": this id is used twice");
            }
            if (isFinished(step.id(), finished)) { // "after s3" has to mean the s3 that was done
                problems.add(step.id() + ": this id belongs to a finished step; use a new id");
            }
        }
        return byId;
    }

    private static void checkUsedOnce(Step step, List<Step> steps, List<Finished> finished, List<String> problems) {
        String use = "%s: %s of %s is already ".formatted(step.id(), step.tool(), step.batch());
        Finished.last(finished, step.tool(), step.batch()).ifPresentOrElse(
                done -> problems.add(use + "done, in " + done.step().id()),
                () -> steps.stream().takeWhile(other -> other != step)
                        .filter(other -> other.tool().equals(step.tool()) && other.batch().equals(step.batch()))
                        .findFirst().ifPresent(first -> problems.add(use + "in the plan, as " + first.id())));
    }

    private static void checkFields(Step step, Tool tool, List<String> problems) {
        if (!BATCH.matcher(step.batch()).matches()) {
            problems.add("%s: %s is not a batch".formatted(step.id(), step.batch()));
        }
        if (!tool.outcomes().contains(step.expect())) {
            problems.add("%s: %s can't end in %s; it ends in %s".formatted(step.id(), step.tool(), step.expect(),
                    String.join(" or ", tool.outcomes())));
        }
    }

    private static void checkWaits(Step step, Map<String, Step> byId, List<Finished> finished,
                                   List<String> problems) {
        for (String id : step.after()) {
            if (id.equals(step.id())) {
                problems.add(id + ": waits for itself");
            } else if (!byId.containsKey(id) && !isFinished(id, finished)) {
                problems.add("%s: waits for %s, which is not in the plan".formatted(step.id(), id));
            }
        }
    }

    /**
     * A need is met by what really happened, or else by a step this one waits for. If that step then ends in another
     * way, the rest of the plan is dropped: so whenever a step runs, its needs are facts.
     */
    private static void checkNeeds(Step step, Tool tool, Map<String, Step> byId, List<Finished> finished,
                                   List<String> problems) {
        Set<Step> upstream = upstream(step, byId);
        for (Fact need : tool.needs()) {
            Finished.last(finished, need.tool(), step.batch()).ifPresentOrElse(done -> {
                if (!done.result().outcome().equals(need.outcome())) {
                    problems.add("%s: %s is not possible for %s, because %s of %s ended in %s".formatted(step.id(),
                            step.tool(), step.batch(), need.tool(), step.batch(), done.result().outcome()));
                }
            }, () -> {
                if (upstream.stream().noneMatch(earlier -> earlier.tool().equals(need.tool())
                        && earlier.batch().equals(step.batch()) && earlier.expect().equals(need.outcome()))) {
                    problems.add("%s: %s of %s needs an earlier step, %s of %s, that is expected to end in %s"
                            .formatted(step.id(), step.tool(), step.batch(), need.tool(), step.batch(),
                                    need.outcome()));
                }
            });
        }
    }

    /** Every step this one waits for, directly or through others. */
    private static Set<Step> upstream(Step step, Map<String, Step> byId) {
        Set<Step> found = new LinkedHashSet<>();
        List<Step> toVisit = new ArrayList<>(List.of(step));
        while (!toVisit.isEmpty()) {
            for (String id : toVisit.removeLast().after()) {
                Step earlier = byId.get(id);
                if (earlier != null && found.add(earlier)) {
                    toVisit.add(earlier);
                }
            }
        }
        return found;
    }

    /**
     * Adds up what is known (real outcomes) and what the plan counts on (expected ones), and asks for every step that
     * is due then. A job ends only when all its expectations came true, so the sum also holds for what really happened.
     */
    private void checkGoesToTheEnd(List<Step> steps, List<Finished> finished, List<String> problems) {
        Map<String, Set<Fact>> facts = new LinkedHashMap<>();
        finished.forEach(done -> facts.computeIfAbsent(done.step().batch(), batch -> new HashSet<>())
                .add(new Fact(done.step().tool(), done.result().outcome())));
        steps.forEach(step -> facts.computeIfAbsent(step.batch(), batch -> new HashSet<>())
                .add(new Fact(step.tool(), step.expect())));
        facts.forEach((batch, known) -> tools.values().stream()
                .filter(tool -> !tool.dueAfter().isEmpty() && known.containsAll(tool.dueAfter()))
                .filter(tool -> !new Due(tool.name(), batch).isMetBy(finished, steps))
                .forEach(tool -> problems.add("the plan stops too early: %s of %s must be done if %s".formatted(
                        tool.name(), batch, tool.dueAfter().stream()
                                .map(fact -> "%s of %s ends in %s".formatted(fact.tool(), batch, fact.outcome()))
                                .collect(Collectors.joining(" and "))))));
        for (Finished done : finished) {
            Due next = done.result().next();
            if (next != null && !next.isMetBy(finished, steps)) {
                problems.add(("the plan stops too early: %s of %s must be done, because %s found that it is the "
                        + "batch to check").formatted(next.tool(), next.batch(), done.step().id()));
            }
        }
    }

    private static void checkForCycles(Map<String, Step> byId, List<String> problems) {
        Map<String, Step> waiting = new LinkedHashMap<>(byId);
        while (waiting.values().removeIf(step -> step.after().stream()
                .filter(id -> !id.equals(step.id())) // already reported
                .noneMatch(waiting::containsKey))) {
            // each pass removes the steps that could start by now
        }
        if (!waiting.isEmpty()) {
            problems.add("these steps wait for each other, so none can start: " + String.join(", ", waiting.keySet()));
        }
    }

    private static boolean isFinished(String id, List<Finished> finished) {
        return finished.stream().anyMatch(done -> done.step().id().equals(id));
    }
}
