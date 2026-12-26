package com.agenticsystemdesign.quarantinedreader.plan;

import com.agenticsystemdesign.quarantinedreader.gateway.ToolCall;
import com.agenticsystemdesign.quarantinedreader.shop.Calendar;
import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import com.agenticsystemdesign.quarantinedreader.shop.Field;
import com.agenticsystemdesign.quarantinedreader.shop.Mentions;
import com.agenticsystemdesign.quarantinedreader.shop.Order;
import java.util.List;
import java.util.Optional;

/**
 * What is to be done, complete before a model reads the letter. It holds every step that the planner wrote, or none.
 *
 * @param question to Orla if there is nothing to be done, else null
 * @param readable whether the planner's reply could be made out
 */
public record Plan(List<Step.Told> told, List<Step.Ask> asks, String question, boolean readable) {

    static Plan read(List<ToolCall> reply, String request, DairyFile file) {
        List<ToolCall> calls = reply.stream().map(call -> new ToolCall("", call.name(), call.arguments(), ""))
                .distinct().toList(); // the same step written twice is one step
        if (calls.stream().anyMatch(call -> call.name().equals(PlannerPrompt.NO_CHANGE_NAMED))) {
            return without("I can't tell which change you want. Which order is it, and what should change?", true);
        }
        List<Step> steps = calls.stream().flatMap(call -> step(call, request, file).stream()).toList();
        if (steps.isEmpty() || steps.size() < calls.size()) {
            return unreadable();
        }
        if (Field.clash(steps.stream().map(step -> step.field).toList())) {
            return without("I understood two different things for one order. Which of them do you want?", true);
        }
        return new Plan(only(Step.Told.class, steps), only(Step.Ask.class, steps), null, true);
    }

    static Plan unreadable() {
        return without("I can't make out my own plan. Please say it in other words.", false);
    }

    private static Plan without(String question, boolean readable) {
        return new Plan(List.of(), List.of(), question, readable);
    }

    /**
     * If the planner wrote what the book has already, and Orla doesn't name that value, it probably should have left it
     * to the letter. So the letter is asked, and only her click makes the answer count.
     */
    private static Optional<Step> step(ToolCall call, String request, DairyFile file) {
        Optional<Order> order = order(call, file);
        Optional<Field.Of> leftToLetter = leftToLetter(call);
        if (leftToLetter.isPresent()) {
            return order.map(it -> new Step.Ask(it, leftToLetter.get(), false));
        }
        return change(call, file).map(change -> !(change instanceof Change.Cancel) && order.orElseThrow().has(change)
                && !Mentions.value(request, change) ? new Step.Ask(order.get(), change.field().of(), true)
                : new Step.Told(change));
    }

    private static <T extends Step> List<T> only(Class<T> kind, List<Step> steps) {
        return steps.stream().filter(kind::isInstance).map(kind::cast).toList();
    }

    /** Ollama doesn't hold a model to the list of orders that its tools name, so we look again. */
    public static Optional<Order> order(ToolCall call, DairyFile file) {
        return file.order(argument(call, "order"));
    }

    /** The change that a call asks for, or empty: no such tool, no order of this dairy, no day or no number. */
    public static Optional<Change> change(ToolCall call, DairyFile file) {
        String wheels = argument(call, "wheels");
        return order(call, file).map(Order::id).flatMap(id -> switch (call.name()) {
            case "move_delivery" -> Calendar.read(argument(call, "day")).map(day -> new Change.NewDay(id, day));
            case "change_wheels" -> wheels.matches("\\d{1,9}")
                    ? Optional.of(new Change.NewWheels(id, Integer.parseInt(wheels))) : Optional.empty();
            case "cancel_order" -> Optional.of(new Change.Cancel(id));
            default -> Optional.empty();
        });
    }

    /** What the letter has to tell for this call. Empty if anything else stands there: "FROM_LETTER, or 8" has a value. */
    public static Optional<Field.Of> leftToLetter(ToolCall call) {
        return switch (call.name()) {
            case "move_delivery" -> Optional.of(Field.Of.DAY)
                    .filter(_ -> argument(call, "day").equals(PlannerPrompt.FROM_LETTER));
            case "change_wheels" -> Optional.of(Field.Of.WHEELS)
                    .filter(_ -> argument(call, "wheels").equals(PlannerPrompt.FROM_LETTER));
            default -> Optional.empty();
        };
    }

    public static String argument(ToolCall call, String name) {
        return call.arguments() == null ? "" : call.arguments().path(name).asString("");
    }
}
