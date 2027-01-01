import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.stream.*;

/** The design of the plan, without a model and without Spring. What stands here is meant to go into the module as it is. Checks.java tries it; breaks.py takes one thing out at a time. */
public class Sketch {

    // ── The mill: what code knows ─────────────────────────────────────

    /** In the order in which they are asked, if they are asked one after the other. */
    enum Part { SUPPER, GAMES, MUSIC }
    enum Place { ANYWHERE, INDOORS, OPEN_AIR }
    enum Room {
        MILL_FLOOR(120, true, true, 23), LOFT(45, true, true, 23), YARD(150, false, false, 21);
        final int guests, closes;
        final boolean sockets, indoors;
        Room(int guests, boolean sockets, boolean indoors, int closes) { this.guests = guests; this.sockets = sockets; this.indoors = indoors; this.closes = closes; }
    }
    record Entry(String id, Part part, String name, int fee, int perGuest, int hours, boolean socket, Place place) {
        int price(Party party) { return fee + perGuest * party.guests; }
    }
    /** Every entry by its id. The checks fill it. */
    static final Map<String, Entry> CATALOGUE = new LinkedHashMap<>();
    static int cheapest(Part part, Party party) { return CATALOGUE.values().stream().filter(entry -> entry.part == part).mapToInt(entry -> entry.price(party)).min().orElse(0); }

    /** What the form says. Code can check all of it. */
    record Party(int guests, int opens, int ends, int budget) {
        static final int OPENS = 10, ENDS = 23, HOURS = 10;                     // ten hours at most: that also bounds the search
        Party {
            if (guests < 1 || budget < 0 || opens < OPENS || ends > ENDS || ends <= opens || ends - opens > HOURS) {
                throw new IllegalArgumentException("a party has guests, and lasts one to ten hours between 10:00 and 23:00");
            }
        }
    }
    /** What Tamsin wrote, and the form. Each one is made once and compared with ==, so a letter of another plan is another letter. */
    record Letter(int version, String text, Party party) {
        Letter followedBy(String more, Party now) { return new Letter(version + 1, text + "\n\nThe customer writes again, later: " + more, now); }
    }

    /** A choice, and the letter that was read when it was made. Nobody can hand it in for another letter: {@link Sheet#write} asks for nothing else. */
    record Booking(Letter letter, Entry entry, Room room, int start, String understood) {
        Part part() { return entry.part; }
        int end() { return start + entry.hours; }
        int price() { return entry.price(letter.party); }
        boolean clashesWith(Booking other) { return room == other.room && start < other.end() && other.start < end(); }
        @Override public String toString() { return "%s (%s), %d:00 to %d:00".formatted(entry.name, name(part()), start, end()); }
    }
    static String name(Part part) { return part.name().toLowerCase(Locale.ROOT); }

    // ── The sheet: the core ───────────────────────────────────────────

    /** The sheet at one moment. */
    record Snapshot(Letter letter, List<Booking> bookings) {
        boolean has(Part part) { return bookings.stream().anyMatch(booking -> booking.part() == part); }
        int left() { return letter.party.budget - bookings.stream().mapToInt(Booking::price).sum(); }
        List<Part> open() { return Arrays.stream(Part.values()).filter(part -> !has(part)).toList(); }
    }

    /** One party's plan. Whoever writes, writes here. The lock is never held while a model thinks. */
    static class Sheet {
        static final int LETTERS = 5;
        private final Map<Part, Booking> bookings = new EnumMap<>(Part.class);
        private Letter letter;
        private boolean closed;

        Sheet(String text, Party party) { letter = new Letter(1, text, party); }

        synchronized Snapshot read() { return new Snapshot(letter, List.copyOf(bookings.values())); }

        /** Books all of them and answers with nothing, or books none and answers with every reason why not. */
        synchronized List<String> write(Booking... together) {
            if (closed && together.length > 0) {
                return List.of("the plan is closed");
            }
            var standing = new ArrayList<>(bookings.values());
            for (Booking booking : together) {
                if (booking.letter() != letter) {
                    return List.of(booking + ": she has written again since her letter was read");
                }
                List<String> reasons = Rules.against(booking, standing, letter.party());
                if (!reasons.isEmpty()) {
                    return reasons;
                }
                standing.add(booking);
            }
            standing.forEach(booking -> bookings.put(booking.part(), booking));
            return List.of();
        }

        /** What was chosen for the old letter goes: code can't tell what her new words change. The form is changed here, under the lock: two letters may come together. */
        synchronized void customerWrites(String text, UnaryOperator<Party> changes) {
            if (closed) {
                throw new IllegalStateException("the plan is closed");          // 409
            }
            if (letter.version() == LETTERS) {
                throw new IllegalStateException("five letters a plan");         // 409
            }
            letter = letter.followedBy(text, changes.apply(letter.party()));    // a form that can't be: 400, and nothing has changed
            bookings.clear();
        }

        /** The end, unless she has written since this letter was read. */
        synchronized boolean close(Letter planned) {
            if (planned == letter) {
                closed = true;
            }
            return planned == letter;
        }

        /** The end, whatever happened. */
        synchronized Snapshot end() { closed = true; return read(); }
    }

    /** Pure code, and all of it looks at what stands there now. */
    static final class Rules {
        static List<String> against(Booking booking, Collection<Booking> standing, Party party) {
            Entry entry = booking.entry();
            Room room = booking.room();
            if (!entry.equals(CATALOGUE.get(entry.id()))) {
                return List.of("that isn't in the catalogue");
            }
            var no = new ArrayList<String>();
            int left = party.budget();
            for (Booking other : standing) {
                if (other.part() == booking.part()) {
                    no.add("%s is booked already: %s".formatted(name(booking.part()), other));
                } else if (booking.clashesWith(other)) {
                    no.add("%s is taken: %s".formatted(room, other));
                }
                left -= other.price();
            }
            if (booking.price() > left) {
                no.add("it costs £%d, and £%d is left".formatted(booking.price(), left));
            }
            if (booking.start() < party.opens() || booking.start() >= party.ends() || booking.end() > party.ends()) {
                no.add("the party is from %d:00 to %d:00".formatted(party.opens(), party.ends()));
            }
            if (booking.end() > room.closes) no.add("%s closes at %d:00".formatted(room, room.closes));
            if (party.guests() > room.guests) no.add("%s holds %d guests".formatted(room, room.guests));
            if (entry.socket() && !room.sockets) no.add("%s has no socket".formatted(room));
            if (entry.place() == Place.INDOORS && !room.indoors || entry.place() == Place.OPEN_AIR && room.indoors) no.add("%s can't be in %s".formatted(entry.name(), room));
            return no;
        }
    }

    // ── The end of a plan ─────────────────────────────────────────────

    /** A part without a booking, and why. */
    record Missing(boolean wanted, String reason) { }
    record Plan(Letter letter, List<Booking> bookings, Map<Part, Missing> missing) {
        /** For each part a booking or a reason. A booking comes first: somebody else may have made it meanwhile. */
        static Plan of(Snapshot end, Function<Part, Missing> why) {
            return new Plan(end.letter(), end.bookings(), end.open().stream().collect(Collectors.toMap(part -> part, why)));
        }
    }
    interface Planner { Plan plan(Sheet sheet); }

    /** A mistake of ours ends the plan as well, with a reason: nobody waits for a thread that has died. */
    static Plan run(Planner version, Sheet sheet) {
        try {
            return version.plan(sheet);
        } catch (Throwable mistake) {
            return Plan.of(sheet.end(), part -> new Missing(true, "the plan stopped: a mistake in the program"));
        }
    }

    /** The one place for a call that went wrong, whoever asked: a failure is an answer too. */
    static <T> T ask(Callable<T> call, Function<String, T> failed) {
        try {
            return Objects.requireNonNull(call.call());
        } catch (ModelException away) {
            return failed.apply("no answer from the model");
        } catch (LimitException used) {
            return failed.apply("the run's steps or its budget are used up");
        } catch (Throwable ours) {                                              // an Error as well: nobody else would report this part
            return failed.apply("a mistake in the program");                    // and into the log: its class and where, never its text
        }
    }

    static class ModelException extends RuntimeException { }
    static class LimitException extends RuntimeException { }

    // ── The team: side by side, or one after the other ────────────────

    /** What an agent came back with: a booking, and what its part needs at least; or none, and why. {@code waits}: its turn isn't over, or only money that is kept for others stood in the way. */
    record Answer(boolean wanted, Booking booking, int atLeast, String reason, boolean waits) {
        static final Answer NOT_ASKED = new Answer(true, null, 0, "not asked yet", true);
        static Answer chosen(Booking booking, int atLeast) { return new Answer(true, booking, atLeast, "not handed in yet", true); }
        static Answer none(String reason) { return new Answer(true, null, 0, reason, false); }
        static Answer notWanted() { return new Answer(false, null, 0, "not wanted", false); }
        Answer waiting() { return new Answer(wanted, booking, atLeast, reason, true); }
    }
    /** One part, one reading of the sheet, and the money that isn't offered because others need it. */
    interface Agent { Answer answer(Part part, Snapshot read, int kept) throws Exception; }

    static final class Team implements Planner {
        private final Agent agent;
        private final boolean sideBySide;
        private final Consumer<String> onTheWay;
        Team(Agent agent, boolean sideBySide, Consumer<String> onTheWay) { this.agent = agent; this.sideBySide = sideBySide; this.onTheWay = onTheWay; }
        Team(Agent agent, boolean sideBySide) { this(agent, sideBySide, line -> { }); }

        @Override public Plan plan(Sheet sheet) {
            while (true) {                                                      // she may write again and again: the run's step cap ends that
                Snapshot before = sheet.read();
                Map<Part, Answer> last = round(before, sheet);
                if (sheet.close(before.letter())) {
                    return Plan.of(sheet.read(), part -> new Missing(last.get(part).wanted(), last.get(part).reason()));
                }
            }
        }

        /** A round belongs to one letter. Money is kept for a part until it is booked, not wanted or given up; whoever had to wait gets another turn. */
        private Map<Part, Answer> round(Snapshot before, Sheet sheet) {
            Map<Part, Answer> last = sideBySide ? askAll(before) : new LinkedHashMap<>();
            if (!sideBySide) before.open().forEach(part -> last.put(part, Answer.NOT_ASKED));
            Map<Part, Integer> keep = keepFor(last, before.letter().party());
            while (last.values().stream().anyMatch(Answer::waits)) {
                int estimates = keep.size();
                last.replaceAll((part, answer) -> {
                    if (!answer.waits()) return answer;
                    Integer own = keep.remove(part);
                    Answer end = turn(part, answer, before.letter(), keep, sheet);
                    if (end.waits() && own != null) keep.put(part, own);
                    return end;
                });
                if (keep.size() == estimates) keep.clear();                     // nobody got any further: from now on nothing is kept
            }
            return last;
        }

        /** One part's turn: at most three looks at the sheet. It ends booked, or open with a reason, or it waits for money that is kept for others. */
        private Answer turn(Part part, Answer answer, Letter letter, Map<Part, Integer> keep, Sheet sheet) {
            int kept = sum(keep);
            for (int look = 1; look <= 3; look++) {
                Snapshot now = sheet.read();
                if (now.letter() != letter || now.has(part)) {
                    return Answer.none("not looked at any more");              // she wrote, or it is booked
                }
                if (answer.booking() == null) {
                    answer = consult(part, now, answer, kept);
                    if (answer.booking() == null) {
                        return answer;
                    }
                }
                int free = sheet.read().left() - kept;
                if (kept > 0 && answer.booking().price() > free) {             // only an estimate says no: never for good
                    onTheWay.accept(whyItWaits(part, answer.booking(), free + kept, keep));
                    if (answer.atLeast() > free || look == 3) {
                        return answer.waiting();                                // until everybody has had a turn
                    }
                    answer = Answer.none("too dear for now");
                    continue;
                }
                List<String> no = sheet.write(answer.booking());
                if (no.isEmpty()) {
                    return Answer.none("booked");
                }
                onTheWay.accept("%s refused: %s".formatted(name(part), String.join("; ", no)));
                answer = Answer.none(String.join("; ", no));
            }
            return answer;
        }

        /** At first an agent is offered everything, since the others may not be wanted. After that, not the money that is kept for them. */
        private Answer consult(Part part, Snapshot now, Answer before, int kept) {
            if (before == Answer.NOT_ASKED) {
                return ask(() -> agent.answer(part, now, 0), Answer::none);
            }
            Answer answer = ask(() -> agent.answer(part, now, kept), Answer::none);
            if (!answer.wanted()) {
                answer = Answer.none("nothing that is left suits her");         // she did want it a moment ago
            }
            return answer.booking() == null && kept > 0 ? answer.waiting() : answer;
        }
        private static String whyItWaits(Part part, Booking booking, int left, Map<Part, Integer> keep) {
            String others = keep.keySet().stream().map(Sketch::name).collect(Collectors.joining(" and "));
            return "%s waits: %s costs £%d; £%d is left, and £%d of it is kept for %s".formatted(name(part), booking, booking.price(), left, sum(keep), others);
        }

        /** In the order in which they come back. */
        private Map<Part, Answer> askAll(Snapshot read) {
            var answers = Collections.synchronizedMap(new LinkedHashMap<Part, Answer>());
            try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
                for (Part part : read.open()) {
                    threads.submit(() -> answers.put(part, ask(() -> agent.answer(part, read, 0), Answer::none)));
                }
            }
            return answers;
        }

        /** An estimate: the cheapest entry that has what the agent wrote down. If it wasn't asked yet: the cheapest of its catalogue. */
        private static Map<Part, Integer> keepFor(Map<Part, Answer> answers, Party party) {
            var keep = new EnumMap<Part, Integer>(Part.class);
            answers.forEach((part, answer) -> {
                if (answer == Answer.NOT_ASKED) keep.put(part, cheapest(part, party));
                else if (answer.waits()) keep.put(part, answer.atLeast());
            });
            return keep;
        }
        private static int sum(Map<Part, Integer> keep) { return keep.values().stream().mapToInt(Integer::intValue).sum(); }
    }

    // ── The rival: one model reads the letter, code does the choosing ──

    /** What the model wrote down, and the letter that it had read. {@code order}: nothing, or two parts, the first over before the second starts. */
    record Needs(Letter letter, Set<Part> wanted, Predicate<Booking> fits, List<Part> order, String ifNothingFits) {
        static Needs unread(Letter letter, String why) { return new Needs(letter, EnumSet.allOf(Part.class), booking -> false, List.of(), why); }
    }
    interface Reader { Needs read(Letter letter) throws Exception; }

    static final class OneReader implements Planner {
        private final Reader model;
        private final Consumer<String> onTheWay;
        OneReader(Reader model, Consumer<String> onTheWay) { this.model = model; this.onTheWay = onTheWay; }
        OneReader(Reader model) { this(model, line -> { }); }

        @Override public Plan plan(Sheet sheet) {
            while (true) {
                Letter letter = sheet.read().letter();
                // seconds: she may write again meanwhile
                Needs needs = ask(() -> model.read(letter), why -> Needs.unread(letter, why));
                // around whatever others have booked by now
                Found found = PlanSearch.around(sheet.read().bookings(), needs);
                List<String> no = sheet.write(found.bookings());
                if (no.isEmpty() && sheet.close(letter)) {
                    return Plan.of(sheet.read(), found.missing()::get);
                }
                onTheWay.accept(no.isEmpty() ? "she has written again" : "refused: " + String.join("; ", no));
            }
        }
    }

    record Found(Booking[] bookings, Map<Part, Missing> missing) { }

    /** Part by part, and one step back when a part finds no place. */
    static final class PlanSearch {
        private final Needs needs;
        private PlanSearch(Needs needs) { this.needs = needs; }

        /** A part that nothing suits is left open, and the others are planned. If the others can't be had together, none of them is. */
        static Found around(List<Booking> standing, Needs needs) {
            var options = new EnumMap<Part, List<Booking>>(Part.class);
            var missing = new EnumMap<Part, Missing>(Part.class);
            for (Part part : Part.values()) {
                if (standing.stream().anyMatch(booking -> booking.part() == part)) continue;
                List<Booking> has = everywhere(part, needs.letter()).filter(needs.fits()).toList();
                List<Booking> suits = has.stream().filter(booking -> Rules.against(booking, standing, needs.letter().party()).isEmpty()).toList();
                if (!needs.wanted().contains(part)) missing.put(part, new Missing(false, "not wanted"));
                else if (suits.isEmpty()) missing.put(part, new Missing(true, has.isEmpty() ? needs.ifNothingFits() : "what suits her is too dear, or finds no free place"));
                else options.put(part, suits);
            }
            var search = new PlanSearch(needs);
            var plan = new ArrayList<>(standing);
            if (!search.extend(plan, List.copyOf(options.values()))) {
                options.keySet().forEach(part -> missing.put(part, new Missing(true, "each part can be had, but not all of them together")));
            }
            plan.removeAll(standing);
            return new Found(plan.toArray(Booking[]::new), missing);
        }

        private boolean extend(List<Booking> plan, List<List<Booking>> open) {
            if (open.isEmpty()) {
                return true;
            }
            for (Booking next : open.getFirst()) {
                if (!inOrder(plan, next) || !Rules.against(next, plan, needs.letter().party()).isEmpty()) {
                    continue;
                }
                plan.add(next);
                if (extend(plan, open.subList(1, open.size()))) {
                    return true;
                }
                plan.removeLast();                                              // a step back
            }
            return false;
        }

        private boolean inOrder(List<Booking> plan, Booking next) {
            if (needs.order().isEmpty()) return true;
            Part first = needs.order().getFirst(), then = needs.order().getLast();
            return plan.stream().noneMatch(other -> next.part() == first && other.part() == then && next.end() > other.start()
                    || next.part() == then && other.part() == first && other.end() > next.start());
        }

        private static Stream<Booking> everywhere(Part part, Letter letter) {
            return CATALOGUE.values().stream().filter(entry -> entry.part() == part).flatMap(entry -> Arrays.stream(Room.values())
                    .flatMap(room -> IntStream.range(letter.party().opens(), letter.party().ends()).mapToObj(hour -> new Booking(letter, entry, room, hour, "by the search"))));
        }
    }

    // ── Without the fix ───────────────────────────────────────────────

    /** Thread-safe, and that doesn't help. */
    static final class SharedMap {
        private final Map<String, Booking> diary = new ConcurrentHashMap<>();
        void book(Booking booking) { IntStream.range(booking.start(), booking.end()).forEach(hour -> diary.put(booking.room() + " " + hour, booking)); }
        Collection<Booking> diary() { return Set.copyOf(diary.values()); }
    }
    /** One reader without the check: when it books, its letter may be an old one. */
    static void staleReader(SharedMap map, Letter letter, Reader model) {
        Needs needs = ask(() -> model.read(letter), why -> Needs.unread(letter, why)); // seconds: she may write again meanwhile
        for (Booking booking : PlanSearch.around(List.of(), needs).bookings()) map.book(booking);
    }

    // ── What a model wrote, on a page of ours ─────────────────────────

    /** Her words, or an agent's: one line, in quotes that it can't close, cut to length. Every line without them is written by code. */
    static String quoted(String words) {
        String line = words.replaceAll("[\\p{C}\\p{Z}\\s]+", " ").replaceAll("[\"\\p{Pi}\\p{Pf}\u201e\uff02]", "'").strip();
        return '"' + (line.codePointCount(0, line.length()) > 80 ? line.substring(0, line.offsetByCodePoints(0, 80)) + "..." : line) + '"';
    }
}
