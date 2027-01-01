package com.agenticsystemdesign.multiagentcoordination;

import static com.agenticsystemdesign.multiagentcoordination.SmallMill.book;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.needs;
import static com.agenticsystemdesign.multiagentcoordination.SmallMill.notWanted;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.multiagentcoordination.SmallMill.Busy;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelException;
import com.agenticsystemdesign.multiagentcoordination.mill.Entry;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.mill.Room;
import com.agenticsystemdesign.multiagentcoordination.plan.Missing;
import com.agenticsystemdesign.multiagentcoordination.plan.Order;
import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.plan.Planner;
import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import com.agenticsystemdesign.multiagentcoordination.rival.Needs;
import com.agenticsystemdesign.multiagentcoordination.rival.OneReader;
import com.agenticsystemdesign.multiagentcoordination.rival.PlanSearch;
import com.agenticsystemdesign.multiagentcoordination.run.LimitException;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Rules;
import com.agenticsystemdesign.multiagentcoordination.sheet.Snapshot;
import com.agenticsystemdesign.multiagentcoordination.team.Answer;
import com.agenticsystemdesign.multiagentcoordination.team.Team;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/**
 * One random evening through the real loop of a version: a small random mill, agents who understand her and choose at random
 * among what suits, letters and bookings by hand at any moment, and calls that fail. At the end {@link #judge} says in plain
 * words what is wrong with the plan; it knows none of our rules.
 */
final class History {

    enum Setting {
        /** Nothing happens. */
        QUIET,
        /** Up to three letters and two bookings by a person, each just before any step that takes the lock. */
        EVENTS,
        /** That, calls that fail in every way, and agents that choose the impossible. */
        FAILURES,
        /** Customer and person run freely on threads of their own. */
        THREADS
    }

    private static final int STEPS = 30;
    private static final List<Part> PARTS = List.of(Part.values());

    private final Setting setting;
    private final Version version;
    private final int seed;
    private final Random random;
    private final Judge world;
    private final Busy sheet;
    private final AtomicInteger calls = new AtomicInteger();
    private final Set<String> wrong = ConcurrentHashMap.newKeySet();
    private final Set<String> asked = ConcurrentHashMap.newKeySet();
    /** Parts whose agent had no answer, or an impossible one, since her last letter. */
    private final Set<Part> failed = ConcurrentHashMap.newKeySet();
    /** Which words whoever chose had in front of them. */
    private final Map<Booking, String> chosenFrom = Collections.synchronizedMap(new IdentityHashMap<>());
    /** What a person was told is booked, since her last letter. */
    private final Map<Booking, String> byHand = Collections.synchronizedMap(new IdentityHashMap<>());
    private final Set<Booking> everByHand = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
    private int letters;
    private int visits;
    private volatile String words;
    private volatile Party form;
    private volatile boolean over;
    private volatile boolean somebodyBookedSinceTheReaderRead;
    private volatile Plan plan;

    History(int seed, Setting setting, Version version) {
        this.seed = seed;
        this.setting = setting;
        this.version = version;
        random = new Random(seed);
        world = Judge.randomWorld(random, 3);
        form = anyForm();
        words = "L" + seed;
        sheet = new Busy(new Rules(world.mill), words, form, now -> perhaps());
    }

    // ── What she wants: it depends on her words only ─────────────────

    private static int draw(Object... from) {
        return Math.floorMod(Objects.hash(from) * 31 >>> 3, 20);
    }

    private static boolean wants(String words, Part part) {
        return draw(words, part.name()) < 16;
    }

    private static boolean suits(String words, Entry entry) {
        return draw(words, entry.id()) < 12;
    }

    private static List<Part> orderIn(String words) {
        int order = draw(words, "order");
        return order < 5 ? List.of(Part.SUPPER, Part.MUSIC) : order < 10 ? List.of(Part.MUSIC, Part.SUPPER) : List.of();
    }

    // ── What happens meanwhile ───────────────────────────────────────

    private Party anyForm() {
        return new Party(20 + random.nextInt(60), 16 + random.nextInt(3), 20 + random.nextInt(4), 300 + random.nextInt(2500));
    }

    private synchronized void perhaps() {
        if (over || setting != Setting.EVENTS && setting != Setting.FAILURES) {
            return;
        }
        if (letters < 3 && random.nextInt(14) == 0) {
            sheWrites();
        }
        if (visits < 2 && random.nextInt(16) == 0) {
            somebodyBooks();
        }
    }

    private synchronized void sheWrites() {
        Party next = random.nextBoolean() ? form : anyForm();
        try {
            sheet.customerWrites("n" + letters, old -> next);
        } catch (IllegalStateException tooLate) {
            return;
        }
        words += "\n\nThe customer writes again, later: n" + letters++;
        form = next;
        byHand.clear();
        failed.clear();
    }

    private synchronized void somebodyBooks() {
        visits++;
        Snapshot read = sheet.read();
        List<Entry> all = PARTS.stream().flatMap(part -> world.mill.entries(part).stream()).toList();
        Booking booking = book(read, all.get(random.nextInt(all.size())), Room.values()[random.nextInt(3)],
                16 + random.nextInt(7));
        chosenFrom.put(booking, read.letter().text());
        byHand.put(booking, read.letter().text());
        everByHand.add(booking);
        if (sheet.write(booking).isEmpty()) {
            somebodyBookedSinceTheReaderRead = true;
        } else {
            byHand.remove(booking);
        }
    }

    // ── The agents and the reader ────────────────────────────────────

    private Answer agent(Part part, Snapshot read, int kept) throws Exception {
        ThreadLocalRandom dice = ThreadLocalRandom.current();
        String text = read.letter().text();
        Party party = read.letter().party();
        if (calls.incrementAndGet() > STEPS) {
            failed.add(part);
            throw new LimitException(LimitException.Limit.STEPS, "used");
        }
        if (version == Version.TEAM || setting == Setting.THREADS) {
            Thread.sleep(0, 1 + dice.nextInt(60_000));
        }
        if (read.has(part)) {
            wrong.add("asked about a part that is booked");
        }
        boolean firstTime = asked.add(text + part);
        if (firstTime && version == Version.TEAM && !everByHand.containsAll(read.bookings())) {
            wrong.add("a new letter, and the first questions about it aren't asked together");
        }
        if (setting == Setting.FAILURES && dice.nextInt(12) == 0) {
            failed.add(part);
            return fail(dice.nextInt(5));
        }
        if (!wants(text, part)) {
            return notWanted();
        }
        List<Entry> mine = world.mill.entries(part).stream().filter(entry -> suits(text, entry)).toList();
        int least = mine.stream().mapToInt(entry -> world.bill(List.of(book(read, entry, Room.YARD, 0)), party)).min().orElse(0);
        if (setting == Setting.FAILURES && !mine.isEmpty() && dice.nextInt(12) == 0) { // it chooses the impossible
            failed.add(part);
            return Answer.chosen(chosen(book(read, mine.getFirst(), Room.LOFT, dice.nextInt(26) - 1), text), least);
        }
        int money = party.budget() - world.bill(read.bookings(), party) - kept;
        List<Booking> can = world.every(part, read.letter()).filter(booking -> suits(text, booking.entry())
                && world.bill(List.of(booking), party) <= money && world.fitsBeside(read.bookings(), booking, party)).toList();
        if (can.isEmpty()) { // a model that finds nothing says "not wanted" now and then
            return firstTime || dice.nextBoolean() ? Answer.none("nothing left has all of it") : notWanted();
        }
        return Answer.chosen(chosen(can.get(dice.nextInt(can.size())), text), least);
    }

    private static Answer fail(int kind) {
        return switch (kind) {
            case 0 -> throw new StackOverflowError();
            case 1 -> null;
            default -> throw new ModelException(ModelException.Kind.RETRYABLE, "away", null);
        };
    }

    private Booking chosen(Booking booking, String text) {
        chosenFrom.put(booking, text);
        return booking;
    }

    private Needs reader(Letter letter) throws Exception {
        ThreadLocalRandom dice = ThreadLocalRandom.current();
        failed.clear();
        somebodyBookedSinceTheReaderRead = false;
        if (setting == Setting.THREADS) {
            Thread.sleep(0, 1 + dice.nextInt(200_000));
        }
        if (calls.incrementAndGet() > STEPS) {
            throw new LimitException(LimitException.Limit.STEPS, "used");
        }
        if (setting == Setting.FAILURES && dice.nextInt(12) == 0) {
            failed.addAll(PARTS);
            fail(dice.nextBoolean() ? 0 : 2);
        }
        String text = letter.text();
        return needs(letter, PARTS.stream().filter(part -> wants(text, part)).toList(), booking -> {
            boolean yes = suits(text, booking.entry());
            if (yes) {
                chosenFrom.put(booking, text);
            }
            return yes;
        }, new Order(orderIn(text), ""));
    }

    // ── The evening ──────────────────────────────────────────────────

    /** What is wrong with it: nothing, if the set is empty. */
    Set<String> run() throws Exception {
        List<Thread> others = new ArrayList<>();
        if (setting == Setting.THREADS) {
            others.add(Thread.startVirtualThread(() -> {
                for (int i = 0; i < seed % 3; i++) {
                    pause(500_000);
                    sheWrites();
                }
            }));
            others.add(Thread.startVirtualThread(() -> {
                pause(300_000);
                somebodyBooks();
            }));
        }
        Planner planner = version == Version.ONE_READER
                ? new OneReader(this::reader, new PlanSearch(world.mill), line -> { })
                : new Team(world.mill, this::agent, version == Version.TEAM, line -> { });
        FutureTask<Plan> job = new FutureTask<>(() -> planner.plan(sheet)); // not Plans.run: a mistake of ours has to show
        Thread.startVirtualThread(job);
        try {
            plan = job.get(20, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            wrong.add("the plan ends with " + e.getCause());
        } catch (TimeoutException e) {
            wrong.add("the plan never ends");
            job.cancel(true);
        }
        over = true;
        for (Thread other : others) {
            other.join();
        }
        if (plan != null) {
            judge();
        }
        return wrong;
    }

    private static void pause(int nanos) {
        try {
            Thread.sleep(0, 1 + ThreadLocalRandom.current().nextInt(nanos));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void judge() {
        List<Booking> all = plan.bookings();
        wrong.addAll(world.looksWrong(all, form));
        check(plan.letter().text().equals(words), "the finished plan names an old letter");
        check(all.stream().allMatch(booking -> words.equals(chosenFrom.get(booking))),
                "chosen by somebody who hadn't read her last words");
        check(byHand.keySet().stream().filter(booking -> words.equals(byHand.get(booking)))
                .allMatch(booking -> all.stream().anyMatch(one -> one == booking)),
                "a person was told \"booked\", and it isn't there");

        boolean usedUp = calls.get() > STEPS;
        List<Part> open = new ArrayList<>();
        for (Part part : PARTS) {
            boolean booked = all.stream().anyMatch(booking -> booking.entry().part() == part);
            Missing missing = plan.missing().get(part);
            check(booked == (missing == null), "a part is neither booked nor missing, or both");
            if (booked || missing == null) {
                continue;
            }
            check(!missing.reason().isBlank() && !missing.reason().contains("kept")
                    && !missing.reason().contains("not looked at"), "open, and the reason says nothing: " + missing.reason());
            check(missing.wanted() || !wants(words, part), "she wants it, and the plan says \"not wanted\"");
            boolean answered = !failed.contains(part) && !usedUp;
            check(!missing.wanted() || wants(words, part) || !answered, "she doesn't want it, and the plan says \"open\"");
            if (missing.wanted() && wants(words, part) && answered) {
                open.add(part);
            }
        }
        if (version == Version.ONE_READER) {
            judgeTheReader(all, open);
        } else {
            check(open.stream().noneMatch(part -> world.every(part, new Letter(1, words, form))
                    .anyMatch(booking -> suits(words, booking.entry()) && world.fitsBeside(all, booking, form))),
                    "a part is open, though something that suits her still fits");
        }
        tryToChangeTheEnd();
    }

    /** What could be had next to what others had booked when it looked, and all of that together? */
    private void judgeTheReader(List<Booking> all, List<Part> open) {
        Letter letter = new Letter(1, words, form);
        Predicate<Booking> suits = booking -> suits(words, booking.entry());
        for (Part part : open) {
            check(plan.missing().get(part).reason().equals("nothing has all of it")
                    == world.mill.entries(part).stream().noneMatch(entry -> suits(words, entry)),
                    "the reason isn't true: " + plan.missing().get(part).reason());
        }
        if (somebodyBookedSinceTheReaderRead) {
            return;
        }
        check(world.inOrder(all, orderIn(words)), "the order that she asked for isn't kept");
        List<Booking> others = all.stream().filter(byHand::containsKey).toList();
        List<Part> could = Arrays.stream(Part.values()).filter(part -> wants(words, part)
                && others.stream().noneMatch(booking -> booking.part() == part) && world.every(part, letter).filter(suits)
                .anyMatch(booking -> world.fitsBeside(others, booking, form))).toList();
        check(could.stream().noneMatch(open::contains) || !world.exists(others, could, letter, suits, orderIn(words)),
                "the reader says that it can't, and there is a plan");
    }

    private void tryToChangeTheEnd() {
        for (Part part : PARTS) {
            world.mill.entries(part).forEach(entry -> sheet.write(book(sheet.read(), entry, Room.YARD, 18)));
        }
        try {
            sheet.customerWrites("late", old -> old);
        } catch (IllegalStateException closed) {
            assertThat(closed).hasMessageContaining("closed");
        }
        check(sheet.read().bookings().equals(plan.bookings()) && sheet.read().letter() == plan.letter(),
                "something changed after the end");
    }

    private void check(boolean holds, String otherwise) {
        if (!holds) {
            wrong.add(otherwise);
        }
    }

    int callsMade() {
        return calls.get();
    }

    boolean sheWroteAgain() {
        return letters > 0;
    }

    boolean aBookingByHandStands() {
        return !byHand.isEmpty();
    }
}
