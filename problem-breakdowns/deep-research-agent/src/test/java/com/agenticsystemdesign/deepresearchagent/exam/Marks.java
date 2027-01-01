package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Sheets.Sheet;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the two readers of a sheet gave back: {@code sources-1.json}, {@code sources-2.json}, and where they differ
 * {@code sources-decided.json}, by a third.
 *
 * @param answers by the item's name; what they differ on and nobody has decided isn't there
 * @param differ  on how many they differed
 */
record Marks(Map<String, String> answers, int differ, int read) {

    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    static final Marks NONE = new Marks(Map.of(), 0, 0);

    /**
     * Nothing, as long as a reader's file is missing.
     *
     * @param items the names of all the sheet's items
     * @throws IllegalArgumentException if a file has an item too many or too few, or an answer that the sheet doesn't offer
     */
    static Marks read(Path folder, Sheet sheet, Set<String> items) throws IOException {
        List<Map<String, String>> readers = new ArrayList<>();
        for (String reader : List.of("1", "2")) {
            Path file = folder.resolve(sheet.file() + "-" + reader + ".json");
            if (!Files.exists(file)) {
                return NONE;
            }
            readers.add(answers(file, sheet));
            check(readers.getLast().keySet().equals(items), file + " doesn't have exactly the sheet's items");
        }
        Map<String, String> agreed = new LinkedHashMap<>(readers.getFirst());
        agreed.entrySet().removeIf(one -> !one.getValue().equals(readers.getLast().get(one.getKey())));
        Set<String> differ = new TreeSet<>(items);
        differ.removeAll(agreed.keySet());
        Path third = folder.resolve(sheet.file() + "-decided.json");
        if (Files.exists(third)) {
            Map<String, String> decided = answers(third, sheet);
            check(differ.containsAll(decided.keySet()), third + " decides what the readers agree on");
            agreed.putAll(decided);
        }
        return new Marks(agreed, differ.size(), items.size());
    }

    private static Map<String, String> answers(Path file, Sheet sheet) throws IOException {
        Map<String, String> answers = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> one : JSON.readTree(Files.readString(file)).properties()) {
            check(sheet.answers.contains(one.getValue().asString("")), file + ": " + one.getKey() + " has no answer of "
                    + sheet.answers);
            answers.put(one.getKey(), one.getValue().asString());
        }
        return answers;
    }

    private static void check(boolean holds, String why) {
        if (!holds) {
            throw new IllegalArgumentException(why);
        }
    }

    boolean isComplete() {
        return read > 0 && answers.size() == read;
    }
}
