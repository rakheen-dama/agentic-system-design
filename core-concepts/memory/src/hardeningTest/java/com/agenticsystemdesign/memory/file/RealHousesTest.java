package com.agenticsystemdesign.memory.file;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.ADDRESS;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.read.Reader;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import com.agenticsystemdesign.memory.tidy.Desk;
import com.agenticsystemdesign.memory.tidy.Desk.Pointer;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * An oracle that knows no place numbers and no periods. It invents a life: the piano stands in one real house on every
 * day, and every key opens one real house. After each message it asks whether the file offers, for any day, a key of a
 * house where, as far as anybody was told, the piano doesn't stand. The model reads every sentence rightly here, so these
 * are the mistakes of the rules alone.
 */
class RealHousesTest extends WithDatabase {

    private static final LocalDate FIRST = LocalDate.of(2026, 1, 1);
    private static final int LONG_AGO = -1_000_000;
    private static final Pattern NUMBER = Pattern.compile("number (\\d+) ");

    /** MOVE has a day; OFF and LATER take back or put off the announced one; NUMBER corrects a house number. */
    private enum Kind { ADDRESS, KEY, MOVE, NUMBER, OFF, LATER, MISREAD }

    private record Said(int id, int day, Kind kind, int house, int start, boolean dated) {

        String text() {
            return (dated || kind == Kind.LATER ? "From %d %s this is".formatted(FIRST.plusDays(start).getDayOfMonth(),
                    monthOf(start)) : "Now this is") + " their number " + id + " statement.";
        }

        private static String monthOf(int day) {
            String month = FIRST.plusDays(day).getMonth().name();
            return month.charAt(0) + month.substring(1).toLowerCase();
        }
    }

    private record Letter(int day, List<Said> sentences) { }

    private record Outcome(List<String> wrongKey, List<String> missingKey) { }

    @Autowired private Desk desk;
    @Autowired private Reader reader;

    @Test
    void aPersonWhoDoesWhatTheDeskOffersNeverLeavesAWrongKeyNorLosesOne() {
        for (boolean putOff : new boolean[] {false, true}) {
            Outcome outcome = live(75, putOff ? 4_000 : 3_000, putOff, true);
            assertThat(outcome.wrongKey()).isEmpty();
            assertThat(outcome.missingKey()).isEmpty();
        }
    }

    @Test
    void withNobodyAtTheDeskAWrongKeyNeedsAMoveThatWasCalledOffOrPutOff() {
        int wrong = 0;
        for (boolean putOff : new boolean[] {false, true}) {
            Outcome outcome = live(150, putOff ? 2_000 : 1_000, putOff, false);
            assertThat(outcome.wrongKey()).allSatisfy(life -> assertThat(life).containsAnyOf("OFF", "LATER"));
            wrong += outcome.wrongKey().size();
        }
        assertThat(wrong).as("of 300 lives").isLessThanOrEqualTo(6);
    }

    private Outcome live(int histories, int seed, boolean putOff, boolean personAtTheDesk) {
        List<String> wrong = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        int lost = -1; // the last life with something wrong: its first mistake is enough
        for (int history = 0; history < histories; history++) {
            List<Letter> letters = letters(new Random(seed + history), putOff);
            String customer = customer("Somebody");
            Map<Integer, Integer> addressOf = new HashMap<>();
            for (int upTo = 0; upTo < letters.size(); upTo++) {
                read(customer, letters.get(upTo));
                if (personAtTheDesk) {
                    letters.get(upTo).sentences().forEach(new Person(customer, letters, addressOf)::looksAt);
                }
                CustomerFile file = files.file(customer, FIRST);
                for (int day = 0; day < letters.get(upTo).day() + 70; day += 3) {
                    Optional<Said> offered = offered(file, letters, day);
                    Optional<Said> right = right(letters, upTo, day);
                    int house = standsAt(letters, upTo, day);
                    String where = "day %d after letter %d: offered %s, right %s, of %s".formatted(day, upTo, offered,
                            right,
                            letters.subList(0, upTo + 1));
                    boolean wrongKey = offered.isPresent() && offered.get().house() != house
                            && isTold(letters, upTo, offered.get().house());
                    if (wrongKey && lost != history) {
                        wrong.add(where);
                        lost = history;
                    } else if (lost != history && right.isPresent() && !offered.equals(right)) {
                        missing.add(where);
                        lost = history;
                    }
                }
            }
        }
        return new Outcome(wrong, missing);
    }

    // ── What is true ─────────────────────────────────────────────────

    private static Map<Integer, Integer> moves(List<Letter> letters, int upTo) {
        Map<Integer, Integer> begins = new HashMap<>();
        letters.subList(0, upTo + 1).stream().flatMap(letter -> letter.sentences().stream()).forEach(said -> {
            if (said.kind() == Kind.MOVE || said.kind() == Kind.LATER) {
                begins.put(said.house(), said.start());
            } else if (said.kind() == Kind.OFF) {
                begins.remove(said.house());
            }
        });
        return begins;
    }

    private static int standsAt(List<Letter> letters, int upTo, int day) {
        return moves(letters, upTo).entrySet().stream().filter(move -> move.getValue() <= day)
                .max(Map.Entry.<Integer, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey).orElse(1);
    }

    /** The key that was told last among those for the house where the piano stands, if it was told by that day. */
    private static Optional<Said> right(List<Letter> letters, int upTo, int day) {
        int house = standsAt(letters, upTo, day);
        int begins = moves(letters, upTo).getOrDefault(house, LONG_AGO);
        return letters.subList(0, upTo + 1).stream().flatMap(letter -> letter.sentences().stream())
                .filter(said -> said.kind() == Kind.KEY && said.house() == house && Math.max(said.day(), begins) <= day)
                .reduce((first, second) -> second);
    }

    private static boolean isTold(List<Letter> letters, int upTo, int house) {
        return letters.subList(0, upTo + 1).stream().flatMap(letter -> letter.sentences().stream())
                .anyMatch(said -> said.house() == house && (said.kind() == Kind.ADDRESS || said.kind() == Kind.MOVE));
    }

    private static Optional<Said> offered(CustomerFile file, List<Letter> letters, int day) {
        return new CustomerFile("", "", FIRST.plusDays(day), file.facts(), List.of(), 0, 0).known(ACCESS)
                .map(fact -> number(fact.sentence())).flatMap(id -> letters.stream()
                        .flatMap(letter -> letter.sentences().stream()).filter(said -> said.id() == id).findFirst());
    }

    private static int number(Sentence sentence) {
        Matcher number = NUMBER.matcher(sentence.text());
        assertThat(number.find()).isTrue();
        return Integer.parseInt(number.group(1));
    }

    // ── What the workshop does ───────────────────────────────────────

    private void read(String customer, Letter letter) {
        clock.set(FIRST.plusDays(letter.day()).atTime(18, 0).toInstant(ZoneOffset.UTC).toString());
        ReadingModel reads = new ReadingModel();
        for (Said said : letter.sentences()) {
            Subject subject = said.kind() == Kind.KEY ? ACCESS : ADDRESS;
            if (said.dated() || said.kind() == Kind.LATER) {
                reads.announces(subject, said.text());
            } else {
                reads.changes(subject, said.text());
            }
        }
        String text = String.join(" ", letter.sentences().stream().map(Said::text).toList());
        log.post(customer, FIRST.plusDays(letter.day()).atTime(12, 0).toInstant(ZoneOffset.UTC), text);
        model.respondWith(reads);
        reader.readAll(runs.start(), customer);
    }

    /** Knows which house each key opens, and does what the desk offers and nothing else. */
    private final class Person {

        private final String customer;
        private final List<Letter> letters;
        private final Map<Integer, Integer> addressOf;

        Person(String customer, List<Letter> letters, Map<Integer, Integer> addressOf) {
            this.customer = customer;
            this.letters = letters;
            this.addressOf = addressOf;
        }

        void looksAt(Said said) {
            switch (said.kind()) {
                case MISREAD -> strike(said);
                case ADDRESS -> {
                    addressOf.putIfAbsent(said.house(), said.id());
                    if (isRemark(ADDRESS, said)) {
                        file(ADDRESS, said, null, "1");
                    }
                }
                case MOVE -> {
                    addressOf.putIfAbsent(said.house(), said.id());
                    // Keys told between the move and the news of it were filed under the old house.
                    letters.stream().flatMap(letter -> letter.sentences().stream()).filter(key -> key.kind() == Kind.KEY
                            && key.house() == said.house() && key.id() < said.id() && key.day() >= said.start())
                            .forEach(key -> file(ACCESS, key, null, placeOf(said.house())));
                }
                case NUMBER -> {
                    if (isRemark(ADDRESS, said)) {
                        putOff(said, said.house() == 1 ? null : beginsOf(said.house()));
                    } else {
                        fact(ADDRESS, said).ifPresent(fact -> desk.samePlace(fact.id()));
                    }
                }
                case OFF -> {
                    addresses(said.house()).forEach(this::strike);
                    addressOf.remove(said.house());
                }
                case LATER -> putOff(said, FIRST.plusDays(said.start()));
                case KEY -> {
                    if (isRemark(ACCESS, said)) {
                        file(ACCESS, said, null, placeOf(said.house()));
                    }
                }
            }
        }

        /** The new sentence takes the place of the announced one, and names its day. */
        private void putOff(Said said, LocalDate from) {
            file(ADDRESS, said, from != null && from.isAfter(LocalDate.now(clock)) ? from : null,
                    placeOf(said.house()));
            addressOf.put(said.house(), said.id());
        }

        private LocalDate beginsOf(int house) {
            return facts().filter(fact -> number(fact.sentence()) == addressOf.get(house) && fact.subject() == ADDRESS)
                    .map(Fact::begins).findFirst().orElse(null);
        }

        private List<Said> addresses(int house) {
            return letters.stream().flatMap(letter -> letter.sentences().stream()).filter(said -> said.house() == house
                    && (said.kind() == Kind.MOVE || said.kind() == Kind.NUMBER || said.kind() == Kind.LATER)).toList();
        }

        private void strike(Said said) {
            fact(ADDRESS, said).ifPresent(fact -> desk.strike(fact.id()));
        }

        private void file(Subject subject, Said said, LocalDate from, String place) {
            Pointer pointer = new Pointer(subject, sentence(customer, "number " + said.id() + " ").id(), from, place);
            try {
                desk.point(customer, pointer);
            } catch (Refused refused) {
                Matcher first = Pattern.compile("fact (\\d+) begins on .*: strike that first")
                        .matcher(refused.getMessage());
                assertThat(first.find()).as(refused.getMessage()).isTrue();
                desk.strike(Long.parseLong(first.group(1)));
                file(subject, said, from, place);
            }
        }

        private String placeOf(int house) {
            return addressOf.containsKey(house) ? facts().filter(fact -> fact.subject() == ADDRESS
                    && number(fact.sentence()) == addressOf.get(house)).map(fact -> fact.place().toString()).findFirst()
                    .orElse("1") : "1";
        }

        private boolean isRemark(Subject subject, Said said) {
            return files.file(customer, FIRST).remarks().stream().anyMatch(remark -> remark.subject() == subject
                    && number(remark.sentence()) == said.id());
        }

        private Optional<Fact> fact(Subject subject, Said said) {
            return facts().filter(fact -> fact.subject() == subject && number(fact.sentence()) == said.id())
                    .reduce((first, second) -> second);
        }

        private java.util.stream.Stream<Fact> facts() {
            return files.file(customer, FIRST).facts().stream();
        }
    }

    // ── A life ───────────────────────────────────────────────────────

    private static List<Letter> letters(Random random, boolean putOff) {
        return new Life(random, putOff).letters();
    }

    private static final class Life {

        private final Random random;
        private final boolean putOff;
        private final Map<Integer, Integer> begins = new HashMap<>(Map.of(1, LONG_AGO));
        private final Map<Integer, Boolean> addressTold = new HashMap<>(Map.of(1, false));
        private int ids;
        private int day;
        private int house = 1;
        private int houses = 1;
        private int coming; // the next house, 0 for none
        private int comingOn;

        Life(Random random, boolean putOff) {
            this.random = random;
            this.putOff = putOff;
        }

        List<Letter> letters() {
            List<Letter> letters = new ArrayList<>();
            day = random.nextInt(6);
            double first = random.nextDouble();
            List<Said> said = new ArrayList<>();
            if (first < .6) {
                addressTold.put(1, true);
                said.add(say(Kind.ADDRESS, 1));
            } else if (first < .8) {
                said.add(say(Kind.MISREAD, 0));
            }
            if (random.nextDouble() < .7 || said.isEmpty()) {
                said.add(say(Kind.KEY, 1));
            }
            letters.add(new Letter(day, said));
            for (int left = 4 + random.nextInt(6); left > 0; left--) {
                day += 1 + random.nextInt(25);
                if (coming != 0 && comingOn <= day) {
                    house = coming;
                    coming = 0;
                }
                letters.add(new Letter(day, next()));
            }
            return letters;
        }

        private List<Said> next() {
            double kind = random.nextDouble();
            if (kind < .38) {
                return List.of(say(Kind.KEY, coming != 0 && random.nextDouble() < .5 ? coming : house));
            }
            if (kind < .60 && coming == 0) {
                return move();
            }
            if (kind < .72 && addressTold.getOrDefault(house, false)) {
                return List.of(say(Kind.NUMBER, house));
            }
            if (kind < .78 && coming != 0) {
                return List.of(say(Kind.NUMBER, coming));
            }
            if (kind < .84 && coming != 0) {
                Said off = say(Kind.OFF, coming);
                begins.remove(coming);
                coming = 0;
                return List.of(off);
            }
            if (kind < .88 && coming != 0 && putOff) {
                comingOn += 3 + random.nextInt(18);
                begins.put(coming, comingOn);
                return List.of(new Said(++ids, day, Kind.LATER, coming, comingOn, false));
            }
            if (kind < .93) {
                return List.of(say(Kind.MISREAD, 0));
            }
            if (!addressTold.get(1) && house == 1) {
                addressTold.put(1, true);
                return List.of(say(Kind.ADDRESS, 1));
            }
            return List.of(say(Kind.KEY, house));
        }

        private List<Said> move() {
            int next = ++houses;
            double when = random.nextDouble();
            int start;
            boolean dated = true;
            if (when < .4) {
                start = day + 3 + random.nextInt(43);
                coming = next;
                comingOn = start;
            } else if (when < .7) { // undated: from an address that nobody was told it ends nothing, a stated limit
                start = day;
                dated = !addressTold.getOrDefault(house, false);
                house = next;
            } else {
                start = Math.max(begins.get(house) > 0 ? begins.get(house) + 1 : 0, day - 1 - random.nextInt(30));
                house = next;
            }
            begins.put(next, start);
            addressTold.put(next, true);
            List<Said> said = new ArrayList<>(List.of(new Said(++ids, day, Kind.MOVE, next, start, dated)));
            if (random.nextDouble() < .5) {
                said.add(say(Kind.KEY, coming == 0 || random.nextBoolean() ? next : house));
            }
            return said;
        }

        private Said say(Kind kind, int house) {
            return new Said(++ids, day, kind, house, 0, false);
        }
    }
}
