package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.check.FactSheet;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.exhibit.MakersFile;
import com.agenticsystemdesign.promptchaining.gateway.Message;
import com.agenticsystemdesign.promptchaining.gateway.ModelRequest;
import com.agenticsystemdesign.promptchaining.gateway.ToolDefinition;
import java.util.List;
import java.util.stream.Collectors;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** Step one's prompt: who made the object, and when. Two fields and no prose. */
public final class FactsPrompt {

    static final String STEP = "FACTS";

    private static final String SYSTEM = "You read a curator's working notes for a small harbour museum. Two fields of "
            + "the catalogue are still empty: who made the object, and in which year. Use only what the notes say.";

    private FactsPrompt() { }

    static ModelRequest request(Exhibit exhibit, MakersFile makers) {
        List<Message> messages = List.of(Message.system(SYSTEM),
                Message.user(question("Give the two fields:", exhibit, makers)));
        List<ToolDefinition> noTools = List.of();
        int maxReplyTokens = 120;
        boolean think = false;
        double temperature = 0;
        return new ModelRequest(STEP, messages, noTools, maxReplyTokens, think, schema(exhibit, makers), temperature);
    }

    static String repair(List<String> problems) {
        return "This can't be right:\n- " + String.join("\n- ", problems)
                + "\nRead the notes again and give both fields again.";
    }

    /** The makers' working years are in here. They don't stop the misreading, but the comparison has to be fair. */
    public static String question(String ask, Exhibit exhibit, MakersFile makers) {
        return """
                %s

                Curator's notes:
                - %s

                Makers file:
                %s

                %s
                - maker: the person who made this object, by the name in the makers file; NOT_LISTED if it is nobody \
                from the file
                - made_year: the year in which this object was made""".formatted(
                exhibit.catalogueEntry(),
                String.join("\n- ", exhibit.notes()),
                makers.mentionedIn(exhibit.notes()).stream()
                        .map(maker -> "- %s, worked %d to %d".formatted(maker.name(), maker.from(), maker.to()))
                        .collect(Collectors.joining("\n")),
                ask);
    }

    /** The maker is one of the names that the notes mention, or NOT_LISTED. Any whole number may be the year. */
    public static ObjectNode schema(Exhibit exhibit, MakersFile makers) {
        ObjectNode schema = JsonNodeFactory.instance.objectNode().put("type", "object");
        ObjectNode fields = schema.putObject("properties");
        ArrayNode names = fields.putObject("maker").put("type", "string").putArray("enum");
        makers.mentionedIn(exhibit.notes()).forEach(maker -> names.add(maker.name()));
        names.add(FactSheet.NOT_LISTED);
        fields.putObject("made_year").put("type", "integer");
        schema.putArray("required").add("maker").add("made_year");
        return schema;
    }
}
