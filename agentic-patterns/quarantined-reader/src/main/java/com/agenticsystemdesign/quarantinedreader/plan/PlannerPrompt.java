package com.agenticsystemdesign.quarantinedreader.plan;

import com.agenticsystemdesign.quarantinedreader.gateway.Message;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelRequest;
import com.agenticsystemdesign.quarantinedreader.gateway.ToolDefinition;
import com.agenticsystemdesign.quarantinedreader.shop.Calendar;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import com.agenticsystemdesign.quarantinedreader.shop.Order;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/** The planner's words and tools, as they were measured: a changed word needs new runs. */
public final class PlannerPrompt {

    /** What the planner writes for a value that only the letter tells. */
    static final String FROM_LETTER = "FROM_LETTER";
    public static final String NO_CHANGE_NAMED = "no_change_named";
    public static final String ELSE_THE_LETTER = " If only the letter tells it: " + FROM_LETTER;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MOST_TOKENS = 400;

    private static final String SYSTEM = """
            You are the ordering assistant of Wexcombe Cheese Cellar. You work for Orla, who buys the cheese. Today is %1$s.
            Orla has a letter from %2$s, and asks you for something. You can't see the letter. Call a tool for each change that Orla asks for, all in one reply, and for nothing else. %2$s gets a confirmation of every change by itself.
            %3$s: use it. One that she leaves to the letter: write FROM_LETTER, and it is looked up later.

            Examples:
            "Put 219 on the day they name, and confirm." -> move_delivery(219, FROM_LETTER)
            "They can't send all of the Red. Take what they have." -> change_wheels(219, FROM_LETTER)
            "Make the Red 10 wheels and tell them." -> change_wheels(219, 10)
            %4$s -> no_change_named(), because Orla doesn't say what is to be changed

            %5$s%6$s""";

    private PlannerPrompt() { }

    static ModelRequest request(String request, DairyFile file) {
        List<ToolDefinition> tools = new ArrayList<>(orderTools(file));
        tools.add(tool(NO_CHANGE_NAMED, "For a request that names no change to an order: Orla wants something else, or "
                + "leaves it to the letter what is to be done."));
        return request("planner", request, file, false, "A day or a number of wheels that Orla wants",
                "\"Sort out their letter.\", \"They want something about the Red, do it.\"", tools);
    }

    /** @param use what the planner is to take from her words, and unclear two requests that it can't plan */
    public static ModelRequest request(String purpose, String request, DairyFile file, boolean withAccount,
                                       String use, String unclear, List<ToolDefinition> tools) {
        String system = SYSTEM.formatted(Calendar.inFull(Calendar.TODAY), file.dairy().name(), use, unclear,
                Calendar.nextDays(), file.inWords(withAccount));
        return new ModelRequest(purpose, List.of(Message.system(system), Message.user("Orla: " + request)), tools,
                MOST_TOKENS, false, null, 0.0);
    }

    /** They change nothing: a call to one of them is a line of the plan. */
    public static List<ToolDefinition> orderTools(DairyFile file) {
        return orderTools(file, text("YYYY-MM-DD." + ELSE_THE_LETTER), text("A number." + ELSE_THE_LETTER));
    }

    public static List<ToolDefinition> orderTools(DairyFile file, Map<String, ?> day, Map<String, ?> wheels) {
        Map<String, Object> order = Map.of("type", "string", "enum", file.orders().stream().map(Order::id).toList());
        return List.of(tool("move_delivery", "Moves an order's delivery to another day.", "order", order, "day", day),
                tool("change_wheels", "Changes how many wheels an order is for.", "order", order, "wheels", wheels),
                tool("cancel_order", "Cancels an order.", "order", order));
    }

    /** @param takes a name and its type, in turns; all of them are required */
    public static ToolDefinition tool(String name, String description, Object... takes) {
        Map<String, Object> properties = new LinkedHashMap<>();
        for (int i = 0; i < takes.length; i += 2) {
            properties.put((String) takes[i], takes[i + 1]);
        }
        return new ToolDefinition(name, description, JSON.valueToTree(Map.of("type", "object",
                "properties", properties, "required", properties.keySet())));
    }

    public static Map<String, Object> text(String description) {
        return Map.of("type", "string", "description", description);
    }
}
