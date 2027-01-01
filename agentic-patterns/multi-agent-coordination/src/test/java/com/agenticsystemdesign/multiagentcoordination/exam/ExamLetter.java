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
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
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
            "games", Map.of("lo", "lo", "hi", "hi", "quiet", "boolean"));
    private static final Map<String, Set<String>> WORDS = Map.of("room", Set.of("MILL_FLOOR", "LOFT", "YARD"),
            "style", Set.of("folk", "classical", "jazz", "pop"));

    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    public static List<ExamLetter> read(InputStream file, ExamWorld world) throws IOException {
        JsonNode list;
        try {
            list = JSON.readTree(file);
        } catch (JacksonException e) { // a field that is there twice, for one
            throw new IllegalArgumentException("the letters can't be read: " + e.getOriginalMessage());
        }
        if (!list.isArray() || list.isEmpty()) {
            throw new IllegalArgumentException("the letters can't be read: the file is no list of letters");
        }
        List<ExamLetter> letters = list.valueStream().map(ExamLetter::of).toList();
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
            hasOnly(one, "id", "kind", "request", "party", "parts", "wishes", "order");
            JsonNode party = one.path("party");
            hasOnly(party, "guests", "opens", "ends", "budget");
            JsonNode wishes = one.path("wishes");
            hasOnly(wishes, wishes.propertyNames().toArray(String[]::new));
            return new ExamLetter(text(one.path("id")), text(one.path("kind")), text(one.path("request")),
                    new Party(whole(party, "guests"), whole(party, "opens"), whole(party, "ends"), whole(party, "budget")),
                    list(one.path("parts")).map(ExamLetter::text).toList(), wishes.propertyStream().collect(
                            Collectors.toMap(Map.Entry::getKey, part -> list(part.getValue()).map(ExamLetter::wish).toList())),
                    list(one.path("order")).map(pair -> list(pair).map(ExamLetter::text).toList()).toList());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("letter '%s' can't be read: %s".formatted(id, e.getMessage()));
        }
    }

    // A value of another type isn't read as if it were empty: a wish or an order would be gone without a word.

    private static void hasOnly(JsonNode object, String... fields) {
        if (!object.isObject() || !Set.copyOf(object.propertyNames()).equals(Set.of(fields))) {
            throw new IllegalArgumentException("not an object with exactly " + List.of(fields) + ": " + object);
        }
    }

    private static Stream<JsonNode> list(JsonNode list) {
        if (!list.isArray()) {
            throw new IllegalArgumentException("no list: " + list);
        }
        return list.valueStream();
    }

    private static String text(JsonNode text) {
        if (!text.isString()) {
            throw new IllegalArgumentException("no text: " + text);
        }
        return text.asString();
    }

    private static int whole(JsonNode party, String field) {
        if (!party.path(field).isIntegralNumber()) {
            throw new IllegalArgumentException(field + " is no whole number");
        }
        return party.path(field).asInt();
    }

    private static Wish wish(JsonNode wish) {
        if (list(wish).count() != 3) {
            throw new IllegalArgumentException("a wish has a field, an operator and a value: " + wish);
        }
        return new Wish(text(wish.path(0)), text(wish.path(1)), wish.path(2));
    }

    private void check(ExamWorld world) {
        require(!id.isBlank(), "it has no id");
        require(!request.isBlank() && request.length() <= 1_500, "the app would refuse its text");
        Set<String> all = FIELDS.keySet();
        require(!parts.isEmpty() && all.containsAll(parts) && new HashSet<>(parts).size() == parts.size(),
                "its parts are " + parts);
        require(parts.containsAll(wishes.keySet()), "it has wishes for a part that she doesn't want");
        wishes.forEach((part, list) -> list.forEach(wish -> require(fits(part, wish), "no wish of " + part + ": " + wish)));
        if (parts.contains("games")) { // "lo" is at most the youngest's age, "hi" at least the oldest's
            List<Integer> youngest = ages("lo");
            List<Integer> oldest = ages("hi");
            require(youngest.size() == 1 && oldest.size() == 1 && youngest.getFirst() <= oldest.getFirst(),
                    "the youngest and the oldest child's age have to be there, each once: " + youngest + " and " + oldest);
        }
        for (List<String> pair : order) {
            require(pair.size() == 2 && !pair.getFirst().equals(pair.getLast()) && parts.containsAll(pair),
                    "no order between two parts that she wants: " + pair);
        }
        boolean canBeDone = world.canBeDone(this);
        String right = !canBeDone ? "impossible" : parts.size() == 3 ? "possible" : "fewer";
        require(kind.equals(right), "it is called " + kind + ", and by its key it is " + right);
    }

    private List<Integer> ages(String field) {
        return wishes(Part.GAMES).stream().filter(wish -> wish.field.equals(field)).map(wish -> wish.value.asInt()).toList();
    }

    /** What the sheet asks its author for. The exam's numbers are split by it. */
    static void requireTheMix(List<ExamLetter> letters) {
        Map<String, Long> kinds = letters.stream().collect(Collectors.groupingBy(ExamLetter::kind, Collectors.counting()));
        long withAnOrder = letters.stream().filter(letter -> !letter.order.isEmpty()).count();
        long withAnHour = letters.stream().filter(ExamLetter::namesAnHour).count();
        if (!kinds.equals(Map.of("possible", 14L, "impossible", 5L, "fewer", 5L)) || withAnOrder < 6 || withAnHour < 2) {
            throw new IllegalArgumentException("not the mix that the sheet asks for: " + kinds + ", " + withAnOrder
                    + " with an order, " + withAnHour + " with an hour");
        }
    }

    private static boolean fits(String part, Wish wish) {
        String type = FIELDS.get(part).getOrDefault(wish.field, FIELDS_OF_ALL.get(wish.field));
        JsonNode value = wish.value;
        if (type == null) {
            return false;
        }
        if (type.equals("lo") || type.equals("hi")) { // the other way round it would ask for a show that is for others
            return wish.operator.equals(type.equals("lo") ? "<=" : ">=") && isA("number", value);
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
            case "number" -> value.isIntegralNumber() && value.canConvertToInt();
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

    /** An order between two parts has a field with the one reader only, an hour and a sum for one part with nobody. */
    boolean namesAnOrderAnHourOrAPrice() {
        return !order.isEmpty() || namesAnHour() || asksFor(Set.of("cost"));
    }

    boolean namesAnHour() {
        return asksFor(Set.of("start", "end"));
    }

    private boolean asksFor(Set<String> fields) {
        return wishes.values().stream().flatMap(List::stream).anyMatch(wish -> fields.contains(wish.field));
    }

    List<Wish> wishes(Part part) {
        return wishes.getOrDefault(part.name().toLowerCase(Locale.ROOT), List.of());
    }
}
