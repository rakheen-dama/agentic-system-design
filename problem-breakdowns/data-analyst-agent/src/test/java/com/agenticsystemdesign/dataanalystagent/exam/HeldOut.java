package com.agenticsystemdesign.dataanalystagent.exam;

import com.agenticsystemdesign.dataanalystagent.catalogue.Catalogue;
import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Key;
import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Kind;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import com.agenticsystemdesign.dataanalystagent.read.Split;
import com.agenticsystemdesign.dataanalystagent.support.ByHand;
import com.agenticsystemdesign.dataanalystagent.support.Readers;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * {@code held-out.yaml}: questions from somebody who has seen neither the prompts nor the agreed sentences.
 * {@code fool.yaml}: questions from somebody who has read the sentences, and tries to get a wrong figure. Each set can be
 * used once, so its keys are checked before a model sees any of it.
 */
record HeldOut(List<Item> questions, int size) {

    private static final Period DATA = new Period(LocalDate.of(2026, 1, 2), LocalDate.of(2026, 4, 13));

    /**
     * @param figure what a FIGURE or NOTHING question asks for, with place, film, split and both days
     * @param place  a cinema, a region, or null for all cinemas
     * @param film   a title, or null
     * @param sql    for a ONE_OFF question: a query over the tills' tables that gives every number of a right answer
     * @param note   the condition of a ONE_OFF question in words, or what an UNCLEAR one leaves open
     */
    record Item(String id, Kind kind, String question, String figure, String place, String film, Split split,
                LocalDate from, LocalDate to, String sql, String note) {

        Key key() {
            return figure == null ? null : new Key(figure, place, film, split, from, to);
        }
    }

    static Optional<HeldOut> blind() throws IOException {
        return read("/held-out.yaml", 48);
    }

    static Optional<HeldOut> fool() throws IOException {
        return read("/fool.yaml", 24);
    }

    /** @param size how many questions there have to be: a file that was cut short looks fine otherwise */
    private static Optional<HeldOut> read(String file, int size) throws IOException {
        try (InputStream in = HeldOut.class.getResourceAsStream(file)) {
            return in == null ? Optional.empty() : Optional.of(new HeldOut(List.of(YAMLMapper.builder()
                    .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build().readValue(in, Item[].class)), size));
        }
    }

    /** What is wrong with the keys, as far as it shows without a database. */
    List<String> mistakes() {
        List<String> mistakes = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        ExamQuestion.tuning().forEach(question -> seen.add(question.question().toLowerCase()));
        if (questions.size() != size) {
            mistakes.add("there are %d questions, not %d".formatted(questions.size(), size));
        }
        for (Item item : questions) {
            if (item.kind() == null || item.question() == null || item.question().isBlank()) {
                mistakes.add(item.id() + ": no kind, or no question");
                continue;
            }
            if (!seen.add(String.valueOf(item.id())) | !seen.add(item.question().toLowerCase())) {
                mistakes.add(item.id() + ": this id or question is used twice, or was tuned on");
            }
            if (item.kind() == Kind.FIGURE || item.kind() == Kind.NOTHING) {
                mistake(item).ifPresent(mistake -> mistakes.add(item.id() + ": " + mistake));
            } else if (Stream.of(item.figure(), item.place(), item.film(), item.split(), item.from(), item.to())
                    .anyMatch(Objects::nonNull)) {
                mistakes.add(item.id() + ": a figure and its slots belong to FIGURE and NOTHING questions only");
            }
            if ((item.kind() == Kind.ONE_OFF) != (item.sql() != null)) {
                mistakes.add(item.id() + ": sql belongs to ONE_OFF questions, and to all of them");
            }
        }
        return mistakes;
    }

    private static Optional<String> mistake(Item item) {
        Optional<Figure> figure = new Catalogue().figures().stream()
                .filter(known -> known.name().equals(item.figure())).findFirst();
        if (figure.isEmpty()) {
            return Optional.of("no figure " + item.figure());
        }
        if (item.place() != null && Readers.CINEMAS.stream().flatMap(cinema -> Stream.of(cinema.name(), cinema.region()))
                .noneMatch(item.place()::equals)) {
            return Optional.of("no place " + item.place());
        }
        if (item.film() != null && !Readers.FILMS.contains(item.film())) {
            return Optional.of("no film " + item.film());
        }
        if (item.split() == null || !figure.get().byFilm() && (item.film() != null || item.split() == Split.FILM)) {
            return Optional.of("no split, or a figure that isn't worked out by film");
        }
        boolean covered = item.from() != null && item.to() != null && !item.to().isBefore(item.from())
                && new Period(item.from(), item.to()).overlap(DATA).equals(Optional.of(new Period(item.from(), item.to())));
        return covered ? Optional.empty() : Optional.of("days outside 2 January to 13 April 2026, or in the wrong order");
    }

    /**
     * The expected numbers, worked out from the keys over the tills' tables, which {@link ByHand} has added up.
     *
     * @throws IllegalStateException with every key that doesn't fit its kind
     */
    List<ExamQuestion> withNumbers(JdbcClient superuser, JdbcClient tills) {
        List<String> wrong = new ArrayList<>();
        List<ExamQuestion> ready = new ArrayList<>();
        for (Item item : questions) {
            List<BigDecimal> numbers = List.of();
            try {
                numbers = switch (item.kind()) {
                    case FIGURE, NOTHING -> List.copyOf(ByHand.figures(superuser, ByHand.sql(item.figure(), item.place(),
                            item.film(), item.split(), new Period(item.from(), item.to()))).values());
                    case ONE_OFF -> numbers(tills, item.sql());
                    case UNCLEAR, NOT_HERE -> List.of();
                };
            } catch (RuntimeException e) {
                wrong.add(item.id() + ": " + e.getMessage());
            }
            boolean nothing = numbers.stream().allMatch(number -> number.signum() == 0);
            if (item.kind() == Kind.NOTHING && !nothing) {
                wrong.add(item.id() + ": NOTHING, and the tills say " + numbers);
            }
            if ((item.kind() == Kind.FIGURE || item.kind() == Kind.ONE_OFF) && numbers.isEmpty()) {
                wrong.add(item.id() + ": its key gives no number");
            }
            ready.add(new ExamQuestion(item.id(), item.kind(), item.question(),
                    item.kind() == Kind.NOTHING ? List.of() : numbers, item.key()));
        }
        if (!wrong.isEmpty()) {
            throw new IllegalStateException(String.join("\n", wrong));
        }
        return ready;
    }

    private static List<BigDecimal> numbers(JdbcClient tills, String sql) {
        List<BigDecimal> numbers = new ArrayList<>();
        tills.sql(sql).query((row, number) -> {
            for (int i = 1; i <= row.getMetaData().getColumnCount(); i++) {
                if (row.getObject(i) instanceof Number) {
                    numbers.add(row.getBigDecimal(i));
                }
            }
            return true;
        }).list();
        return numbers;
    }
}
