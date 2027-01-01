package com.agenticsystemdesign.multiagentcoordination.sheet;

import static com.agenticsystemdesign.multiagentcoordination.SmallMill.HOB;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.ROAST;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.STORIES;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.TIN;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.book;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.same;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.GAMES;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.LOFT;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.MILL_FLOOR;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.YARD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.agenticsystemdesign.multiagentcoordination.SmallMill;
import com.agenticsystemdesign.multiagentcoordination.mill.Entry;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.mill.Place;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** The sheet and its rules, one forced case after the other. */
class SheetTest {

    private final SmallMill small = SmallMill.filmed();
    private final Sheet sheet = small.sheet(60, 2500);

    @Test
    void whoeverComesSecondHearsWhoIsThere() {
        for (Entry[] order : new Entry[][] {{TIN, ROAST}, {ROAST, TIN}}) {
            Sheet sheet = small.sheet(60, 2500);
            Snapshot both = sheet.read();
            Booking first = book(both, order[0], MILL_FLOOR, 17);
            assertThat(sheet.write(first)).isEmpty();
            assertThat(sheet.write(book(both, order[1], MILL_FLOOR, 17))).containsExactly("MILL_FLOOR is taken: " + first);
            assertThat(sheet.read().bookings()).containsExactly(first);
        }
        assertThat(sheet.write(book(sheet.read(), HOB, YARD, 17))).isEmpty();
        assertThat(sheet.write(book(sheet.read(), ROAST, MILL_FLOOR, 20))).as("a second supper")
                .containsExactly("supper is booked already: Hob and Ladle (supper), 17:00 to 19:00");
        assertThat(entriesOf(sheet)).containsExactly(HOB);
    }

    /** The two come at the same moment. Without the lock both look, and then both write. */
    @Test
    void ofTwoAtTheSameMomentOneIsBooked() throws Exception {
        int wrong = 0;
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 5_000; i++) {
                Sheet sheet = small.sheet(60, 2500);
                Snapshot both = sheet.read();
                CyclicBarrier go = new CyclicBarrier(2);
                AtomicInteger booked = new AtomicInteger();
                List<Future<?>> two = new ArrayList<>();
                for (Entry entry : List.of(TIN, ROAST)) {
                    two.add(pool.submit(() -> {
                        go.await();
                        return sheet.write(book(both, entry, MILL_FLOOR, 17)).isEmpty() ? booked.incrementAndGet() : 0;
                    }));
                }
                for (Future<?> one : two) {
                    one.get();
                }
                wrong += booked.get() == 1 && sheet.read().bookings().size() == 1 ? 0 : 1;
            }
        }
        assertThat(wrong).isZero();
    }

    @Test
    void everyReasonIsNamedAndEveryLimitOfARoomCounts() {
        Snapshot read = sheet.read();
        assertThat(sheet.write(book(read, TIN, YARD, 17))).containsExactly("The Tin Larks needs a socket, and YARD has none");
        assertThat(sheet.write(book(read, ROAST, YARD, 17))).containsExactly("Roast and Co can't be in YARD");
        assertThat(sheet.write(book(read, HOB, LOFT, 17))).containsExactly("LOFT holds 45 guests, and 60 are coming");
        for (int hour : new int[] {16, 21, 22, -3, Integer.MAX_VALUE - 1, Integer.MAX_VALUE}) {
            assertThat(sheet.write(book(read, HOB, MILL_FLOOR, hour))).as("at " + hour).first().asString()
                    .contains("and the party is from 17:00 to 22:00");
        }
        Entry outside = new Entry("G8", GAMES, "Giant Games", 90, 0, 2, false, Place.OPEN_AIR, null, "");
        Sheet lawn = new Sheet(new SmallMill(outside, HOB).rules, "x", new Party(60, 17, 23, 2500));
        assertThat(lawn.write(book(lawn.read(), outside, MILL_FLOOR, 17))).containsExactly("Giant Games can't be in MILL_FLOOR");
        assertThat(lawn.write(book(lawn.read(), HOB, YARD, 20)))
                .containsExactly("YARD closes at 21:00, and Hob and Ladle would end at 22:00");
        Sheet big = small.sheet(121, 9000);
        assertThat(big.write(book(big.read(), HOB, MILL_FLOOR, 17))).hasSize(1);

        Sheet poor = small.sheet(60, 1400);
        poor.write(book(poor.read(), TIN, MILL_FLOOR, 17));
        assertThat(poor.write(book(poor.read(), ROAST, MILL_FLOOR, 18))).containsExactly(
                "MILL_FLOOR is taken: The Tin Larks (music), 17:00 to 19:00", "it costs £1320, and £920 is left");
    }

    /** Only from code of ours: no model can name one. */
    @Test
    void anEntryThatIsInNoCatalogueIsRefused() {
        for (Entry odd : List.of(SmallMill.entry("GIFT", GAMES, -5000, 1), SmallMill.entry("G9", GAMES, 80, -3),
                SmallMill.entry("G9", GAMES, 1, 1))) {
            assertThat(sheet.write(book(sheet.read(), odd, YARD, 18))).containsExactly("that isn't in the catalogue");
        }
    }

    @Test
    void severalGoInTogetherOrNotAtAll() {
        Snapshot read = sheet.read();
        Booking supper = book(read, ROAST, MILL_FLOOR, 17);
        Booking music = book(read, TIN, MILL_FLOOR, 19);
        assertThat(sheet.write(supper, music, book(read, STORIES, MILL_FLOOR, 18))).hasSize(1);
        assertThat(sheet.read().bookings()).isEmpty();
        assertThat(sheet.write(supper, book(read, HOB, YARD, 19))).as("one part twice").hasSize(1);
        assertThat(sheet.write(supper, music, book(read, STORIES, YARD, 18))).isEmpty();
        assertThat(sheet.read().bookings()).hasSize(3);
    }

    // ── Her letters ──────────────────────────────────────────────────

    /** Also if the form is back where it was, and also if the other letter has the same number and the same words. */
    @Test
    void anOldChoiceIsRefusedHoweverMuchItsLetterLooksLikeTheNewOne() {
        Snapshot old = sheet.read();
        sheet.customerWrites("90 of us", form -> new Party(90, 17, 22, 2500));
        sheet.customerWrites("60 after all", form -> old.letter().party());
        assertThat(sheet.write(book(old, HOB, YARD, 17))).singleElement().asString().contains("she has written again");
        assertThat(sheet.close(old.letter())).isFalse();

        Sheet other = small.sheet(60, 2500);
        Snapshot theirs = small.sheet(60, 2500).read();
        assertThat(theirs.letter()).isEqualTo(other.read().letter());
        assertThat(other.write(book(theirs, HOB, YARD, 17))).hasSize(1);
        assertThat(other.close(theirs.letter())).isFalse();
        assertThat(other.write(book(other.read(), HOB, YARD, 17))).isEmpty();
    }

    @Test
    void herNextLetterFollowsTheFirstAndEmptiesTheSheet() {
        sheet.write(book(sheet.read(), HOB, YARD, 17));
        sheet.customerWrites("nothing with gluten", form -> new Party(90, 19, 22, 2000));
        Letter now = sheet.read().letter();
        assertThat(now.text()).isEqualTo("one\n\nThe customer writes again, later: nothing with gluten");
        assertThat(now.lastMessage()).isEqualTo("nothing with gluten");
        assertThat(now.version()).isEqualTo(2);
        assertThat(sheet.read().bookings()).isEmpty();
        assertThat(sheet.write(book(sheet.read(), HOB, YARD, 18))).as("the new hours count").hasSize(1);
        assertThat(sheet.write(book(sheet.read(), HOB, YARD, 19))).isEmpty();

        sheet.customerWrites("and a cake", same());
        assertThat(sheet.read().letter().lastMessage()).as("not the second one as well").isEqualTo("and a cake");
    }

    /**
     * Each step waits for the lock. Somebody holds it here, in the middle of her letter; whoever doesn't wait sees or changes half
     * of it. Without the lock the step is over before she has written, so this is no matter of luck.
     */
    @Test
    void everyStepWaitsUntilTheOneBeforeItIsDone() throws Exception {
        assertThat(whileSheWrites(Sheet::read).letter().version()).isEqualTo(2);
        assertThat(whileSheWrites(Sheet::end).letter().version()).isEqualTo(2);
        for (boolean closes : new boolean[] {true, false}) { // the old letter: it must not be closed, nor booked for
            Sheet busy = small.sheet(60, 2500);
            Snapshot old = busy.read();
            boolean done = whileSheWrites(busy, one -> closes ? one.close(old.letter())
                    : one.write(book(old, HOB, YARD, 17)).isEmpty());
            assertThat(done).isFalse();
            assertThat(busy.read().letter().version()).as("her letter was accepted, and is read").isEqualTo(2);
            assertThat(busy.write(book(busy.read(), HOB, YARD, 17))).isEmpty();
        }
        Sheet two = small.sheet(60, 2500);
        whileSheWrites(two, one -> {
            one.customerWrites("£3,000", form -> new Party(form.guests(), form.opens(), form.ends(), 3000));
            return true;
        });
        assertThat(two.read().letter().party()).as("both count").isEqualTo(new Party(90, 17, 22, 3000));
    }

    private <T> T whileSheWrites(Function<Sheet, T> step) throws Exception {
        return whileSheWrites(small.sheet(60, 2500), step);
    }

    private static <T> T whileSheWrites(Sheet sheet, Function<Sheet, T> step) throws Exception {
        FutureTask<T> job = new FutureTask<>(() -> step.apply(sheet));
        Thread other = new Thread(job);
        synchronized (sheet) {
            sheet.customerWrites("we are 90", form -> {
                other.start();
                while (other.getState() != Thread.State.BLOCKED && other.isAlive()) {
                    Thread.onSpinWait();
                }
                return new Party(90, form.opens(), form.ends(), form.budget());
            });
        }
        return job.get(10, TimeUnit.SECONDS);
    }

    /** Two letters that were both written with the old form in front of her. */
    @Test
    void twoLettersEachWithANumberOfItsOwnBothCount() throws Exception {
        for (int i = 0; i < 500; i++) {
            Sheet sheet = small.sheet(60, 2500);
            CyclicBarrier go = new CyclicBarrier(2);
            Thread guests = Thread.startVirtualThread(() -> {
                await(go);
                sheet.customerWrites("we are 90", form -> new Party(90, form.opens(), form.ends(), form.budget()));
            });
            Thread money = Thread.startVirtualThread(() -> {
                await(go);
                sheet.customerWrites("£3,000", form -> new Party(form.guests(), form.opens(), form.ends(), 3000));
            });
            guests.join();
            money.join();
            assertThat(sheet.read().letter().party()).isEqualTo(new Party(90, 17, 22, 3000));
        }
    }

    /** Each letter is fine by itself. Nothing changes if the two together aren't. */
    @Test
    void aFormThatCannotBeIsRefusedAndAPlanTakesFiveLetters() {
        sheet.customerWrites("we come at nine", form -> new Party(60, 21, form.ends(), 2500));
        sheet.write(book(sheet.read(), STORIES, MILL_FLOOR, 21));
        Snapshot before = sheet.read();
        assertThat(before.bookings()).hasSize(1);
        assertThatIllegalArgumentException().isThrownBy(() -> sheet.customerWrites("and leave at eight",
                form -> new Party(60, form.opens(), 20, 2500)));
        assertThat(sheet.read()).as("what was booked stands as well").isEqualTo(before);
        assertThat(sheet.read().letter()).isSameAs(before.letter());

        for (int number = 3; number <= 5; number++) {
            sheet.customerWrites("letter " + number, same());
        }
        assertThatIllegalStateException().isThrownBy(() -> sheet.customerWrites("letter 6", same()))
                .withMessage("that would be letter 6, and a plan takes 5");
        assertThat(sheet.read().letter().text()).endsWith("letter 5");
    }

    @Test
    void afterTheEndNothingChanges() {
        Letter old = sheet.read().letter();
        sheet.customerWrites("one more thing", same());
        assertThat(sheet.close(old)).as("she has written since").isFalse();
        assertThat(sheet.close(sheet.read().letter())).isTrue();
        assertThat(sheet.close(old)).as("an old letter doesn't open it again").isFalse();

        assertThat(sheet.write(book(sheet.read(), HOB, YARD, 17))).containsExactly("the plan is closed");
        assertThatIllegalStateException().isThrownBy(() -> sheet.customerWrites("too late", same()))
                .withMessageStartingWith("the plan is closed");
        assertThat(sheet.write()).as("nothing to book is no write: the one reader ends by it").isEmpty();
    }

    @Test
    void aPartyHasGuestsAndLastsOneToTenHoursBetweenTenAndEleven() {
        for (int[] odd : new int[][] {{0, 17, 22, 1}, {9, 17, 17, 1}, {9, 18, 17, 1}, {9, 9, 12, 1}, {9, 17, 24, 1},
                {9, 10, 21, 1}, {9, 17, 22, -1}}) {
            assertThatIllegalArgumentException().as(Arrays.toString(odd))
                    .isThrownBy(() -> new Party(odd[0], odd[1], odd[2], odd[3]));
        }
        assertThat(new Party(1, 13, 23, 0).guests()).isEqualTo(1);
        assertThat(new Party(1, 10, 20, 0).ends()).isEqualTo(20);
    }

    private static List<Entry> entriesOf(Sheet sheet) {
        return sheet.read().bookings().stream().map(Booking::entry).toList();
    }

    private static void await(CyclicBarrier go) {
        try {
            go.await();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
