package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.file.Subject;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Customers, what they wrote, what the file should say today, and questions with their keys. {@code sample.yaml} shows the
 * format; {@code held-out.yaml} is written by somebody who has seen neither the prompts nor the code, and is used once.
 */
record ExamSet(List<Customer> customers) {

    record Customer(String name, List<Letter> messages, Map<Subject, Key> now, List<Question> questions) { }

    record Letter(LocalDate on, String text) { }

    /** today and past are in the messages, other has no subject of its own, unknown was never told. */
    enum Kind { TODAY, PAST, OTHER, UNKNOWN }

    record Question(String q, Kind kind, Key key) { }

    /**
     * @param accept one of these fragments has to be in a right answer; empty if nobody told us
     * @param reject and none of these
     */
    record Key(List<String> accept, List<String> reject) {

        Key {
            accept = accept.stream().map(Key::plain).toList();
            reject = reject.stream().map(Key::plain).toList();
        }

        boolean isNone() {
            return accept.isEmpty();
        }

        boolean fits(String text) {
            return reject.stream().noneMatch(plain(text)::contains) && accept.stream().anyMatch(plain(text)::contains);
        }

        /** Capitals don't count, and hyphens are spaces: "3 Tanyard-Lane". */
        private static String plain(String text) {
            return text.toLowerCase().replaceAll("[-\u2010-\u2013]", " ").replace('\u2019', '\'');
        }
    }

    static Optional<ExamSet> read(String resource) throws IOException {
        try (InputStream in = ExamSet.class.getResourceAsStream(resource)) {
            return in == null ? Optional.empty() : Optional.of(parse(YAMLMapper.builder()
                    .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS).build().readTree(in)));
        }
    }

    private static ExamSet parse(JsonNode set) {
        List<Customer> customers = new ArrayList<>();
        for (JsonNode one : set.required("customers")) {
            List<Letter> messages = new ArrayList<>();
            one.required("messages").forEach(letter -> messages.add(new Letter(
                    LocalDate.parse(letter.required("on").asString()), letter.required("text").asString())));
            Map<Subject, Key> now = new EnumMap<>(Subject.class);
            one.required("now").properties().forEach(key -> now.put(Subject.valueOf(key.getKey()),
                    key(key.getValue())));
            List<Question> questions = new ArrayList<>();
            one.required("questions").forEach(question -> questions.add(new Question(question.required("q").asString(),
                    Kind.valueOf(question.required("kind").asString().toUpperCase()), key(question))));
            customers.add(new Customer(one.required("name").asString(), messages, now, questions));
        }
        return new ExamSet(customers);
    }

    private static Key key(JsonNode key) {
        if (key.isString() ? key.asString().equals("none") : key.path("accept").asString("").equals("none")) {
            return new Key(List.of(), List.of());
        }
        List<String> accept = strings(key.required("accept"));
        if (accept.isEmpty()) {
            throw new IllegalArgumentException("accept is empty: write none if nobody told us");
        }
        return new Key(accept, strings(key.path("reject")));
    }

    private static List<String> strings(JsonNode list) {
        List<String> strings = new ArrayList<>();
        list.forEach(one -> strings.add(one.asString()));
        return strings;
    }

    /** The first of the month after the last message. */
    LocalDate today() {
        return customers.stream().flatMap(customer -> customer.messages().stream()).map(Letter::on)
                .max(LocalDate::compareTo).orElseThrow().plusMonths(1).withDayOfMonth(1);
    }

    /** Keys that can't be right. Looked for before a model sees any of it: the set can be used once. */
    List<String> mistakes() {
        List<String> mistakes = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Customer customer : customers) {
            if (!names.add(customer.name())) {
                mistakes.add(customer.name() + ": used twice");
            }
            if (customer.now().size() != Subject.values().length) {
                mistakes.add(customer.name() + ": now needs all seven subjects");
            }
            customer.now().forEach((subject, key) -> {
                if (!key.isNone() && customer.messages().stream().noneMatch(letter -> key.accept().stream()
                        .anyMatch(words -> new Key(List.of(words), List.of()).fits(letter.text())))) {
                    mistakes.add(customer.name() + ", " + subject + ": no message has the accepted words");
                }
            });
            for (Question question : customer.questions()) {
                if ((question.kind() == Kind.UNKNOWN) != question.key().isNone()) {
                    mistakes.add(customer.name() + ", " + question.q()
                            + ": accept: none belongs to unknown, and only there");
                }
            }
        }
        return mistakes;
    }
}
