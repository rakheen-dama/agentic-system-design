package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.answer.AnswerStep;
import com.agenticsystemdesign.memory.exam.ExamSet.Customer;
import com.agenticsystemdesign.memory.exam.ExamSet.Key;
import com.agenticsystemdesign.memory.exam.ExamSet.Kind;
import com.agenticsystemdesign.memory.exam.ExamSet.Letter;
import com.agenticsystemdesign.memory.exam.ExamSet.Question;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Sentences;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Reads a key file, and refuses all of it if anything in it can't be right. The held-out set can be used once, so a
 * typing mistake has to be found before a model sees a word of it.
 */
final class KeyFile {

    /** As the message log has it: a message that it refuses would stop the exam halfway. */
    private static final int MOST_SENTENCES = 20;

    private final List<String> mistakes = new ArrayList<>();

    private KeyFile() { }

    static ExamSet read(String yaml) {
        KeyFile file = new KeyFile();
        ExamSet set = file.set(yaml);
        if (!file.mistakes.isEmpty()) {
            throw new IllegalArgumentException("no model has seen this key file, and none will before it is mended:\n- "
                    + String.join("\n- ", file.mistakes));
        }
        return set;
    }

    private ExamSet set(String yaml) {
        JsonNode set;
        try {
            set = YAMLMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build().readTree(yaml);
        } catch (JacksonException e) {
            mistakes.add("it can't be read: " + e.getOriginalMessage());
            return null;
        }
        List<Customer> customers = new ArrayList<>();
        if (hasFields("the file", set, Set.of("customers"), Set.of())) {
            for (JsonNode one : list("customers", set.path("customers"), false)) {
                customers.add(customer(one));
            }
        }
        twice("customers", customers.stream().map(Customer::name).toList());
        return new ExamSet(customers);
    }

    private Customer customer(JsonNode one) {
        String name = text("a customer's name", one.path("name"));
        hasFields(name, one, Set.of("name", "messages", "now", "questions"), Set.of());
        List<Letter> messages = new ArrayList<>();
        for (JsonNode letter : list(name + ", messages", one.path("messages"), false)) {
            hasFields(name + ", a message", letter, Set.of("on", "text"), Set.of());
            messages.add(new Letter(day(name, letter.path("on")), text(name + ", a message", letter.path("text"))));
        }
        twice(name + ", messages", messages.stream().map(Letter::text).toList());
        messages.stream().map(Letter::text).filter(text -> Sentences.of(text).isEmpty())
                .forEach(text -> mistakes.add(name + ": a message has no sentence: " + text));
        messages.stream().map(Letter::text).filter(text -> Sentences.of(text).size() > MOST_SENTENCES)
                .forEach(text -> mistakes.add(name + ": a message has more than 20 sentences: " + text));
        List<String> sentences = new Customer(name, messages, Map.of(), List.of()).sentences();

        Map<Subject, Key> now = new EnumMap<>(Subject.class);
        if (hasFields(name + ", now", one.path("now"),
                Stream.of(Subject.values()).map(Enum::name).collect(Collectors.toSet()), Set.of())) {
            for (Subject subject : Subject.values()) {
                String where = name + ", " + subject;
                JsonNode node = one.path("now").path(subject.name());
                boolean none = node.isString() && node.asString().equals("none");
                Key key = none ? new Key(List.of(), List.of())
                        : node.has("gone") ? gone(where + ", gone", node, sentences)
                        : hasFields(where, node, Set.of("accept"), Set.of("reject")) ? key(where, node, sentences) : null;
                if (key != null && !key.accept().isEmpty() && sentences.stream().noneMatch(key::fits)) {
                    mistakes.add(where + ": no sentence has accepted words and no rejected ones");
                }
                now.put(subject, key);
            }
        }
        List<Question> questions = new ArrayList<>();
        for (JsonNode question : list(name + ", questions", one.path("questions"), false)) {
            questions.add(question(name, question, sentences));
        }
        twice(name + ", questions", questions.stream().map(Question::q).toList());
        return new Customer(name, messages, now, questions);
    }

    private Question question(String name, JsonNode node, List<String> sentences) {
        String q = text(name + ", a question", node.path("q"));
        String where = name + ", " + q;
        hasFields(where, node, Set.of("q", "kind", "accept"), Set.of("reject"));
        try {
            AnswerStep.checked(q);
        } catch (Refused e) {
            mistakes.add(where + ": " + e.getMessage());
        }
        Kind kind = Stream.of(Kind.values()).filter(one -> one.name().toLowerCase().equals(node.path("kind").asString("")))
                .findFirst().orElse(null);
        if (kind == null) {
            mistakes.add(where + ": kind is today, past, other or unknown");
        }
        Key key = key(where, node, sentences);
        if (kind != null && (kind == Kind.UNKNOWN) != key.isNone()) {
            mistakes.add(where + ": accept: none belongs to unknown, and only there");
        }
        key.accept().stream().filter(fragment -> Key.has(List.of(fragment), q))
                .forEach(fragment -> mistakes.add(where + ": \"" + fragment + "\" stands in the question: who repeats that "
                        + "has told nothing"));
        return new Question(q, kind, key);
    }

    /** Nothing stands beside it: what is gone has no right value, and any other sentence is wrong without being named. */
    private Key gone(String where, JsonNode node, List<String> sentences) {
        hasFields(where, node, Set.of("gone"), Set.of());
        Key key = new Key(List.of(), List.of(), fragments(where, node.path("gone"), false));
        areInAMessage(where, key.gone(), sentences);
        return key;
    }

    private Key key(String where, JsonNode node, List<String> sentences) {
        JsonNode accept = node.path("accept");
        boolean none = accept.isString() && accept.asString().equals("none");
        Key key = new Key(none ? List.of() : fragments(where + ", accept", accept, false),
                node.has("reject") ? fragments(where + ", reject", node.path("reject"), true) : List.of());
        areInAMessage(where, key.accept(), sentences);
        areInAMessage(where, key.reject(), sentences);
        key.accept().stream().filter(fragment -> Key.has(key.reject(), fragment))
                .forEach(fragment -> mistakes.add(where + ": \"" + fragment + "\" is accepted and rejected"));
        return key;
    }

    /** Fragments that no message has can't be told from a slip of the pen, so there are none. */
    private void areInAMessage(String where, List<String> fragments, List<String> sentences) {
        fragments.stream().filter(fragment -> sentences.stream()
                .noneMatch(sentence -> Key.has(List.of(fragment), sentence)))
                .forEach(fragment -> mistakes.add(where + ": no message has \"" + fragment + "\""));
    }

    private List<String> fragments(String where, JsonNode node, boolean mayBeEmpty) {
        List<String> fragments = new ArrayList<>();
        list(where, node, mayBeEmpty).forEach(one -> fragments.add(text(where, one)));
        twice(where, fragments);
        return fragments;
    }

    // ── One value ────────────────────────────────────────────────────

    private boolean hasFields(String where, JsonNode node, Set<String> needed, Set<String> allowed) {
        if (!node.isObject()) {
            mistakes.add(where + ": it needs the fields " + needed.stream().sorted().toList());
            return false;
        }
        needed.stream().sorted().filter(field -> !node.has(field))
                .forEach(field -> mistakes.add(where + ": " + field + " is missing"));
        node.propertyNames().stream().filter(field -> !needed.contains(field) && !allowed.contains(field))
                .forEach(field -> mistakes.add(where + ": there is no field " + field));
        return true;
    }

    private Iterable<JsonNode> list(String where, JsonNode node, boolean mayBeEmpty) {
        if (node.isMissingNode()) {
            return List.of(); // that it is missing has been said
        }
        if (!node.isArray() || node.isEmpty() && !mayBeEmpty) {
            mistakes.add(where + ": it has to be a list" + (mayBeEmpty ? "" : " with something in it"));
            return List.of();
        }
        return node;
    }

    private String text(String where, JsonNode node) {
        if (node.isString() && !node.asString().isBlank()) {
            return node.asString();
        }
        if (!node.isMissingNode()) {
            mistakes.add(where + ": " + node + " is no text. Put it in quotes");
        }
        return "?";
    }

    private LocalDate day(String name, JsonNode node) {
        try {
            return LocalDate.parse(node.asString(""));
        } catch (DateTimeException e) {
            mistakes.add(name + ": a message needs a day such as 2026-02-03, not " + node);
            return LocalDate.EPOCH;
        }
    }

    private void twice(String where, List<String> texts) {
        Set<String> had = new HashSet<>();
        texts.stream().filter(text -> !text.equals("?") && !had.add(Key.plain(text).strip()))
                .forEach(text -> mistakes.add(where + ": twice: " + text));
    }
}
