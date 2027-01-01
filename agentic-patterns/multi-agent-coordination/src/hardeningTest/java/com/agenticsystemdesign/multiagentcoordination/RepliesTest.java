package com.agenticsystemdesign.multiagentcoordination;

import static com.agenticsystemdesign.multiagentcoordination.Evening.booked;
import static com.agenticsystemdesign.multiagentcoordination.Evening.games;
import static com.agenticsystemdesign.multiagentcoordination.Evening.music;
import static com.agenticsystemdesign.multiagentcoordination.Evening.needs;
import static com.agenticsystemdesign.multiagentcoordination.Evening.notWanted;
import static com.agenticsystemdesign.multiagentcoordination.Evening.supper;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.GAMES;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.MUSIC;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.SUPPER;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.MILL_FLOOR;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.mill.Room;
import com.agenticsystemdesign.multiagentcoordination.plan.Missing;
import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import com.agenticsystemdesign.multiagentcoordination.run.Run;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What a model may answer. Only what was offered counts, letter for letter; everything else is an outcome of its own. */
class RepliesTest {

    private static final String UNREADABLE = "no answer that can be read";

    @Test
    void whatWasNotOfferedIsNoAnswer() {
        for (String reply : List.of(
                "I'd book The Tin Larks at five.", "", "null", "[]", "42", "{\"wanted\": \"YES\"}",
                music("M1", "MILL_FLOOR 17:00").substring(0, 120),
                music("M1", "MILL_FLOOR 17:30"), music("M1", "MILL_FLOOR 17"),
                music("M1", "LOFT 17:00"), music("M1", "MILL_FLOOR 22:00"), music("M1", " MILL_FLOOR 17:00"),
                music("M99", "MILL_FLOOR 17:00"), music("S1", "MILL_FLOOR 17:00"),
                music("The Tin Larks", "MILL_FLOOR 17:00"),
                music("M1", "MILL_FLOOR 17:00", "wanted", "MAYBE"), music("M1", "MILL_FLOOR 17:00", "loudness", "EAR-SPLITTING"),
                music("M1", "MILL_FLOOR 17:00").replace("\"M1\"", "1"))) {
            Evening evening = new Evening().says(SUPPER, notWanted(SUPPER)).says(GAMES, notWanted(GAMES)).says(MUSIC, reply);
            Plan plan = evening.plan(Version.TEAM);
            assertThat(plan.bookings()).as(reply).isEmpty();
            assertThat(plan.missing().get(MUSIC).wanted()).as(reply).isTrue();
            assertThat(plan.missing().get(MUSIC).reason()).as(reply).isEqualTo(UNREADABLE);
            assertThat(evening.asked(MUSIC)).as("it isn't asked again").hasSize(1);
        }
    }

    @Test
    void agesTheWrongWayRoundAreNoAnswer() {
        for (String[] ages : new String[][] {{"11", "6"}, {"6", "6"}}) {
            Plan plan = new Evening().says(SUPPER, notWanted(SUPPER)).says(MUSIC, notWanted(MUSIC))
                    .says(GAMES, games("G2", "YARD 17:00", "youngest", ages[0], "oldest", ages[1])).plan(Version.TEAM);
            assertThat(booked(plan)).hasSize(ages[0].equals("6") ? 1 : 0);
        }
        String unwanted = games("G2", "YARD 17:00", "youngest", "11", "oldest", "6", "wanted", "NO");
        assertThat(new Evening().says(SUPPER, notWanted(SUPPER)).says(MUSIC, notWanted(MUSIC)).says(GAMES, unwanted)
                .plan(Version.TEAM).missing().get(GAMES).wanted()).as("no children, no ages").isFalse();
    }

    /** Claude's docs: "compare enum values case-insensitively". A reply in other capitals means the same. */
    @Test
    void capitalsMakeNoDifference() {
        for (String reply : List.of(music("m1", "Mill_Floor 17:00"), music("M1", "mill_floor 17:00", "wanted", "Yes", "loudness",
                "loud", "style", "Folk", "place", "indoors"))) {
            Evening evening = new Evening().says(SUPPER, notWanted(SUPPER)).says(GAMES, notWanted(GAMES)).says(MUSIC, reply);
            Plan plan = evening.plan(Version.TEAM);
            assertThat(booked(plan)).as(reply).containsExactly("The Tin Larks MILL_FLOOR 17");
            assertThat(plan.bookings().getFirst().understood().fields())
                    .startsWith(reply.contains("Folk") ? "loud, for dancing, folk" : "for dancing");
        }
        Plan read = new Evening().readerSays(needs("order", "Supper before Games", "supper.hot", "yes")).plan(Version.ONE_READER);
        assertThat(read.order().parts()).containsExactly(SUPPER, GAMES);
        assertThat(read.bookings()).filteredOn(booking -> booking.part() == SUPPER)
                .allMatch(booking -> booking.understood().fields().startsWith("hot"));
    }

    /** An order that we don't know, or none at all where the form asks for one, would vanish without a word. */
    @Test
    void theReadersReplyIsReadWholeOrNotAtAll() {
        for (String reply : List.of("", "{}", needs("supper.hot", "VERY"), needs("games.youngest", "12"),
                needs().replace("\"games\"", "\"toys\""), needs("order", "supper before tea"),
                needs("order", "supper before supper"), needs().replace("\"order\": []", "\"order\": \"nothing\""),
                needs().replace("\"order\": []", "\"order\": [7]"))) {
            Plan plan = new Evening().readerSays(reply).plan(Version.ONE_READER);
            assertThat(plan.missing().values()).as(reply).hasSize(3)
                    .allMatch(missing -> missing.wanted() && missing.reason().equals(UNREADABLE));
            assertThat(plan.order()).as(reply).isNull();
        }
    }

    /** Two orders that contradict each other, or one with a part that nobody wants. */
    @Test
    void ofSeveralOrdersTheFirstBetweenTwoWantedPartsCounts() {
        String two = needs().replace("\"order\": []", "\"order\": [\"music before supper\", \"supper before music\"]");
        Plan plan = new Evening().readerSays(two).plan(Version.ONE_READER);
        assertThat(plan.order().parts()).containsExactly(MUSIC, SUPPER);
        assertThat(booked(plan)).contains("Brass Tacks MILL_FLOOR 17", "Hob and Ladle MILL_FLOOR 18");

        Plan free = new Evening().readerSays(needs("order", "music before games", "games.wanted", "NO"))
                .plan(Version.ONE_READER);
        assertThat(free.order().parts()).isEmpty();
        assertThat(free.bookings()).hasSize(2);
    }

    /** Two hundred guests, and £9,000: money isn't what is missing. */
    @ParameterizedTest
    @EnumSource(Version.class)
    void whereNoRoomIsBigEnoughThatIsTheReason(Version version) {
        Evening evening = new Evening("200 of us!", new Party(200, 17, 22, 9000)).readerSays(needs());
        Plan plan = evening.plan(version);
        assertThat(evening.asked("reader")).as("nobody offers anything, and only the reader is asked")
                .hasSameSizeAs(evening.model.received());
        assertThat(plan.missing().values()).hasSize(3).allMatch(missing -> missing.wanted()
                && missing.reason().equals("no room holds 200 guests"));
    }

    /** Five letters of 1,500 letters each, in Chinese: nothing was sent, and it isn't the steps or the money. */
    @ParameterizedTest
    @EnumSource(value = Version.class, names = {"TEAM", "ONE_READER"})
    void aLetterThatIsTooLongForTheModelIsCalledThat(Version version) {
        Evening evening = new Evening("婚".repeat(1_500), Evening.SIXTY);
        for (int i = 0; i < 4; i++) {
            evening.sheet.customerWrites("婚".repeat(1_500), form -> form);
        }
        Plan plan = evening.plan(version);
        assertThat(evening.model.received()).isEmpty();
        assertThat(plan.missing().values()).hasSize(3).allMatch(missing ->
                missing.reason().equals("what it would have to read is too long for the model"));
    }

    /** A used-up budget isn't a long letter, and the yard holds 150. */
    @Test
    void aReasonDoesNotStandForItsNeighbour() {
        Evening poor = new Evening();
        poor.run = new Run("poor", 0.000001, 30);
        assertThat(poor.plan(Version.TEAM).missing().values()).hasSize(3).allMatch(missing ->
                missing.reason().equals("the run's steps or its budget are used up"));
        assertThat(Room.canHold(150)).isTrue();
        assertThat(Room.canHold(151)).isFalse();
    }

    /** Refused, it reads her letter again and understands something else: that is what its reason is about. */
    @Test
    void whatTheLastLookUnderstoodCounts() {
        Evening evening = new Evening().comeBack(SUPPER, MUSIC, GAMES).says(SUPPER, supper("S10", "MILL_FLOOR 17:00"))
                .says(MUSIC, music("M1", "MILL_FLOOR 17:00"),
                        music("M1", "MILL_FLOOR 19:00", "loudness", "NOT_LOUD", "style", "pop"))
                .says(GAMES, notWanted(GAMES));
        Missing music = evening.plan(Version.TEAM).missing().get(MUSIC);
        assertThat(music.reason()).isEqualTo("nothing that can still be booked has all of this");
        assertThat(music.understood().fields()).isEqualTo("not loud, for dancing, pop, indoors");
    }

    /** What an agent wrote down isn't lost when its part ends open. */
    @Test
    void anOpenPartStillSaysWhatWasUnderstood() {
        Evening evening = new Evening().comeBack(SUPPER, GAMES, MUSIC)
                .says(SUPPER, supper("S10", "MILL_FLOOR 17:00", "vegan_dishes", "YES", "no_nuts", "YES"),
                        supper("S1", "MILL_FLOOR 17:00", "at_tables", "ANY"))
                .says(GAMES, games("G7", "MILL_FLOOR 17:00", "youngest", "2", "oldest", "15", "quiet", "YES", "no_steps", "YES"))
                .says(MUSIC, notWanted(MUSIC));
        Plan plan = evening.plan(Version.TEAM);
        assertThat(plan.missing().get(GAMES).reason()).isEqualTo("nothing that can still be booked has all of this");
        assertThat(plan.missing().get(GAMES).understood().fields()).isEqualTo("ages 2 to 15, quiet, no steps");
        assertThat(plan.missing().get(MUSIC).understood().words()).startsWith("Music for dancing");
        assertThat(plan.bookings()).singleElement().satisfies(booking ->
                assertThat(booking.understood().fields()).isEqualTo("hot"));
    }

    /** Refused by the sheet, and then it says that she doesn't want it: what it had understood at first is still there. */
    @Test
    void whatWasUnderstoodStaysWhenAChoiceIsOff() {
        Evening evening = new Evening().comeBack(SUPPER, MUSIC, GAMES).says(SUPPER, supper("S10", "MILL_FLOOR 17:00"))
                .says(MUSIC, music("M1", "MILL_FLOOR 17:00"), notWanted(MUSIC)).says(GAMES, notWanted(GAMES));
        Missing music = evening.plan(Version.TEAM).missing().get(MUSIC);
        assertThat(music.wanted()).isTrue();
        assertThat(music.understood().fields()).isEqualTo("for dancing, indoors");
    }

    /** Its own check looks at the room as well: how long it is free, and whether there are steps. */
    @Test
    void aRoomThatDoesNotSuitIsNamedBeforeAnythingIsHandedIn() {
        Evening later = new Evening().says(SUPPER, notWanted(SUPPER)).says(GAMES, notWanted(GAMES));
        later.byHand("G9", MILL_FLOOR, 19);
        later.says(MUSIC, music("M1", "MILL_FLOOR 18:00"), music("M1", "MILL_FLOOR 20:00"));
        assertThat(booked(later.plan(Version.TEAM))).contains("The Tin Larks MILL_FLOOR 20");
        assertThat(later.onTheWay).as("the sheet had nothing to refuse").isEmpty();
        assertThat(later.asked(MUSIC).getLast().messages().getLast().content())
                .startsWith("That can't be booked:\n- MILL_FLOOR isn't free for 2 hours from 18:00\n");

        Evening stairs = new Evening("40 of us, and Gran can't climb stairs", new Party(40, 17, 22, 2500))
                .says(SUPPER, notWanted(SUPPER)).says(GAMES, notWanted(GAMES))
                .says(MUSIC, music("M1", "LOFT 17:00", "no_steps", "YES"), music("M1", "MILL_FLOOR 17:00", "no_steps", "YES"));
        assertThat(booked(stairs.plan(Version.TEAM))).containsExactly("The Tin Larks MILL_FLOOR 17");
        assertThat(stairs.asked(MUSIC).getLast().messages().getLast().content()).contains("\n- LOFT has steps\n");
    }

    /** Somebody books between the last look at the sheet and its end: the report is made from what stands there then. */
    @ParameterizedTest
    @EnumSource(value = Version.class, names = {"TEAM", "IN_TURN", "ONE_READER"})
    void theReportShowsTheSheetAsItWasClosed(Version version) {
        Evening evening = new Evening().says(SUPPER, notWanted(SUPPER)).says(GAMES, notWanted(GAMES))
                .says(MUSIC, notWanted(MUSIC)).readerSays(needs("supper.wanted", "NO", "games.wanted", "NO", "music.wanted", "NO"));
        evening.justBeforeTheEnd(() -> evening.byHand("M4", MILL_FLOOR, 17));
        Plan plan = evening.plan(version);
        assertThat(booked(plan)).containsExactly("Night Bus MILL_FLOOR 17");
        assertThat(plan.missing()).containsOnlyKeys(SUPPER, GAMES);
    }

    /** Three tries of its own, and what it reads each time. */
    @Test
    void aChoiceThatBreaksItsOwnNeedsGoesBackTwiceInTheSameConversation() {
        Evening evening = new Evening().says(SUPPER, notWanted(SUPPER)).says(GAMES, notWanted(GAMES))
                .says(MUSIC, music("M9", "MILL_FLOOR 17:00", "loudness", "LOUD", "style", "pop"),
                        music("M8", "MILL_FLOOR 17:00", "loudness", "NOT_LOUD"), music("M5", "MILL_FLOOR 21:00"));
        Plan plan = evening.plan(Version.TEAM);
        assertThat(evening.asked(MUSIC)).hasSize(3);
        assertThat(evening.asked(MUSIC).getLast().messages()).hasSize(6);
        assertThat(evening.asked(MUSIC).get(1).messages().getLast().content()).startsWith("""
                That can't be booked:
                - Ivo and Pearl isn't loud
                - Ivo and Pearl isn't for dancing
                - Ivo and Pearl isn't pop
                These have everything: M4 (MILL_FLOOR at 17:00 or 18:00 or 19:00 or 20:00); M6 (""");
        assertThat(plan.missing().get(MUSIC).reason()).isEqualTo("no choice that fits its own needs: Two Left Boots would run "
                + "from 21:00 to 23:00, and the party is from 17:00 to 22:00");
    }
}
