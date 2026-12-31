import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

/**
 * The sheet of the plan, tried without a model: forced races first, then random histories, judged by an oracle that shares no code with it.
 * java Sketch.java [break]   break: overwrite, outside-lock, equal-hours, no-budget, nothing-left, no-version, blind-close, open-end
 */
public class Sketch {
    static String broken = "none";
    static boolean broken(String what) { return broken.equals(what); }

    enum Part { MUSIC, SUPPER, GAMES }
    enum Room {
        MILL_FLOOR(120, true, true, 23), LOFT(45, true, true, 23), YARD(150, false, false, 21);
        final int guests; final boolean sockets, indoors; final int closes;
        Room(int guests, boolean sockets, boolean indoors, int closes) { this.guests = guests; this.sockets = sockets; this.indoors = indoors; this.closes = closes; }
    }
    enum Place { ANYWHERE, INDOORS, OPEN_AIR }
    /** What the form says. Code can check all of it. */
    record Party(int guests, int opens, int ends, int budget) { }
    /** What Tamsin wrote, and the form. A higher version whenever she writes again. Only a model can read the text. */
    record Letter(int version, String text, Party party) { }
    record Entry(String id, Part part, String name, int fee, int perGuest, int hours, boolean socket, Place place) {
        int price(Party party) { return fee + perGuest * party.guests; }
    }
    record Booking(Entry entry, Room room, int start) {
        int end() { return start + entry.hours; }
        boolean clashesWith(Booking other) {
            if (broken("equal-hours")) return room == other.room && start == other.start;
            return room == other.room && start < other.end() && other.start < end();
        }
        String text() { return "%s (%s), %s, %d:00 to %d:00".formatted(entry.name, entry.part.name().toLowerCase(), room, start, end()); }
    }

    /** One party's plan. Every write goes through {@link #write}, whoever writes. The lock is never held while a model thinks. */
    static final class Sheet {
        private final Map<Part, Booking> bookings = new EnumMap<>(Part.class);
        private final Map<Part, Integer> open = new EnumMap<>(Part.class);      // neither booked nor declined: this much money stays for it
        private Letter letter;
        private boolean closed;

        Sheet(Letter letter) { this.letter = letter; allOpen(); }
        private void allOpen() { for (Part p : Part.values()) open.put(p, cheapest(p, letter.party)); }

        /** What somebody read, and when. Only {@link #read} makes one. */
        static final class Snapshot {
            private final Letter letter;
            private final List<Booking> bookings;
            private Snapshot(Letter letter, Collection<Booking> bookings) { this.letter = letter; this.bookings = List.copyOf(bookings); }
            Letter letter() { return letter; }
            List<Booking> bookings() { return bookings; }
        }

        synchronized Snapshot read() { return new Snapshot(letter, bookings.values()); }

        /** Books it and answers with nothing, or books nothing and answers with every reason why not. */
        List<String> write(Snapshot basedOn, Booking booking) {
            if (broken("outside-lock")) {
                List<String> no = reasons(basedOn, booking);
                if (no.isEmpty()) { Thread.yield(); synchronized (this) { bookings.put(booking.entry.part, booking); open.remove(booking.entry.part); } }
                return no;
            }
            synchronized (this) {
                List<String> no = reasons(basedOn, booking);
                if (no.isEmpty()) { bookings.put(booking.entry.part, booking); open.remove(booking.entry.part); }
                return no;
            }
        }

        private synchronized List<String> reasons(Snapshot basedOn, Booking booking) {
            if (closed && !broken("open-end")) return List.of("the plan is closed");
            if (basedOn.letter.version != letter.version && !broken("no-version")) return List.of("the customer has written again since you read her letter");
            return Rules.against(booking, bookings.values(), open, letter.party);
        }

        /** What each agent says that its part needs at least. If all that is too much together, the cheapest entry of each part has to do. */
        synchronized void leaveFor(Snapshot basedOn, Map<Part, Integer> needed) {
            if (basedOn.letter.version != letter.version) return;
            int sum = 0; for (Part p : open.keySet()) sum += needed.getOrDefault(p, open.get(p));
            if (sum <= letter.party.budget) open.replaceAll((p, cheapest) -> needed.getOrDefault(p, cheapest));
        }

        /** She doesn't want this part: nothing has to be left for it. */
        synchronized void notWanted(Snapshot basedOn, Part part) { if (basedOn.letter.version == letter.version) open.remove(part); }

        /** What was chosen for the old letter goes: code can't tell what her new words change. */
        synchronized void customerWrites(String text, Party party) {
            if (closed) throw new IllegalStateException("the plan is closed");
            letter = new Letter(letter.version + 1, letter.text + "\n\nThe customer writes again, later: " + text, party);
            if (!broken("no-version")) { bookings.clear(); allOpen(); }
        }

        /** The end, unless she has written since {@code basedOn} was read. */
        synchronized boolean close(Snapshot basedOn) {
            closed = basedOn.letter.version == letter.version || broken("blind-close");
            return closed;
        }
    }

    /** Pure code, and all of it looks at what stands there now. */
    static final class Rules {
        static List<String> against(Booking b, Collection<Booking> standing, Map<Part, Integer> open, Party party) {
            var no = new ArrayList<String>();
            int left = party.budget;
            for (Booking other : standing) {
                if (other.entry.part == b.entry.part && !broken("overwrite")) no.add("%s is booked already: %s".formatted(b.entry.part.name().toLowerCase(), other.text()));
                if (other.entry.part == b.entry.part) continue;
                if (b.clashesWith(other)) no.add("%s is taken: %s".formatted(b.room, other.text()));
                left -= other.entry.price(party);
            }
            for (Part part : open.keySet()) if (part != b.entry.part && !broken("nothing-left")) left -= open.get(part);
            if (b.entry.price(party) > left && !broken("no-budget")) no.add("it costs £%d, and £%d is left for it%s".formatted(b.entry.price(party), left, open.size() > 1 ? ", with enough for the parts that aren't booked yet" : ""));
            if (b.start < party.opens || b.end() > party.ends) no.add("the party is from %d:00 to %d:00".formatted(party.opens, party.ends));
            if (b.end() > b.room.closes) no.add("%s closes at %d:00".formatted(b.room, b.room.closes));
            if (party.guests > b.room.guests) no.add("%s holds %d guests".formatted(b.room, b.room.guests));
            if (b.entry.socket && !b.room.sockets) no.add("%s has no socket".formatted(b.room));
            if (b.entry.place == Place.INDOORS && !b.room.indoors || b.entry.place == Place.OPEN_AIR && b.room.indoors) no.add("%s can't be in %s".formatted(b.entry.name, b.room));
            return no;
        }
    }

    static int cheapest(Part part, Party party) { return ALL.stream().filter(e -> e.part == part).mapToInt(e -> e.price(party)).min().orElse(0); }

    // ── Who writes ────────────────────────────────────────────────────

    static final int READINGS = 3;
    /** What an agent came back with: nothing, if she doesn't want the part or nothing on offer has what she needs. */
    record Answer(boolean wanted, int needsAtLeast, Booking booking) { }
    static final Answer NO_ANSWER = new Answer(true, 0, null);                 // the call failed or took too long: this part stays open, the others go on
    /** Stands in for a model: one part, one reading of the sheet. */
    interface Agent { Answer answer(Part part, Sheet.Snapshot read) throws Exception; }

    /** Side by side, every agent reads the same sheet first; one after the other, each reads what the ones before it have booked. The writing is the same. */
    static Sheet.Snapshot plan(Sheet sheet, Agent agent, boolean sideBySide) throws Exception {
        while (true) {                                                        // every round asks a model, or closes: the run's step cap ends it
            Sheet.Snapshot before = sheet.read();
            List<Part> open = Arrays.stream(Part.values()).filter(part -> before.bookings().stream().noneMatch(b -> b.entry.part == part)).toList();
            Map<Part, Answer> first = sideBySide ? askAll(open, before, agent) : Map.of();
            sheet.leaveFor(before, needs(first));
            for (Part part : sideBySide ? first.keySet() : open) untilItStands(part, before, first.get(part), sheet, agent);
            if (sheet.close(before)) return sheet.read();
        }
    }

    /** In the order in which they come back. */
    static Map<Part, Answer> askAll(List<Part> parts, Sheet.Snapshot read, Agent agent) throws Exception {
        var answers = Collections.synchronizedMap(new LinkedHashMap<Part, Answer>());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Part part : parts) pool.submit(() -> { try { answers.put(part, agent.answer(part, read)); } catch (Exception e) { answers.put(part, NO_ANSWER); } });
        }
        return answers;
    }
    static Map<Part, Integer> needs(Map<Part, Answer> answers) {
        var needs = new EnumMap<Part, Integer>(Part.class); answers.forEach((part, a) -> needs.put(part, a.wanted ? a.needsAtLeast : 0)); return needs;
    }

    static List<String> untilItStands(Part part, Sheet.Snapshot read, Answer answer, Sheet sheet, Agent agent) throws Exception {
        List<String> refused = List.of();
        for (int reading = 1; reading <= READINGS; reading++) {
            if (answer == null) { read = sheet.read(); try { answer = agent.answer(part, read); } catch (Exception e) { answer = NO_ANSWER; } }
            if (!answer.wanted) { sheet.notWanted(read, part); return List.of("not wanted"); }
            if (answer.booking == null) return List.of("nothing on offer has all that she needs");
            refused = sheet.write(read, answer.booking);
            if (refused.isEmpty()) return refused;
            answer = null;                                                    // look again
        }
        return refused;
    }

    // ── The rival: one model reads the letter, code does the choosing ──

    /** What the model wrote down. {@code fits}: may this booking serve the part, by itself? {@code before}: one part is over before the other starts. */
    record Needs(List<Part> wanted, Predicate<Booking> fits, List<Part[]> before) { }

    static Sheet.Snapshot oneReader(Sheet sheet, Function<Letter, Needs> model) {
        while (true) {
            Sheet.Snapshot read = sheet.read();
            Needs needs = model.apply(read.letter());                         // the only call: seconds
            List<Booking> standing = sheet.read().bookings();                 // looked at after the model has answered: whatever others booked meanwhile
            List<Part> left = needs.wanted().stream().filter(part -> standing.stream().noneMatch(b -> b.entry.part == part)).toList();
            Optional<List<Booking>> plan = search(left, standing, needs, read.letter().party());
            for (Part part : Part.values()) if (!needs.wanted().contains(part)) sheet.notWanted(read, part);
            boolean stands = plan.orElse(standing).stream().filter(b -> !standing.contains(b)).allMatch(b -> sheet.write(read, b).isEmpty());
            if (stands && sheet.close(read)) return sheet.read();
        }
    }

    /** Part by part, and one step back when a part finds no place. Empty: there is no such plan. */
    static Optional<List<Booking>> search(List<Part> left, List<Booking> chosen, Needs needs, Party party) {
        if (left.isEmpty()) return Optional.of(chosen);
        for (Booking next : placesFor(left.getFirst(), party)) {
            var plan = new ArrayList<>(chosen);
            plan.add(next);
            if (!needs.fits().test(next) || !Rules.against(next, chosen, Map.of(), party).isEmpty() || !inOrder(plan, needs)) continue;
            var found = search(left.subList(1, left.size()), plan, needs, party);
            if (found.isPresent()) return found;
        }
        return Optional.empty();
    }
    static List<Booking> placesFor(Part part, Party party) {
        var places = new ArrayList<Booking>();
        for (Entry e : ALL) if (e.part == part) for (Room room : Room.values()) for (int h = party.opens; h < party.ends; h++) places.add(new Booking(e, room, h));
        return places;
    }
    static boolean inOrder(List<Booking> plan, Needs needs) {
        for (Part[] pair : needs.before()) for (Booking a : plan) for (Booking b : plan) if (a.entry.part == pair[0] && b.entry.part == pair[1] && a.end() > b.start) return false;
        return true;
    }

    static void rival() {
        var reads = new ArrayList<Integer>(); var sheet = new Sheet(new Letter(1, "sixty", SIXTY));
        var end = oneReader(sheet, letter -> {
            reads.add(letter.version());
            if (reads.size() == 1) sheet.customerWrites("no gluten, please", SIXTY);       // while the model reads
            boolean gluten = letter.text().contains("gluten");
            return new Needs(List.of(Part.SUPPER, Part.MUSIC, Part.GAMES), b -> !gluten || !b.entry.name.equals("Hob and Ladle"), List.of());
        });
        check("one reader, and she writes while it reads: it reads twice, and the old supper isn't booked", reads.equals(List.of(1, 2)) && end.bookings().size() == 3 && end.bookings().stream().noneMatch(b -> b.entry == HOB));
        var walts = new Booking(TIN_LARKS, Room.MILL_FLOOR, 17); var calls = new AtomicInteger(); var second = new Sheet(new Letter(1, "sixty", SIXTY));
        var around = oneReader(second, letter -> { calls.incrementAndGet(); second.write(second.read(), walts); return new Needs(List.of(Part.SUPPER, Part.MUSIC, Part.GAMES), b -> true, List.of()); });
        check("a person at the counter books the band while it reads: one call, and supper and games go around it", calls.get() == 1 && around.bookings().size() == 3 && around.bookings().contains(walts));
        var r = new Random(5); int wrong = 0, none = 0;                       // the search against every combination there is
        for (int i = 0; i < 300; i++) {
            var party = new Party(20 + r.nextInt(110), 17, 19 + r.nextInt(4), 400 + r.nextInt(2000)); long salt = r.nextLong();
            var needs = new Needs(List.of(Part.values()), b -> (Objects.hash(b.entry.id, b.room.ordinal(), salt) & 7) < 3, r.nextBoolean() ? List.of() : List.<Part[]>of(new Part[] {Part.SUPPER, Part.MUSIC}));
            boolean exists = false;
            for (var m : placesFor(Part.MUSIC, party)) if (needs.fits.test(m)) for (var s : placesFor(Part.SUPPER, party)) if (needs.fits.test(s) && !exists) for (var g : placesFor(Part.GAMES, party)) if (needs.fits.test(g)) {
                var end3 = new Sheet(new Letter(1, "x", party)); var told = List.of(new Told(m, "x"), new Told(s, "x"), new Told(g, "x"));
                if ((needs.before.isEmpty() || s.end() <= m.start) && sockets(m, s, g) && judge(new Sheet.Snapshot(end3.letter, List.of(m, s, g)), "x", party, told, List.of("MUSICx", "SUPPERx", "GAMESx")).isEmpty()) { exists = true; break; }
            }
            if (!exists) none++; if (exists != search(needs.wanted, List.of(), needs, party).isPresent()) wrong++;
        }
        check("the search finds a plan exactly when there is one: 300 random needs, " + none + " without a plan, " + wrong + " wrong", wrong == 0);
    }
    /** For the comparison only: the two facts that judge() doesn't look at. */
    static boolean sockets(Booking... all) { for (Booking b : all) if (b.entry.socket && b.room == Room.YARD || b.entry.place == Place.INDOORS && b.room == Room.YARD || b.entry.place == Place.OPEN_AIR && b.room != Room.YARD) return false; return true; }

    // ── The catalogue of the filmed letter ────────────────────────────

    static final Entry TIN_LARKS = new Entry("M1", Part.MUSIC, "The Tin Larks", 480, 0, 2, true, Place.ANYWHERE);
    static final Entry ROAST = new Entry("S10", Part.SUPPER, "Roast and Co", 0, 22, 2, false, Place.INDOORS);
    static final Entry HOB = new Entry("S1", Part.SUPPER, "Hob and Ladle", 0, 14, 2, false, Place.ANYWHERE);
    static final Entry LANTERNS = new Entry("G2", Part.GAMES, "Lantern Workshop", 210, 0, 2, false, Place.ANYWHERE);
    static final Entry STORIES = new Entry("G9", Part.GAMES, "Story Corner", 80, 0, 1, false, Place.ANYWHERE);
    static final Party SIXTY = new Party(60, 17, 22, 2500), NINETY = new Party(90, 17, 22, 2500);
    static final List<Entry> ALL = new ArrayList<>(List.of(TIN_LARKS, ROAST, HOB, LANTERNS, STORIES));
    static {
        var r = new Random(1);
        for (Part p : Part.values()) for (int i = 0; i < 6; i++) ALL.add(new Entry(p + "" + i, p, p + " " + i, p == Part.SUPPER ? 0 : 100 + r.nextInt(8) * 100, p == Part.SUPPER ? 9 + r.nextInt(18) : 0, 1 + r.nextInt(2), r.nextInt(3) == 0, Place.values()[r.nextInt(3)]));
    }

    // ── Forced races: the test holds everybody where it wants them ────

    static int failed;
    static void check(String what, boolean ok) { if (!ok) failed++; System.out.println((ok ? "  ok   " : "  RED  ") + what); }

    static void forced() throws Exception {
        for (boolean musicFirst : new boolean[] {true, false}) {
            var sheet = new Sheet(new Letter(1, "sixty", SIXTY));
            var band = new Booking(TIN_LARKS, Room.MILL_FLOOR, 17); var roast = new Booking(ROAST, Room.MILL_FLOOR, 17);
            var both = sheet.read();                                          // both agents have read an empty sheet
            var first = musicFirst ? band : roast; var second = musicFirst ? roast : band;
            var a = sheet.write(both, first); var b = sheet.write(both, second);
            check("two agents, one room at 17:00, " + (musicFirst ? "music" : "supper") + " back first: one stands, the other hears why: " + b, a.isEmpty() && b.size() == 1 && b.getFirst().contains(first.entry.name) && sheet.read().bookings().equals(List.of(first)));
        }
        {
            var sheet = new Sheet(new Letter(1, "sixty", SIXTY)); var s = sheet.read();
            sheet.write(s, new Booking(TIN_LARKS, Room.MILL_FLOOR, 17));
            check("18:00 to 19:00 inside 17:00 to 19:00 is refused, 19:00 isn't", !sheet.write(s, new Booking(STORIES, Room.MILL_FLOOR, 18)).isEmpty() && sheet.write(s, new Booking(STORIES, Room.MILL_FLOOR, 19)).isEmpty());
            check("a second supper is refused, and the first one stands", sheet.write(s, new Booking(HOB, Room.YARD, 17)).isEmpty() && !sheet.write(s, new Booking(ROAST, Room.MILL_FLOOR, 20)).isEmpty() && sheet.read().bookings().contains(new Booking(HOB, Room.YARD, 17)));
        }
        {
            var tight = new Party(60, 17, 22, 1700); var sheet = new Sheet(new Letter(1, "tight", tight)); var s = sheet.read();
            check("two good bookings, together too dear: the second is refused", sheet.write(s, new Booking(ROAST, Room.MILL_FLOOR, 17)).isEmpty() && !sheet.write(s, new Booking(TIN_LARKS, Room.MILL_FLOOR, 19)).isEmpty());
        }
        {
            var tight = new Party(60, 17, 22, 1400); var s = new Sheet(new Letter(1, "tight", tight)); var roast = new Booking(ROAST, Room.MILL_FLOOR, 17);
            var no = s.write(s.read(), roast);                                // £1,320 of £1,400 would leave nothing for music and games
            s.notWanted(s.read(), Part.MUSIC); s.notWanted(s.read(), Part.GAMES);
            check("a supper that leaves nothing for the other two is refused, and stands when nobody wants them: " + no, no.size() == 1 && s.write(s.read(), roast).isEmpty());
        }
        {
            var sheet = new Sheet(new Letter(1, "sixty", SIXTY)); var read = sheet.read();
            sheet.customerWrites("nothing with gluten, please", SIXTY);       // the same numbers: only her words have changed
            check("she writes while the agent thinks, and no number changes: refused; after reading again it stands", sheet.write(read, new Booking(HOB, Room.YARD, 17)).size() == 1 && sheet.write(sheet.read(), new Booking(HOB, Room.YARD, 17)).isEmpty());
        }
        {
            var sheet = new Sheet(new Letter(1, "sixty", SIXTY)); var read = sheet.read(); sheet.write(read, new Booking(HOB, Room.YARD, 17));
            sheet.customerWrites("nothing with gluten, please", SIXTY);
            check("she writes between the last booking and the end: it doesn't close, and the old supper is gone", !sheet.close(read) && sheet.read().bookings().isEmpty());
            sheet.close(sheet.read());
            boolean told = false; try { sheet.customerWrites("one more thing", SIXTY); } catch (IllegalStateException e) { told = true; }
            check("after the end nobody books, and she is told that it's too late", !sheet.write(sheet.read(), new Booking(HOB, Room.YARD, 17)).isEmpty() && told);
        }
        {
            var sheet = new Sheet(new Letter(1, "sixty", SIXTY)); var read = sheet.read();
            sheet.customerWrites("90 of us", NINETY); sheet.customerWrites("no, 60 after all", SIXTY);
            check("60, then 90, then 60 again: the first reading is still an old one", !sheet.write(read, new Booking(HOB, Room.YARD, 17)).isEmpty());
        }
        {
            var exact = new Party(60, 17, 22, 480 + 1320); var sheet = new Sheet(new Letter(1, "exact", exact)); var s = sheet.read(); sheet.notWanted(s, Part.GAMES);
            check("the last pound may be spent", sheet.write(s, new Booking(ROAST, Room.MILL_FLOOR, 17)).isEmpty() && sheet.write(s, new Booking(TIN_LARKS, Room.MILL_FLOOR, 19)).isEmpty());
        }
        {
            var tight = new Party(60, 17, 22, 1390); var sheet = new Sheet(new Letter(1, "no games", tight)); var old = sheet.read();
            sheet.customerWrites("the children are coming after all", tight); sheet.notWanted(old, Part.GAMES); sheet.notWanted(sheet.read(), Part.MUSIC);
            check("\"not wanted\", read from the first letter, doesn't count for the second: money stays for the games", !sheet.write(sheet.read(), new Booking(ROAST, Room.MILL_FLOOR, 17)).isEmpty() && sheet.write(sheet.read(), new Booking(HOB, Room.MILL_FLOOR, 17)).isEmpty());
        }
        {
            var sheet = new Sheet(new Letter(1, "sixty", SIXTY)); var calls = new AtomicInteger();
            Agent stubborn = (part, read) -> { calls.incrementAndGet(); return new Answer(true, 100, part == Part.GAMES ? new Booking(LANTERNS, Room.LOFT, 17) : new Booking(part == Part.MUSIC ? TIN_LARKS : HOB, part == Part.MUSIC ? Room.MILL_FLOOR : Room.YARD, 17)); };
            var end = plan(sheet, stubborn, true);
            check("one agent wants the same impossible room every time: three readings, the other two stand, and the plan ends", calls.get() == 5 && end.bookings().size() == 2);
        }
        for (boolean sideBySide : new boolean[] {true, false}) {
            var sheet = new Sheet(new Letter(1, "sixty", SIXTY));
            var end = plan(sheet, (part, read) -> { if (part == Part.SUPPER) throw new java.io.IOException("away"); return new Answer(true, 100, new Booking(part == Part.MUSIC ? TIN_LARKS : LANTERNS, part == Part.MUSIC ? Room.MILL_FLOOR : Room.YARD, 17)); }, sideBySide);
            check("the supper's model is away, " + (sideBySide ? "side by side" : "one after the other") + ": supper is open, the other two stand", end.bookings().size() == 2);
        }
        for (boolean sideBySide : new boolean[] {true, false}) {              // the filmed letter: band and supper like the big room at five, and take the next free place when told
            var sheet = new Sheet(new Letter(1, "sixty", SIXTY)); var calls = new AtomicInteger();
            Agent likesTheBigRoom = (part, read) -> {
                calls.incrementAndGet(); Entry e = part == Part.MUSIC ? TIN_LARKS : part == Part.SUPPER ? ROAST : LANTERNS;
                for (int h = 17; h < 21; h++) for (Room room : part == Part.GAMES ? List.of(Room.YARD) : List.of(Room.MILL_FLOOR, Room.YARD)) { var b = new Booking(e, room, h); if (Rules.against(b, read.bookings(), Map.of(), read.letter().party()).isEmpty()) return new Answer(true, e.price(SIXTY), b); }
                return new Answer(true, 0, null);
            };
            var end = plan(sheet, likesTheBigRoom, sideBySide);
            check((sideBySide ? "side by side: " : "one after the other: ") + calls + " calls, three bookings, no room twice", end.bookings().size() == 3 && calls.get() == (sideBySide ? 4 : 3));
        }
        {
            var sheet = new Sheet(new Letter(1, "sixty", SIXTY)); var wrote = new AtomicBoolean();
            var end = plan(sheet, (part, read) -> {
                if (part == Part.GAMES && wrote.compareAndSet(false, true)) sheet.customerWrites("no games after all", SIXTY);   // while the last agent thinks
                if (part == Part.GAMES && read.letter().version() == 2) return new Answer(false, 0, null);
                return new Answer(true, 100, new Booking(part == Part.MUSIC ? TIN_LARKS : part == Part.SUPPER ? HOB : LANTERNS, part == Part.MUSIC ? Room.MILL_FLOOR : Room.YARD, 17 + 2 * part.ordinal() % 4)); }, false);
            check("she writes while the third agent thinks: the two that were booked are planned again from both messages", end.letter().version() == 2 && end.bookings().size() == 2);
        }
        int bothStood = 0;
        for (int i = 0; i < 5_000; i++) {                                     // two real threads, let go together
            var sheet = new Sheet(new Letter(1, "sixty", SIXTY)); var s = sheet.read(); var go = new CyclicBarrier(2); var yes = new AtomicInteger();
            try (var pool = Executors.newFixedThreadPool(2)) { for (var b : List.of(new Booking(TIN_LARKS, Room.MILL_FLOOR, 17), new Booking(ROAST, Room.MILL_FLOOR, 17))) pool.submit(() -> { go.await(); if (sheet.write(s, b).isEmpty()) yes.incrementAndGet(); return null; }); }
            if (yes.get() != 1) bothStood++;
        }
        check("two threads at the same moment, 5,000 times: exactly one is booked (" + bothStood + " times not)", bothStood == 0);
    }

    // ── Random histories, and what a finished plan has to be, in plain words ──

    /** What the world saw: who was told "booked", and which text that writer had in front of it. Kept outside the sheet. */
    static final class Told { final Booking booking; final String wordsRead; Told(Booking b, String w) { booking = b; wordsRead = w; } } // no record: two equal choices are two notes

    static List<String> judge(Sheet.Snapshot end, String lastWords, Party lastForm, Collection<Told> told, Collection<String> looked) {
        var bad = new ArrayList<String>();
        for (Part part : Part.values()) if (!looked.contains(part + lastWords)) bad.add("nobody looked at her last words for one of the parts");
        for (Room room : Room.values()) for (int hour = 0; hour < 24; hour++) {
            int h = hour; long things = end.bookings().stream().filter(b -> b.room == room && b.start <= h && h < b.start + b.entry.hours).count();
            if (things > 1) bad.add("two things in one room at one hour");
            if (things > 0 && (hour < lastForm.opens || hour >= lastForm.ends || hour >= room.closes || lastForm.guests > room.guests)) bad.add("something where or when it can't be");
        }
        int bill = 0; for (Booking b : end.bookings()) bill += b.entry.fee + b.entry.perGuest * lastForm.guests;
        if (bill > lastForm.budget) bad.add("she would pay more than she has");
        for (Part part : Part.values()) if (end.bookings().stream().noneMatch(b -> b.entry.part == part)) {
            int left = lastForm.budget - bill; if (ALL.stream().noneMatch(e -> e.part == part && e.fee + e.perGuest * lastForm.guests <= left)) bad.add("a part is open, and there is no money for any of its entries");
        }
        for (Booking b : end.bookings()) if (told.stream().noneMatch(t -> t.booking == b && t.wordsRead.equals(lastWords))) bad.add("planned by somebody who hadn't read her last words");
        for (Told t : told) if (t.wordsRead.equals(lastWords) && end.bookings().stream().noneMatch(b -> b == t.booking)) bad.add("somebody was told \"booked\", and it isn't there");
        return bad;
    }

    static void histories(int runs) throws Exception {
        var found = new TreeMap<String, Integer>(); var refused = new AtomicInteger(); int complete = 0, wroteAgain = 0, tooLate = 0;
        for (int n = 0; n < runs; n++) {
            int seed = n; var sheet = new Sheet(new Letter(1, "first", new Party(60, 17, 22, 1800))); var told = new ConcurrentLinkedQueue<Told>(); var words = new AtomicReference<>("first"); var form = new AtomicReference<>(sheet.read().letter().party()); var late = new AtomicBoolean();
            Agent random = (part, read) -> {
                var r = ThreadLocalRandom.current(); Thread.sleep(0, r.nextInt(300_000));
                var mine = ALL.stream().filter(e -> e.part == part).toList();
                return new Answer(true, 0, new Booking(mine.get(r.nextInt(mine.size())), Room.values()[r.nextInt(3)], 17 + r.nextInt(5)));
            };
            var looked = ConcurrentHashMap.<String>newKeySet();
            Thread walt = Thread.startVirtualThread(() -> {                   // a person at the counter, whom nobody planned with
                if (seed % 4 < 2) return;
                try { var read = sheet.read(); var b = random.answer(Part.values()[seed % 3], read).booking; var note = new Told(b, read.letter().text()); told.add(note); looked.add(b.entry.part + note.wordsRead); if (!sheet.write(read, b).isEmpty()) told.remove(note); } catch (Exception e) { }
            });
            Thread customer = Thread.startVirtualThread(() -> {
                try { for (int k = 0; k < seed % 3; k++) {
                    Thread.sleep(0, ThreadLocalRandom.current().nextInt(900_000));
                    Party next = k == 0 && seed % 2 == 0 ? new Party(100, 17, 21, 1800) : form.get();   // new numbers, or only new words
                    sheet.customerWrites("and " + k, next); words.set(sheet.read().letter().text()); form.set(next); }
                } catch (IllegalStateException closed) { late.set(true); } catch (InterruptedException e) { }
            });
            Sheet.Snapshot end = null;
            for (int round = 0; end == null; round++) {                       // harder than plan(): all of them write at once, with a note of who was told what
                Sheet.Snapshot before = sheet.read();
                try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                    for (Part part : Part.values()) if (before.bookings().stream().noneMatch(b -> b.entry.part == part)) pool.submit(() -> {
                        for (int i = 0; i < 6; i++) { var read = sheet.read(); var b = random.answer(part, read).booking; var note = new Told(b, read.letter().text()); told.add(note); looked.add(part + note.wordsRead); if (sheet.write(read, b).isEmpty()) return null; told.remove(note); refused.incrementAndGet(); }
                        return null; });
                }
                if (sheet.close(before)) end = sheet.read();
            }
            customer.join(); walt.join();
            sheet.write(sheet.read(), new Booking(STORIES, Room.LOFT, 17)); sheet.write(end, new Booking(HOB, Room.YARD, 19));   // two that come after the end
            if (!Set.copyOf(sheet.read().bookings()).equals(Set.copyOf(end.bookings()))) found.merge("changed after the end", 1, Integer::sum);
            if (!sheet.read().letter().text().equals(end.letter().text())) found.merge("she wrote, and the finished plan doesn't know", 1, Integer::sum);
            for (String b : new HashSet<>(judge(end, words.get(), form.get(), told, looked))) found.merge(b, 1, Integer::sum);
            if (end.bookings().size() == 3) complete++; if (end.letter().version > 1) wroteAgain++; if (late.get()) tooLate++;
        }
        System.out.printf("  %d histories: %d refusals, %d complete plans, in %d she wrote again in time, in %d too late; wrong: %s%n", runs, refused.get(), complete, wroteAgain, tooLate, found.isEmpty() ? "nothing" : found);
        if (!found.isEmpty()) failed++;
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) broken = args[0];
        System.out.println("== " + broken); forced(); rival(); histories(args.length > 1 ? Integer.parseInt(args[1]) : 4_000);
        System.out.println(failed == 0 ? "  all green" : "  red: " + failed);
    }
}
