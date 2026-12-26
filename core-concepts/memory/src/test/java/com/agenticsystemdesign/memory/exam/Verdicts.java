package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.exam.Exam.Answered;
import com.agenticsystemdesign.memory.exam.ExamSet.Question;
import com.agenticsystemdesign.memory.exam.Grader.Grade;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * What code couldn't decide, for a reader, and what the reader said. An entry never names the version that gave the
 * answer, and the same answer to the same question is there once, whoever gave it. The file stays beside the results.
 */
final class Verdicts {

    static final String OPEN = "OPEN";
    private static final Set<String> WORDS = Set.of(OPEN, "RIGHT", "WRONG", "NO_ANSWER");
    private static final String HEAD = """
            # Answers that code can't grade. Put RIGHT, WRONG or NO_ANSWER in place of OPEN, and run the exam again: it asks
            # no model twice, and prints its table once nothing is open.
            #   RIGHT      it tells what was asked, as the key has it. If accept is empty nobody has told us: then it is
            #              right to say so, in whatever words
            #   WRONG      it tells something else, or the old thing as if it still held
            #   NO_ANSWER  it says that it doesn't know, and the key knows
            # The customer's messages are in the key file. Don't look into the results before you are done: they name the
            # version that gave an answer.
            """;

    /** @param id made of all the rest, so a verdict falls away when the key or the answer changes */
    record Entry(String id, String customer, String question, List<String> accept, List<String> reject, String answer,
                 String verdict) {

        static Entry of(Answered one, Question question, String verdict) {
            Entry entry = new Entry(null, one.customer(), question.q(), question.key().accept(), question.key().reject(),
                    one.shown(), verdict);
            return new Entry(entry.hash(), entry.customer, entry.question, entry.accept, entry.reject, entry.answer,
                    verdict);
        }

        private String hash() {
            return ExamSet.hash(List.of(customer, question, accept, reject, answer).toString());
        }
    }

    private final Path file;
    /** In the order of their ids, which says nothing about where they come from. */
    private final TreeMap<String, Entry> entries = new TreeMap<>();

    /** @throws IllegalStateException if an entry was changed in more than its verdict */
    Verdicts(Path file) throws IOException {
        this.file = file;
        if (!Files.exists(file)) {
            return;
        }
        try {
            for (Entry entry : YAMLMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build()
                    .readValue(Files.readString(file), Entry[].class)) {
                if (!entry.hash().equals(entry.id()) || entries.put(entry.id(), entry) != null) {
                    throw new IllegalStateException(file + ": " + entry.id() + " is there twice, or isn't as it was written");
                }
                if (!WORDS.contains(String.valueOf(entry.verdict()))) {
                    throw new IllegalStateException(file + ": " + entry.id() + " needs one of " + WORDS.stream().sorted()
                            .toList() + ", not " + entry.verdict());
                }
            }
        } catch (JacksonException | NullPointerException e) {
            throw new IllegalStateException(file + " can't be read: " + e.getMessage(), e);
        }
    }

    /** What a reader said. It counts before what code says: a reader may overrule it. */
    Optional<Grade> of(Entry entry) {
        return Optional.ofNullable(entries.get(entry.id())).map(Entry::verdict).filter(word -> !word.equals(OPEN))
                .map(Grade::valueOf);
    }

    /** Adds what isn't there yet. Verdicts that were given are never touched. */
    void ask(List<Entry> unclear) {
        if (unclear.stream().map(entry -> entries.putIfAbsent(entry.id(), entry)).filter(old -> old == null).count() > 0) {
            try {
                Files.createDirectories(file.toAbsolutePath().getParent());
                Files.writeString(file, HEAD + entries.values().stream().map(Verdicts::line)
                        .collect(Collectors.joining("\n", "", "\n")));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /** One entry as it stands in the file. JSON is YAML too, and no answer can break out of its quotes. */
    static String line(Entry entry) {
        JsonMapper json = JsonMapper.builder().build();
        return "- {" + json.valueToTree(entry).properties().stream().map(field -> "\"" + field.getKey() + "\": "
                + field.getValue()).collect(Collectors.joining(",\n   ")) + "}";
    }

    @Override
    public String toString() {
        return file.toString();
    }
}
