package com.agenticsystemdesign.multiagentcoordination.team;

import static com.agenticsystemdesign.multiagentcoordination.SmallMill.CHOIR;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.HOB;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.LANTERNS;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.ROAST;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.SIXTY;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.STORIES;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.TIN;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.book;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.entries;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.entry;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.notWanted;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.same;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.take;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.why;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.GAMES;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.MUSIC;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.SUPPER;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.LOFT;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.MILL_FLOOR;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.YARD;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.multiagentcoordination.Evening;
import com.agenticsystemdesign.multiagentcoordination.SmallMill.Busy;
import com.agenticsystemdesign.multiagentcoordination.SmallMill.Calls;
import com.agenticsystemdesign.multiagentcoordination.SmallMill;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelException;
import com.agenticsystemdesign.multiagentcoordination.mill.Entry;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Room;
import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.run.LimitException;
import com.agenticsystemdesign.multiagentcoordination.sheet.Sheet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The team's turns, with agents made of code: money that is kept is an estimate, a failed call is an answer, and a round
 * belongs to one letter. Side by side and one after the other.
 */
class TeamTest {

    private static final List<Room> BIG = List.of(MILL_FLOOR);
    private static final List<Room> OUTSIDE = List.of(YARD);
    private static final List<Room> ANYWHERE = List.of(MILL_FLOOR, YARD);

    /** Side by side: this part comes back only when the latch is open. */
    private final Map<Part, CountDownLatch> done = Map.of(MUSIC, new CountDownLatch(1), SUPPER, new CountDownLatch(1),
            GAMES, new CountDownLatch(1));

    /**
     * Side by side, {@code part}'s first answer waits until {@code before} is back, and a little longer: the answer is handed
     * over after the agent returns. What a test asks holds in the other order as well, but shows less.
     */
    private void after(Part part, Part before, boolean sideBySide) throws InterruptedException {
        if (sideBySide) {
            done.get(before).await();
            Thread.sleep(20);
        }
        done.get(part).countDown();
    }

    // ── Money that is kept ───────────────────────────────────────────

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void whatNobodyWantsStopsNobody(boolean sideBySide) {
        SmallMill small = new SmallMill(entry("M", MUSIC, 1000, 1), entry("S", SUPPER, 1000, 1), entry("G", GAMES, 300, 1));
        Plan plan = small.team(small.sheet(10, 2100), sideBySide, (part, read, kept) -> part == GAMES ? notWanted()
                : small.first(read, kept, ANYWHERE, small.mill.entries(part).getFirst()));
        assertThat(plan.bookings()).hasSize(2);
        assertThat(why(plan, GAMES)).startsWith("not wanted");

        // Its agent is away: nobody knows what it needs, and in the end nothing is kept for it either.
        SmallMill filmed = SmallMill.filmed();
        Plan away = filmed.team(filmed.sheet(60, 1879), sideBySide, (part, read, kept) -> {
            if (part == GAMES) {
                throw new ModelException(ModelException.Kind.RETRYABLE, "away", null);
            }
            return filmed.first(read, kept, BIG, part == MUSIC ? TIN : ROAST);
        });
        assertThat(entries(away)).containsExactlyInAnyOrder(TIN, ROAST);
        assertThat(why(away, GAMES)).isEqualTo("open: no answer from the model");
    }

    /** They come back last with £300 that they would like, and take the wish back when they are refused. */
    @Test
    void aWishThatIsTakenBackGivesItsMoneyBack() {
        SmallMill small = new SmallMill(entry("M", MUSIC, 1000, 1), entry("S", SUPPER, 1000, 1), entry("G", GAMES, 300, 1));
        Calls calls = new Calls();
        Plan plan = small.team(small.sheet(10, 2100), true, (part, read, kept) -> {
            if (part == GAMES) {
                if (calls.add(GAMES) > 1) {
                    return notWanted();
                }
                after(GAMES, SUPPER, true);
                return take(read, small.mill.entries(GAMES).getFirst(), LOFT, 17);
            }
            if (part == SUPPER) {
                after(SUPPER, MUSIC, true);
            }
            done.get(part).countDown();
            return small.first(read, kept, ANYWHERE, small.mill.entries(part).getFirst());
        });
        assertThat(plan.bookings()).hasSize(2);
        assertThat(why(plan, GAMES)).as("it was wanted a moment ago").startsWith("open");
    }

    /** At its first look the supper asks for more than it needs, and waits. Meanwhile its money isn't the band's. */
    @Test
    void aPartThatWaitsKeepsItsMoneyAndTakesTheCheaperOneAtItsNextTurn() {
        Entry dear = entry("S350", SUPPER, 350, 1);
        Entry plain = entry("S225", SUPPER, 225, 1);
        Entry game = entry("G", GAMES, 80, 1);
        Entry band = entry("M390", MUSIC, 390, 1);
        Entry choir = entry("M150", MUSIC, 150, 1);
        SmallMill small = new SmallMill(dear, plain, game, band, choir);
        Calls calls = new Calls();
        Plan plan = small.team(small.sheet(60, 500), false, (part, read, kept) -> switch (part) {
            case SUPPER -> calls.add(part) == 1 ? take(read, dear, MILL_FLOOR, 17) : small.first(read, kept, BIG, dear, plain);
            case GAMES -> small.first(read, kept, OUTSIDE, game);
            case MUSIC -> small.first(read, kept, ANYWHERE, band, choir);
        });
        assertThat(entries(plan)).containsExactlyInAnyOrder(plain, game, choir);

        // Music turns out unwanted: that money is free, but the games' money is still the games'.
        Entry dear2 = entry("S448", SUPPER, 448, 1);
        Entry plain2 = entry("S308", SUPPER, 308, 1);
        Entry circus = entry("G190", GAMES, 190, 1);
        SmallMill two = new SmallMill(dear2, plain2, circus, game, choir);
        Plan shared = two.team(two.sheet(28, 450), false, (part, read, kept) -> switch (part) {
            case SUPPER -> two.first(read, kept, BIG, dear2, plain2);
            case GAMES -> two.first(read, kept, OUTSIDE, circus, game);
            case MUSIC -> notWanted();
        });
        assertThat(entries(shared)).containsExactlyInAnyOrder(plain2, game);
    }

    /** An agent that goes on choosing the dear band gets it, once everybody has had a turn and the money is there. */
    @Test
    void whoeverWaitsHandsItsChoiceInAgainWithoutAQuestion() {
        Entry band = entry("Band", MUSIC, 700, 1);
        Entry harp = entry("Harp", MUSIC, 150, 1);
        Entry supper = entry("S", SUPPER, 300, 1);
        SmallMill small = new SmallMill(band, harp, supper, entry("G", GAMES, 100, 1), entry("Dear", GAMES, 350, 1));
        Calls calls = new Calls();
        Agent stubborn = (part, read, kept) -> {
            calls.add(part);
            if (part == MUSIC) {
                done.get(MUSIC).countDown();
                return Answer.chosen(book(read, band, MILL_FLOOR, 17), 150);
            }
            after(part, MUSIC, true);
            return part == SUPPER ? Answer.chosen(book(read, supper, YARD, 17), 300) : Answer.none("nothing for the children");
        };
        Plan plan = small.team(small.sheet(60, 1000), true, stubborn);
        assertThat(entries(plan)).containsExactlyInAnyOrder(band, supper);
        assertThat(why(plan, GAMES)).isEqualTo("open: nothing for the children");
        assertThat(calls.of(MUSIC)).isLessThanOrEqualTo(3);

    }

    /** Three times the dear band, for which £100 is missing beside the supper: in the end the reason is a real one. */
    @Test
    void aReasonInTheReportNeverSpeaksOfMoneyThatIsKept() {
        Entry band = entry("Band", MUSIC, 800, 1);
        Entry supper = entry("S", SUPPER, 300, 1);
        SmallMill small = new SmallMill(band, entry("Harp", MUSIC, 150, 1), supper, entry("G", GAMES, 100, 1));
        Calls calls = new Calls();
        Plan plan = small.team(small.sheet(60, 1000), true, (part, read, kept) -> {
            calls.add(part);
            if (part == MUSIC) {
                done.get(MUSIC).countDown();
                return Answer.chosen(book(read, band, MILL_FLOOR, 17), 150);
            }
            after(part, MUSIC, true);
            return part == SUPPER ? Answer.chosen(book(read, supper, YARD, 17), 300) : notWanted();
        });
        assertThat(entries(plan)).containsExactly(supper);
        assertThat(why(plan, MUSIC)).isEqualTo("open: it costs £800, and £700 is left");
    }

    /** What the supper's agent wrote down needs £1,140, not the £540 of the cheapest supper. */
    @Test
    void whatTheAgentsNeedIsKeptAndTheTrailSaysForWhom() {
        Entry harp = entry("Harp", MUSIC, 150, 1);
        Entry band = entry("Band", MUSIC, 650, 2);
        Entry curry = entry("Curry", SUPPER, 1140, 2);
        Entry stories = entry("Stories", GAMES, 80, 1);
        SmallMill small = new SmallMill(harp, band, entry("Pies", SUPPER, 540, 1), curry, stories);
        ConcurrentLinkedQueue<String> said = new ConcurrentLinkedQueue<>();
        Plan plan = small.team(small.sheet(60, 1500), true, said::add, (part, read, kept) -> {
            if (part == MUSIC) {
                done.get(MUSIC).countDown();
                return small.first(read, kept, BIG, band, harp);
            }
            after(part, MUSIC, true);
            return part == SUPPER ? small.first(read, kept, BIG, curry) : small.first(read, kept, OUTSIDE, stories);
        });
        assertThat(entries(plan)).containsExactlyInAnyOrder(harp, curry, stories);
        assertThat(said).contains("music waits: Band (music), 17:00 to 19:00 costs £650; £1500 is left, and £1220 of it is "
                + "kept for supper and games");

        // One after the other nobody has written anything down yet: the cheapest of each catalogue is kept.
        SmallMill filmed = SmallMill.filmed();
        Plan inTurn = filmed.team(filmed.sheet(60, 1400), false, (part, read, kept) -> switch (part) {
            case SUPPER -> filmed.first(read, kept, BIG, ROAST, HOB);
            case GAMES -> filmed.first(read, kept, OUTSIDE, STORIES);
            case MUSIC -> filmed.first(read, kept, BIG, CHOIR);
        });
        assertThat(entries(inTurn)).containsExactlyInAnyOrder(HOB, STORIES, CHOIR);
    }

    /** Refused for a room, and then nothing suits for the money that isn't kept: no reason to give up. */
    @Test
    void whoeverFindsNothingWhileMoneyIsKeptComesBack() {
        Entry band = entry("M", MUSIC, 400, 1);
        Entry supper = entry("S", SUPPER, 300, 2);
        Entry game = entry("Cheap", GAMES, 100, 1);
        SmallMill small = new SmallMill(band, supper, entry("G", GAMES, 500, 1), game);
        Calls calls = new Calls();
        Plan plan = small.team(small.sheet(60, 1000), true, (part, read, kept) -> {
            int time = calls.add(part);
            if (part == SUPPER) {
                done.get(SUPPER).countDown();
                return small.first(read, kept, BIG, supper);
            }
            if (part == MUSIC) {
                if (time == 1) {
                    after(MUSIC, SUPPER, true);
                    return Answer.chosen(book(read, band, MILL_FLOOR, 17), 400);
                }
                return small.first(read, kept + (kept > 0 ? 300 : 0), BIG, band);
            }
            after(GAMES, MUSIC, true);
            return small.first(read, kept, OUTSIDE, game);
        });
        assertThat(plan.bookings()).hasSize(3);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void whatNobodyCanPayForIsOpenAndTheOthersStand(boolean sideBySide) {
        SmallMill small = new SmallMill(entry("M", MUSIC, 150, 1), entry("S", SUPPER, 840, 1), entry("G", GAMES, 80, 1));
        Plan plan = small.team(small.sheet(10, 500), sideBySide, (part, read, kept) -> part == SUPPER
                ? take(read, small.mill.entries(SUPPER).getFirst(), LOFT, 17)
                : small.first(read, kept, ANYWHERE, small.mill.entries(part).getFirst()));
        assertThat(entries(plan)).extracting(Entry::id).containsExactlyInAnyOrder("M", "G");
        assertThat(why(plan, SUPPER)).matches("open: it costs £840, and £\\d+ is left");
    }

    // ── Somebody at the counter ──────────────────────────────────────

    /** Three looks a turn. He takes each place just before it is handed in, and nobody takes anything from him. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void whoeverIsRefusedThreeTimesGivesUp(boolean sideBySide) {
        SmallMill small = SmallMill.filmed();
        AtomicInteger hour = new AtomicInteger(17);
        Calls calls = new Calls();
        Plan plan = small.team(small.sheet(60, 2500), sideBySide, (part, read, kept) -> {
            calls.add(part);
            return part == GAMES ? take(read, STORIES, LOFT, hour.getAndIncrement())
                    : small.first(read, kept, BIG, part == MUSIC ? TIN : HOB);
        });
        assertThat(entries(plan)).containsExactlyInAnyOrder(TIN, HOB);
        assertThat(why(plan, GAMES)).startsWith("open: LOFT holds 45 guests");
        assertThat(calls.of(GAMES)).isEqualTo(3);
    }

    @Test
    void nobodyIsAskedAboutAPartThatSomebodyHasBooked() {
        SmallMill small = SmallMill.filmed();
        Sheet sheet = small.sheet(60, 2500);
        Calls calls = new Calls();
        AtomicBoolean once = new AtomicBoolean();
        Plan plan = small.team(sheet, false, (part, read, kept) -> {
            calls.add(part);
            if (once.compareAndSet(false, true)) {
                sheet.write(book(sheet.read(), TIN, MILL_FLOOR, 17), book(sheet.read(), LANTERNS, YARD, 19));
            }
            return small.first(read, kept, BIG, part == SUPPER ? ROAST : TIN);
        });
        assertThat(entries(plan)).containsExactlyInAnyOrder(TIN, LANTERNS, ROAST);
        assertThat(calls.of(SUPPER)).isEqualTo(2);
        assertThat(calls.all()).isEqualTo(2);

        // An agent says that she doesn't want music, and a person has booked some: the booking is what counts.
        Sheet other = small.sheet(60, 2500);
        Plan booked = small.team(other, true, (part, read, kept) -> {
            if (part == MUSIC) {
                other.write(book(other.read(), TIN, MILL_FLOOR, 17));
                return notWanted();
            }
            return small.first(read, kept, ANYWHERE, part == SUPPER ? HOB : LANTERNS);
        });
        assertThat(booked.bookings()).hasSize(3);
        assertThat(booked.missing()).isEmpty();
    }

    /** A dear band, booked by hand, while three needs wait: work goes around it. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aBookingByHandInTheMiddleIsGoneAround(boolean sideBySide) {
        Entry dear = entry("M650", MUSIC, 650, 2);
        Entry feast = entry("S1620", SUPPER, 1620, 2);
        Entry robots = entry("G330", GAMES, 330, 2);
        Entry stories = entry("G80", GAMES, 80, 1);
        SmallMill small = new SmallMill(entry("M150", MUSIC, 150, 1), dear, stories, robots, entry("S540", SUPPER, 540, 1), feast);
        Sheet sheet = small.sheet(60, 2500);
        AtomicBoolean once = new AtomicBoolean();
        Plan plan = small.team(sheet, sideBySide, (part, read, kept) -> {
            if (once.compareAndSet(false, true)) {
                sheet.write(book(sheet.read(), dear, MILL_FLOOR, 17));
            }
            return switch (part) {
                case MUSIC -> small.first(read, kept, List.of(LOFT, MILL_FLOOR), small.mill.entries(MUSIC).getFirst());
                case SUPPER -> small.first(read, kept, ANYWHERE, feast);
                case GAMES -> small.first(read, kept, OUTSIDE, robots, stories);
            };
        });
        assertThat(entries(plan)).contains(dear, feast);
    }

    // ── Calls that go wrong ──────────────────────────────────────────

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void eachKindOfFailureHasItsOwnReasonAndTheOthersStand(boolean sideBySide) {
        Map<String, Agent> failures = Map.of(
                "no answer from the model", (part, read, kept) -> {
                    throw new ModelException(ModelException.Kind.RETRYABLE, "the provider's secret", null);
                },
                "the run's steps or its budget are used up", (part, read, kept) -> {
                    throw new LimitException(LimitException.Limit.STEPS, "used");
                },
                "a mistake in the program", (part, read, kept) -> {
                    throw new StackOverflowError();
                });
        for (Map.Entry<String, Agent> failure : failures.entrySet()) {
            assertOpenSupper(sideBySide, failure.getValue(), failure.getKey());
        }
        assertOpenSupper(sideBySide, (part, read, kept) -> null, "a mistake in the program");
        assertOpenSupper(sideBySide, (part, read, kept) -> {
            throw new NullPointerException("our parser");
        }, "a mistake in the program");
    }

    private static void assertOpenSupper(boolean sideBySide, Agent failing, String reason) {
        SmallMill small = SmallMill.filmed();
        Sheet sheet = small.sheet(60, 2500);
        Plan plan = small.team(sheet, sideBySide, (part, read, kept) -> part == SUPPER ? failing.answer(part, read, kept)
                : part == MUSIC ? small.first(read, kept, BIG, TIN) : small.first(read, kept, OUTSIDE, LANTERNS));
        assertThat(entries(plan)).containsExactlyInAnyOrder(TIN, LANTERNS);
        assertThat(why(plan, SUPPER)).isEqualTo("open: " + reason);
        Evening.assertClosed(sheet);
    }

    /** Refused, it asks again, and then the model is away. "Nothing that is left suits her" would be wrong. */
    @Test
    void aLaterFailureIsNotMistakenForHerNo() {
        SmallMill small = SmallMill.filmed();
        Calls calls = new Calls();
        Plan plan = small.team(small.sheet(60, 2500), false, (part, read, kept) -> {
            if (part == SUPPER) {
                return take(read, ROAST, MILL_FLOOR, 17);
            }
            if (part == GAMES) {
                return notWanted();
            }
            if (calls.add(MUSIC) > 1) {
                throw new ModelException(ModelException.Kind.RETRYABLE, "away", null);
            }
            return take(read, TIN, MILL_FLOOR, 17);
        });
        assertThat(why(plan, MUSIC)).isEqualTo("open: no answer from the model");
    }

    // ── Her letters ──────────────────────────────────────────────────

    /** In the middle of a round or at its start: the same plan, and the first questions about it are asked together. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aRoundBelongsToOneLetter(boolean sideBySide) {
        Entry harp = entry("Harp", MUSIC, 150, 1);
        Entry band = entry("Band", MUSIC, 650, 2);
        Entry pies = entry("Pies", SUPPER, 540, 1);
        Entry curry = entry("Curry", SUPPER, 1140, 2);
        Entry stories = entry("Stories", GAMES, 80, 1);
        SmallMill small = new SmallMill(harp, band, pies, curry, stories);
        for (boolean atTheStart : new boolean[] {true, false}) {
            Sheet sheet = small.sheet(60, 1500);
            AtomicBoolean written = new AtomicBoolean(atTheStart);
            if (atTheStart) {
                sheet.customerWrites("only the curry will do", same());
            }
            Map<Part, Integer> seen = new ConcurrentHashMap<>();
            Plan plan = small.team(sheet, sideBySide, (part, read, kept) -> {
                boolean again = read.letter().version() == 2;
                if (again) {
                    seen.putIfAbsent(part, read.bookings().size());
                }
                if (part == MUSIC && written.compareAndSet(false, true)) {
                    sheet.customerWrites("only the curry will do", same());
                }
                return switch (part) {
                    case MUSIC -> small.first(read, kept, BIG, band, harp);
                    case SUPPER -> small.first(read, kept, BIG, again ? curry : pies);
                    case GAMES -> small.first(read, kept, OUTSIDE, stories);
                };
            });
            assertThat(entries(plan)).containsExactlyInAnyOrder(harp, curry, stories);
            if (sideBySide) {
                assertThat(seen).containsOnly(Map.entry(MUSIC, 0), Map.entry(SUPPER, 0), Map.entry(GAMES, 0));
            }
        }
    }

    /** "No games", then "they are coming after all", and now their agent has no answer: open, and not "not wanted". */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void whatWasSaidOfAnOldLetterIsForgotten(boolean sideBySide) {
        SmallMill small = SmallMill.filmed();
        Sheet sheet = small.sheet(60, 2500);
        AtomicBoolean once = new AtomicBoolean();
        Plan plan = small.team(sheet, sideBySide, (part, read, kept) -> {
            if (part == GAMES) {
                done.get(GAMES).countDown();
                if (read.letter().version() == 2) {
                    throw new ModelException(ModelException.Kind.RETRYABLE, "away", null);
                }
                return notWanted();
            }
            if (part == MUSIC && once.compareAndSet(false, true)) {
                after(MUSIC, GAMES, sideBySide);
                sheet.customerWrites("the children are coming after all", same());
            }
            return small.first(read, kept, BIG, part == MUSIC ? TIN : HOB);
        });
        assertThat(entries(plan)).containsExactlyInAnyOrder(TIN, HOB);
        assertThat(why(plan, GAMES)).isEqualTo("open: no answer from the model");
    }

    /** One, two or three letters, just before each step that takes the lock. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void whereverHerLettersFallThePlanIsMadeFromTheLastOne(boolean sideBySide) {
        SmallMill small = SmallMill.filmed();
        int tooLate = 0;
        for (int from = 1; from < 40; from++) {
            for (int letters = 1; letters <= 3; letters++) {
                int first = from;
                int last = from + letters - 1;
                AtomicInteger step = new AtomicInteger();
                AtomicInteger written = new AtomicInteger();
                Busy sheet = new Busy(small.rules, "one", SIXTY, busy -> {
                    int now = step.incrementAndGet();
                    if (now >= first && now <= last) {
                        try {
                            busy.customerWrites("note " + now, same());
                            written.incrementAndGet();
                        } catch (IllegalStateException closed) {
                            written.addAndGet(0);
                        }
                    }
                });
                Plan plan = small.team(sheet, sideBySide, (part, read, kept) ->
                        small.first(read, kept, ANYWHERE, part == MUSIC ? TIN : part == SUPPER ? HOB : LANTERNS));
                assertThat(plan.bookings()).as("from step %d, %d letters", from, letters).hasSize(3)
                        .allMatch(booking -> booking.letter() == plan.letter());
                assertThat(plan.letter().version()).isEqualTo(1 + written.get());
                tooLate += written.get() < letters ? 1 : 0;
            }
        }
        assertThat(tooLate).as("most of them fall into the plan").isLessThan(110);
    }

    /** She writes at each question. Five letters a plan, and then the steps are used up: it ends, from her last letter. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aRestlessCustomerAndAUsedUpRunEndThePlan(boolean sideBySide) {
        SmallMill small = SmallMill.filmed();
        Sheet sheet = small.sheet(60, 2500);
        AtomicInteger calls = new AtomicInteger();
        Plan plan = small.team(sheet, sideBySide, (part, read, kept) -> {
            if (calls.incrementAndGet() > 4) {
                throw new LimitException(LimitException.Limit.STEPS, "used");
            }
            sheet.customerWrites("thank you", same());
            return small.first(read, kept, ANYWHERE, part == MUSIC ? TIN : part == SUPPER ? HOB : LANTERNS);
        });
        assertThat(plan.letter().version()).isEqualTo(5);
        assertThat(plan.bookings()).isEmpty();
        assertThat(why(plan, SUPPER)).isEqualTo("open: the run's steps or its budget are used up");
        Evening.assertClosed(sheet);
    }

    @Test
    void whenSomebodyElseEndsThePlanNothingIsBooked() {
        SmallMill small = SmallMill.filmed();
        Sheet sheet = small.sheet(60, 2500);
        Plan plan = small.team(sheet, true, (part, read, kept) -> {
            sheet.end();
            return small.first(read, kept, ANYWHERE, part == MUSIC ? TIN : part == SUPPER ? HOB : LANTERNS);
        });
        assertThat(plan.bookings()).isEmpty();
        assertThat(why(plan, SUPPER)).isEqualTo("open: the plan is closed");
    }
}
