package com.agenticsystemdesign.multiagentcoordination.exam;

import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A letter and its key, written by somebody who has seen no prompt. Code grades by the key alone, so a wrong key would hide a
 * difference: {@link #read} refuses a file whole for one mistake, before any model is asked.
 *
 * @param kind    possible: all three parts can be had; fewer: she wants fewer, and they can; impossible: what she wants can't
 * @param parts   what she wants
 * @param wishes  for each part, what has to hold of the entry, the room and the hours
 * @param order   pairs: the first is over before the second starts
 */
public record ExamLetter(String id, String kind, String request, Party party, List<String> parts,
                         Map<String, List<Wish>> wishes, List<List<String>> order) {

    /** {@code ["loud", "==", false]} in the file. */
    public record Wish(String field, String operator, JsonNode value) {

        @Override
        public String toString() {
            return field + " " + operator + " " + value;
        }
    }

    private static final Map<String, String> FIELDS_OF_ALL = Map.of("cost", "number", "room", "room", "indoors", "boolean",
            "stepfree", "boolean", "start", "number", "end", "number");
    private static final Map<String, Map<String, String>> FIELDS = Map.of(
            "music", Map.of("style", "style", "loud", "boolean", "dance", "boolean"),
            "supper", Map.of("vegan", "boolean", "nutfree", "boolean", "glutenfree", "boolean", "hot", "boolean",
                    "seated", "boolean"),
            "games", Map.of("lo", "number", "hi", "number", "quiet", "boolean"));
    private static final Map<String, Set<String>> WORDS = Map.of("room", Set.of("MILL_FLOOR", "LOFT", "YARD"),
            "style", Set.of("folk", "classical", "jazz", "pop"));

    public static List<ExamLetter> read(InputStream file, ExamWorld world) throws IOException {
        List<ExamLetter> letters = JsonMapper.shared().readTree(file).valueStream().map(ExamLetter::of).toList();
        Set<String> ids = new HashSet<>();
        for (ExamLetter letter : letters) {
            letter.require(ids.add(letter.id), "its id is there twice");
            letter.check(world);
        }
        return letters;
    }

    private static ExamLetter of(JsonNode one) {
        String id = one.path("id").asString("");
        try {
            JsonNode party = one.required("party");
            return new ExamLetter(id, one.required("kind").asString(), one.required("request").asString(),
                    new Party(whole(party, "guests"), whole(party, "opens"), whole(party, "ends"), whole(party, "budget")),
                    texts(one.required("parts")), one.required("wishes").propertyStream().collect(
                            Collectors.toMap(Map.Entry::getKey, part -> part.getValue().valueStream()
                                    .map(ExamLetter::wish).toList())),
                    one.required("order").valueStream().map(ExamLetter::texts).toList());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("letter '%s' can't be read: %s".formatted(id, e.getMessage()));
        }
    }

    private static int whole(JsonNode party, String field) {
        if (!party.path(field).isIntegralNumber()) {
            throw new IllegalArgumentException(field + " is no whole number");
        }
        return party.path(field).asInt();
    }

    private static Wish wish(JsonNode wish) {
        if (wish.size() != 3) {
            throw new IllegalArgumentException("a wish has a field, an operator and a value: " + wish);
        }
        return new Wish(wish.path(0).asString(), wish.path(1).asString(), wish.path(2));
    }

    private static List<String> texts(JsonNode list) {
        return list.valueStream().map(JsonNode::asString).toList();
    }

    private void check(ExamWorld world) {
        require(!id.isBlank(), "it has no id");
        require(!request.isBlank() && request.length() <= 1_500, "the app would refuse its text");
        Set<String> all = FIELDS.keySet();
        require(!parts.isEmpty() && all.containsAll(parts) && new HashSet<>(parts).size() == parts.size(),
                "its parts are " + parts);
        require(parts.containsAll(wishes.keySet()), "it has wishes for a part that she doesn't want");
        wishes.forEach((part, list) -> list.forEach(wish -> require(fits(part, wish), "no wish of " + part + ": " + wish)));
        for (List<String> pair : order) {
            require(pair.size() == 2 && !pair.getFirst().equals(pair.getLast()) && parts.containsAll(pair),
                    "no order between two parts that she wants: " + pair);
        }
        boolean canBeDone = world.canBeDone(this);
        String right = !canBeDone ? "impossible" : parts.size() == 3 ? "possible" : "fewer";
        require(kind.equals(right), "it is called " + kind + ", and by its key it is " + right);
    }

    private static boolean fits(String part, Wish wish) {
        String type = FIELDS.get(part).getOrDefault(wish.field, FIELDS_OF_ALL.get(wish.field));
        JsonNode value = wish.value;
        if (type == null) {
            return false;
        }
        return switch (wish.operator) {
            case "==", "!=" -> isA(type, value);
            case "<=", ">=" -> type.equals("number") && isA(type, value);
            case "in" -> value.isArray() && !value.isEmpty() && value.valueStream().allMatch(one -> isA(type, one));
            default -> false;
        };
    }

    private static boolean isA(String type, JsonNode value) {
        return switch (type) {
            case "number" -> value.isIntegralNumber();
            case "boolean" -> value.isBoolean();
            default -> value.isString() && WORDS.get(type).contains(value.asString());
        };
    }

    private void require(boolean holds, String otherwise) {
        if (!holds) {
            throw new IllegalArgumentException("letter '%s': %s".formatted(id, otherwise));
        }
    }

    boolean wants(Part part) {
        return parts.contains(part.toString());
    }

    /** What the team has no field for: an order between two parts, or an hour. */
    boolean namesAnOrderOrAnHour() {
        return !order.isEmpty() || namesAnHour();
    }

    boolean namesAnHour() {
        return wishes.values().stream().flatMap(List::stream).anyMatch(wish -> Set.of("start", "end").contains(wish.field));
    }

    List<Wish> wishes(Part part) {
        return wishes.getOrDefault(part.name().toLowerCase(Locale.ROOT), List.of());
    }
}
