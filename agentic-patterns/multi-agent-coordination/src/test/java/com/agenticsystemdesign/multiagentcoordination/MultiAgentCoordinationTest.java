package com.agenticsystemdesign.multiagentcoordination;

import static com.agenticsystemdesign.multiagentcoordination.Evening.LETTER;
import static com.agenticsystemdesign.multiagentcoordination.Evening.assertClosed;
import static com.agenticsystemdesign.multiagentcoordination.Evening.booked;
import static com.agenticsystemdesign.multiagentcoordination.Evening.games;
import static com.agenticsystemdesign.multiagentcoordination.Evening.music;
import static com.agenticsystemdesign.multiagentcoordination.Evening.needs;
import static com.agenticsystemdesign.multiagentcoordination.Evening.notWanted;
import static com.agenticsystemdesign.multiagentcoordination.Evening.supper;
import static com.agenticsystemdesign.multiagentcoordination.Evening.text;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.GAMES;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.MUSIC;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.SUPPER;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.MILL_FLOOR;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.multiagentcoordination.gateway.ModelException;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelRequest;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import com.agenticsystemdesign.multiagentcoordination.run.Run;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/**
 * Several agents work on one result. First without a check, then with one; then what the check is worth when she writes
 * again, when a call fails, and when one agent is enough. The replies are the local model's own.
 */
class MultiAgentCoordinationTest {

    private static final List<List<Part>> ORDERS = List.of(List.of(MUSIC, SUPPER, GAMES), List.of(SUPPER, MUSIC, GAMES));

    /** Without the fix: a thread-safe map. */
    @Test
    void threeAgentsBookOneRoomAndEverybodySaysBooked() {
        for (List<Part> order : ORDERS) {
            Evening evening = filmed(order);

            Plan plan = evening.plan(Version.SHARED_MAP);

            assertThat(evening.onTheWay).as("everybody is told the same").containsExactlyInAnyOrder(
                    "music: The Tin Larks, MILL_FLOOR from 17:00. Booked.",
                    "supper: Roast and Co, MILL_FLOOR from 17:00. Booked.",
                    "games: Lantern Workshop, YARD from 17:00. Booked.");
            assertThat(plan.bookings()).as("and three think that they stand").hasSize(3);
            assertThat(plan.diary()).containsOnlyKeys("MILL_FLOOR 17:00", "MILL_FLOOR 18:00", "YARD 17:00", "YARD 18:00");
            assertThat(plan.diary().get("MILL_FLOOR 17:00").part()).as("whoever came back last").isEqualTo(order.get(1));
            assertClosed(evening.sheet);
        }
    }

    /** With it: the same replies, and the sheet looks at each write. */
    @Test
    void aRefusedAgentLooksAtTheSheetAgain() {
        for (List<Part> order : ORDERS) {
            Evening evening = filmed(order)
                    .says(MUSIC, music("M1", "MILL_FLOOR 19:00"))
                    .says(SUPPER, supper("S10", "MILL_FLOOR 19:00"));
            boolean musicFirst = order.getFirst() == MUSIC;

            Plan plan = evening.plan(Version.TEAM);

            assertThat(evening.onTheWay).containsExactly(musicFirst
                    ? "supper refused: MILL_FLOOR is taken: The Tin Larks (music), 17:00 to 19:00"
                    : "music refused: MILL_FLOOR is taken: Roast and Co (supper), 17:00 to 19:00");
            assertThat(booked(plan)).containsExactlyInAnyOrder("Lantern Workshop YARD 17",
                    "The Tin Larks MILL_FLOOR " + (musicFirst ? 17 : 19), "Roast and Co MILL_FLOOR " + (musicFirst ? 19 : 17));
            assertThat(evening.model.received()).as("one more question, and only to the one refused").hasSize(4);

            String again = text(evening.asked(musicFirst ? SUPPER : MUSIC).getLast());
            assertThat(again).as("it sees what stands there").contains("The plan so far:\n- " + (musicFirst
                    ? "music: The Tin Larks, MILL_FLOOR, 17:00 to 19:00, £480"
                    : "supper: Roast and Co, MILL_FLOOR, 17:00 to 19:00, £1320"));
            assertThat(again).as("and none of those hours is on offer").contains("MILL_FLOOR at 19:00 or 20:00")
                    .doesNotContain("MILL_FLOOR at 17:00", "MILL_FLOOR at 18:00");
        }

        // Hours are ranges: from six to seven is inside from five to seven. From seven on the room is free.
        Evening evening = new Evening();
        assertThat(evening.byHand("M1", MILL_FLOOR, 17)).isEmpty();
        assertThat(evening.byHand("G9", MILL_FLOOR, 18))
                .containsExactly("MILL_FLOOR is taken: The Tin Larks (music), 17:00 to 19:00");
        assertThat(evening.byHand("G9", MILL_FLOOR, 19)).isEmpty();

        // Each has its own catalogue: a supper's number from the music agent is no answer.
        Plan odd = filmed(List.of(SUPPER, GAMES, MUSIC), music("S1", "MILL_FLOOR 19:00")).plan(Version.TEAM);
        assertThat(booked(odd)).containsExactly("Roast and Co MILL_FLOOR 17", "Lantern Workshop YARD 17");
        assertThat(odd.missing().get(MUSIC).reason()).isEqualTo("no answer that can be read");
    }

    /** Each choice is fine by itself. The bill is added up over everything that stands there. */
    @Test
    void twoGoodBookingsCanBeTooDearTogether() {
        for (String[] order : new String[][] {{"M1", "S10", "it costs £1320, and £1319 is left"},
                {"S10", "M1", "it costs £480, and £479 is left"}}) {
            Evening tight = new Evening(LETTER, new Party(60, 17, 22, 1799));
            assertThat(tight.byHand(order[0], MILL_FLOOR, 17)).isEmpty();
            assertThat(tight.byHand(order[1], MILL_FLOOR, 19)).containsExactly(order[2]);
        }

        // A dear band comes back first. What the other two need stays in the purse, so it has to look for a cheaper one.
        Evening dear = new Evening("A band, a hot supper without gluten, stories", new Party(60, 17, 22, 1500))
                .comeBack(MUSIC, SUPPER, GAMES)
                .says(MUSIC, music("M4", "MILL_FLOOR 19:00"), music("M5", "MILL_FLOOR 19:00"))
                .says(SUPPER, supper("S4", "MILL_FLOOR 17:00", "no_gluten", "YES"))
                .says(GAMES, games("G9", "YARD 17:00", "oldest", "9"));
        assertThat(booked(dear.plan(Version.TEAM)))
                .containsExactly("Two Left Boots MILL_FLOOR 19", "Saffron Lane MILL_FLOOR 17", "Story Corner YARD 17");
        assertThat(dear.onTheWay).containsExactly("music waits: Night Bus (music), 19:00 to 21:00 costs £650; £1500 is left, "
                + "and supper and games may need £1220");

        // Only a supper, for £1,200, and it costs £1,140. Money that is kept for others never says no for good.
        for (Version version : List.of(Version.TEAM, Version.IN_TURN)) {
            Evening alone = new Evening("Only a supper without gluten", new Party(60, 17, 22, 1200))
                    .says(SUPPER, supper("S4", "MILL_FLOOR 17:00", "no_gluten", "YES"))
                    .says(MUSIC, notWanted(MUSIC)).says(GAMES, notWanted(GAMES));
            Plan plan = alone.plan(version);
            assertThat(booked(plan)).as(version.name()).containsExactly("Saffron Lane MILL_FLOOR 17");
            assertThat(plan.missing().values()).hasSize(2).noneMatch(missing -> missing.wanted());
            assertThat(alone.model.received()).as("one question a part").hasSize(3);
        }
    }

    /** No number on the form changes. Code can't know that aunt Maud touches the supper and not the band. */
    @Test
    void sheWritesAgainWhileSomebodyThinks() {
        String aunt = "My aunt Maud is coeliac, so nothing with gluten, please.";

        // Without the fix: one reader, and she writes while it reads.
        Evening stale = new Evening();
        stale.does("reader", request -> {
            stale.sheet.customerWrites(aunt, form -> form);
            return needs();
        });
        Plan old = stale.plan(Version.STALE_READER);
        assertThat(booked(old)).as("its bread has gluten").contains("Hob and Ladle MILL_FLOOR 17");
        assertThat(old.letter().version()).as("nobody has read letter 2").isEqualTo(1);
        assertClosed(stale.sheet);

        // With it. The band stands, the supper was refused and looks again, and then she writes.
        Evening team = filmed(List.of(MUSIC, SUPPER, GAMES));
        team.does("supper", request -> {
            team.sheet.customerWrites(aunt, form -> form);
            return supper("S1", "YARD 19:00");
        });
        team.says(SUPPER, supper("S4", "MILL_FLOOR 17:00", "no_gluten", "YES"));
        team.says(MUSIC, music("M1", "MILL_FLOOR 19:00")).says(GAMES, games("G2", "YARD 17:00"));
        Plan plan = team.plan(Version.TEAM);
        assertThat(team.onTheWay).contains("supper refused: Hob and Ladle (supper), 19:00 to 21:00: she has written again "
                + "since her letter was read", "she has written again: everything is planned anew");
        assertThat(booked(plan)).containsExactlyInAnyOrder("Saffron Lane MILL_FLOOR 17", "The Tin Larks MILL_FLOOR 19",
                "Lantern Workshop YARD 17");
        assertThat(plan.letter().version()).isEqualTo(2);
        for (Part part : Part.values()) {
            assertThat(text(team.asked(part).getLast())).as("all three are asked again, about both letters")
                    .contains(LETTER, "The customer writes again, later: " + aunt, "- nothing yet");
        }

        // "No games", and when everything is settled: "they are coming after all". What was said of the games is gone.
        Evening late = new Evening().says(GAMES, notWanted(GAMES), games("G2", "YARD 17:00"))
                .says(SUPPER, supper("S1", "MILL_FLOOR 17:00"), supper("S1", "MILL_FLOOR 17:00"))
                .says(MUSIC, music("M1", "MILL_FLOOR 19:00"), music("M1", "MILL_FLOOR 19:00"));
        late.justBeforeTheEnd(() -> late.sheet.customerWrites("The children are coming after all!", form -> form));
        Plan complete = late.plan(Version.IN_TURN);
        assertThat(booked(complete)).contains("Lantern Workshop YARD 17").hasSize(3);
        assertThat(complete.letter().version()).isEqualTo(2);
    }

    /** Whatever goes wrong: the plan is closed, the others' bookings stand, and each open part says why. */
    @Test
    void everyPlanEndsAndSaysWhatIsOpen() {
        Evening away = filmed(List.of(SUPPER, GAMES, MUSIC), request -> {
            throw new ModelException(ModelException.Kind.RETRYABLE, "no answer from Ollama (is it running?): timeout", null);
        });
        assertOpen(away, away.plan(Version.TEAM), MUSIC, "no answer from the model");

        Evening broken = filmed(List.of(SUPPER, GAMES, MUSIC), request -> {
            throw new StackOverflowError();
        });
        assertOpen(broken, broken.plan(Version.TEAM), MUSIC, "a mistake in the program");

        // It writes down "in the open air" and chooses a room indoors, again and again.
        Evening stubborn = filmed(List.of(SUPPER, GAMES, MUSIC), music("M1", "MILL_FLOOR 17:00", "place", "OPEN_AIR"))
                .says(MUSIC, music("M5", "MILL_FLOOR 17:00", "place", "OPEN_AIR"),
                        music("M6", "MILL_FLOOR 17:00", "place", "OPEN_AIR"));
        Plan plan = stubborn.plan(Version.TEAM);
        assertThat(stubborn.asked(MUSIC)).as("its own check sends it back twice").hasSize(3);
        assertThat(text(stubborn.asked(MUSIC).getLast())).contains("That can't be booked:\n- MILL_FLOOR isn't OPEN_AIR\n"
                + "These have everything: M5 (");
        assertOpen(stubborn, plan, MUSIC, "no choice that fits its own needs: MILL_FLOOR isn't OPEN_AIR");

        // Somebody at the counter takes the place that it is about to choose, twice. Its third look is its last in this turn.
        Evening unlucky = new Evening().says(SUPPER, notWanted(SUPPER)).says(GAMES, notWanted(GAMES));
        unlucky.does("music", request -> {
            unlucky.byHand("S9", MILL_FLOOR, 17);
            return music("M8", "MILL_FLOOR 17:00");
        }).does("music", request -> {
            unlucky.byHand("G9", MILL_FLOOR, 18);
            return music("M8", "MILL_FLOOR 18:00");
        }).says(MUSIC, music("M8", "MILL_FLOOR 19:00"));
        assertThat(booked(unlucky.plan(Version.IN_TURN))).containsExactly("Garden Gate MILL_FLOOR 17",
                "Story Corner MILL_FLOOR 18", "Brass Tacks MILL_FLOOR 19");

        // It wanted a band, was refused, and now says that she doesn't want one. She did a moment ago.
        Evening fickle = filmed(List.of(SUPPER, GAMES, MUSIC)).says(MUSIC, notWanted(MUSIC));
        assertOpen(fickle, fickle.plan(Version.TEAM), MUSIC, "asked again, its agent said that it isn't wanted");

        // The one reader is away: nobody knows what she wants, so nothing is called "not wanted".
        Evening unread = new Evening().does("reader", request -> {
            throw new ModelException(ModelException.Kind.RETRYABLE, "Ollama returned 500", null);
        });
        assertThat(unread.plan(Version.ONE_READER).missing().values()).hasSize(3)
                .allMatch(missing -> missing.wanted() && missing.reason().equals("no answer from the model"));
        assertClosed(unread.sheet);

        // She writes and writes. The run's steps end it.
        Evening restless = new Evening();
        restless.run = new Run("short", 1.00, 3);
        for (int i = 0; i < 3; i++) {
            restless.does("reader", request -> {
                restless.sheet.customerWrites("And another thing!", form -> form);
                return needs();
            });
        }
        assertThat(restless.plan(Version.ONE_READER).missing().values()).hasSize(3)
                .allMatch(missing -> missing.reason().equals("the run's steps or its budget are used up"));
        assertClosed(restless.sheet);
    }

    /** One model reads the letter, code looks for a plan: one call. And it needs the same check. */
    @Test
    void oneReaderAndASearchDoItToo() {
        Evening one = new Evening().readerSays(needs("order", "supper before games", "order_says", "the games come last"));
        Plan plan = one.plan(Version.ONE_READER);
        assertThat(one.model.received()).hasSize(1);
        assertThat(text(one.model.received().getFirst())).as("no catalogue").contains(LETTER)
                .doesNotContain("Roast and Co", "Tin Larks");
        assertThat(booked(plan)).as("needs, rules and order").containsExactlyInAnyOrder("Hob and Ladle MILL_FLOOR 17",
                "Lantern Workshop YARD 19", "The Tin Larks MILL_FLOOR 19");

        // One part that no entry has: that one is open, and the others are planned.
        Plan open = new Evening().readerSays(needs("games.youngest", "2", "games.oldest", "15")).plan(Version.ONE_READER);
        assertThat(open.bookings()).extracting(Booking::part).containsExactlyInAnyOrder(MUSIC, SUPPER);
        assertThat(open.missing().get(GAMES).reason()).isEqualTo("nothing in the catalogue has all of this");

        // Each can be had, and not all of them together: nothing is booked, and nothing is called "not wanted".
        Plan none = new Evening(LETTER, new Party(60, 17, 22, 1180)).readerSays(needs()).plan(Version.ONE_READER);
        assertThat(none.bookings()).isEmpty();
        assertThat(none.missing().values()).hasSize(3).allMatch(missing -> missing.wanted()
                && missing.reason().equals("each part can be had, but not all of them together"));

        // Only the supper, for £1,200.
        Plan supper = new Evening(LETTER, new Party(60, 17, 22, 1200))
                .readerSays(needs("music.wanted", "NO", "games.wanted", "NO", "supper.no_gluten", "YES")).plan(Version.ONE_READER);
        assertThat(booked(supper)).containsExactly("Saffron Lane MILL_FLOOR 17");

        // She writes while it reads: refused like everybody, and it reads again.
        Evening again = new Evening();
        again.does("reader", request -> {
            again.sheet.customerWrites("Nothing with gluten, please.", form -> form);
            return needs();
        }).readerSays(needs("supper.no_gluten", "YES"));
        assertThat(booked(again.plan(Version.ONE_READER))).contains("Saffron Lane MILL_FLOOR 17").hasSize(3);
        assertThat(again.onTheWay).containsExactly("refused: Hob and Ladle (supper), 17:00 to 19:00: she has written again "
                + "since her letter was read");

        // A person books the band while it reads: one call is enough, and the rest goes around it.
        Evening counter = new Evening();
        counter.does("reader", request -> {
            counter.byHand("M4", MILL_FLOOR, 17);
            return needs();
        });
        assertThat(booked(counter.plan(Version.ONE_READER))).containsExactlyInAnyOrder("Night Bus MILL_FLOOR 17",
                "Hob and Ladle MILL_FLOOR 19", "Lantern Workshop YARD 17");
        assertThat(counter.model.received()).hasSize(1);
    }

    // ── The filmed letter: music and supper both choose the big room at five ──────────────────────────────

    private static Evening filmed(List<Part> order) {
        return filmed(order, music("M1", "MILL_FLOOR 17:00"));
    }

    private static Evening filmed(List<Part> order, String musicSays) {
        return filmed(order, request -> musicSays);
    }

    private static Evening filmed(List<Part> order, Function<ModelRequest, String> music) {
        return new Evening().comeBack(order.toArray(Part[]::new)).does("music", music)
                .says(SUPPER, supper("S10", "MILL_FLOOR 17:00")).says(GAMES, games("G2", "YARD 17:00"));
    }

    private static void assertOpen(Evening evening, Plan plan, Part part, String reason) {
        assertThat(booked(plan)).as("the others stand").containsExactlyInAnyOrder("Roast and Co MILL_FLOOR 17",
                "Lantern Workshop YARD 17");
        assertThat(plan.missing()).containsOnlyKeys(part);
        assertThat(plan.missing().get(part).wanted()).as("open, and not \"not wanted\"").isTrue();
        assertThat(plan.missing().get(part).reason()).isEqualTo(reason);
        assertClosed(evening.sheet);
    }
}
