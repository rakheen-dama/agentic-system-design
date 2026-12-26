package com.agenticsystemdesign.memory.read;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.gateway.ModelGateway;
import com.agenticsystemdesign.memory.gateway.ModelRequest;
import com.agenticsystemdesign.memory.gateway.Schema;
import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.run.Run;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Finds the sentences that tell something. Whatever the model writes, only the customer's own leave here. */
@Component
public class CopyStep {

    static final String SYSTEM =
            "You keep the customer file of a piano tuning workshop. The file has seven subjects.";
    private static final double SHARED_WORDS = 0.6;

    /** @param leftover found by the second question: it isn't clear that the sentence tells anything */
    public record Copied(Subject subject, Sentence sentence, boolean leftover) { }

    /** Two replies in a row that nobody could read. */
    public static final class Unreadable extends RuntimeException {

        Unreadable() {
            super("two unreadable replies of the copy step");
        }
    }

    private record About(Subject subject) { }

    private final ModelGateway model;

    public CopyStep(ModelGateway model) {
        this.model = model;
    }

    /**
     * @param file what the customer's file says on the day of the message
     * @throws Unreadable if the model can't be understood
     */
    public List<Copied> copy(Run run, Message message, CustomerFile file) {
        List<Copied> copied = new ArrayList<>(copies(run, message));
        List<Subject> onFile = Stream.of(Subject.values()).filter(subject -> file.known(subject).isPresent())
                .toList();
        for (Sentence sentence : message.sentences()) {
            Set<Subject> taken = copied.stream().map(Copied::subject).collect(Collectors.toSet());
            boolean leftover = copied.stream().noneMatch(copy -> copy.sentence().equals(sentence));
            if (leftover && !taken.containsAll(onFile)) {
                Subject about = about(run, message, sentence, file, onFile);
                if (!taken.contains(about)) {
                    copied.add(new Copied(about, sentence, true));
                }
            }
        }
        return copied.stream().sorted(Comparator.comparing(Copied::subject)).toList();
    }

    /** The first question: for each subject, the sentence that tells it. */
    public List<Copied> copies(Run run, Message message) {
        String prompt = """
                A customer wrote:
                "%s"

                For each subject, copy the one sentence of the message that tells it, word for word. \
                Most messages tell one or two subjects, many tell none: leave the others empty ("").
                %s""".formatted(message.text(), Stream.of(Subject.values())
                .map(subject -> "- " + subject + ": " + subject.help()).collect(Collectors.joining("\n")));
        Schema schema = new Schema();
        Stream.of(Subject.values()).forEach(subject -> schema.field(subject.name(), "string"));
        JsonNode copies = ask(run, ModelRequest.of("copy", SYSTEM, prompt, 260, schema), JsonNode.class,
                reply -> Stream.of(Subject.values()).allMatch(subject -> reply.path(subject.name()).isString()));
        return Stream.of(Subject.values()).flatMap(subject ->
                nearest(message, copies.path(subject.name()).asString("")).stream()
                        .map(sentence -> new Copied(subject, sentence, false))).toList();
    }

    /** The second question, for a sentence left over: it finds "I don't have that number any longer". */
    private Subject about(Run run, Message message, Sentence sentence, CustomerFile file,
                          List<Subject> onFile) {
        String prompt = """
                The customer's file says:
                %s

                The customer now writes: "%s"
                One line of it: "%s"

                Which line of the file is that line about? Give its subject.""".formatted(onFile.stream()
                .map(one -> "- %s: \"%s\"".formatted(one, file.known(one).orElseThrow().sentence().text()))
                .collect(Collectors.joining("\n")), message.text(), sentence.text());
        Schema schema = new Schema().oneOf("subject", onFile);
        return ask(run, ModelRequest.of("leftover", SYSTEM, prompt, 30, schema), About.class,
                reply -> reply.subject() != null && onFile.contains(reply.subject())).subject();
    }

    /** Asks twice at most. Half a reply is none: a field that is missing doesn't say "nothing told". */
    private <T> T ask(Run run, ModelRequest request, Class<T> type, Predicate<T> isWhole) {
        Supplier<Optional<T>> reply = () -> Schema.read(model.complete(run, request), type).filter(isWhole);
        return reply.get().or(reply).orElseThrow(Unreadable::new);
    }

    /** The sentence of the message that has most of the copy's words, or none if it has too few of them. */
    static Optional<Sentence> nearest(Message message, String copy) {
        List<String> words = words(copy);
        Sentence nearest = null;
        double most = 0;
        for (Sentence sentence : message.sentences()) {
            Set<String> has = new HashSet<>(words(sentence.text()));
            double shared = words.stream().mapToInt(word -> has.contains(word) ? 1 : 0).average().orElse(0);
            if (shared > most) {
                nearest = sentence;
                most = shared;
            }
        }
        return most >= SHARED_WORDS ? Optional.of(nearest) : Optional.empty();
    }

    private static List<String> words(String text) {
        return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{M}\\p{N}_]+"))
                .filter(word -> !word.isEmpty()).toList();
    }
}
