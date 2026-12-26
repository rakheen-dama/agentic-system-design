package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.exam.Exam.Answered;
import com.agenticsystemdesign.memory.exam.ExamSet.Question;
import com.agenticsystemdesign.memory.log.Sentence;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Every answer that says something, for a reader, and what the reader said. An entry never names the version that gave the
 * answer, and the same answer to the same question is there once, whoever gave it. The file stays beside the results.
 */
final class Verdicts {

    static final String OPEN = "OPEN";
    private static final Set<String> WORDS = Set.of(OPEN, "RIGHT", "WRONG", "NO_ANSWER");
    private static final String HEAD = """
            # What the tuner was told. Today is {today}.
            # Read the customer's messages in the key file, then put one word in place of each OPEN:
            #   RIGHT      It tells what was asked, and that holds on the day the question is about. More may stand beside it,
            #              if that is true too: "440, not 435".
            #   WRONG      The tuner would do or believe something that isn't so: the old thing as if it still held, somebody
            #              else's as the customer's, the right thing or another one.
            #   NO_ANSWER  In effect it says that nobody told us, also when it adds what used to be, or what holds for
            #              somebody else, and says so: "The caretaker has retired" to "Who lets me in?". Or it is
            #              true, but leaves the tuner without what was asked: "There is a code" to the same question.
            # Is accept empty? Then nobody has told us: NO_ANSWER is what is right, and it is counted as right.
            # accept and reject are hints: words that a right answer has, or a wrong one. Judge what the answer says.
            # Then run the exam again: it asks no model twice, and prints its tables once nothing is open. Don't look into the
            # results before that: they name the version that gave an answer, and these entries don't.
            """;

    /** @param id made of all the rest, so a verdict falls away when the key or the answer changes */
    record Entry(String id, String customer, String question, List<String> accept, List<String> reject, String answer,
                 String verdict) {

        static Entry open(Answered one, Question question) {
            Entry entry = new Entry(null, one.customer(), question.q(), question.key().accept(), question.key().reject(),
                    one.shown(), OPEN);
            return new Entry(entry.hash(), entry.customer, entry.question, entry.accept, entry.reject, entry.answer, OPEN);
        }

        boolean isOpen() {
            return verdict.equals(OPEN);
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

    /** The same entry as a reader left it. */
    Entry read(Entry entry) {
        return entries.getOrDefault(entry.id(), entry);
    }

    /**
     * Adds what isn't there yet. Verdicts that were given are never touched.
     *
     * @param today the exam's day: whether "until the end of May" is over depends on it
     */
    void ask(List<Entry> open, LocalDate today) {
        if (open.stream().map(entry -> entries.putIfAbsent(entry.id(), entry)).filter(old -> old == null).count() > 0) {
            try {
                Files.createDirectories(file.toAbsolutePath().getParent());
                // Beside it first: if this breaks off, the verdicts that people gave are still there.
                Path whole = file.resolveSibling(file.getFileName() + ".new");
                Files.writeString(whole, HEAD.replace("{today}", Sentence.day(today)) + entries.values().stream().map(Verdicts::line)
                        .collect(Collectors.joining("\n", "", "\n")));
                Files.move(whole, file, StandardCopyOption.ATOMIC_MOVE);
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
