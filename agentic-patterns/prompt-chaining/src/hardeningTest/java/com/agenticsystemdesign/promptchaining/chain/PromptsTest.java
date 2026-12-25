package com.agenticsystemdesign.promptchaining.chain;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.gateway.ModelRequest;
import com.agenticsystemdesign.promptchaining.naive.OnePrompt;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What the requests promise: the model can say "nobody", it is told who worked when, and the comparison is fair. */
class PromptsTest {

    private static final String MAKERS_FILE = """
            Makers file:
            - Thomas Varrick, worked 1815 to 1859
            - Edith Varrick, worked 1859 to 1884

            """;

    private final Harness museum = new Harness();
    private final Exhibit compass = museum.exhibit("compass");

    @Test
    void theFactsStepOffersTheMakersInTheNotesOrNobody() {
        ModelRequest facts = FactsPrompt.request(compass, museum.makers);

        assertThat(facts.responseSchema()).isEqualTo(json("""
                {"type": "object", "properties": {
                   "maker": {"type": "string", "enum": ["Thomas Varrick", "Edith Varrick", "NOT_LISTED"]},
                   "made_year": {"type": "integer"}},
                 "required": ["maker", "made_year"]}"""));
        assertThat(user(facts)).contains(MAKERS_FILE).contains(String.join("\n- ", compass.notes()))
                .contains("NOT_LISTED if it is nobody from the file");
    }

    @Test
    void theOnePromptGetsAllThatTheFactsStepGets() {
        new OnePrompt(museum.gateway, museum.makers).run(museum.run(1), compass);

        ModelRequest facts = FactsPrompt.request(compass, museum.makers);
        ModelRequest onePrompt = museum.model.received().getFirst();
        assertThat(user(onePrompt)).startsWith(user(facts).replace("the two fields:", "the two fields first:"));
        JsonNode schema = onePrompt.responseSchema();
        assertThat(schema.path("properties").path("maker"))
                .isEqualTo(facts.responseSchema().path("properties").path("maker"));
        assertThat(schema.path("properties").propertyNames()).as("the facts come first")
                .containsExactly("maker", "made_year", "label", "audio", "children");
        assertThat(schema.path("required"))
                .isEqualTo(json("[\"maker\", \"made_year\", \"label\", \"audio\", \"children\"]"));
    }

    private static String user(ModelRequest request) {
        return request.messages().getLast().content();
    }

    private static JsonNode json(String text) {
        return JsonMapper.builder().build().readTree(text);
    }
}
