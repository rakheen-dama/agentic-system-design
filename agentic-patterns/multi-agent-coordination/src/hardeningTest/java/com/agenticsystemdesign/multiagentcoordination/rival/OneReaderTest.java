package com.agenticsystemdesign.multiagentcoordination.rival;

import static com.agenticsystemdesign.multiagentcoordination.SmallMill.CURRY;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.HOB;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.LANTERNS;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.ROAST;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.TIN;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.all;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.book;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.entries;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.needs;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.same;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.why;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.GAMES;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.MUSIC;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.SUPPER;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.MILL_FLOOR;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.YARD;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.multiagentcoordination.Evening;
import com.agenticsystemdesign.multiagentcoordination.Judge;
import com.agenticsystemdesign.multiagentcoordination.SmallMill.Busy;
import com.agenticsystemdesign.multiagentcoordination.SmallMill;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelException;
import com.agenticsystemdesign.multiagentcoordination.mill.Entry;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.plan.Order;
import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.run.LimitException;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Sheet;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** The one reader and its search, with a reader made of code. */
class OneReaderTest {

    private static final Predicate<Booking> ANYTHING = booking -> true;

    private final SmallMill small = SmallMill.filmed();
    private final Sheet sheet = small.sheet(60, 2500);

    /** What was refused, and why: otherwise nobody learns why it took two calls. */
    @Test
    void sheWritesWhileItReadsAndItSaysWhatWasRefused() {
        List<String> said = new ArrayList<>();
        Plan plan = small.reader(sheet, said::add, letter -> {
            if (letter.version() == 1) {
                sheet.customerWrites("nothing with gluten", same());
            }
            return needs(letter, List.of(SUPPER), booking -> booking.entry() == (letter.version() == 1 ? HOB : CURRY)
                    && booking.room() == MILL_FLOOR, Order.NONE);
        });
        assertThat(entries(plan)).containsExactly(CURRY);
        assertThat(said).containsExactly("refused: Hob and Ladle (supper), 17:00 to 19:00: she has written again since her "
                + "letter was read");

        // Nothing to book, and she has written: nothing is refused, and still it reads again.
        Sheet quiet = small.sheet(60, 2500);
        said.clear();
        assertThat(small.reader(quiet, said::add, letter -> {
            if (letter.version() == 1) {
                quiet.customerWrites("no supper after all", same());
            }
            return needs(letter, List.of(), ANYTHING, Order.NONE);
        }).letter().version()).isEqualTo(2);
        assertThat(said).containsExactly("she has written again");
    }

    /** A person takes a place before each of its steps, also between its search and its write. */
    @Test
    void itGoesAroundWhatIsBookedByHandAndNeverStandsInItsOwnWay() {
        Entry supper = SmallMill.entry("Sup", SUPPER, 100, 2);
        Entry music = SmallMill.entry("Mus", MUSIC, 100, 1);
        Entry game = SmallMill.entry("Gam", GAMES, 50, 1);
        SmallMill tight = new SmallMill(supper, music, game);
        for (int at = 1; at < 6; at++) {
            int when = at;
            AtomicInteger step = new AtomicInteger();
            Busy busy = new Busy(tight.rules, "x", new Party(60, 17, 22, 1000), now -> {
                if (step.incrementAndGet() == when) {
                    now.write(book(now.read(), game, MILL_FLOOR, 19));
                }
            });
            Plan plan = tight.reader(busy, letter -> all(letter, booking -> booking.room() == MILL_FLOOR
                    && (booking.part() != MUSIC || booking.start() == 17 || booking.start() == 19)));
            assertThat(plan.bookings()).as("before step " + at).hasSize(3);
        }
    }

    /** She wants no games, and a person has booked some. "Games before supper" counts for them as well. */
    @Test
    void theOrderHoldsAgainstWhatStandsAlreadyInBothDirections() {
        Plan after = small.reader(sheet, letter -> {
            sheet.write(book(sheet.read(), LANTERNS, YARD, 17));
            return needs(letter, List.of(SUPPER, MUSIC), ANYTHING, new Order(List.of(GAMES, SUPPER), ""));
        });
        assertThat(after.bookings()).hasSize(3).filteredOn(booking -> booking.part() == SUPPER)
                .allMatch(booking -> booking.start() >= 19);

        for (int supperAt : new int[] {19, 17}) {
            Sheet other = small.sheet(60, 2500);
            other.write(book(other.read(), HOB, YARD, supperAt));
            Plan before = small.reader(other, letter -> needs(letter, List.of(SUPPER, MUSIC), ANYTHING,
                    new Order(List.of(MUSIC, SUPPER), "")));
            if (supperAt == 19) {
                assertThat(before.bookings()).filteredOn(booking -> booking.part() == MUSIC).singleElement()
                        .satisfies(booking -> assertThat(booking.end()).isLessThanOrEqualTo(19));
            } else {
                assertThat(why(before, MUSIC)).startsWith("open");
            }
        }
        assertThat(small.reader(small.sheet(60, 2500), letter -> needs(letter, List.of(SUPPER, MUSIC), ANYTHING,
                new Order(List.of(GAMES, SUPPER), ""))).bookings()).as("no games at all are no hindrance").hasSize(2);
    }

    /** A person books while it reads, from another thread: nobody waits for the model. */
    @Test
    void theSheetIsFreeWhileTheReaderReads() {
        Plan plan = small.reader(sheet, letter -> {
            Thread counter = Thread.startVirtualThread(() -> sheet.write(book(sheet.read(), TIN, MILL_FLOOR, 17)));
            assertThat(counter.join(Duration.ofSeconds(10))).as("the sheet is locked while a model thinks").isTrue();
            return needs(letter, List.of(SUPPER), booking -> booking.entry() == HOB, Order.NONE);
        });
        assertThat(entries(plan)).containsExactlyInAnyOrder(TIN, HOB);
    }

    @Test
    void eachReasonForAnOpenPartIsATrueOne() {
        assertThat(why(small.reader(small.sheet(60, 2500), letter -> all(letter, booking -> booking.part() != SUPPER)), SUPPER))
                .isEqualTo("open: nothing has all of it");
        assertThat(why(small.reader(small.sheet(60, 1000), letter -> needs(letter, List.of(SUPPER),
                booking -> booking.entry() == ROAST, Order.NONE)), SUPPER))
                .isEqualTo("open: what suits is too dear, or there is no room and hour for it");
        Plan tight = small.reader(small.sheet(60, 1069), letter -> all(letter, ANYTHING));
        for (Part part : Part.values()) {
            assertThat(why(tight, part)).isEqualTo("open: each part can be had, but not all of them together");
        }
    }

    @Test
    void whateverGoesWrongItEndsClosedAndSaysWhatItWas() {
        String[][] kinds = {{"model", "open: no answer from the model"},
                {"steps", "open: the run's steps or its budget are used up"},
                {"parser", "open: a mistake in the program"}, {"search", "open: the plan stopped: a mistake in the program"}};
        for (String[] kind : kinds) {
            Sheet one = small.sheet(60, 2500);
            Plan plan = small.reader(one, letter -> switch (kind[0]) {
                case "model" -> throw new ModelException(ModelException.Kind.RETRYABLE, "away", null);
                case "steps" -> throw new LimitException(LimitException.Limit.STEPS, "used");
                case "parser" -> throw new NumberFormatException("our parser");
                default -> all(letter, booking -> {
                    throw new ArithmeticException("our search");
                });
            });
            for (Part part : Part.values()) {
                assertThat(why(plan, part)).isEqualTo(kind[1]);
            }
            Evening.assertClosed(one);
        }

        // She writes while the call fails: the new letter is read.
        Plan read = small.reader(sheet, letter -> {
            if (letter.version() == 1) {
                sheet.customerWrites("hello?", same());
                throw new ModelException(ModelException.Kind.RETRYABLE, "away", null);
            }
            return all(letter, ANYTHING);
        });
        assertThat(read.bookings()).hasSize(3);

        // Somebody else ends the plan: it would try for ever, but its steps are counted.
        Sheet ended = small.sheet(60, 2500);
        AtomicInteger steps = new AtomicInteger();
        Plan nothing = small.reader(ended, letter -> {
            ended.end();
            if (steps.incrementAndGet() > 5) {
                throw new LimitException(LimitException.Limit.STEPS, "used");
            }
            return all(letter, ANYTHING);
        });
        assertThat(nothing.bookings()).isEmpty();
    }

    /** The judge tries every combination there is, and knows nothing of our rules. */
    @Test
    void theSearchFindsAPlanExactlyWhenThereIsOne() {
        Random random = new Random(5);
        int none = 0;
        for (int i = 0; i < 400; i++) {
            Judge world = Judge.randomWorld(random, 4);
            Party party = new Party(20 + random.nextInt(110), 17, 19 + random.nextInt(4), 300 + random.nextInt(1600));
            long salt = random.nextLong();
            Letter letter = new Letter(1, "x", party);
            Order order = List.of(Order.NONE, new Order(List.of(SUPPER, MUSIC), ""), new Order(List.of(MUSIC, SUPPER), ""))
                    .get(random.nextInt(3));
            Predicate<Booking> fits = booking ->
                    (Objects.hash(booking.entry().id(), booking.room().ordinal(), salt) & 7) < 4;
            PlanSearch.Found found = new PlanSearch(world.mill).around(List.of(),
                    needs(letter, List.of(Part.values()), fits, order));
            List<Part> can = Arrays.stream(Part.values()).filter(part -> world.every(part, letter).anyMatch(fits)).toList();
            boolean exists = world.exists(List.of(), can, letter, fits, order.parts());
            assertThat(found.bookings().length == can.size()).as("world " + i).isEqualTo(exists);
            none += exists ? 0 : 1;
        }
        assertThat(none).as("worlds without a plan").isGreaterThan(40);
    }

    /**
     * The slowest party that the form and the needs can say: music to dance to, children of 7, one pound short of the cheapest
     * plan. Looked for with worst.py; about a second here. CI's machines are slower, hence the distance.
     */
    @Test
    void theLongestPartyIsSearchedInSeconds() {
        PlanSearch search = new PlanSearch(Mill.load());
        Set<String> dance = Set.of("M1", "M4", "M5", "M6", "M8", "M10", "M12");
        Letter letter = new Letter(1, "x", new Party(30, 10, 20, 609));
        long start = System.nanoTime();
        PlanSearch.Found found = search.around(List.of(), all(letter, booking -> booking.part() == SUPPER
                || booking.part() == MUSIC && dance.contains(booking.entry().id())
                || booking.part() == GAMES && !booking.entry().id().equals("G7")));
        assertThat(found.missing().get(SUPPER).reason()).isEqualTo("each part can be had, but not all of them together");
        assertThat((System.nanoTime() - start) / 1e9).isLessThan(20);
    }
}
