package com.agenticsystemdesign.personalassistant.conversation;

import com.agenticsystemdesign.personalassistant.gateway.Message;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Component 3, the router's rules. Pure: what the router model is shown, and what its answer may mean.
 *
 * <p>Guarantee: <b>a message goes only to a task it was offered, to a new task, or back to the user as a
 * question</b>. The model's answer is checked against the offered set: an offered task id continues that task,
 * {@code NEW} starts one, {@code CLARIFY} asks, with candidates restricted to offered tasks. Anything else (an id that
 * wasn't offered, a malformed answer, no answer) asks too: a wrong guess would put the user's words in the wrong task,
 * where they can change a booking. While a question is open, the offered set is its candidates, so the answer
 * resolves against them.
 */
public final class RouteChoice {

    public enum Kind { TASK, NEW, CLARIFY }

    /** A task the router may pick. */
    public record Offer(String taskId, String goal, String summary, String status) { }

    public record Decision(Kind kind, String taskId, String goal, String question, List<Offer> candidates) { }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** The answer's shape (constrained decoding where the provider supports it). */
    public static final JsonNode SCHEMA = JSON.readTree("""
            {"type": "object", "additionalProperties": false, "required": ["choice"],
             "properties": {"choice": {"type": "string"}, "goal": {"type": "string"},
                            "question": {"type": "string"}, "candidates": {"type": "array", "items": {"type": "string"}}}}""");

    private RouteChoice() {
    }

    /** Nothing to continue: a new task, and no model call. */
    public static Optional<Decision> withoutModel(List<Offer> offered, String goalIfNew) {
        return offered.isEmpty() ? Optional.of(new Decision(Kind.NEW, null, goalIfNew, null, List.of()))
                : Optional.empty();
    }

    /** @param recent the last conversation lines, oldest first; {@code message} is the one to route */
    public static List<Message> prompt(List<Offer> offered, List<String> recent, String message) {
        String tasks = offered.stream().map(o -> "- id: %s | goal: %s | status: %s | where it stands: %s"
                .formatted(o.taskId(), o.goal(), o.status(), o.summary())).collect(Collectors.joining("\n"));
        String system = """
                You decide which of the user's tasks a new message belongs to. The tasks:
                %s
                Answer with JSON only:
                {"choice": "<task id>"} if the message continues that task;
                {"choice": "NEW", "goal": "<the new request in a few words>"} if it asks for something new;
                {"choice": "CLARIFY", "question": "<a short question>", "candidates": ["<task id>", ...]} if it could \
                belong to more than one task.""".formatted(tasks);
        return List.of(Message.system(system),
                Message.user("Recent conversation:\n" + String.join("\n", recent) + "\n\nNew message: " + message));
    }

    /** What the model's answer may mean, given what it was offered; a NEW task without a goal gets {@code goalIfNew}. */
    public static Decision decide(String answer, List<Offer> offered, String goalIfNew) {
        JsonNode a = parse(answer);
        String choice = a.path("choice").asString("").trim();
        Optional<Offer> task = offered.stream().filter(o -> o.taskId().equals(choice)).findFirst();
        if (task.isPresent()) {
            return new Decision(Kind.TASK, task.get().taskId(), null, null, List.of());
        }
        if (choice.equalsIgnoreCase("NEW")) {
            String goal = a.path("goal").asString("").trim();
            return new Decision(Kind.NEW, null, goal.isEmpty() ? goalIfNew : goal, null, List.of());
        }
        List<Offer> candidates = new ArrayList<>();
        if (choice.equalsIgnoreCase("CLARIFY")) {
            for (JsonNode id : a.path("candidates")) {
                offered.stream().filter(o -> o.taskId().equals(id.asString(""))).findFirst()
                        .filter(o -> !candidates.contains(o)).ifPresent(candidates::add);
            }
        }
        List<Offer> asked = candidates.size() >= 2 ? candidates : offered;
        String question = choice.equalsIgnoreCase("CLARIFY") && !a.path("question").asString("").isBlank()
                ? a.path("question").asString() : defaultQuestion(asked);
        return new Decision(Kind.CLARIFY, null, null, question, asked);
    }

    private static String defaultQuestion(List<Offer> candidates) {
        return "Which is this about: " + candidates.stream().map(o -> "\"" + o.goal() + "\"")
                .collect(Collectors.joining(" or ")) + "? Or is it something new?";
    }

    private static JsonNode parse(String answer) {
        try {
            JsonNode node = answer == null || answer.isBlank() ? null : JSON.readTree(answer);
            return node != null && node.isObject() ? node : JSON.createObjectNode();
        } catch (RuntimeException e) {
            return JSON.createObjectNode();
        }
    }
}
