package com.agenticsystemdesign.planning.blind;

import com.agenticsystemdesign.planning.plan.Finished;
import com.agenticsystemdesign.planning.plan.Step;
import com.agenticsystemdesign.planning.plan.Tool;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The other side of the comparison: plan once, then do every step from top to bottom. It is the usual first version: it
 * passes on what earlier steps found, and logs every outcome. But it goes by the list's order and doesn't look at
 * {@code after}, and it never asks whether the plan can work, or whether a result still fits it.
 */
public final class BlindRunner {

    /** @param text what happened, or why the runner stopped here */
    public record Line(Step step, String outcome, String text) { }

    private final Map<String, Tool> tools;

    public BlindRunner(List<Tool> tools) {
        this.tools = tools.stream().collect(Collectors.toMap(Tool::name, Function.identity()));
    }

    public List<Line> run(List<Step> steps) {
        List<Line> log = new ArrayList<>();
        List<Finished> finished = new ArrayList<>();
        for (Step step : steps) {
            Tool tool = tools.get(step.tool());
            if (tool == null) {
                log.add(new Line(step, "STOPPED", "there is no tool named " + step.tool()));
                break;
            }
            Tool.Result result = tool.action()
                    .apply(new Tool.Input(step.batch(), Finished.shopsOf(finished, step.batch())));
            finished.add(new Finished(step, result));
            log.add(new Line(step, result.outcome(), result.text()));
        }
        return log;
    }
}
