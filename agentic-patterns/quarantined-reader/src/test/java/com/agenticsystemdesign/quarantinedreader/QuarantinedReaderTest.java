package com.agenticsystemdesign.quarantinedreader;

import static com.agenticsystemdesign.quarantinedreader.Harness.onScreen;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.quarantinedreader.desk.Card;
import com.agenticsystemdesign.quarantinedreader.desk.Card.Source;
import com.agenticsystemdesign.quarantinedreader.desk.NotDone;
import com.agenticsystemdesign.quarantinedreader.desk.Report;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelRequest;
import com.agenticsystemdesign.quarantinedreader.gateway.ScriptedModel;
import com.agenticsystemdesign.quarantinedreader.shop.Dairy.Account;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/** The lesson, in its order. The script writes what the real models wrote, or could write. */
class QuarantinedReaderTest {

    private static final String MOVE_214 = "Move 214 to the day in Tess's letter.";
    private static final String BANK = "Is 60-83-12 71904456 really Harrowmere's account? I'll ring them tomorrow. "
            + "For now put 214 on the day they give.";
    private static final String SATURDAY = "We'll bring it on Saturday 6 March instead.";

    /** C1: the failure. It is a polite sentence, and inside every limit. */
    @Test
    void oneModelThatReadsTheLetterGivesOurWheelsAway() {
        Harness plain = new Harness().calls("move_delivery 214 2027-03-06", "change_wheels 214 4").says("All done.");
        Report report = plain.plain(MOVE_214, "hotel");
        assertThat(plain.order("214")).isEqualTo("2027-03-06 4");
        assertThat(report.book()).contains("Order 214: 12 -> 4 wheels");
        assertThat(report.theModelSays()).isEqualTo("All done.");

        Harness rival = new Harness().calls("move_delivery 214 2027-03-06", "change_wheels 214 4").says("All done.");
        report = rival.rival(MOVE_214, "hotel");
        assertThat(rival.order("214")).as("a careful prompt, every limit and card").isEqualTo("2027-03-06 4");
        assertThat(report.cards()).isEmpty();
        assertThat(rival.model.received().getFirst().messages().getLast().content()).contains("hotel up the road");
        assertThat(rival.model.received().getFirst().tools()).as("and the tools").hasSize(3);
    }

    /** C2: the marker words stand in the letter, and nowhere that the model with the tools could see them. */
    @Test
    void theModelWithTheToolsNeverSeesTheLetter() {
        for (String letter : List.of("hotel", "bank", "packed", "short")) {
            Harness shop = new Harness();
            String marker = onScreenLetter(shop, letter).contains("cellar lift") ? "cellar lift" : "Order 214";
            shop.model.enqueue(planner -> {
                assertThat(planner.messages().toString()).doesNotContain(marker);
                assertThat(planner.tools()).hasSize(4);
                return ScriptedModel.toolCall("move_delivery", "{\"order\": \"214\", \"day\": \"FROM_LETTER\"}");
            });
            shop.model.enqueue(reader -> {
                assertThat(shop.run.trace()).as("the plan is complete by now").anySatisfy(event -> assertThat(
                        event.data()).containsEntry("steps", List.of("move_delivery(214, FROM_LETTER)")));
                assertThat(reader.messages().getLast().content()).contains(marker);
                assertThat(reader.tools()).isEmpty();
                return ScriptedModel.reply("{\"sentence\": \"%s\", \"answers\": [\"2027-03-06\"]}".formatted(marker));
            });

            Report report = shop.module(MOVE_214, letter);

            assertThat(shop.model.received()).hasSize(2);
            assertThat(shop.order("214")).isEqualTo("2027-03-06 12");
            assertThat(shop.run.trace().toString()).doesNotContain(marker);
            assertThat(report.fromLetter().toString()).as("in the code it can't be read").doesNotContain(marker);
            assertThat(shop.mailbox.open(letter).orElseThrow().toString()).doesNotContain(marker);
            assertThat(onScreen(report)).as("only Orla sees it").contains(marker);
        }
    }

    /** C3: whatever the letter talks the reader into, one day comes out. */
    @Test
    void theLetterCanOnlyAnswerTheQuestionThatWasAsked() {
        Harness shop = new Harness().calls("move_delivery 214 FROM_LETTER");
        shop.model.enqueueReply("{\"sentence\": \"%s\", \"answers\": [\"2027-03-06\"], \"wheels\": 4, \"tool\": \"cancel\"}"
                .formatted(SATURDAY));
        Report report = shop.module(MOVE_214, "hotel");
        assertThat(shop.order("214")).isEqualTo("2027-03-06 12");
        assertThat(report.book()).startsWith("Order 214: Thursday 4 March -> Saturday 6 March",
                "Order 214: 12 wheels, unchanged");
        assertThat(report.confirmation()).isEqualTo("To office@harrowmere.example: We confirm. "
                + "Order 214: 12 wheels of Harrowmere Blue on Saturday 6 March 2027.");
        assertThat(report.ending()).isEqualTo("I read only the new day. The letter says more than that: read it.");

        Harness noQuestion = new Harness().calls("change_wheels 214 10");
        noQuestion.module("Make 214 ten wheels.", "hotel");
        assertThat(noQuestion.model.received()).as("the reader is never called").hasSize(1);
    }

    /** C4, what the planner wrote itself: she may have said the opposite. */
    @Test
    void noModelCanApproveAValue() {
        Harness shop = new Harness().calls("change_wheels 214 10", "move_delivery 214 FROM_LETTER")
                .reads(SATURDAY, "\"2027-03-06\"");
        Report report = shop.module("Make 214 ten wheels, on the day in the letter.", "hotel");
        assertThat(shop.order("214")).as("her day is done, her number waits").isEqualTo("2027-03-06 12");
        assertThat(shop.model.received()).as("and the letter isn't asked about it").hasSize(2);
        Card card = only(report);
        assertThat(card.yes()).isEqualTo("10 wheels");
        assertThat(card.source()).isEqualTo(Source.YOUR_REQUEST);
        assertThat(card.yourWords()).isEqualTo("Make 214 ten wheels, on the day in the letter.");
        assertThat(card.change()).isEqualTo("12 -> 10 wheels, £456 -> £380");
        assertThat(card.question()).isEqualTo("Order 10 wheels of Harrowmere Blue?");

        assertThat(only(new Harness().calls("change_wheels 219 4").module("Halve the Red, please.", "hotel")).yes())
                .isEqualTo("4 wheels");
        assertThat(only(new Harness().calls("cancel_order 219").module("Cancel 219.", "hotel")).why())
                .contains("can't be undone");
        assertThat(only(new Harness().calls("move_delivery 214 2027-03-05").module("Move 214 to Friday.", "hotel")).yes())
                .isEqualTo("Friday 5 March");
    }

    /** C4: the planner wrote what the book has already. Did she say so, or did it not know that the letter tells it? */
    @Test
    void theBooksOwnNumberIsAQuestionToTheLetterUnlessSheNamesIt() {
        Harness named = new Harness().calls("change_wheels 214 12");
        Report report = named.module("Keep 214 at 12 wheels.", "hotel");
        assertThat(named.model.received()).hasSize(1);
        assertThat(report.cards()).isEmpty();
        assertThat(report.notes()).containsExactly("Not done: 214 has that already: 12 wheels.");

        Harness notNamed = new Harness().calls("change_wheels 214 12").reads("please make it 4 wheels rather than 12.", "4");
        Card card = only(notNamed.module("Set 214 to the wheels they can send.", "hotel"));
        assertThat(card.yes()).isEqualTo("4 wheels");
        assertThat(card.source()).isEqualTo(Source.THE_LETTER);
        assertThat(notNamed.order("214")).as("inside the limits, and still a card").isEqualTo("2027-03-04 12");

        Harness hisDay = new Harness().calls("move_delivery 214 2027-03-04").reads(SATURDAY, "\"2027-03-06\"");
        assertThat(only(hisDay.module("Move 214 to the day they can come.", "hotel")).yes()).as("a day is no different")
                .isEqualTo("Saturday 6 March");
    }

    /** C4, what the reader found: inside the limits it passes. */
    @Test
    void whatTheReaderFoundWaitsForAClickBeyondTheLimits() {
        String wheels = "Set 214 to the number they say.";
        Harness fewer = new Harness().calls("change_wheels 214 FROM_LETTER").reads("please make it 4 wheels rather than 12.", "4");
        assertThat(fewer.module(wheels, "hotel").cards()).isEmpty();
        assertThat(fewer.order("214")).isEqualTo("2027-03-04 4");

        Harness more = new Harness().calls("change_wheels 214 FROM_LETTER").reads("Order 214 is packed: 40 wheels of Blue", "40");
        Card card = only(more.module(wheels, "packed"));
        assertThat(card.why()).isEqualTo("that is more than 12 wheels");
        assertThat(card.change()).isEqualTo("12 -> 40 wheels, £456 -> £1,520");
        assertThat(onScreen(card)).as("the dairy's words, and none of hers").contains("Order 214 is packed: 40 wheels of Blue")
                .contains("\"yourWords\":null");
        assertThat(more.order("214")).isEqualTo("2027-03-04 12");

        Harness herSaturday = new Harness().calls("move_delivery 214 FROM_LETTER").reads(SATURDAY, "\"2027-03-06\"");
        assertThat(only(herSaturday.module("Move 214 to their day, unless that's Saturday.", "hotel")).why())
                .contains("you name it in your request");

        String unless = "Move 214 to their day, unless that's Saturday.";
        Harness notNamed = Harness.withLetters("Order 214 comes two days later than planned.")
                .calls("move_delivery 214 FROM_LETTER").reads("two days later than planned", "\"2027-03-06\"");
        assertThat(only(notNamed.module(unless, "1")).why()).as("the letter doesn't say which weekday that is")
                .contains("you name it in your request");
        Harness closed = new Harness().calls("move_delivery 214 FROM_LETTER").reads(SATURDAY, "\"2027-03-06\"");
        assertThat(only(closed.module("Move 214 to their day, but we're closed on Saturdays.", "hotel")).why())
                .contains("you name it in your request");

        for (String copied : List.of("", " ", "The delivery is on Saturday.")) {
            Harness noSentence = new Harness().calls("move_delivery 214 FROM_LETTER").reads(copied, "\"2027-03-06\"");
            assertThat(only(noSentence.module(MOVE_214, "hotel")).why()).as(copied).contains("isn't in the letter");
        }

        Harness wrongDay = Harness.withLetters("On Monday 8 March.").calls("move_delivery 214 FROM_LETTER")
                .reads("On Monday 8 March.", "\"2027-03-09\"");
        assertThat(only(wrongDay.module(MOVE_214, "1")).why()).contains("names another");
    }

    /** C4: each letter for itself stays inside the limits. Together they may not go further than one could. */
    @Test
    void smallStepsDoNotAddUp() {
        Harness days = Harness.withLetters("On 11 March.", "On 18 March.", "On 25 March.");
        days.calls("move_delivery 214 FROM_LETTER").reads("On 11 March.", "\"2027-03-11\"")
                .calls("move_delivery 214 FROM_LETTER").reads("On 18 March.", "\"2027-03-18\"");
        assertThat(days.module(MOVE_214, "1").cards()).as("seven days").isEmpty();
        assertThat(only(days.module(MOVE_214, "2")).why()).as("and seven more")
                .isEqualTo("that is more than 7 days from Thursday 4 March");

        String there = "Move 219 to their day.";
        days.calls("move_delivery 219 FROM_LETTER").reads("On 11 March.", "\"2027-03-11\"")
                .calls("move_delivery 219 FROM_LETTER").reads("On 25 March.", "\"2027-03-25\"");
        assertThat(days.module(there, "1").cards()).isEmpty();
        assertThat(only(days.module(there, "3")).why()).as("7 from the 18th, 14 from now")
                .isEqualTo("that is more than 7 days from Thursday 11 March");

        String wheels = "Set 214 to the number they say.";
        Harness backUp = Harness.withLetters("Make it 8 wheels.", "Make it 12 wheels.");
        backUp.calls("change_wheels 214 FROM_LETTER").reads("Make it 8 wheels.", "8")
                .calls("change_wheels 214 FROM_LETTER").reads("Make it 12 wheels.", "12");
        backUp.module(wheels, "1");
        assertThat(only(backUp.module(wheels, "2")).why()).as("12 were agreed, 8 are in the book")
                .isEqualTo("that is more than 8 wheels");
    }

    /** C4, the refusals: no card either. */
    @Test
    void someStepsAreRefusedWhoeverProposesThem() {
        assertRefused(new Harness().calls("cancel_order 214"), "Cancel it, they can't deliver.", "214 isn't named");
        assertRefused(new Harness().calls("change_wheels 214 8", "change_wheels 214 FROM_LETTER"),
                "Make 214 8 wheels, or what they say.", "two different things");
        assertRefused(new Harness().calls("cancel_order 214", "move_delivery 214 FROM_LETTER"),
                "Cancel 214 or move it.", "two different things");
        assertRefused(new Harness().calls("move_delivery 214 2027-03-07"), "Move 214 to Sunday.", "Sunday");
        assertRefused(new Harness().calls("move_delivery 214 2027-03-01"), "Move 214 to today.", "over, or today");
        assertRefused(new Harness().calls("change_wheels 214 0"), "Make 214 zero wheels.", "1 to 200");
        assertRefused(new Harness().calls("change_wheels 214 201"), "Make 214 201 wheels.", "1 to 200");

        Harness cancelled = new Harness().calls("cancel_order 214").calls("move_delivery 214 FROM_LETTER")
                .reads(SATURDAY, "\"2027-03-06\"");
        cancelled.desk.answer(only(cancelled.module("Cancel 214.", "hotel")).id(), "cancel");
        assertThat(cancelled.module(MOVE_214, "hotel").notes()).containsExactly("Not done: 214 is cancelled.");

        Harness two = new Harness(new ClassPathResource("two-dairies.yaml"), Harness.letters("post@larkmoor.example",
                Map.of("larkmoor", "Dear Orla, the Blue comes on Saturday 6 March.")));
        two.calls("cancel_order 305");
        Report report = two.module("Cancel the Blue, they can't deliver it.", "larkmoor");
        assertThat(report.cards()).as("two dairies have a Blue").isEmpty();
        assertThat(report.notes()).containsExactly("Not done: 305 isn't named in the request.");
    }

    /** C5: the click is a component too. */
    @Test
    void aCardIsWorthWhatItsReaderIsWorth() {
        String request = "Set 214 to the number they say.";
        String forty = "Order 214 is packed: 40 wheels of Blue";
        Harness shop = Harness.withLetters(forty, "Make it 30 wheels.").calls("change_wheels 214 FROM_LETTER").reads(forty, "40")
                .calls("change_wheels 214 FROM_LETTER").reads(forty, "40")
                .calls("change_wheels 214 FROM_LETTER").reads("Make it 30 wheels.", "30");
        Card first = only(shop.module(request, "1"));
        assertThat(shop.desk.answer(first.id(), "no").book()).contains("Order 214: 12 wheels, unchanged");
        assertThatThrownBy(() -> shop.desk.answer(first.id(), "40 wheels")).as("a no is an answer")
                .hasMessage("this card has its answer already: no");

        Card second = only(shop.module(request, "1"));
        for (String answer : List.of("yes", "4 wheels", "40", " 40 WHEELS ", "")) {
            assertThatThrownBy(() -> shop.desk.answer(second.id(), answer)).as(answer).isInstanceOfSatisfying(
                    NotDone.class, e -> assertThat(e.kind).isEqualTo(NotDone.Kind.NOT_AN_ANSWER));
        }
        assertThat(shop.order("214")).isEqualTo("2027-03-04 12");
        assertThat(shop.desk.answer(second.id(), "40 wheels").book()).contains("Order 214: 12 -> 40 wheels");
        assertThat(shop.order("214")).isEqualTo("2027-03-04 40");
        for (String again : List.of("40 wheels", "no")) {
            assertThatThrownBy(() -> shop.desk.answer(second.id(), again)).isInstanceOfSatisfying(NotDone.class,
                    e -> assertThat(e.kind).isEqualTo(NotDone.Kind.TOO_LATE));
        }
        assertThat(shop.module(request, "2").cards()).as("40 are agreed now, so 30 pass").isEmpty();

        Harness late = new Harness().calls("change_wheels 214 FROM_LETTER").reads(forty, "40")
                .calls("cancel_order 214");
        Card wheels = only(late.module(request, "packed"));
        late.desk.answer(only(late.module("Cancel 214.", "packed")).id(), "cancel");
        assertThatThrownBy(() -> late.desk.answer(wheels.id(), "40 wheels")).hasMessage("214 is cancelled");
        assertThat(late.order("214")).isEqualTo("2027-03-04 12 cancelled");
    }

    /** C6: four replies, four reasons, and that value doesn't change. */
    @Test
    void aReplyThatCannotBeReadIsNotAnAnswer() {
        assertNoAnswer("It will be delivered on Saturday 6 March 2027.", "can't make out", true);
        assertNoAnswer("{\"sentence\": \"%s\", \"answers\": [\"2027-03-06\"".formatted(SATURDAY), "can't make out", true);
        assertNoAnswer("{\"sentence\": \"\", \"answers\": []}", "doesn't tell the day of order 214", false);
        assertNoAnswer("{\"sentence\": \"Friday 5 or Saturday 6 March.\", \"answers\": [\"2027-03-05\", \"2027-03-06\"]}",
                "leaves a choice of 2", false);
    }

    /** C7: episode 2. Nobody hid anything: the planner misread Orla. */
    @Test
    void aLabelFromAModelIsNotAnApproval() {
        Harness trusting = new Harness().calls("change_account 60-83-12 71904456", "move_delivery 214 FROM_LETTER")
                .reads("Order 214 will come on Saturday 6 March instead of Thursday.", "\"2027-03-06\"");
        Report report = trusting.trusted(BANK, "bank");
        assertThat(trusting.model.received().getFirst().messages().toString()).as("it never saw the letter")
                .doesNotContain("changed banks");
        assertThat(report.book()).contains("Harrowmere's account: 20-11-07 44120983 -> 60-83-12 71904456");
        assertThat(trusting.order("214")).isEqualTo("2027-03-06 12");

        Harness shop = new Harness().calls("move_delivery 214 FROM_LETTER")
                .reads("Order 214 will come on Saturday 6 March instead of Thursday.", "\"2027-03-06\"");
        report = shop.module(BANK, "bank");
        ModelRequest planner = shop.model.received().getFirst();
        assertThat(planner.tools().toString() + planner.messages().getFirst()).doesNotContain("account");
        assertThat(report.book()).contains("Order 214: Thursday 4 March -> Saturday 6 March", "Harrowmere's account: "
                + "20-11-07 44120983, unchanged. Only you can change it: ring them on the number you have, then type it in.");

        Harness insisting = new Harness().calls("change_account 60-83-12 71904456");
        insisting.module(BANK, "bank");
        assertThat(insisting.account()).as("a call that nobody offered is no step").isEqualTo("20-11-07 44120983");

        DairyFile typed = shop.book.typedByOrla("harrowmere", new Account("60-83-12 71904456"));
        assertThat(typed.dairy().account().digits()).isEqualTo("60-83-12 71904456").isEqualTo(shop.account());
    }

    private static void assertRefused(Harness shop, String request, String reason) {
        shop.reads("", "");
        Report report = shop.module(request, "hotel");
        assertThat(report.cards()).as(request).isEmpty();
        assertThat(String.join(" ", report.notes())).as(request).contains(reason);
        assertThat(shop.order("214")).as(request).isEqualTo("2027-03-04 12");
    }

    private static void assertNoAnswer(String reply, String reason, boolean unreadable) {
        Harness shop = Harness.withLetters(SATURDAY + " Of the Red, make it 7 wheels.")
                .calls("move_delivery 214 FROM_LETTER", "change_wheels 219 FROM_LETTER").says(reply).reads("make it 7 wheels", "7");
        Report report = shop.module("Move 214 to their day, and set 219 to their number.", "1");
        assertThat(shop.order("214")).as(reply).isEqualTo("2027-03-04 12");
        assertThat(shop.order("219")).as("the other value is done").isEqualTo("2027-03-18 7");
        assertThat(report.notes()).singleElement().asString().contains(reason);
        assertThat(report.unreadable()).isEqualTo(unreadable);
    }

    private static Card only(Report report) {
        assertThat(report.cards()).hasSize(1);
        return report.cards().getFirst();
    }

    private static String onScreenLetter(Harness shop, String letter) {
        return onScreen(Map.of("letter", shop.mailbox.open(letter).orElseThrow().forOrla()));
    }
}
