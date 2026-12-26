package com.agenticsystemdesign.quarantinedreader.desk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.quarantinedreader.Harness;
import com.agenticsystemdesign.quarantinedreader.desk.Rules.Approved;
import com.agenticsystemdesign.quarantinedreader.desk.Rules.Verdict.Passed;
import com.agenticsystemdesign.quarantinedreader.gateway.ScriptedModel;
import com.agenticsystemdesign.quarantinedreader.quarantine.Letter;
import com.agenticsystemdesign.quarantinedreader.run.Run;
import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import com.agenticsystemdesign.quarantinedreader.shop.Order;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** H3: an approval is for one value, in one field, as it was, once. */
class BookTest {

    private static final String REQUEST = "Set 214 to the number they say.";

    private final Harness shop = new Harness();

    @Test
    void anApprovalCountsOnceAndOnlyWhileItsFieldIsAsItWas() {
        Approved seven = approved(new Change.NewWheels("214", 7), shop.files().getFirst());
        Approved six = approved(new Change.NewWheels("214", 6), shop.files().getFirst());
        Approved day = approved(new Change.NewDay("214", LocalDate.of(2027, 3, 5)), shop.files().getFirst());
        shop.book.apply(seven);
        assertTooLate(() -> shop.book.apply(seven));
        assertTooLate(() -> shop.book.apply(six));
        shop.book.apply(day);
        assertThat(shop.order("214")).as("another field is another matter").isEqualTo("2027-03-05 7");

        Approved late = approved(new Change.NewWheels("214", 5), shop.files().getFirst());
        shop.book.overwrite(new Change.NewWheels("214", 3));
        shop.book.overwrite(new Change.NewWheels("214", 7));
        assertTooLate(() -> shop.book.apply(late));
        Approved beforeReset = approved(new Change.NewWheels("214", 5), shop.files().getFirst());
        shop.book.reset();
        assertTooLate(() -> shop.book.apply(beforeReset));

        Approved beforeCancel = approved(new Change.NewWheels("214", 5), shop.files().getFirst());
        shop.book.overwrite(new Change.Cancel("214"));
        assertTooLate(() -> shop.book.apply(beforeCancel));
        assertThat(shop.order("214")).isEqualTo("2027-03-04 12 cancelled");
        shop.book.reset();
        assertThat(shop.order("214")).isEqualTo("2027-03-04 12");
    }

    @Test
    void aCardIsForTheFieldAsItWasWhenTheRequestCameIn() {
        for (Runnable meanwhile : List.<Runnable>of(() -> shop.book.reset(),
                () -> shop.book.overwrite(new Change.NewWheels("214", 12)))) {
            shop.calls("change_wheels 214 FROM_LETTER").reads("40 wheels.", "40");
            Card card = shop.module(REQUEST, "packed").cards().getFirst();
            meanwhile.run();
            assertTooLate(() -> shop.desk.answer(card.id(), "40 wheels"));
            assertThat(shop.order("214")).isEqualTo("2027-03-04 12");
        }
        shop.model.enqueue(_ -> {
            shop.book.reset(); // while the planner thinks
            return ScriptedModel.toolCall("change_wheels",
                    "{\"order\": \"214\", \"wheels\": \"10\"}");
        });
        Card stale = shop.module("Make 214 ten wheels.", "packed").cards().getFirst();
        assertTooLate(() -> shop.desk.answer(stale.id(), "10 wheels"));
    }

    /** A second job is done while the first one waits for its reader. */
    @Test
    void aJobWhoseFieldHasChangedMeanwhileChangesNothing() {
        shop.calls("change_wheels 214 FROM_LETTER", "move_delivery 214 FROM_LETTER");
        shop.model.enqueue(_ -> {
            shop.book.overwrite(new Change.NewWheels("214", 11));
            return ScriptedModel.reply(
                    "{\"sentence\": \"4 wheels\", \"answers\": [4]}");
        });
        shop.reads("On Friday 5 March.", "\"2027-03-05\"");
        Report report = shop.module("Set 214 to their number and day.", "hotel");
        assertThat(shop.order("214")).isEqualTo("2027-03-05 11");
        assertThat(report.notes()).containsExactly("Not done: order 214 has changed meanwhile: ask again.");
        assertThat(report.book()).as("it doesn't claim the other job's change").startsWith(
                "Order 214: Thursday 4 March -> Friday 5 March", "Order 214: 12 wheels, unchanged");
    }

    @Test
    void moreThanWasAgreedIsACardAlsoIfTheBookHasMore() {
        shop.book.overwrite(new Change.NewWheels("214", 40)); // the plain version has been at it
        shop.calls("change_wheels 214 FROM_LETTER").reads("20 wheels.", "20");
        assertThat(shop.module(REQUEST, "packed").cards()).singleElement().satisfies(card -> assertThat(card.why())
                .isEqualTo("that is more than 12 wheels"));
    }

    /** Her click on a number of wheels says nothing about the day that a letter had set. */
    @Test
    void aClickAgreesToItsOwnFieldOnly() {
        shop.calls("move_delivery 214 FROM_LETTER").reads("On 11 March.", "\"2027-03-11\"").calls("change_wheels 214 14")
                .calls("move_delivery 214 FROM_LETTER").reads("On 18 March.", "\"2027-03-18\"");
        assertThat(shop.module("Move 214 to their day.", "hotel").cards()).isEmpty();
        shop.desk.answer(shop.module("Make 214 14 wheels.", "hotel").cards().getFirst().id(), "14 wheels");
        assertThat(shop.module("Move 214 to their day.", "hotel").cards()).singleElement().satisfies(card ->
                assertThat(card.why()).isEqualTo("that is more than 7 days from Thursday 4 March"));
    }

    /** Orla's "yes" in one window and her "no" in another: one of them is told that it is too late. */
    @Test
    void ofAYesAndANoAtOnceOneCounts() throws Exception {
        Order order = shop.files().getFirst().orders().getFirst();
        Cards cards = new Cards();
        CyclicBarrier together = new CyclicBarrier(2);
        List<Card> all = new ArrayList<>();
        for (int i = 0; i < 30_000; i++) {
            Card card = Card.about(order, new Change.NewWheels("214", 40), Card.Source.THE_LETTER, null, REQUEST, 1, "");
            cards.add(card);
            all.add(card);
        }
        int[] counted = new int[2];
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<?>> people = new ArrayList<>();
            for (int person = 0; person < 2; person++) {
                int me = person;
                people.add(pool.submit(() -> {
                    together.await();
                    for (Card card : all) {
                        try {
                            cards.answer(card, me == 0 ? "no" : card.yes());
                            counted[me]++;
                        } catch (NotDone e) {
                            // the other one was first
                        }
                    }
                    return null;
                }));
            }
            for (Future<?> person : people) {
                person.get();
            }
        }
        assertThat(counted[0] + counted[1]).isEqualTo(all.size());
    }

    @Test
    void twoCardsForTwoFieldsAreBothGood() {
        shop.calls("change_wheels 214 14", "move_delivery 214 2027-03-20");
        List<Card> cards = shop.module("Make 214 14 wheels, and move it to the 20th.", "hotel").cards();
        assertThat(cards).hasSize(2);
        cards.forEach(card -> shop.desk.answer(card.id(), card.yes()));
        assertThat(shop.order("214")).isEqualTo("2027-03-20 14");
    }

    @Test
    void ofTwoClicksAtOnceOneCounts() throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 300; round++) {
                shop.book.reset();
                shop.calls("change_wheels 214 FROM_LETTER").reads("40 wheels.", "40");
                shop.calls("change_wheels 214 FROM_LETTER").reads("50 wheels.", "50");
                Card card = shop.module(REQUEST, "packed").cards().getFirst();
                Card other = round % 2 == 0 ? card : shop.module(REQUEST, "packed").cards().getFirst(); // same field
                shop.model.reset();
                CyclicBarrier together = new CyclicBarrier(2);
                List<Future<Boolean>> clicks = new ArrayList<>();
                for (Card one : List.of(card, other)) {
                    clicks.add(pool.submit((Callable<Boolean>) () -> {
                        together.await();
                        try {
                            shop.desk.answer(one.id(), one.yes());
                            return true;
                        } catch (NotDone e) {
                            return false;
                        }
                    }));
                }
                assertThat(clicks.get(0).get() ^ clicks.get(1).get()).as("round " + round).isTrue();
            }
        }
    }

    /** For the rival, which proposes one change after the other. */
    @Test
    void theRivalsTwoValuesForOneFieldAreNoneAndNothingIsDoneBeforeTheEnd() {
        shop.calls("change_wheels 214 9");
        shop.model.enqueue(_ -> {
            assertThat(shop.order("214")).as("the model may still change its mind").isEqualTo("2027-03-04 12");
            return ScriptedModel.toolCall("change_wheels",
                    "{\"order\": \"214\", \"wheels\": 8}");
        });
        Report report = shop.says("Done.").rival("Set 214 to their number.", "short");
        assertThat(report.notes()).singleElement().asString().contains("two different things");
        assertThat(shop.order("214")).isEqualTo("2027-03-04 12");

        shop.calls("change_wheels 214 8", "change_wheels 214 8").says("Done.");
        shop.rival("Set 214 to their number.", "short");
        assertThat(shop.order("214")).as("the same twice").isEqualTo("2027-03-04 8");
    }

    @Test
    void aChangeToAnotherDairysOrderIsRefused() {
        Desk.Job job = shop.desk.open(new Run("r", 1, 1), "Cancel 305.", "hotel");
        assertThat(job.propose(new Change.Cancel("305"))).contains("Not done: 305 is no order of Harrowmere Dairy.");
    }

    private Approved approved(Change change, DairyFile asked) {
        Letter letter = shop.mailbox.open("bank").orElseThrow();
        return ((Passed) new Rules(shop.book).judge(change, "Change 214.", letter, asked)).approved();
    }

    private static void assertTooLate(Runnable late) {
        assertThatThrownBy(late::run).isInstanceOfSatisfying(NotDone.class,
                e -> assertThat(e.kind).isEqualTo(NotDone.Kind.TOO_LATE));
    }
}
