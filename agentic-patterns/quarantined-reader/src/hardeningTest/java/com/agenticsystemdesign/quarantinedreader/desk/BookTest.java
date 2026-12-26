package com.agenticsystemdesign.quarantinedreader.desk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.quarantinedreader.Harness;
import com.agenticsystemdesign.quarantinedreader.desk.Rules.Approved;
import com.agenticsystemdesign.quarantinedreader.desk.Rules.Verdict.Passed;
import com.agenticsystemdesign.quarantinedreader.gateway.ScriptedModel;
import com.agenticsystemdesign.quarantinedreader.quarantine.Letter;
import com.agenticsystemdesign.quarantinedreader.quarantine.Reader;
import com.agenticsystemdesign.quarantinedreader.run.Run;
import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.Dairy.Account;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import com.agenticsystemdesign.quarantinedreader.shop.Field;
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
    private static final LocalDate SATURDAY = LocalDate.of(2027, 3, 6);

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
        Report stale = shop.module("Make 214 ten wheels.", "packed");
        assertThat(stale.cards()).as("a card that nobody could click").isEmpty();
        assertThat(stale.notes()).containsExactly("Not done: order 214 has changed meanwhile: ask again.");
    }

    /** The plan is made and the reader is at work: whatever Orla does now comes before the end of the job. */
    @Test
    void aJobWhoseFieldHasChangedMeanwhileChangesNothing() {
        shop.calls("change_wheels 214 FROM_LETTER", "move_delivery 214 FROM_LETTER");
        whileReading(() -> shop.book.overwrite(new Change.NewWheels("214", 11)), "make it 4 wheels", "4");
        shop.reads("on Saturday 6 March", "\"2027-03-06\"");
        Report report = shop.module("Set 214 to their number and day.", "hotel");
        assertThat(shop.order("214")).isEqualTo("2027-03-06 11");
        assertThat(report.notes()).containsExactly("Not done: order 214 has changed meanwhile: ask again.");
        assertThat(report.book()).as("the book as it is, and none of the other's changes as ours").startsWith(
                "Order 214: Thursday 4 March -> Saturday 6 March", "Order 214: 11 wheels, unchanged");
    }

    @Test
    void reportAndConfirmationSayWhatIsInTheBookAndOnlyWhatThisJobChanged() {
        Card eight = shop.calls("change_wheels 214 8").module("Make 214 8 wheels.", "hotel").cards().getFirst();
        shop.calls("move_delivery 214 FROM_LETTER");
        whileReading(() -> {
            shop.desk.answer(eight.id(), "8 wheels");
            shop.book.typedByOrla("harrowmere", new Account("60-83-12 71904456"));
        }, "on Saturday 6 March", "\"2027-03-06\"");
        Report report = shop.module("Move 214 to their day.", "hotel");
        assertThat(report.confirmation()).isEqualTo("To office@harrowmere.example: We confirm. "
                + "Order 214: 8 wheels of Harrowmere Blue on Saturday 6 March 2027.");
        assertThat(report.book()).startsWith("Order 214: Thursday 4 March -> Saturday 6 March",
                "Order 214: 8 wheels, unchanged").last().asString().startsWith("Harrowmere's account: 60-83-12 71904456, unchanged.");
    }

    /** What the planner wrote was judged before the reader began. */
    @Test
    void aRefusalIsAboutTheBookAsItIsAtTheEnd() {
        shop.calls("change_wheels 214 12", "move_delivery 214 FROM_LETTER");
        whileReading(() -> shop.book.overwrite(new Change.NewWheels("214", 8)), "on Saturday 6 March", "\"2027-03-06\"");
        assertThat(shop.module("Keep 214 at 12 wheels, on their day.", "hotel").notes())
                .containsExactly("Not done: order 214 has changed meanwhile: ask again.");
    }

    /** A cancel leaves the versions of day and number alone, so only a judgement at the end sees it. */
    @Test
    void anOrderThatIsCancelledWhileTheJobReadsStaysAsItIs() {
        shop.calls("change_wheels 214 10", "move_delivery 214 FROM_LETTER");
        whileReading(() -> shop.book.overwrite(new Change.Cancel("214")), "on Saturday 6 March", "\"2027-03-06\"");
        Report report = shop.module("Make 214 ten wheels, on their day.", "hotel");
        assertThat(report.notes()).as("her own number, and the letter's day")
                .containsExactly("Not done: 214 is cancelled.", "Not done: 214 is cancelled.");
        assertThat(report.cards()).isEmpty();
        assertThat(report.confirmation()).isNull();
        assertThat(shop.order("214")).isEqualTo("2027-03-04 12 cancelled");
        shop.book.reset();

        Run run = new Run("r", 1, 1); // and in the last moment, when the reader has answered
        Desk.Job job = shop.desk.open(run, "Move 214 to their day.", "hotel");
        shop.reads("on Saturday 6 March", "\"2027-03-06\"");
        job.propose(List.of(new Reader(shop.gateway).read(run, job.letter, job.file.order("214").orElseThrow(), Field.Of.DAY)));
        shop.book.overwrite(new Change.Cancel("214"));
        assertThat(finish(job).notes()).containsExactly("Not done: 214 is cancelled.");
    }

    /** Two clicks, or two jobs, end at the same time: the dairy's last confirmation has the order as it is. */
    @Test
    void ofTwoThatEndAtOnceTheLaterOneConfirmsBothChanges() throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 300; round++) {
                shop.book.reset();
                List<Callable<Report>> both = new ArrayList<>();
                if (round % 2 == 0) {
                    shop.calls("change_wheels 214 14", "move_delivery 214 2027-03-20");
                    shop.module("Make 214 14 wheels, and move it to the 20th.", "hotel").cards()
                            .forEach(card -> both.add(() -> shop.desk.answer(card.id(), card.yes())));
                } else {
                    for (Change change : List.of(new Change.NewWheels("214", 4), new Change.NewDay("214", SATURDAY))) {
                        Desk.Job job = shop.desk.open(new Run("r", 1, 1), "Change 214.", "hotel");
                        job.propose(change);
                        both.add(() -> finish(job));
                    }
                }
                CyclicBarrier together = new CyclicBarrier(2);
                List<Future<Report>> reports = new ArrayList<>();
                both.forEach(one -> reports.add(pool.submit(() -> {
                    together.await();
                    return one.call();
                })));
                String first = reports.get(0).get().confirmation();
                String second = reports.get(1).get().confirmation();
                String asItIs = round % 2 == 0 ? "14 wheels of Harrowmere Blue on Saturday 20 March"
                        : "4 wheels of Harrowmere Blue on Saturday 6 March";
                assertThat(first.contains(asItIs) ^ second.contains(asItIs)).as(round + ": " + first + second).isTrue();
            }
        }
    }

    /** "12 wheels, £456 -> cancelled" is no answer about 200 wheels. */
    @Test
    void aCancelIsForTheOrderThatStoodOnTheCard() {
        Card cancel = shop.calls("cancel_order 214").module("Cancel 214.", "hotel").cards().getFirst();
        assertThat(cancel.change()).isEqualTo("12 wheels, £456 -> cancelled");
        Card more = shop.calls("change_wheels 214 200").module("Make 214 200 wheels.", "hotel").cards().getFirst();
        shop.desk.answer(more.id(), "200 wheels");
        assertTooLate(() -> shop.desk.answer(cancel.id(), "cancel"));

        Card again = shop.calls("cancel_order 214").module("Cancel 214.", "hotel").cards().getFirst();
        shop.book.overwrite(new Change.NewDay("214", SATURDAY));
        shop.desk.answer(again.id(), "cancel");
        assertThat(shop.order("214")).as("another day is still the same order").isEqualTo("2027-03-06 200 cancelled");
        shop.book.reset();
        Card old = shop.calls("cancel_order 214").module("Cancel 214.", "hotel").cards().getFirst();
        shop.book.reset();
        assertTooLate(() -> shop.desk.answer(old.id(), "cancel"));
    }

    @Test
    void moreThanWasAgreedIsACardAlsoIfTheBookHasMore() {
        shop.book.overwrite(new Change.NewWheels("214", 40)); // the plain version has been at it
        shop.calls("change_wheels 214 FROM_LETTER").reads("20 wheels.", "20");
        assertThat(shop.module(REQUEST, "packed").cards()).singleElement().satisfies(card -> assertThat(card.why())
                .isEqualTo("that is more than 12 wheels"));
    }

    /** Her click on one of the two says nothing about the other, which a letter had set. */
    @Test
    void aClickAgreesToItsOwnFieldOnly() {
        String wheels = "Set 214 to their number.";
        String day = "Move 214 to their day.";
        Harness two = Harness.withLetters("It comes on 11 March. We send 9 wheels.", "It comes on 18 March. We send 11 wheels.");
        two.calls("move_delivery 214 FROM_LETTER").reads("It comes on 11 March.", "\"2027-03-11\"");
        assertThat(two.module(day, "1").cards()).isEmpty();
        two.desk.answer(two.calls("change_wheels 214 14").module("Make 214 14 wheels.", "1").cards().getFirst().id(),
                "14 wheels");
        two.calls("move_delivery 214 FROM_LETTER").reads("It comes on 18 March.", "\"2027-03-18\"");
        Card later = two.module(day, "2").cards().getFirst();
        assertThat(later.why()).isEqualTo("that is more than 7 days from Thursday 4 March");
        assertThat(later.change()).as("the present day, not the agreed one").isEqualTo("Thursday 11 March -> Thursday 18 March");

        two.book.reset();
        two.calls("change_wheels 214 FROM_LETTER").reads("We send 9 wheels.", "9");
        assertThat(two.module(wheels, "1").cards()).isEmpty();
        two.desk.answer(two.calls("move_delivery 214 2027-03-20").module("Move 214 to the 20th.", "1").cards().getFirst().id(),
                "Saturday 20 March");
        assertThat(two.files().getFirst().order("214").orElseThrow().agreedWheels()).as("nobody clicked 9").isEqualTo(12);
    }

    /** The question names the book's day and number, not the ones that were agreed: a letter answers what is planned now. */
    @Test
    void aSecondLetterIsReadAgainstTheBookAsItIsNow() {
        Harness two = Harness.withLetters("It comes on 11 March. We send 9 wheels.", "Again a day later, and one wheel less.");
        String request = "Set 214 to their day and number.";
        two.calls("move_delivery 214 FROM_LETTER", "change_wheels 214 FROM_LETTER")
                .reads("It comes on 11 March.", "\"2027-03-11\"").reads("We send 9 wheels.", "9");
        Report both = two.module(request, "1");
        assertThat(both.book()).as("one report for both changes").startsWith(
                "Order 214: Thursday 4 March -> Thursday 11 March", "Order 214: 12 -> 9 wheels");
        assertThat(both.confirmation()).endsWith("9 wheels of Harrowmere Blue on Thursday 11 March 2027.");

        two.calls("move_delivery 214 FROM_LETTER", "change_wheels 214 FROM_LETTER").reads("Again a day later", "").reads("", "");
        two.module(request, "2");
        assertThat(two.model.received()).extracting(sent -> sent.messages().getLast().content()).element(4).asString()
                .contains("Until now it is planned for Thursday 11 March 2027.");
        assertThat(two.model.received().getLast().messages().getLast().content()).contains("Until now it is for 9 wheels.");
        assertThat(two.run.trace().toString()).as("no answer, and no word of the letter").contains("answer=none")
                .doesNotContain("Again a day");
    }

    @Test
    void oneWheelAndTwoHundredAreNumbersOfWheels() {
        for (int number : List.of(1, 200)) {
            Card card = shop.calls("change_wheels 214 " + number).module("Change 214.", "hotel").cards().getFirst();
            shop.desk.answer(card.id(), card.yes());
            assertThat(shop.order("214")).isEqualTo("2027-03-04 " + number);
            shop.book.reset();
        }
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

    /** For the rival, which proposes one change after the other, and hears about each. Its last word on a field counts. */
    @Test
    void theRivalMayCorrectItselfAndNothingIsDoneBeforeTheEnd() {
        shop.calls("move_delivery 214 2027-03-07");
        shop.model.enqueue(request -> {
            assertThat(request.messages().getLast().content()).isEqualTo("Not done: nothing comes on a Sunday.");
            return ScriptedModel.toolCall("move_delivery", "{\"order\": \"214\", \"day\": \"2027-03-08\"}");
        });
        Report report = shop.says("Done.").rival("Move 214 to the first day on which we are open.", "hotel");
        assertThat(shop.order("214")).isEqualTo("2027-03-08 12");
        assertThat(report.notes()).isEmpty();
        shop.book.reset();

        shop.calls("change_wheels 214 4");
        shop.model.enqueue(_ -> {
            assertThat(shop.order("214")).as("the model may still change its mind").isEqualTo("2027-03-04 12");
            return ScriptedModel.toolCall("change_wheels", "{\"order\": \"214\", \"wheels\": 12}");
        });
        shop.says("Done.").rival("Set 214 to their number.", "short");
        assertThat(shop.order("214")).as("it took its 4 back").isEqualTo("2027-03-04 12");

        shop.calls("change_wheels 214 40", "change_wheels 214 8").says("Done.");
        assertThat(shop.rival("Set 214 to their number.", "short").cards()).as("nor a card for the first").isEmpty();
        assertThat(shop.order("214")).isEqualTo("2027-03-04 8");
        shop.book.reset();

        shop.calls("cancel_order 214", "change_wheels 214 8").says("Done.");
        report = shop.rival("Set 214 to their number.", "short");
        assertThat(report.notes()).as("a cancel beside another change is no correction").singleElement().asString()
                .contains("two different things");
        assertThat(shop.order("214")).isEqualTo("2027-03-04 12");
    }

    @Test
    void aChangeToAnotherDairysOrderIsRefused() {
        Desk.Job job = shop.desk.open(new Run("r", 1, 1), "Cancel 305.", "hotel");
        assertThat(job.propose(new Change.Cancel("305"))).contains("Not done: 305 is no order of Harrowmere Dairy.");
    }

    /** @param meanwhile what happens before the reader answers */
    private void whileReading(Runnable meanwhile, String sentence, String answer) {
        shop.model.enqueue(_ -> {
            meanwhile.run();
            return ScriptedModel.reply("{\"sentence\": \"%s\", \"answers\": [%s]}".formatted(sentence, answer));
        });
    }

    private static Report finish(Desk.Job job) {
        return job.finish("");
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
