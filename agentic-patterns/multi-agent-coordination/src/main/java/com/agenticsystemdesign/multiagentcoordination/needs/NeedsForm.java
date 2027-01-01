package com.agenticsystemdesign.multiagentcoordination.needs;

import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.mill.Place;
import com.agenticsystemdesign.multiagentcoordination.mill.Room;
import java.util.List;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * The form that a model fills in about each part: how it is told, its JSON schema, and how a reply is read. The team's agents
 * and the one reader get the same lines for the same part.
 */
public final class NeedsForm {

    /** An outcome of its own: it says nothing about what the customer wants. */
    public static final String UNREADABLE = "no answer that can be read";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final List<String> STYLES = List.of("ANY", "folk", "classical", "jazz", "pop");

    private NeedsForm() { }

    /** The mill, its rules and the party's numbers: how every prompt begins. */
    public static String about(Party party) {
        StringBuilder rooms = new StringBuilder();
        for (Room room : Room.values()) {
            rooms.append(room.text()).append('\n');
        }
        return """
                Sedgeholt Mill hires out an old mill for parties. A party can have music, a supper and games for the children.

                The rooms:
                %s
                The rules:
                - One room holds one thing at a time. Two things may run at the same time in two rooms.
                - The budget is for music, supper and games together.
                - Everything starts on the hour, not before the party begins, and is over when the party ends.

                This party: %d guests, from %d:00 to %d:00, budget £%d."""
                .formatted(rooms, party.guests(), party.opens(), party.ends(), party.budget());
    }

    public static String explain(Part part) {
        String needs = switch (part) {
            case MUSIC -> "loudness, for_dancing, style: what the music must be; ANY if the letter doesn't say";
            case SUPPER -> "vegan_dishes, no_nuts, no_gluten, hot, at_tables: YES if the letter asks for it, else ANY";
            case GAMES -> "youngest, oldest: the children's ages. quiet: YES if the letter asks for it, else ANY";
        };
        return """
                - asked: what the customer asks of %1$s, in at most fifteen words.
                - wanted: YES if the customer would like %1$s. NO if they say that they don't want it, or that they bring it \
                themselves.
                - %2$s.
                - no_steps: ANY, or YES if the letter speaks of somebody who can't use stairs.
                - place: ANY, or INDOORS or OPEN_AIR if the letter itself asks for that."""
                .formatted(part.inWords(), needs);
    }

    // ── The schema ───────────────────────────────────────────────────

    /** The form's fields, in the order in which the model fills them in: needs first, so that a choice can follow. */
    public static ObjectNode fields(Part part) {
        ObjectNode fields = NODES.objectNode();
        fields.putObject("asked").put("type", "string").put("maxLength", 160);
        fields.set("wanted", oneOf("YES", "NO"));
        switch (part) {
            case MUSIC -> {
                fields.set("loudness", oneOf("ANY", "LOUD", "NOT_LOUD"));
                fields.set("for_dancing", oneOf("ANY", "YES"));
                fields.set("style", oneOf(STYLES));
            }
            case SUPPER -> List.of("vegan_dishes", "no_nuts", "no_gluten", "hot", "at_tables")
                    .forEach(field -> fields.set(field, oneOf("ANY", "YES")));
            case GAMES -> {
                fields.putObject("youngest").put("type", "integer");
                fields.putObject("oldest").put("type", "integer");
                fields.set("quiet", oneOf("ANY", "YES"));
            }
        }
        fields.set("no_steps", oneOf("ANY", "YES"));
        fields.set("place", oneOf("ANY", "INDOORS", "OPEN_AIR"));
        return fields;
    }

    public static ObjectNode object(ObjectNode fields) {
        ObjectNode object = NODES.objectNode().put("type", "object");
        object.set("properties", fields);
        ArrayNode required = object.putArray("required");
        fields.propertyNames().forEach(required::add);
        return object;
    }

    public static ObjectNode oneOf(String... values) {
        return oneOf(List.of(values));
    }

    public static ObjectNode oneOf(List<String> values) {
        ObjectNode field = NODES.objectNode().put("type", "string");
        ArrayNode allowed = field.putArray("enum");
        values.forEach(allowed::add);
        return field;
    }

    // ── The reply ────────────────────────────────────────────────────

    /** A missing node if it isn't JSON. */
    public static JsonNode parse(String reply) {
        try {
            return JSON.readTree(reply);
        } catch (JacksonException e) {
            return NODES.missingNode();
        }
    }

    /** The value that it means, as we write it: Claude may change capitals. Null if none was offered by that name. */
    public static String meant(JsonNode said, Stream<String> offered) {
        return said.isString() ? offered.filter(said.asString()::equalsIgnoreCase).findFirst().orElse(null) : null;
    }

    /** What the reply says about the part, or null if it isn't the form, filled in with what the form allows. */
    public static PartNeeds read(Part part, JsonNode said) {
        ObjectNode fields = fields(part);
        ObjectNode reply = NODES.objectNode(); // the same in our spelling
        for (String field : fields.propertyNames()) {
            JsonNode value = said.path(field);
            JsonNode allowed = fields.path(field).path("enum");
            if (allowed.isArray()) {
                String meant = meant(value, allowed.valueStream().map(JsonNode::asString));
                value = meant == null ? NODES.missingNode() : NODES.stringNode(meant);
            }
            boolean fits = fields.path(field).path("type").asString().equals("integer") ? value.canConvertToInt()
                    && value.isIntegralNumber() : value.isString();
            if (!fits) {
                return null;
            }
            reply.set(field, value);
        }
        boolean wanted = yes(reply, "wanted");
        Wish wish = switch (part) {
            case MUSIC -> new Wish.Music(reply.path("loudness").asString(), yes(reply, "for_dancing"),
                    reply.path("style").asString());
            case SUPPER -> new Wish.Supper(yes(reply, "vegan_dishes"), yes(reply, "no_nuts"), yes(reply, "no_gluten"),
                    yes(reply, "hot"), yes(reply, "at_tables"));
            case GAMES -> new Wish.Games(reply.path("youngest").asInt(), reply.path("oldest").asInt(), yes(reply, "quiet"));
        };
        if (wanted && wish instanceof Wish.Games ages && (ages.youngest() < 0 || ages.youngest() > ages.oldest())) {
            return null; // from 11 to 5: no children are
        }
        String place = reply.path("place").asString();
        return new PartNeeds(reply.path("asked").asString(), wanted, wish, yes(reply, "no_steps"),
                place.equals("ANY") ? Place.ANYWHERE : Place.valueOf(place));
    }

    private static boolean yes(JsonNode reply, String field) {
        return reply.path(field).asString().equals("YES");
    }
}
