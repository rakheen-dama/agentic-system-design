package com.agenticsystemdesign.planning.planner;

import com.agenticsystemdesign.planning.plan.Finished;
import com.agenticsystemdesign.planning.plan.Step;
import com.agenticsystemdesign.planning.plan.Tool;
import com.agenticsystemdesign.planning.plan.Tool.Fact;
import java.math.BigInteger;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What the planner reads and how its answer is read. The wording was tried out on qwen3.5:4b, and it matters: the plan
 * in {@code tasks/patterns/planning-plan.md} (section 13) says what went wrong with the versions before this one.
 */
public final class PlanPrompt {

    /** The model's answer. The goal is shown to people and never checked: writing it first made the plans fuller. */
    record Answer(String goal, List<Step> steps) { }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String system;
    private final JsonNode schema;

    public PlanPrompt(List<Tool> tools) {
        this.system = """
                You plan jobs for the quality desk of Brackenfield Snacks, which makes snack bars. You write the plan; the desk carries it out step by step.
                The tools, each used on one batch:
                %s
                Rules:
                - Use only these tools, and only the steps the job needs, at most 8.
                - "after" lists the ids of the steps that must be finished before this one.
                - "expect" is the outcome the rest of your plan is made for. If the job says that something is wrong, expect the test to show it.
                - Plan the job to the end: if every step ends as you expect, nobody will ask you again. If one ends differently, you will be asked for a new plan.
                Answer with JSON only: {"goal": "what must be true when the job is finished, in one sentence", "steps": [{"id": "s1", "tool": ..., "batch": "B-07", "after": [], "expect": ...}]}"""
                .formatted(tools.stream().map(PlanPrompt::describe).collect(Collectors.joining("\n")));
        this.schema = schemaFor(tools);
    }

    /** A tool with its needs and duties in words: the same rules the validator enforces. */
    private static String describe(Tool tool) {
        String line = "- %s: %s. Ends in %s.".formatted(tool.name(), tool.what(), String.join(" or ", tool.outcomes()));
        if (!tool.needs().isEmpty()) {
            line += " Only after " + all(tool.needs(), "ended") + " for the same batch.";
        }
        if (!tool.dueAfter().isEmpty()) {
            line += tool.dueAfter().equals(tool.needs()) ? " Then it must be done."
                    : " Must be done if " + all(tool.dueAfter(), "ends") + " for the batch.";
        }
        return line;
    }

    private static String all(List<Fact> facts, String verb) {
        return facts.stream().map(fact -> "%s %s in %s".formatted(fact.tool(), verb, fact.outcome()))
                .collect(Collectors.joining(" and "));
    }

    private static JsonNode schemaFor(List<Tool> tools) {
        ObjectNode step = JSON.createObjectNode();
        step.putObject("id").put("type", "string");
        step.putObject("tool").put("type", "string")
                .set("enum", JSON.valueToTree(tools.stream().map(Tool::name).toList()));
        step.putObject("batch").put("type", "string");
        step.putObject("after").put("type", "array").putObject("items").put("type", "string");
        step.putObject("expect").put("type", "string")
                .set("enum", JSON.valueToTree(tools.stream().flatMap(tool -> tool.outcomes().stream()).distinct()
                        .toList()));
        ObjectNode schema = JSON.createObjectNode().put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        properties.putObject("goal").put("type", "string");
        ObjectNode items = properties.putObject("steps").put("type", "array").putObject("items").put("type", "object");
        items.set("properties", step);
        items.set("required", JSON.valueToTree(step.propertyNames()));
        schema.set("required", JSON.valueToTree(properties.propertyNames()));
        return schema;
    }

    public String system() {
        return system;
    }

    public JsonNode schema() {
        return schema;
    }

    String firstPlan(String request) {
        return "The job: " + request;
    }

    /**
     * Asks for what is still to come. The surprise stands last and is quoted in full: placed earlier, the 4B planned
     * for the batch the job names instead of the one that was found out.
     */
    String newPlan(String request, List<Finished> finished, BigInteger firstNewId) {
        Finished last = finished.getLast();
        Step step = last.step();
        String outcome = last.result().outcome();
        return """
                The job, as it came in: %s
                Done so far, and it stays done:
                %s

                Nobody expected this: %s %s ended in %s%s. %s
                The old plan is dropped. Plan what has to be done now that this is known, with ids from s%s. Use what the steps found out, not what the job assumed."""
                .formatted(request, finished.stream().map(done -> "- %s: %s. %s".formatted(done.step().label(),
                                done.result().outcome(), done.result().text())).collect(Collectors.joining("\n")),
                        step.tool(), step.batch(), outcome,
                        outcome.equals(step.expect()) ? "" : ", not in " + step.expect(), last.result().text(),
                        firstNewId);
    }

    String correction(List<String> problems) {
        return """
                This plan can't be carried out, and none of it has been done:
                %s
                Write the plan again without these problems."""
                .formatted(problems.stream().map(problem -> "- " + problem).collect(Collectors.joining("\n")));
    }

    /** A supplied plan in the shape of an answer, so that it can be corrected like one. */
    String asAnswer(List<Step> supplied) {
        return JSON.createObjectNode().set("steps", JSON.valueToTree(supplied)).toString();
    }

    Optional<Answer> read(String reply) {
        try {
            Answer answer = JSON.readValue(reply, Answer.class);
            return answer == null || answer.steps() == null || answer.steps().contains(null) ? Optional.empty()
                    : Optional.of(answer);
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }
}
