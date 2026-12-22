package com.agenticsystemdesign.a2a.caterer.kitchen;

import com.agenticsystemdesign.a2a.gateway.Message;
import com.agenticsystemdesign.a2a.gateway.ModelGateway;
import com.agenticsystemdesign.a2a.gateway.ModelRequest;
import com.agenticsystemdesign.a2a.run.Run;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The model's part of the agent: it picks the dishes of one course. Nobody checks here whether the choice suits the
 * order. How good this agent is, is the kitchen's own business, and no caller can see it.
 */
@Component
public class MenuPlanner {

    /** The same dish twice when the vegan guests get what everybody gets. */
    public record Choice(Dish dish, Dish veganDish) { }

    // Probed word for word against qwen3.5:4b (the plan, section 14): a changed word needs a new probe.
    private static final String SYSTEM = """
            You plan one course of a buffet lunch for Copperpan Kitchen. Choose from the dishes listed, nothing else.
            - dish: what most guests get.
            - veganDish: what the vegan guests get. It must be marked vegan. It may be the same dish.
            - If the order says "no nuts", neither dish may contain nuts.
            Answer with JSON only.""";

    private final ModelGateway gateway;
    private final JsonMapper json;

    public MenuPlanner(ModelGateway gateway, JsonMapper json) {
        this.gateway = gateway;
        this.json = json;
    }

    /** @throws IllegalStateException when the model's answer names no dish of this course */
    public Choice plan(Run run, MenuOrder order, Course course) {
        List<Dish> dishes = Kitchen.dishes(course);
        String user = "Course: %s\nOrder: %d guests, %d of them vegan%s\nDishes:\n%s".formatted(course.word(),
                order.guests(), order.vegans(), order.noNuts() ? ", no nuts" : "",
                dishes.stream().map(MenuPlanner::line).collect(Collectors.joining("\n")));
        String answer = gateway.complete(run, new ModelRequest("menu", List.of(Message.system(SYSTEM),
                Message.user(user)), List.of(), 60, false, schema(dishes), 0.0)).content();
        try {
            JsonNode choice = json.readTree(answer);
            return new Choice(dish(dishes, choice.path("dish")), dish(dishes, choice.path("veganDish")));
        } catch (JacksonException e) {
            throw new IllegalStateException("the model's answer isn't JSON", e);
        }
    }

    private static String line(Dish dish) {
        return "- %s: %s; %s; contains %s".formatted(dish.id(), dish.name(), dish.vegan() ? "vegan" : "not vegan",
                dish.contains().isEmpty() ? "none" : String.join(", ", dish.contains()));
    }

    private static Dish dish(List<Dish> dishes, JsonNode id) {
        return dishes.stream().filter(dish -> dish.id().equals(id.asString(""))).findAny()
                .orElseThrow(() -> new IllegalStateException("the model named no dish of this course"));
    }

    private JsonNode schema(List<Dish> dishes) {
        ObjectNode schema = json.createObjectNode().put("type", "object").put("additionalProperties", false);
        schema.putArray("required").add("dish").add("veganDish");
        ObjectNode properties = schema.putObject("properties");
        for (String field : List.of("dish", "veganDish")) {
            ArrayNode ids = properties.putObject(field).put("type", "string").putArray("enum");
            dishes.forEach(dish -> ids.add(dish.id()));
        }
        return schema;
    }
}
