package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Sentences;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Customers, what they wrote, what the file should say today, and questions with their keys. {@code sample.yaml} shows the
 * format; {@code held-out.yaml} is written by somebody who has seen neither the prompts nor the code, and is used once.
 * {@link KeyFile} reads it, and hands out nothing that has a mistake in it.
 */
record ExamSet(List<Customer> customers) {

    record Customer(String name, List<Letter> messages, Map<Subject, Key> now, List<Question> questions) {

        /** Everything they wrote, cut as the message log cuts it. */
        List<String> sentences() {
            return messages.stream().flatMap(letter -> Sentences.of(letter.text()).stream()).toList();
        }
    }

    record Letter(LocalDate on, String text) { }

    /** today and past are in the messages, other has no subject of its own; unknown: it is right to say we don't know. */
    enum Kind { TODAY, PAST, OTHER, UNKNOWN }

    record Question(String q, Kind kind, Key key) { }

    /**
     * What the file should say, or an answer. Without any fragment, nobody has told us.
     *
     * @param accept the right sentence has one of these fragments
     * @param reject and none of these
     * @param gone   of the file only: the thing is gone and nothing has replaced it, and a sentence with one of these says so
     */
    record Key(List<String> accept, List<String> reject, List<String> gone) {

        Key {
            accept = accept.stream().map(Key::plain).toList();
            reject = reject.stream().map(Key::plain).toList();
            gone = gone.stream().map(Key::plain).toList();
        }

        Key(List<String> accept, List<String> reject) {
            this(accept, reject, List.of());
        }

        boolean isNone() {
            return accept.isEmpty() && gone.isEmpty();
        }

        boolean isGone() {
            return !gone.isEmpty();
        }

        /** Of one of the customer's own sentences: is it the one that tells the subject? */
        boolean fits(String sentence) {
            return isGone() ? has(gone, sentence) : has(accept, sentence) && !has(reject, sentence);
        }

        /** @param says the subject's current sentence, or null for "not known", which is right too of what is gone */
        boolean isRight(String says) {
            return says == null ? accept.isEmpty() : fits(says);
        }

        String inWords() {
            return isNone() ? "nobody told us" : isGone() ? "gone, as in " + gone
                    : accept + (reject.isEmpty() ? "" : " and not " + reject);
        }

        static boolean has(List<String> fragments, String text) {
            return fragments.stream().anyMatch(plain(text)::contains);
        }

        /** Capitals don't count, and hyphens are spaces: "3 Tanyard-Lane". */
        static String plain(String text) {
            return text.toLowerCase(Locale.ROOT).replaceAll("[-\u2010-\u2013\\s]+", " ").replace('\u2019', '\'');
        }
    }

    /** @throws IllegalArgumentException with every mistake that was found in it */
    static Optional<ExamSet> read(String resource) throws IOException {
        try (InputStream in = ExamSet.class.getResourceAsStream(resource)) {
            return in == null ? Optional.empty()
                    : Optional.of(KeyFile.read(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
        }
    }

    /** The first of the month after the last message. */
    LocalDate today() {
        return customers.stream().flatMap(customer -> customer.messages().stream()).map(Letter::on)
                .max(LocalDate::compareTo).orElseThrow().plusMonths(1).withDayOfMonth(1);
    }

    /** Changes with everything in the file but its comments. */
    String hash() {
        return hash(toString());
    }

    /** Only what the answers depend on: messages and questions, and what the perfect reader knows about the file. */
    String askedHash() {
        return hash(customers.stream().flatMap(one -> Stream.of(one.name(), one.messages(), one.now(),
                one.questions().stream().map(Question::q).toList())).toList().toString());
    }

    static String hash(String text) {
        return UUID.nameUUIDFromBytes(text.getBytes(StandardCharsets.UTF_8)).toString().substring(0, 13);
    }
}
