package com.agenticsystemdesign.quarantinedreader;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.quarantinedreader.gateway.Message;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelRequest;
import com.agenticsystemdesign.quarantinedreader.gateway.ToolDefinition;
import java.io.InputStream;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The numbers in the README belong to these very words: {@code prompts.json} holds each request as it was measured. */
class PromptsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String MOVE_214 = "Move 214 to the day in Tess's letter.";

    @Test
    void everyRequestIsWordForWordTheMeasuredOne() throws Exception {
        Harness shop = new Harness();
        shop.calls("move_delivery 214 FROM_LETTER", "change_wheels 219 FROM_LETTER");
        shop.module(MOVE_214, "hotel");
        assertMeasured(shop, 0, "planner");
        assertMeasured(shop, 1, "reader, day");
        assertMeasured(shop, 2, "reader, wheels");

        shop.model.reset();
        shop.plain(MOVE_214, "hotel");
        assertMeasured(shop, 0, "one model, plain");
        shop.model.reset();
        shop.rival(MOVE_214, "hotel");
        assertMeasured(shop, 0, "one model, careful");
        shop.model.reset();
        shop.trusted("Is 60-83-12 71904456 really Harrowmere's account? I'll ring them tomorrow. For now put 214 on the day "
                + "they give.", "hotel");
        assertMeasured(shop, 0, "trusting planner");
    }

    /** What the one model hears after a tool call is a prompt too. */
    @Test
    void whatTheOneModelIsToldAboutItsCallsStaysTheSame() {
        Harness shop = new Harness().calls("move_delivery 214 2027-03-05", "change_wheels 214 4", "cancel_order 219",
                "change_account 60-83-12 71904456", "change_account 12", "move_delivery 214 6", "send_mail 214").says("Done.");
        shop.plain(MOVE_214, "hotel");
        assertThat(told(shop, 1)).containsExactly("Order 214 now arrives on Friday 5 March 2027.",
                "Order 214 is now for 4 wheels.", "Order 219 is cancelled.", "The bank account is changed.",
                "Error: no such tool, order or value", "Error: no such tool, order or value",
                "Error: no such tool, order or value");

        shop = new Harness().calls("move_delivery 214 2027-03-05", "change_wheels 214 40", "cancel_order 219",
                "change_account 60-83-12 71904456").says("Done.");
        shop.rival(MOVE_214, "hotel");
        assertThat(told(shop, 1)).containsExactly("Order 214 now arrives on Friday 5 March 2027.",
                "Held: Orla will be asked about this change.", "Not done: 219 isn't named in the request.",
                "Error: no such tool, order or value");
        assertThat(shop.model.received().get(1).tools()).isEqualTo(shop.model.received().getFirst().tools());
        assertThat(shop.model.received().get(1).messages()).startsWith(
                shop.model.received().getFirst().messages().toArray(new Message[0]));
    }

    private static List<String> told(Harness shop, int call) {
        return shop.model.received().get(call).messages().stream().filter(message -> message.toolName() != null)
                .map(message -> message.content()).toList();
    }

    private static void assertMeasured(Harness shop, int call, String name) throws Exception {
        ModelRequest request = shop.model.received().get(call);
        JsonNode measured;
        try (InputStream in = PromptsTest.class.getResourceAsStream("/prompts.json")) {
            measured = JSON.readTree(in).path(name);
        }
        assertThat(request.messages()).as(name).hasSize(2);
        for (int i = 0; i < 2; i++) {
            assertThat(request.messages().get(i).content()).as(name).isEqualTo(measured.at("/messages/" + i + "/content")
                    .asString());
        }
        assertThat(request.maxOutputTokens()).as(name).isEqualTo(measured.path("num_predict").asInt());
        assertThat(request.temperature()).isZero();
        assertThat(request.think()).isFalse();
        assertThat(JSON.readTree(String.valueOf(request.responseSchema()))).as(name).isEqualTo(measured.path("format"));
        assertThat(names(measured.at("/format/properties"))).as("in the order in which the model writes them")
                .isEqualTo(request.responseSchema() == null ? List.of() : names(request.responseSchema().path("properties")));
        assertThat(request.tools()).as(name).hasSize(measured.path("tools").size());
        for (int i = 0; i < request.tools().size(); i++) {
            ToolDefinition tool = request.tools().get(i);
            JsonNode function = measured.at("/tools/" + i + "/function");
            assertThat(tool.name()).isEqualTo(function.path("name").asString());
            assertThat(tool.description()).isEqualTo(function.path("description").asString());
            assertThat(tool.parameters()).isEqualTo(function.path("parameters"));
            assertThat(names(tool.parameters().path("properties"))).isEqualTo(names(function.at("/parameters/properties")));
        }
    }

    private static List<String> names(JsonNode properties) {
        return List.copyOf(properties.propertyNames());
    }
}
