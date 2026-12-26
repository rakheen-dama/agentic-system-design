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
 * What we know about a customer on one day. It has the same size however much they wrote: for each of seven
 * subjects at most {@value #LINES_PER_SUBJECT} sentences.
 *
 * @param facts   all that weren't taken back, with their ends, in the order in which we learned them
 * @param remarks those that nobody has settled, oldest first
 */
public record CustomerFile(String customerId, String name, LocalDate day, List<Fact> facts,
                           List<Remark> remarks, int unread, int unreadable) {

    public static final int LINES_PER_SUBJECT = 4;

    /** @param sentence null for "not known"; aside: what has to be said about it */
    private record Line(String label, Sentence sentence, String aside) { }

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
        return of(subject).filter(this::isAnnounced).min(Comparator.comparing(Fact::begins));
    }

    /** Of a forgotten fact only the date is left, and nobody waits for that. */
    public boolean isAnnounced(Fact fact) {
        return fact.hasWords() && fact.begins().isAfter(day);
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

    /** The first day at a later house; empty if no address tells that house, and for the first one, which has none. */
    public Optional<LocalDate> houseBegins(Integer place) {
        return facts.stream().filter(fact -> fact.subject() == Subject.ADDRESS && fact.place() > 1
                && fact.place().equals(place)).map(Fact::begins).min(Comparator.naturalOrder());
    }

    /** What a new fact would take the place of: the same subject at the same house. A new house ends those before it. */
    public List<Fact> replacedBy(Subject subject, Integer place) {
        return of(subject).filter(fact -> subject == Subject.ADDRESS ? fact.place() <= place
                : Objects.equals(fact.place(), place)).toList();
    }

    /** The file once this move is written too: the rest of the same message is held against that. */
    public CustomerFile withMove(Fact move) {
        List<Fact> after = new ArrayList<>(facts.stream().map(fact -> fact.place() != null
                && fact.place() < move.place() && (fact.ends() == null || fact.ends().isAfter(move.begins()))
                ? fact.endedBy(move) : fact).toList());
        after.add(move);
        return new CustomerFile(customerId, name, day, after, remarks, unread, unreadable);
    }

    // ── What the answer step reads ─────────────────────────────

    /** @param withPlaces for a person: the number of the house after each fact that has one */
    public String print(boolean withPlaces) {
        StringBuilder file = new StringBuilder();
        for (Subject subject : Subject.values()) {
            file.append(subject).append(", ").append(subject.what()).append(":\n");
            for (Line line : lines(subject, withPlaces)) {
                file.append("  ").append(line.label()).append(": ")
                        .append(line.sentence() == null ? "not known" : line.sentence().quoted())
                        .append(line.aside()).append("\n");
            }
        }
        return file.toString().stripTrailing();
    }

    /** Every sentence in {@link #print}. */
    public List<Sentence> sentences() {
        return Stream.of(Subject.values()).flatMap(subject -> lines(subject, false).stream())
                .map(Line::sentence).filter(Objects::nonNull).distinct().toList();
    }

    private List<Line> lines(Subject subject, boolean withPlaces) {
        List<Line> lines = new ArrayList<>();
        lines.add(known(subject).map(fact -> line("now, since {from}", fact, withPlaces))
                .orElse(new Line("now", null, "")));
        announced(subject).filter(fact -> saidBy(fact.sentence()))
                .map(fact -> line("from {from} on", fact, withPlaces)).ifPresent(lines::add);
        noLonger(subject).map(fact -> line("no longer, held from {from} until {until}", fact, withPlaces))
                .ifPresent(lines::add);
        List<Remark> beside = remarks.stream()
                .filter(remark -> remark.subject() == subject && isPrinted(remark)).toList();
        if (!beside.isEmpty()) {
            Sentence newest = beside.getLast().sentence();
            String more = beside.size() > 1 ? " (and %d more)".formatted(beside.size() - 1) : "";
            String when = "also said on " + Sentence.day(newest.on()) + ", not settled" + more;
            lines.add(new Line(when, newest, ""));
        }
        return lines;
    }

    private Line line(String label, Fact fact, boolean withPlaces) {
        String when = label.replace("{from}", Sentence.day(fact.begins()))
                .replace("{until}", fact.ends() == null ? "" : Sentence.day(fact.ends()));
        String place = withPlaces && fact.place() != null ? ", at place " + fact.place() : "";
        return new Line(when + place, fact.sentence(), fact.hasEndedBy(day) ? "" : endedElsewhere(fact));
    }

    /** "Only Tuesdays, at 40 Long Acre" still tells the address, and no longer the day. */
    private String endedElsewhere(Fact current) {
        String ended = facts.stream().filter(fact -> fact.everHolds() && fact.hasEndedBy(day)
                        && fact.subject() != current.subject() && current.sentence().equals(fact.sentence()))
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

    /** For the tuner, never for the model: how many remarks only the desk has, and what wasn't read. */
    public List<String> notes() {
        List<String> notes = new ArrayList<>();
        String waiting = Stream.of(Subject.values()).map(subject -> subject + " " + remarks.stream()
                .filter(remark -> remark.subject() == subject && !isPrinted(remark)).count())
                .filter(count -> !count.endsWith(" 0")).collect(Collectors.joining(", "));
        if (!waiting.isEmpty()) {
            notes.add("Waiting at the desk: " + waiting);
        }
        if (unread > 0) {
            notes.add(unread + (unread == 1 ? " message" : " messages") + " not read yet");
        }
        if (unreadable > 0) {
            notes.add(unreadable + (unreadable == 1 ? " message" : " messages") + " could not be read");
        }
        return notes;
    }
}
