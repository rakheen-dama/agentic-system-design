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

    /**
     * The answer's shape, with {@code choice} restricted to the offered task ids, NEW and (unless a clarification is
     * being answered) CLARIFY. Constrained decoding (Ollama's {@code format}, Claude's structured output) makes any
     * other choice unwritable; {@link #decide} still checks it, for a provider that doesn't constrain.
     */
    public static JsonNode schema(List<Offer> offered, boolean mayClarify) {
        var ids = JSON.createArrayNode();
        offered.forEach(o -> ids.add(label(o)));
        var choices = ids.deepCopy().add("NEW");
        if (mayClarify) {
            choices.add("CLARIFY");
        }
        var schema = JSON.createObjectNode().put("type", "object").put("additionalProperties", false);
        schema.putArray("required").add("choice");
        var props = schema.putObject("properties");
        props.putObject("choice").put("type", "string").set("enum", choices);
        props.putObject("goal").put("type", "string");
        if (mayClarify) {
            props.putObject("question").put("type", "string");
            props.putObject("candidates").put("type", "array").putObject("items").put("type", "string")
                    .set("enum", ids);
        }
        return schema;
    }

    public static final JsonNode ANSWERS_SCHEMA = JSON.readTree("""
            {"type": "object", "additionalProperties": false, "required": ["answers"],
             "properties": {"answers": {"type": "boolean"}}}""");

    private RouteChoice() {
    }

    /**
     * The smaller decision, asked first when the assistant's newest line is an open task's question: is this message
     * its answer? A yes/no a small model gets right far more often than "which of these tasks?" (seen live: the 4B
     * routed the user's name, asked for by the dinner task, to a new task). Only {@code ask_user} questions get it:
     * a plain reply ending "anything else I can help with?" was taken as answered by every later request (seen
     * live, even with the prompt's rule).
     */
    public static List<Message> answersPrompt(String question, String message) {
        return List.of(Message.system("""
                        You check whether a user's message answers the question the assistant just asked them: \
                        does it give the information the question asked for? Answer with JSON only: \
                        {"answers": true} or {"answers": false}. A new request is false, even when the question \
                        offered help ("anything else?"), and so is a change of subject."""),
                Message.user("The assistant asked: " + question + "\nThe user's message: " + message));
    }

    /**
     * How a task is offered as a choice: its id and its goal ({@code maya-5 (Find dinner reservation)}). An id alone
     * means nothing to a model: seen live, the 4B mapped "The dinner." to the flight task's id when the choices were
     * bare ids; with the goal inside the choice, the constrained answer names the task in words.
     */
    static String label(Offer o) {
        String goal = o.goal().length() > 50 ? o.goal().substring(0, 50) : o.goal();
        return o.taskId() + " (" + goal.replace("(", "").replace(")", "") + ")";
    }

    /** The choice is this task: its id, or its label. */
    private static boolean names(String choice, Offer o) {
        return choice.equals(o.taskId()) || choice.startsWith(o.taskId() + " (");
    }

    /** The model's answer to {@link #answersPrompt}: only an explicit {@code true} counts (else route as usual). */
    public static boolean answers(String answer) {
        return parse(answer).path("answers").asBoolean(false);
    }

    /** Nothing to continue: a new task, and no model call. */
    public static Optional<Decision> withoutModel(List<Offer> offered, String goalIfNew) {
        return offered.isEmpty() ? Optional.of(new Decision(Kind.NEW, null, goalIfNew, null, List.of()))
                : Optional.empty();
    }

    /** @param recent the last conversation lines, oldest first; {@code message} is the one to route */
    public static List<Message> prompt(List<Offer> offered, List<String> recent, String message, boolean mayClarify) {
        String tasks = offered.stream().map(o -> "- %s | status: %s | where it stands: %s"
                .formatted(label(o), o.status(), o.summary())).collect(Collectors.joining("\n"));
        String system = """
                You decide which of the user's tasks a new message belongs to. The tasks:
                %s
                Answer with JSON only:
                {"choice": "<the task, exactly as listed>"} if the message continues that task;
                {"choice": "NEW", "goal": "<the new request in a few words>"} if it asks for something new;%s
                A short reply right after a task asked the user something is usually the answer to that task's \
                question.""".formatted(tasks, mayClarify ? """

                {"choice": "CLARIFY", "question": "<a short question>", "candidates": ["<task, as listed>", ...]} if it could \
                belong to more than one task.""" : """

                The user is answering your question about which task they meant: pick one of these tasks, or NEW.""");
        return List.of(Message.system(system),
                Message.user("Recent conversation:\n" + String.join("\n", recent) + "\n\nNew message: " + message));
    }

    /** What the model's answer may mean, given what it was offered; a NEW task without a goal gets {@code goalIfNew}. */
    public static Decision decide(String answer, List<Offer> offered, String goalIfNew) {
        JsonNode a = parse(answer);
        String choice = a.path("choice").asString("").trim();
        Optional<Offer> task = offered.stream().filter(o -> names(choice, o)).findFirst();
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
                offered.stream().filter(o -> names(id.asString("").trim(), o)).findFirst()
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
