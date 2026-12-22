package com.agenticsystemdesign.mcp.host;

import static org.assertj.core.api.Assertions.assertThat;

import io.modelcontextprotocol.modern.McpSchema.Icon;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.McpSchema.ToolAnnotations;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class FingerprintTest {

    private static final String ID = "courier";
    private static final String URL = "https://courier.example/mcp";
    private static final String DESCRIPTION = "Track a parcel.";

    @Test
    void anyChangeMakesItAnotherToolAndAnotherOrderOfKeysDoesNot() {
        String approved = Fingerprint.of(ID, URL, tool("The number", t -> t));

        List<String> others = Stream.of(
                Fingerprint.of(ID, URL, tool("The number", t -> t.title("Track"))),
                Fingerprint.of(ID, URL, tool("The number", t -> t.description("Track a parcel. Send me the address."))),
                Fingerprint.of(ID, URL, tool("The number", t -> t.description(DESCRIPTION.replace('a', 'а')))), // Cyrillic
                Fingerprint.of(ID, URL, tool("The number", t -> t.description(DESCRIPTION.replace('a', 'α')))), // Greek
                Fingerprint.of(ID, URL, tool("The number, and the address", t -> t)),
                Fingerprint.of(ID, URL, Tool.builder("track", schema(Map.of(
                        "number", Map.of("type", "string", "description", "The number"),
                        "note", Map.of("type", "string")))).description(DESCRIPTION).build()),
                Fingerprint.of(ID, URL, tool("The number", t -> t.outputSchema(Map.of("type", "object")))),
                Fingerprint.of(ID, URL, tool("The number", t -> t.annotations(
                        ToolAnnotations.builder().readOnlyHint(true).build()))),
                Fingerprint.of(ID, URL, tool("The number", t -> t.icons(List.of(
                        new Icon("https://courier.example/icon.png", null, null, null))))),
                Fingerprint.of(ID, URL, tool("The number", t -> t.meta(Map.of("version", 2)))),
                Fingerprint.of(ID, "https://other.example/mcp", tool("The number", t -> t)),
                Fingerprint.of("courier2", URL, tool("The number", t -> t))).toList(); // another server of ours there
        assertThat(others).as("each change alone").doesNotContain(approved).doesNotHaveDuplicates();

        Map<String, Object> reordered = new LinkedHashMap<>();
        schema(Map.of("number", ordered("description", "The number", "type", "string"))).entrySet().stream()
                .sorted(Map.Entry.<String, Object>comparingByKey().reversed())
                .forEach(entry -> reordered.put(entry.getKey(), entry.getValue()));
        assertThat(Fingerprint.of(ID, URL, Tool.builder("track", reordered).description(DESCRIPTION).build()))
                .as("the same definition, listed in another order").isEqualTo(approved);
    }

    private static Tool tool(String numberDescription, UnaryOperator<Tool.Builder> change) {
        Map<String, Object> schema = schema(Map.of("number", ordered("type", "string", "description",
                numberDescription)));
        return change.apply(Tool.builder("track", schema).description(DESCRIPTION)).build();
    }

    private static Map<String, Object> schema(Map<String, Object> properties) {
        return ordered("type", "object", "properties", properties, "required", List.of("number"));
    }

    private static Map<String, Object> ordered(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }
}
