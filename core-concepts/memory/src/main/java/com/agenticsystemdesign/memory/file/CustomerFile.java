package com.agenticsystemdesign.memory.file;

import com.agenticsystemdesign.memory.log.Sentence;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What we know about a customer on one day. It has the same size however much they wrote: for each of seven subjects at
 * most {@value #LINES_PER_SUBJECT} sentences.
 *
 * @param facts   everything that wasn't taken back, with the ends worked out, in the order in which we learned it
 * @param remarks those that nobody has settled, oldest first
 */
public record CustomerFile(String customerId, String name, LocalDate day, List<Fact> facts, List<Remark> remarks,
                           int unread, int unreadable) {

    public static final int LINES_PER_SUBJECT = 4;

    /** A label and a sentence; a null sentence is "not known". Current: it holds, or will. */
    private record Line(String label, Sentence sentence, boolean current) { }

    /** What holds on the day. A forgotten fact counts too: it has no words, and still nothing older holds. */
    public Optional<Fact> now(Subject subject) {
        return of(subject).filter(fact -> fact.holdsOn(day)).findFirst();
    }

    /** The same, if there is something to read. */
    public Optional<Fact> known(Subject subject) {
        return now(subject).filter(Fact::hasWords);
    }

    /** Told already, and still to begin. */
    public Optional<Fact> announced(Subject subject) {
        return of(subject).filter(fact -> fact.hasWords() && fact.begins().isAfter(day))
                .min(Comparator.comparing(Fact::begins));
    }

    public Optional<Fact> noLonger(Subject subject) {
        return of(subject).filter(fact -> fact.hasWords() && fact.hasEndedBy(day))
                .max(Comparator.comparing(Fact::ends).thenComparing(Fact::begins));
    }

    private Stream<Fact> of(Subject subject) {
        return facts.stream().filter(fact -> fact.subject() == subject && fact.everHolds());
    }

    /** The number of the house where the piano stands on the day: that of the last address to have begun. */
    public int place() {
        return facts.stream().filter(fact -> fact.subject() == Subject.ADDRESS && !fact.begins().isAfter(day))
                .mapToInt(Fact::place).max().orElse(1);
    }

    /** The file once this move is written too: the rest of the same message is held against that. */
    public CustomerFile withMove(Fact move) {
        List<Fact> after = new ArrayList<>(facts.stream().map(fact -> fact.place() != null
                && fact.place() < move.place() && (fact.ends() == null || fact.ends().isAfter(move.begins()))
                ? fact.endedBy(move) : fact).toList());
        after.add(move);
        return new CustomerFile(customerId, name, day, after, remarks, unread, unreadable);
    }

    // ── What the answer step reads ───────────────────────────────────

    public String print(boolean withPlaces) {
        StringBuilder file = new StringBuilder();
        for (Subject subject : Subject.values()) {
            file.append(subject).append(", ").append(subject.what()).append(":\n");
            lines(subject, withPlaces).forEach(line -> file.append("  ").append(line.label()).append(": ")
                    .append(line.sentence() == null ? "not known" : line.sentence().quoted())
                    .append(line.sentence() != null && line.current() ? endedElsewhere(subject, line.sentence()) : "")
                    .append("\n"));
        }
        return file.toString().stripTrailing();
    }

    /** Every sentence in {@link #print}. */
    public List<Sentence> sentences() {
        return Stream.of(Subject.values()).flatMap(subject -> lines(subject, false).stream()).map(Line::sentence)
                .filter(Objects::nonNull).distinct().toList();
    }

    private List<Line> lines(Subject subject, boolean withPlaces) {
        List<Line> lines = new ArrayList<>();
        lines.add(known(subject).map(fact -> new Line("now, since " + Sentence.day(fact.begins())
                + at(fact, withPlaces), fact.sentence(), true)).orElse(new Line("now", null, true)));
        announced(subject).filter(fact -> saidBy(fact.sentence())).ifPresent(fact -> lines.add(new Line(
                "from " + Sentence.day(fact.begins()) + " on" + at(fact, withPlaces), fact.sentence(), true)));
        noLonger(subject).ifPresent(fact -> lines.add(new Line("no longer, held from " + Sentence.day(fact.begins())
                + " until " + Sentence.day(fact.ends()) + at(fact, withPlaces), fact.sentence(), false)));
        List<Remark> beside = remarks.stream().filter(remark -> remark.subject() == subject && isPrinted(remark)).toList();
        if (!beside.isEmpty()) {
            Sentence newest = beside.getLast().sentence();
            lines.add(new Line("also said on " + Sentence.day(newest.on()) + ", not settled"
                    + (beside.size() > 1 ? " (and %d more)".formatted(beside.size() - 1) : ""), newest, false));
        }
        return lines;
    }

    private static String at(Fact fact, boolean withPlaces) {
        return withPlaces && fact.place() != null ? ", at place " + fact.place() : "";
    }

    /** "Only Tuesdays, at 40 Long Acre" still tells the address, and no longer the day. */
    private String endedElsewhere(Subject subject, Sentence sentence) {
        String ended = facts.stream().filter(fact -> fact.subject() != subject && sentence.equals(fact.sentence())
                        && fact.everHolds() && fact.hasEndedBy(day))
                .map(fact -> fact.subject().name()).distinct().collect(Collectors.joining(" and "));
        return ended.isEmpty() ? "" : " (what it says about " + ended + " no longer holds)";
    }

    private boolean isPrinted(Remark remark) {
        return remark.inFile() && saidBy(remark.sentence())
                && (!remark.subject().goesWithTheHouse() || Objects.equals(remark.place(), place()));
    }

    private boolean saidBy(Sentence sentence) {
        return !sentence.on().isAfter(day);
    }

    // ── What the tuner is told beside it, and the model isn't ────────

    /** How many remarks wait for a person without being in the file, never what they say; and what wasn't read. */
    public List<String> notes() {
        List<String> notes = new ArrayList<>();
        String waiting = Stream.of(Subject.values()).map(subject -> subject + " " + remarks.stream()
                .filter(remark -> remark.subject() == subject && !isPrinted(remark)).count())
                .filter(count -> !count.endsWith(" 0")).collect(Collectors.joining(", "));
        if (!waiting.isEmpty()) {
            notes.add("Waiting at the desk: " + waiting);
        }
        if (unread > 0) {
            notes.add(unread == 1 ? "1 message not read yet" : unread + " messages not read yet");
        }
        if (unreadable > 0) {
            notes.add(unreadable == 1 ? "1 message could not be read" : unreadable + " messages could not be read");
        }
        return notes;
    }
}
