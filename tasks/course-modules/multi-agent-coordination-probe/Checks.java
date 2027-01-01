import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import java.util.stream.*;

/**
 * Tries Sketch.java without a model: forced orders first, then random histories through the real loops of all three versions, with letters, a person at the counter and failed calls.
 * java Checks.java [histories a version and setting]      The judge uses none of Sketch's rules: it walks every room by quarter hours and adds the bill up from its own copy of the prices.
 */
public class Checks {
    static final Sketch.Part S = Sketch.Part.SUPPER, G = Sketch.Part.GAMES, M = Sketch.Part.MUSIC;
    static final Sketch.Room MILL = Sketch.Room.MILL_FLOOR, LOFT = Sketch.Room.LOFT, YARD = Sketch.Room.YARD;
    static final Sketch.Party SIXTY = new Sketch.Party(60, 17, 22, 2500);

    static int failed, checked;
    static void check(String what, boolean ok) { checked++; if (!ok) failed++; System.out.println((ok ? "  ok   " : "  RED  ") + what); }
    /** One forced case. A break may make it throw or hang: red as well, and the next one runs. */
    static void check(String what, Callable<Boolean> test) {
        var one = new FutureTask<>(test); var thread = new Thread(one); thread.setDaemon(true); thread.start();
        try { check(what, one.get(8, TimeUnit.SECONDS)); } catch (Exception e) { check(what + "   [" + (e.getCause() == null ? e : e.getCause()).getClass().getSimpleName() + "]", false); }
    }

    // ── Things to write tests with ────────────────────────────────────

    static Sketch.Entry entry(String id, Sketch.Part part, int fee, int hours) { return new Sketch.Entry(id, part, id, fee, 0, hours, false, Sketch.Place.ANYWHERE); }
    static final Sketch.Entry TIN = new Sketch.Entry("M1", M, "The Tin Larks", 480, 0, 2, true, Sketch.Place.ANYWHERE), ROAST = new Sketch.Entry("S10", S, "Roast and Co", 0, 22, 2, false, Sketch.Place.INDOORS),
            HOB = new Sketch.Entry("S1", S, "Hob and Ladle", 0, 14, 2, false, Sketch.Place.ANYWHERE), CURRY = new Sketch.Entry("S4", S, "Saffron Lane", 0, 19, 2, false, Sketch.Place.INDOORS),
            LANTERNS = new Sketch.Entry("G2", G, "Lantern Workshop", 210, 0, 2, false, Sketch.Place.ANYWHERE), STORIES = new Sketch.Entry("G9", G, "Story Corner", 80, 0, 1, false, Sketch.Place.ANYWHERE), CHOIR = new Sketch.Entry("M11", M, "Kitchen Table Choir", 150, 0, 1, false, Sketch.Place.ANYWHERE);
    static void world(Sketch.Entry... entries) { Sketch.CATALOGUE.clear(); for (var e : entries) Sketch.CATALOGUE.put(e.id(), e); }
    static void filmed() { world(TIN, CHOIR, ROAST, HOB, CURRY, LANTERNS, STORIES); }
    static Sketch.Booking book(Sketch.Snapshot read, Sketch.Entry e, Sketch.Room room, int hour) { return new Sketch.Booking(read.letter(), e, room, hour, ""); }
    static Sketch.Answer take(Sketch.Snapshot read, Sketch.Entry e, Sketch.Room room, int hour) { return Sketch.Answer.chosen(book(read, e, room, hour), e.price(read.letter().party())); }
    static List<Sketch.Entry> entries(Sketch.Plan plan) { return plan.bookings().stream().map(Sketch.Booking::entry).toList(); }
    static boolean booked(Sketch.Plan plan, Sketch.Entry... all) { return plan.bookings().size() == all.length && entries(plan).containsAll(List.of(all)); }
    static boolean open(Sketch.Plan plan, Sketch.Part part, String reason) { var m = plan.missing().get(part); return m != null && m.wanted() && m.reason().contains(reason); }
    static boolean notWanted(Sketch.Plan plan, Sketch.Part part) { var m = plan.missing().get(part); return m != null && !m.wanted(); }
    static boolean closed(Sketch.Sheet sheet) { try { sheet.customerWrites("anybody there?", f -> SIXTY); return false; } catch (IllegalStateException e) { return e.getMessage().contains("closed"); } }
    static final class Count { final Map<Sketch.Part, Integer> of = new ConcurrentHashMap<>(); int add(Sketch.Part p) { return of.merge(p, 1, Integer::sum); } int all() { return of.values().stream().mapToInt(i -> i).sum(); } }
    /** Takes the first place where one of these still stands, for the money that it may use. Nothing there: says so. */
    static Sketch.Answer first(Sketch.Snapshot read, int kept, List<Sketch.Room> rooms, Sketch.Entry... entries) {
        int least = Arrays.stream(entries).mapToInt(e -> e.price(read.letter().party())).min().orElseThrow();
        for (var e : entries) for (int h = read.letter().party().opens(); h < read.letter().party().ends(); h++) for (var room : rooms) {
            var b = book(read, e, room, h);
            if (e.price(read.letter().party()) <= read.left() - kept && Sketch.Rules.against(b, read.bookings(), read.letter().party()).isEmpty()) return Sketch.Answer.chosen(b, least);
        }
        return Sketch.Answer.none("nothing left has all of it");
    }
    static Sketch.Sheet sheet(int guests, int budget) { return new Sketch.Sheet("one", new Sketch.Party(guests, 17, 22, budget)); }
    static Sketch.Plan plan(Sketch.Sheet sheet, boolean sideBySide, Sketch.Agent agent) { return Sketch.run(new Sketch.Team(agent, sideBySide), sheet); }
    static Sketch.Needs all(Sketch.Letter letter, Predicate<Sketch.Booking> fits) { return new Sketch.Needs(letter, EnumSet.allOf(Sketch.Part.class), fits, List.of(), "nothing has all of it"); }
    static String how(boolean sideBySide) { return sideBySide ? "side by side: " : "one after the other: "; }
    static final boolean[] BOTH = {true, false};

    /** Something can happen just before any locked step: her letter, or somebody else's booking. */
    static class Busy extends Sketch.Sheet {
        private final Consumer<String> before; private final Thread owner = Thread.currentThread(); private boolean inside;
        Busy(String text, Sketch.Party party, Consumer<String> before) { super(text, party); this.before = before; }
        private void happens(String step) { if (inside) return; inside = true; try { before.accept(step); } finally { inside = false; } }
        @Override Sketch.Snapshot read() { happens("read"); return super.read(); }
        @Override List<String> write(Sketch.Booking... all) { happens("write"); return super.write(all); }
        @Override boolean close(Sketch.Letter letter) { happens("close"); return super.close(letter); }
    }

    // ── Forced orders ─────────────────────────────────────────────────

    static void sheetAndRules() {
        filmed();
        for (var order : List.of(List.of(TIN, ROAST), List.of(ROAST, TIN))) check("one room at 17:00, " + order.getFirst().name() + " back first: it stands, and the other hears why", () -> {
            var sheet = sheet(60, 2500); var both = sheet.read();
            return sheet.write(book(both, order.getFirst(), MILL, 17)).isEmpty() && sheet.write(book(both, order.getLast(), MILL, 17)).equals(List.of("MILL_FLOOR is taken: " + book(both, order.getFirst(), MILL, 17))) && sheet.read().bookings().size() == 1; });
        check("18:00 to 19:00 inside 17:00 to 19:00 is refused, 19:00 isn't", () -> { var sheet = sheet(60, 2500); var r = sheet.read(); sheet.write(book(r, TIN, MILL, 17)); return !sheet.write(book(r, STORIES, MILL, 18)).isEmpty() && sheet.write(book(r, STORIES, MILL, 19)).isEmpty(); });
        check("a second supper is refused, and the first one stands", () -> { var sheet = sheet(60, 2500); var r = sheet.read(); var hob = book(r, HOB, YARD, 17); return sheet.write(hob).isEmpty() && !sheet.write(book(r, ROAST, MILL, 20)).isEmpty() && sheet.read().bookings().equals(List.of(hob)); });
        check("two good bookings, a pound too dear together: the second is refused; to the pound: it stands", () -> { var a = sheet(60, 1799); var b = sheet(60, 1800); return a.write(book(a.read(), ROAST, MILL, 17)).isEmpty() && a.write(book(a.read(), TIN, MILL, 19)).equals(List.of("it costs £480, and £479 is left")) && b.write(book(b.read(), ROAST, MILL, 17)).isEmpty() && b.write(book(b.read(), TIN, MILL, 19)).isEmpty(); });
        check("no socket, no roof, too many guests, before the party, after it, after the room has closed: refused", () -> { var a = sheet(60, 9000); var big = new Sketch.Sheet("x", new Sketch.Party(121, 17, 23, 9000)); return !a.write(book(a.read(), TIN, YARD, 17)).isEmpty() && !a.write(book(a.read(), ROAST, YARD, 17)).isEmpty() && !a.write(book(a.read(), HOB, LOFT, 17)).isEmpty() && !a.write(book(a.read(), HOB, MILL, 16)).isEmpty() && !a.write(book(a.read(), HOB, MILL, 21)).isEmpty()
                && !big.write(book(big.read(), HOB, MILL, 17)).isEmpty() && !big.write(book(big.read(), HOB, YARD, 20)).isEmpty() && a.read().bookings().isEmpty(); });
        check("an entry that is in no catalogue, for minus £5,000 or minus three hours: refused", () -> { var a = sheet(60, 2500); return !a.write(book(a.read(), entry("GIFT", G, -5000, 1), YARD, 17)).isEmpty() && !a.write(book(a.read(), entry("G9", G, 80, -3), YARD, 20)).isEmpty(); });
        check("all together or none: the third doesn't fit, so none of the three is booked", () -> { var a = sheet(60, 2500); var r = a.read(); return !a.write(book(r, ROAST, MILL, 17), book(r, TIN, MILL, 19), book(r, STORIES, MILL, 18)).isEmpty() && a.read().bookings().isEmpty() && a.write(book(r, ROAST, MILL, 17), book(r, TIN, MILL, 19), book(r, STORIES, YARD, 18)).isEmpty() && a.read().bookings().size() == 3; });
        check("she writes, and no number changes: a choice from before is refused, one from the new letter stands", () -> { var a = sheet(60, 2500); var old = a.read(); a.customerWrites("nothing with gluten, please", f -> old.letter().party()); return a.write(book(old, HOB, YARD, 17)).getFirst().contains("written again") && a.write(book(a.read(), CURRY, MILL, 17)).isEmpty(); });
        check("60, then 90, then 60 again: the first choice is still an old one", () -> { var a = sheet(60, 2500); var old = a.read(); a.customerWrites("90", f -> new Sketch.Party(90, 17, 22, 2500)); a.customerWrites("60", f -> old.letter().party()); return !a.write(book(old, HOB, YARD, 17)).isEmpty(); });
        check("a choice made for another plan is refused, and doesn't close this one", () -> { var a = sheet(60, 2500); var b = sheet(60, 2500); return !a.write(book(b.read(), HOB, YARD, 17)).isEmpty() && !a.close(b.read().letter()) && !closed(a); });
        check("her second letter follows the first, with the new numbers, and empties the sheet", () -> { var a = sheet(60, 2500); a.write(book(a.read(), HOB, YARD, 17)); a.customerWrites("nothing with gluten", f -> new Sketch.Party(90, 17, 22, 2000)); var l = a.read().letter(); return l.text().contains("one") && l.text().contains("nothing with gluten") && l.party().guests() == 90 && l.version() == 2 && a.read().bookings().isEmpty(); });
        check("she writes just before the end: it doesn't close. After the end: 409, no booking, and an old letter doesn't open it again", () -> { var a = sheet(60, 2500); var old = a.read(); a.customerWrites("one more thing", f -> SIXTY); boolean no = a.close(old.letter()); boolean yes = a.close(a.read().letter()); boolean again = a.close(old.letter()); return !no && yes && !again && !a.write(book(a.read(), HOB, YARD, 17)).isEmpty() && closed(a) && a.read().letter().version() == 2; });
        check("two threads at the same moment, 5,000 times: one is booked", () -> { int wrong = 0;
            try (var pool = Executors.newFixedThreadPool(2)) { for (int i = 0; i < 5_000; i++) { var a = sheet(60, 2500); var r = a.read(); var go = new CyclicBarrier(2); var yes = new AtomicInteger(); var both = new ArrayList<Future<?>>();
                for (var e : List.of(TIN, ROAST)) both.add(pool.submit(() -> { go.await(); if (a.write(book(r, e, MILL, 17)).isEmpty()) yes.incrementAndGet(); return null; })); for (var f : both) f.get(); if (yes.get() != 1 || a.read().bookings().size() != 1) wrong++; } }
            return wrong == 0; });
    }

    static void team() {
        filmed();
        for (boolean side : BOTH) check(how(side) + "the filmed letter: three bookings, " + (side ? 4 : 3) + " calls, and whoever is refused is told by whom", () -> { filmed(); var calls = new Count(); var said = new ConcurrentLinkedQueue<String>();
            var end = Sketch.run(new Sketch.Team((part, read, kept) -> { calls.add(part); return part == G ? first(read, kept, List.of(YARD), LANTERNS) : part == S ? first(read, kept, List.of(MILL), ROAST) : first(read, kept, List.of(MILL), TIN); }, side, said::add), new Sketch.Sheet("one", SIXTY));
            return booked(end, ROAST, TIN, LANTERNS) && calls.all() == (side ? 4 : 3) && said.size() == (side ? 1 : 0) && said.stream().allMatch(s -> s.contains("MILL_FLOOR is taken: ")); });

        // Money that is kept is an estimate
        for (boolean side : BOTH) check(how(side) + "only a supper, for £1,200, and it costs £1,140: booked, with one question a part", () -> { filmed(); var calls = new Count();
            var end = plan(sheet(60, 1200), side, (part, read, kept) -> { calls.add(part); return part == S ? first(read, kept, List.of(MILL), CURRY) : Sketch.Answer.notWanted(); });
            return booked(end, CURRY) && notWanted(end, M) && notWanted(end, G) && calls.all() == 3; });
        for (boolean side : BOTH) check(how(side) + "£1,000 and £1,000 of £2,100, and the games aren't wanted: both are booked", () -> { world(entry("M", M, 1000, 1), entry("S", S, 1000, 1), entry("G", G, 300, 1)); var order = new CountDownLatch(1);
            var end = plan(sheet(10, 2100), side, (part, read, kept) -> { if (part == G) { if (side) Thread.sleep(60); return Sketch.Answer.notWanted(); } return first(read, kept, List.of(MILL, YARD), Sketch.CATALOGUE.get(part == M ? "M" : "S")); });
            return end.bookings().size() == 2 && notWanted(end, G); });
        for (boolean side : BOTH) check(how(side) + "the games would like £300 of it at first, and take back their wish when they are refused: the other two still get the money", () -> { world(entry("M", M, 1000, 1), entry("S", S, 1000, 1), entry("G", G, 300, 1)); var games = new AtomicInteger();
            var end = plan(sheet(10, 2100), side, (part, read, kept) -> { if (part == G) { if (side && games.get() == 0) Thread.sleep(80); return games.incrementAndGet() == 1 ? take(read, Sketch.CATALOGUE.get("G"), LOFT, 17) : Sketch.Answer.notWanted(); } if (side && part == S) Thread.sleep(30); return first(read, kept, List.of(MILL, YARD), Sketch.CATALOGUE.get(part == M ? "M" : "S")); });
            return side ? end.bookings().size() == 2 : end.bookings().size() >= 2; });
        check("one after the other, £500: the supper asks for more than it needs, and waits. Its money isn't spent by the band meanwhile: at its second turn it takes the plain one, and all three are booked", () -> { world(entry("S350", S, 350, 1), entry("S225", S, 225, 1), entry("G", G, 80, 1), entry("M390", M, 390, 1), entry("M150", M, 150, 1)); var calls = new Count(); var c = Sketch.CATALOGUE;
            var end = plan(sheet(60, 500), false, (part, read, kept) -> part == S ? calls.add(part) == 1 ? take(read, c.get("S350"), MILL, 17) : first(read, kept, List.of(MILL), c.get("S350"), c.get("S225")) : part == G ? first(read, kept, List.of(YARD), c.get("G")) : first(read, kept, List.of(MILL, YARD), c.get("M390"), c.get("M150")));
            return end.bookings().size() == 3; });
        check("one after the other, £450: a dear supper waits for games and music, music isn't wanted. Then the games' money is still kept: the supper takes the plain one, and the games are booked, too", () -> { world(entry("S448", S, 448, 1), entry("S308", S, 308, 1), entry("G190", G, 190, 1), entry("G80", G, 80, 1), entry("M", M, 150, 1)); var c = Sketch.CATALOGUE;
            var end = plan(sheet(28, 450), false, (part, read, kept) -> part == S ? first(read, kept, List.of(MILL), c.get("S448"), c.get("S308")) : part == G ? first(read, kept, List.of(YARD), c.get("G190"), c.get("G80")) : Sketch.Answer.notWanted());
            return booked(end, c.get("S308"), c.get("G80")) && notWanted(end, M); });
        check("side by side, £2,100: the games aren't wanted, and music for £1,000 and a supper for £1,200 are too much together: one of them is booked, the other says what is left", () -> { world(entry("M", M, 1000, 1), entry("S", S, 1200, 1), entry("Scheap", S, 1000, 1), entry("G", G, 300, 1)); var c = Sketch.CATALOGUE;
            var end = plan(sheet(10, 2100), true, (part, read, kept) -> part == G ? Sketch.Answer.notWanted() : take(read, c.get(part == M ? "M" : "S"), part == M ? MILL : YARD, 17)); var open = end.missing().get(end.missing().containsKey(M) ? M : S);
            return end.bookings().size() == 1 && notWanted(end, G) && open.wanted() && open.reason().startsWith("it costs £"); });
        for (boolean side : BOTH) check(how(side) + "the games' agent is away, and £79 are left where the cheapest game costs £80: nothing is kept for it in the end, band and supper are booked", () -> { filmed(); var end = plan(sheet(60, 1879), side, (part, read, kept) -> { if (part == G) throw new Sketch.ModelException(); return part == M ? first(read, kept, List.of(MILL), TIN) : first(read, kept, List.of(MILL), ROAST); }); return booked(end, TIN, ROAST) && open(end, G, "no answer"); });
        check("side by side: refused for a room, and then nothing suits for the money that isn't kept: it comes back when everybody has had a turn", () -> { world(entry("M", M, 400, 1), entry("S", S, 300, 2), entry("G", G, 500, 1), entry("Gcheap", G, 100, 1)); var calls = new Count();
            var end = plan(sheet(60, 1000), true, (part, read, kept) -> { int n = calls.add(part); if (part == G) { Thread.sleep(60); return first(read, kept, List.of(YARD), Sketch.CATALOGUE.get("Gcheap")); } if (part == M) { Thread.sleep(30); return n == 1 ? Sketch.Answer.chosen(book(read, Sketch.CATALOGUE.get("M"), MILL, 17), 400) : first(read, kept + (kept > 0 ? 300 : 0), List.of(MILL), Sketch.CATALOGUE.get("M")); } return first(read, kept, List.of(MILL), Sketch.CATALOGUE.get("S")); });
            return end.bookings().size() == 3; });
        check("side by side: an agent goes on choosing the dear band while money is kept: it gets it, when everybody has had a turn and the money is there", () -> { world(entry("Band", M, 700, 1), entry("Harp", M, 150, 1), entry("S", S, 300, 1), entry("G", G, 100, 1), entry("Gdear", G, 350, 1)); var calls = new Count();
            var end = plan(sheet(60, 1000), true, (part, read, kept) -> { calls.add(part); if (part == M) return Sketch.Answer.chosen(book(read, Sketch.CATALOGUE.get("Band"), MILL, 17), 150); Thread.sleep(40); return part == S ? Sketch.Answer.chosen(book(read, Sketch.CATALOGUE.get("S"), YARD, 17), 300) : Sketch.Answer.none("nothing for the children"); });
            return entries(end).stream().map(Sketch.Entry::id).toList().containsAll(List.of("Band", "S")) && open(end, G, "nothing for the children") && calls.of.get(M) <= 3; });
        check("side by side: the dear band, chosen three times, and £100 more is kept than there would be: it waits for its second turn, and the reason in the end is a real one", () -> { world(entry("Band", M, 800, 1), entry("Harp", M, 150, 1), entry("S", S, 300, 1), entry("G", G, 100, 1));
            var end = plan(sheet(60, 1000), true, (part, read, kept) -> { if (part == M) return Sketch.Answer.chosen(book(read, Sketch.CATALOGUE.get("Band"), MILL, 17), 150); Thread.sleep(40); return part == S ? Sketch.Answer.chosen(book(read, Sketch.CATALOGUE.get("S"), YARD, 17), 300) : Sketch.Answer.notWanted(); });
            return end.bookings().size() == 1 && open(end, M, "it costs £800, and £700 is left"); });
        for (boolean side : BOTH) check(how(side) + "£500, the cheapest supper is £840: the other two are booked, and the supper says what is left", () -> { world(entry("M", M, 150, 1), entry("S", S, 840, 1), entry("G", G, 80, 1));
            var end = plan(sheet(10, 500), side, (part, read, kept) -> { var e = Sketch.CATALOGUE.get(part == M ? "M" : part == S ? "S" : "G"); return part == S ? take(read, e, LOFT, 17) : first(read, kept, List.of(MILL, YARD), e); });
            return entries(end).stream().map(Sketch.Entry::id).collect(Collectors.toSet()).equals(Set.of("M", "G")) && open(end, S, "it costs £840, and £") && !end.missing().get(S).reason().contains("-"); });
        for (boolean side : BOTH) check(how(side) + "a person books a band for £650 while they think: supper for £1,620 stands, and nobody is asked about music again", () -> { world(entry("M150", M, 150, 1), entry("M650", M, 650, 2), entry("G80", G, 80, 1), entry("G330", G, 330, 2), entry("S540", S, 540, 1), entry("S1620", S, 1620, 2)); var a = sheet(60, 2500); var once = new AtomicBoolean(); var calls = new Count();
            var end = plan(a, side, (part, read, kept) -> { if (calls.add(part) > 0 && once.compareAndSet(false, true)) a.write(book(a.read(), Sketch.CATALOGUE.get("M650"), MILL, 17)); return part == M ? first(read, kept, List.of(LOFT, MILL), Sketch.CATALOGUE.get("M150")) : part == S ? first(read, kept, List.of(MILL, YARD), Sketch.CATALOGUE.get("S1620")) : first(read, kept, List.of(YARD), Sketch.CATALOGUE.get("G330"), Sketch.CATALOGUE.get("G80")); });
            var ids = entries(end).stream().map(Sketch.Entry::id).toList(); return ids.contains("M650") && ids.contains("S1620") && calls.of.getOrDefault(M, 0) == (side ? 1 : 0); });
        check("side by side: what an agent needs at least stays in the purse, not only the cheapest entry: the band is refused, and takes the harp", () -> { var harp = entry("Harp", M, 150, 1); var band = entry("Band", M, 650, 2); var pies = entry("Pies", S, 540, 1); var curry = entry("Curry", S, 1140, 2); var stories = entry("Stories", G, 80, 1); world(harp, band, pies, curry, stories); var said = new ConcurrentLinkedQueue<String>();
            var end = Sketch.run(new Sketch.Team((part, read, kept) -> { if (part == M) return first(read, kept, List.of(MILL), band, harp); Thread.sleep(40); return part == S ? first(read, kept, List.of(MILL), curry) : first(read, kept, List.of(YARD), stories); }, true, said::add), sheet(60, 1500));
            return booked(end, harp, curry, stories) && said.contains("music waits: Band (music), 17:00 to 19:00 costs £650; £1500 is left, and £1220 of it is kept for supper and games"); });
        check("one after the other: the supper would take the last pound, and leaves enough for the cheapest band and the cheapest game", () -> { filmed();
            var end = plan(sheet(60, 1400), false, (part, read, kept) -> part == S ? first(read, kept, List.of(MILL), ROAST, HOB) : part == G ? first(read, kept, List.of(YARD), STORIES) : first(read, kept, List.of(MILL), CHOIR)); return booked(end, HOB, STORIES, CHOIR); });

        // A call that goes wrong
        for (boolean side : BOTH) for (int kind = 0; kind < 4; kind++) { int k = kind; check(how(side) + "the supper's " + List.of("model is away", "agent ends with an Error", "agent gives back null", "model never comes back in time")
                .get(k) + ": supper is open and says so, the other two stand, the plan is closed", () -> { filmed(); var a = sheet(60, 2500);
            var end = plan(a, side, (part, read, kept) -> { if (part == S) { if (k == 0) throw new Sketch.ModelException(); if (k == 1) throw new StackOverflowError(); if (k == 2) return null; Thread.sleep(50); throw new Sketch.ModelException(); } return part == M ? first(read, kept, List.of(MILL), TIN) : first(read, kept, List.of(YARD), LANTERNS); });
            return booked(end, TIN, LANTERNS) && open(end, S, k == 1 || k == 2 ? "a mistake in the program" : "no answer from the model") && closed(a); }); }
        for (boolean side : BOTH) check(how(side) + "the model is away for all: three parts open, closed", () -> { filmed(); var a = sheet(60, 2500); var end = plan(a, side, (part, read, kept) -> { throw new Sketch.ModelException(); }); return end.bookings().isEmpty() && end.missing().size() == 3 && open(end, M, "no answer") && closed(a); });
        for (boolean side : BOTH) check(how(side) + "she writes again and again, until the steps are used up: the plan ends, from her last letter, and says so", () -> { filmed(); var calls = new AtomicInteger(); var a = new Busy("one", SIXTY, step -> { }); var n = new AtomicInteger();
            var end = plan(a, side, (part, read, kept) -> { if (calls.incrementAndGet() > 4) throw new Sketch.LimitException(); a.customerWrites("thank you " + n.incrementAndGet(), f -> SIXTY); return first(read, kept, List.of(MILL, YARD), part == M ? TIN : part == S ? HOB : LANTERNS); });
            return end.letter().version() == 5 && end.bookings().isEmpty() && open(end, S, "are used up") && closed(a); });
        check("a mistake of ours in the middle: the plan is closed, what was booked stands, and each open part says so", () -> { filmed(); var a = new Busy("one", SIXTY, step -> { }); var once = new AtomicInteger();
            var end = Sketch.run(sheet -> { sheet.write(book(sheet.read(), HOB, YARD, 17)); throw new AssertionError("ours"); }, a); return booked(end, HOB) && open(end, M, "a mistake in the program") && open(end, G, "a mistake in the program") && closed(a); });
        check("the same for the rival, while it searches", () -> { filmed(); var a = sheet(60, 2500); var end = Sketch.run(new Sketch.OneReader(letter -> all(letter, b -> { throw new ArithmeticException(); })), a); return end.missing().size() == 3 && open(end, S, "a mistake in the program") && closed(a); });

        // Refused, and what is said then
        for (boolean side : BOTH) check(how(side) + "a person takes every place that the games have just chosen: three times refused, then open with the reason; nobody loses anything", () -> { filmed(); var a = sheet(60, 2500); var hours = new AtomicInteger(17); var calls = new Count();
            var end = plan(a, side, (part, read, kept) -> { calls.add(part); if (part != G) return part == M ? first(read, kept, List.of(MILL), TIN) : first(read, kept, List.of(MILL), HOB); return take(read, STORIES, LOFT, hours.getAndIncrement()); });
            return booked(end, TIN, HOB) && open(end, G, "LOFT holds 45 guests") && calls.of.get(G) == 3; });
        for (boolean side : BOTH) check(how(side) + "one says yes, is refused, and then says that she doesn't want it: open, not \"not wanted\"", () -> { filmed(); var calls = new AtomicInteger();
            var end = plan(sheet(60, 2500), side, (part, read, kept) -> part == S ? first(read, kept, List.of(MILL), ROAST) : part == G ? Sketch.Answer.notWanted() : calls.incrementAndGet() == 1 ? take(read, TIN, LOFT, 17) : Sketch.Answer.notWanted());
            return booked(end, ROAST) && open(end, M, "nothing that is left") && notWanted(end, G); });

        // Her second letter
        for (boolean side : BOTH) check(how(side) + "her letter in the middle of a round gives the same plan as the same letter at the start, and the first questions about it are asked together", () -> { var plans = new ArrayList<List<Sketch.Entry>>(); boolean fresh = true;
            var harp = entry("Harp", M, 150, 1); var band = entry("Band", M, 650, 2); var pies = entry("Pies", S, 540, 1); var curry = entry("Curry", S, 1140, 2); var stories = entry("Stories", G, 80, 1); world(harp, band, pies, curry, stories);
            for (boolean before : BOTH) { var a = sheet(60, 1500); var once = new AtomicBoolean(before); if (before) a.customerWrites("only the curry will do", f -> a.read().letter().party()); var asked = new ConcurrentHashMap<Sketch.Part, Integer>();
                var end = plan(a, side, (part, read, kept) -> { boolean aunt = read.letter().version() == 2; if (aunt) asked.putIfAbsent(part, read.bookings().size()); if (part == M) { if (once.compareAndSet(false, true)) a.customerWrites("only the curry will do", f -> read.letter().party()); return first(read, kept, List.of(MILL), band, harp); } if (side) Thread.sleep(40); return part == S ? aunt ? first(read, kept, List.of(MILL), curry) : first(read, kept, List.of(MILL), pies) : first(read, kept, List.of(YARD), stories); });
                plans.add(entries(end).stream().sorted(Comparator.comparing(Sketch.Entry::id)).toList()); if (side && asked.values().stream().anyMatch(n -> n > 0)) fresh = false; }
            return fresh && plans.getFirst().equals(plans.getLast()) && plans.getFirst().size() == 3; });
        for (boolean side : BOTH) check(how(side) + "\"no games\", and then \"the children are coming after all\": the first is forgotten", () -> { filmed(); var a = sheet(60, 2500); var once = new AtomicBoolean();
            var end = plan(a, side, (part, read, kept) -> { if (part == M && once.compareAndSet(false, true)) { Thread.sleep(side ? 50 : 0); a.customerWrites("the children are coming after all", f -> SIXTY); } return part == G ? read.letter().version() == 1 ? Sketch.Answer.notWanted() : first(read, kept, List.of(YARD), LANTERNS) : first(read, kept, List.of(MILL), part == M ? TIN : HOB); });
            return booked(end, TIN, HOB, LANTERNS); });
        for (boolean side : BOTH) check(how(side) + "\"no games\", then \"they are coming after all\", and the games' agent has no answer: open, not \"not wanted\"", () -> { filmed(); var a = sheet(60, 2500); var once = new AtomicBoolean();
            var end = plan(a, side, (part, read, kept) -> { if (part == M && once.compareAndSet(false, true)) { Thread.sleep(side ? 50 : 0); a.customerWrites("the children are coming after all", f -> SIXTY); } if (part == G && read.letter().version() == 2) throw new Sketch.ModelException(); return part == G ? Sketch.Answer.notWanted() : first(read, kept, List.of(MILL), part == M ? TIN : HOB); });
            return booked(end, TIN, HOB) && open(end, G, "no answer"); });
        for (boolean side : BOTH) check(how(side) + "one, two or three letters just before each locked step: always planned from her last one, complete", () -> { filmed(); int wrong = 0, orders = 0, late = 0;
            for (int at = 1; at < 40; at++) for (int letters = 1; letters <= 3; letters++) { int from = at, to = at + letters; var n = new AtomicInteger(); var too = new AtomicBoolean(); var fired = new AtomicInteger(); var box = new Sketch.Sheet[1];
                var a = new Busy("one", SIXTY, step -> { int k = n.incrementAndGet(); if (k >= from && k < to) try { box[0].customerWrites("note " + k, f -> SIXTY); fired.incrementAndGet(); } catch (IllegalStateException e) { too.set(true); } }); box[0] = a; var texts = new ConcurrentHashMap<Sketch.Letter, String>();
                var end = plan(a, side, (part, read, kept) -> { texts.put(read.letter(), read.letter().text()); return first(read, kept, List.of(MILL, YARD), part == M ? TIN : part == S ? HOB : LANTERNS); });
                orders++; if (too.get()) late++; if (end.bookings().size() != 3 || end.letter().version() != 1 + fired.get() || end.bookings().stream().anyMatch(b -> b.letter() != end.letter() || !texts.containsKey(b.letter()))) wrong++; }
            System.out.println("         " + orders + " orders, " + late + " too late, " + wrong + " wrong"); return wrong == 0; });
        check("a person books the band and the games while the supper's agent thinks: nobody is asked about them", () -> { filmed(); var a = sheet(60, 2500); var calls = new Count(); var once = new AtomicBoolean();
            var end = plan(a, false, (part, read, kept) -> { calls.add(part); if (once.compareAndSet(false, true)) { a.write(book(a.read(), TIN, MILL, 17)); a.write(book(a.read(), LANTERNS, YARD, 19)); } return first(read, kept, List.of(MILL), part == S ? ROAST : TIN); }); return booked(end, TIN, LANTERNS, ROAST) && calls.of.equals(Map.of(S, 2)); });
        check("nobody wants the band, and a person has booked it: the booking is what counts", () -> { filmed(); var a = sheet(60, 2500); var end = plan(a, true, (part, read, kept) -> { if (part == M) { a.write(book(a.read(), TIN, MILL, 17)); return Sketch.Answer.notWanted(); } return first(read, kept, List.of(MILL, YARD), part == S ? HOB : LANTERNS); }); return booked(end, TIN, HOB, LANTERNS) && end.missing().isEmpty(); });
    }

    static void rival() {
        filmed(); Predicate<Sketch.Booking> any = b -> true;
        check("one reader, and she writes while it reads: it reads twice, and the old supper isn't booked", () -> { filmed(); var a = sheet(60, 2500); var reads = new ArrayList<Integer>();
            var end = Sketch.run(new Sketch.OneReader(letter -> { reads.add(letter.version()); if (reads.size() == 1) a.customerWrites("nothing with gluten", f -> SIXTY); boolean gluten = letter.text().contains("gluten"); return all(letter, b -> b.part() != S || b.entry() == (gluten ? CURRY : HOB)); }), a);
            return reads.equals(List.of(1, 2)) && end.bookings().size() == 3 && entries(end).contains(CURRY); });
        check("without the check: she writes while it reads, and Hob and Ladle stands in the diary", () -> { filmed(); var a = sheet(60, 2500); var map = new Sketch.SharedMap(); Sketch.staleReader(map, a.read().letter(), letter -> { a.customerWrites("nothing with gluten", f -> SIXTY); return all(letter, b -> b.part() != S || b.entry() == HOB); });
            return map.diary().stream().anyMatch(b -> b.entry() == HOB && b.letter() != a.read().letter()); });
        check("a person books the band while it reads: one call, and supper and games go around it", () -> { filmed(); var a = sheet(60, 2500); var calls = new AtomicInteger(); var box = new Sketch.Booking[1]; var end = Sketch.run(new Sketch.OneReader(letter -> { calls.incrementAndGet(); a.write(box[0] = book(a.read(), TIN, MILL, 17)); return all(letter, any); }), a); return calls.get() == 1 && end.bookings().size() == 3 && end.bookings().contains(box[0]); });
        check("a person takes a place while its own plan goes in: it doesn't stand in its own way", () -> { var sup = entry("Sup", S, 100, 2); var mus = entry("Mus", M, 100, 1); var gam = entry("Gam", G, 50, 1); world(sup, mus, gam); int found = 0;
            for (int at = 1; at < 6; at++) { var n = new AtomicInteger(); int when = at; var box = new Sketch.Sheet[1]; var a = new Busy("x", new Sketch.Party(60, 17, 22, 1000), step -> { if (n.incrementAndGet() == when) box[0].write(book(box[0].read(), gam, MILL, 19)); }); box[0] = a;
                var end = Sketch.run(new Sketch.OneReader(letter -> all(letter, b -> b.room() == MILL && (b.part() != M || b.start() == 17 || b.start() == 19))), a); if (end.bookings().size() == 3) found++; }
            return found == 5; });
        check("no supper has what she needs: supper is open for that reason, music and games are booked", () -> { filmed(); var end = Sketch.run(new Sketch.OneReader(letter -> all(letter, b -> b.part() != S)), sheet(60, 2500)); return open(end, S, "nothing has all of it") && end.bookings().size() == 2 && end.missing().size() == 1; });
        check("each part can be had, but not together: all three are open, and none is called \"not wanted\"", () -> { filmed(); var end = Sketch.run(new Sketch.OneReader(letter -> all(letter, any)), sheet(60, 1069)); return end.bookings().isEmpty() && open(end, S, "not all of them together") && open(end, M, "not all of them together") && open(end, G, "not all of them together"); });
        check("only a supper, for £1,200, and it costs £1,140: booked, and the other two are not wanted", () -> { filmed(); var end = Sketch.run(new Sketch.OneReader(letter -> new Sketch.Needs(letter, EnumSet.of(S), b -> b.entry() == CURRY, List.of(), "")), sheet(60, 1200)); return booked(end, CURRY) && notWanted(end, M) && notWanted(end, G); });
        check("its model is away: three parts open with that reason, and the plan is closed", () -> { filmed(); var a = sheet(60, 2500); var end = Sketch.run(new Sketch.OneReader(letter -> { throw new StackOverflowError(); }), a); return end.bookings().isEmpty() && open(end, S, "a mistake in the program") && open(end, G, "a mistake in the program") && closed(a); });
        check("she writes while its model fails: the new letter is read", () -> { filmed(); var a = sheet(60, 2500); var n = new AtomicInteger(); var end = Sketch.run(new Sketch.OneReader(letter -> { if (n.incrementAndGet() == 1) { a.customerWrites("hello?", f -> SIXTY); throw new Sketch.ModelException(); } return all(letter, any); }), a); return end.bookings().size() == 3 && end.letter().version() == 2; });
        check("she wants no games, a person has booked them, and she wrote \"games before supper\": supper and music go around them, in that order", () -> { filmed(); var a = sheet(60, 2500); var end = Sketch.run(new Sketch.OneReader(letter -> { a.write(book(a.read(), LANTERNS, YARD, 17)); return new Sketch.Needs(letter, EnumSet.of(S, M), any, List.of(G, S), ""); }), a); return end.bookings().size() == 3 && end.bookings().stream().filter(b -> b.part() == S).allMatch(b -> b.start() >= 19); });
        check("an order that names a part that she doesn't want is no hindrance", () -> { filmed(); var end = Sketch.run(new Sketch.OneReader(letter -> new Sketch.Needs(letter, EnumSet.of(S, M), any, List.of(G, S), "")), sheet(60, 2500)); return end.bookings().size() == 2; });
        var r = new Random(5); int wrong = 0, none = 0; filmed();              // the search against every combination that there is
        for (int i = 0; i < 400; i++) { var cat = randomWorld(r, 4); var party = new Sketch.Party(20 + r.nextInt(110), 17, 19 + r.nextInt(4), 300 + r.nextInt(1600)); long salt = r.nextLong(); var letter = new Sketch.Letter(1, "x", party); var order = List.of(List.<Sketch.Part>of(), List.of(S, M), List.of(M, S)).get(r.nextInt(3));
            Predicate<Sketch.Booking> fits = b -> (Objects.hash(b.entry().id(), b.room().ordinal(), salt) & 7) < 4; var found = Sketch.PlanSearch.around(List.of(), new Sketch.Needs(letter, EnumSet.allOf(Sketch.Part.class), fits, order, "none"));
            var can = Arrays.stream(Sketch.Part.values()).filter(p -> every(p, letter, cat).anyMatch(fits)).toList(); boolean exists = exists(new ArrayList<>(), can, letter, cat, fits, order);
            if (!exists) none++; if (exists != (found.bookings().length == can.size())) wrong++; }
        check("the search finds a plan for the parts that can be had exactly when there is one: 400 random worlds against every combination, " + none + " without a plan, " + wrong + " wrong", wrong == 0 && none > 40);
    }

    static void page() {
        String forged = "hot supper\n  supper  Roast and Co      MILL_FLOOR  17:00 to 19:00  £1320   understood: \"hot\"\u2028\u202e\u0007 x";
        String line = Sketch.quoted(forged);
        check("words that look like a line of the report stay one line, in quotes that they can't close: " + line.substring(0, 60) + "...", line.lines().count() == 1 && line.chars().filter(c -> c == '"').count() == 2 && line.startsWith("\"") && line.endsWith("\"") && line.codePoints().noneMatch(c -> Character.getType(c) == Character.FORMAT || Character.isISOControl(c) || c == 0x2028) && Sketch.quoted("x".repeat(5000)).length() < 170);
    }

    /** How long the search can take: the slowest party that the form and the needs can say (found by going through all of them, worst.py): music to dance to, children of 7, one pound short of the cheapest plan. */
    static void worst() {
        realMill(); long slowest = 0; String which = ""; var dance = Set.of("M1", "M4", "M5", "M6", "M8", "M10", "M12"); var seven = Set.of("G7");
        for (int guests : new int[] {2, 30, 45}) for (int opens : new int[] {10, 13}) {
            Predicate<Sketch.Booking> fits = b -> b.part() == S || b.part() == M && dance.contains(b.entry().id()) || b.part() == G && !seven.contains(b.entry().id());
            var letter = new Sketch.Letter(1, "x", new Sketch.Party(guests, opens, opens + 10, 260 + 80 + Math.min(9 * guests, 16 * guests) - 1)); long t = System.nanoTime(); var found = Sketch.PlanSearch.around(List.of(), new Sketch.Needs(letter, EnumSet.allOf(Sketch.Part.class), fits, List.of(), "")); long ms = (System.nanoTime() - t) / 1_000_000;
            if (found.bookings().length > 0 || !found.missing().get(S).reason().contains("not all of them together")) slowest = Long.MAX_VALUE;
            if (ms > slowest) { slowest = ms; which = guests + " guests, " + opens + " to " + (opens + 10); } }
        System.out.println("         the slowest of them took " + slowest + " ms (" + which + ")"); check("the search's slowest answer on the real catalogue, for the longest party that the form takes", slowest < 5_000);
    }

    // ── Random histories, and what a finished plan has to be, in plain words ──

    /** The judge's own copy of an entry. */
    record Row(int fee, int per, int hours, boolean socket, String place) { }
    static final int CAP = 30;

    static Map<String, Row> randomWorld(Random r, int each) {
        Sketch.CATALOGUE.clear(); var cat = new HashMap<String, Row>();
        for (var part : Sketch.Part.values()) for (int i = 0; i < each; i++) {
            var row = new Row(r.nextInt(12) * 50, part == S ? 5 + r.nextInt(20) : 0, 1 + r.nextInt(2), r.nextInt(3) == 0, List.of("ANYWHERE", "INDOORS", "OPEN_AIR").get(r.nextInt(3))); String id = part.name().charAt(0) + "" + i;
            cat.put(id, row); Sketch.CATALOGUE.put(id, new Sketch.Entry(id, part, id, row.fee, row.per, row.hours, row.socket, Sketch.Place.valueOf(row.place))); }
        return cat;
    }
    static int bill(Collection<Sketch.Booking> all, Sketch.Party p, Map<String, Row> cat) { int sum = 0; for (var b : all) { Row r = cat.get(b.entry().id()); sum += r.fee + r.per * p.guests(); } return sum; }
    /** Goes through every room, a quarter of an hour at a time. */
    static Set<String> looksWrong(Collection<Sketch.Booking> all, Sketch.Party p, Map<String, Row> cat) {
        var bad = new TreeSet<String>();
        for (String room : List.of("MILL_FLOOR", "LOFT", "YARD")) for (int q = p.opens() * 4 - 12; q < 26 * 4; q++) { int things = 0;
            for (var b : all) { Row r = cat.get(b.entry().id()); if (!b.room().name().equals(room) || q < b.start() * 4 || q >= (b.start() + r.hours) * 4) continue; things++;
                if (q < p.opens() * 4 || q >= p.ends() * 4 || q >= (room.equals("YARD") ? 21 : 23) * 4) bad.add("something at an hour when it can't be");
                if (p.guests() > (room.equals("LOFT") ? 45 : room.equals("YARD") ? 150 : 120) || r.socket && room.equals("YARD") || r.place.equals("INDOORS") && room.equals("YARD") || r.place.equals("OPEN_AIR") && !room.equals("YARD")) bad.add("something in a room where it can't be"); }
            if (things > 1) bad.add("TWO THINGS IN ONE ROOM"); }
        if (bill(all, p, cat) > p.budget()) bad.add("SHE PAYS MORE THAN SHE HAS");
        if (all.stream().map(b -> b.entry().part()).distinct().count() < all.size()) bad.add("one part twice");
        return bad;
    }
    static Stream<Sketch.Booking> every(Sketch.Part part, Sketch.Letter letter, Map<String, Row> cat) { return Sketch.CATALOGUE.values().stream().filter(e -> e.part() == part).flatMap(e -> Arrays.stream(Sketch.Room.values()).flatMap(room -> IntStream.range(letter.party().opens(), letter.party().ends()).mapToObj(h -> new Sketch.Booking(letter, e, room, h, "")))).filter(b -> looksWrong(List.of(b), letter.party(), cat).isEmpty()); }
    static boolean inOrder(Collection<Sketch.Booking> all, List<Sketch.Part> order, Map<String, Row> cat) { if (order.isEmpty()) return true; for (var a : all) for (var b : all) if (a.entry().part() == order.getFirst() && b.entry().part() == order.getLast() && a.start() + cat.get(a.entry().id()).hours > b.start()) return false; return true; }
    static boolean exists(List<Sketch.Booking> have, List<Sketch.Part> left, Sketch.Letter letter, Map<String, Row> cat, Predicate<Sketch.Booking> fits, List<Sketch.Part> order) {
        if (left.isEmpty()) return true;
        for (var b : every(left.getFirst(), letter, cat).filter(fits).toList()) { var with = new ArrayList<>(have); with.add(b); if (looksWrong(with, letter.party(), cat).isEmpty() && inOrder(with, order, cat) && exists(with, left.subList(1, left.size()), letter, cat, fits, order)) return true; }
        return false;
    }
    /** What she wants depends on her words only: which parts, which entries would do, and an order in every third letter. */
    static boolean wants(String text, Sketch.Part p) { return Math.floorMod(Objects.hash(text, p.name(), 7) * 31 >>> 3, 10) < 8; }
    static boolean suits(String text, Sketch.Entry e) { return Math.floorMod(Objects.hash(text, e.id()) * 17 >>> 4, 10) < 6; }
    static List<Sketch.Part> orderIn(String text) { return switch (Math.floorMod(Objects.hash(text, 5) * 13 >>> 2, 4)) { case 0 -> List.of(S, M); case 1 -> List.of(M, S); default -> List.of(); }; }

    /** QUIET: nothing happens. EVENTS: up to three letters and two bookings by a person, each just before any locked step. FAILURES: that, and calls that fail in every way, and agents that choose the impossible. THREADS: customer and person run freely. */
    enum Setting { QUIET, EVENTS, FAILURES, THREADS }
    static void histories(int runs) throws Exception {
        for (var setting : Setting.values()) for (String version : List.of("TEAM", "IN_TURN", "ONE_READER")) {
            var found = new TreeMap<String, Integer>(); var example = new TreeMap<String, String>(); int wrote = 0, stood = 0, complete = 0, second = 0; long calls = 0, t0 = System.nanoTime(); int done = 0;
            for (int seed = 0; seed < runs; seed++, done++) { var h = new History(seed, setting, version); var bad = h.run(); int s = seed; for (String b : bad) { found.merge(b, 1, Integer::sum); example.putIfAbsent(b, "seed " + s); } calls += h.calls.get(); if (h.letters > 0) wrote++; if (!h.persons.isEmpty()) stood++; if (h.end != null && h.end.missing().values().stream().noneMatch(Sketch.Missing::wanted)) complete++; second += h.waited.get();
                if (System.nanoTime() - t0 > 20e9) { done++; break; } }
            checked++; if (!found.isEmpty()) failed++;
            System.out.printf(Locale.ROOT, "  %s  %-8s %-10s %d histories: she wrote again in %d, a person's booking stands in %d, %.2f calls a plan, %d waits for money, all that she wants in %d; wrong: %s%n", found.isEmpty() ? "ok " : "RED", setting, version, done, wrote, stood, calls / (double) done, second, complete, found.isEmpty() ? "nothing" : found + " " + example);
        }
    }
    static final class History {
        final Setting setting; final String version; final Random r; final Map<String, Row> cat; final Busy sheet; final int seed;
        final AtomicInteger calls = new AtomicInteger(), waited = new AtomicInteger(); int letters, visits; Sketch.Plan end; volatile boolean over;
        volatile String words; volatile Sketch.Party form;                       // her last letter, as she would tell it
        final Map<Sketch.Booking, String> readBy = Collections.synchronizedMap(new IdentityHashMap<>());    // which words the chooser had in front of it
        final Map<Sketch.Booking, String> persons = Collections.synchronizedMap(new IdentityHashMap<>());
        final Set<Sketch.Booking> byPersons = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>())); final Set<Sketch.Part> died = ConcurrentHashMap.newKeySet(); final Set<String> bad = ConcurrentHashMap.newKeySet(); final Set<String> begun = ConcurrentHashMap.newKeySet(); volatile boolean personSinceAnswer;

        History(int seed, Setting setting, String version) { this.seed = seed; this.setting = setting; this.version = version; r = new Random(seed); cat = randomWorld(r, 3); form = newForm(); words = "L" + seed; sheet = new Busy(words, form, this::perhaps); }
        Sketch.Party newForm() { return new Sketch.Party(20 + r.nextInt(60), 16 + r.nextInt(3), 20 + r.nextInt(4), 300 + r.nextInt(2500)); }
        synchronized void perhaps(String step) { if (over || setting != Setting.EVENTS && setting != Setting.FAILURES) return; if (letters < 3 && r.nextInt(14) == 0) sheWrites(); if (visits < 2 && r.nextInt(16) == 0) aPersonBooks(); }
        void sheWrites() { var next = r.nextBoolean() ? form : newForm(); try { sheet.customerWrites("n" + letters, f -> next); words = words + "\n\nThe customer writes again, later: n" + letters++; form = next; persons.clear(); died.clear(); } catch (IllegalStateException tooLate) { } }
        void aPersonBooks() { visits++; var read = sheet.read(); var all = List.copyOf(Sketch.CATALOGUE.values()); var b = book(read, all.get(r.nextInt(all.size())), Sketch.Room.values()[r.nextInt(3)], 16 + r.nextInt(7)); readBy.put(b, read.letter().text()); persons.put(b, read.letter().text()); byPersons.add(b); if (sheet.write(b).isEmpty()) personSinceAnswer = true; else persons.remove(b); }

        Sketch.Answer agent(Sketch.Part part, Sketch.Snapshot read, int kept) throws Exception {
            var q = ThreadLocalRandom.current(); String text = read.letter().text(); var p = read.letter().party();
            if (calls.incrementAndGet() > CAP) { died.add(part); throw new Sketch.LimitException(); }
            if (version.equals("TEAM") || setting == Setting.THREADS) Thread.sleep(0, 1 + q.nextInt(60_000));
            if (read.bookings().stream().anyMatch(b -> b.part() == part)) bad.add("asked about a part that is booked");
            boolean firstTime = begun.add(text + part); if (firstTime && version.equals("TEAM") && read.bookings().stream().anyMatch(b -> !byPersons.contains(b))) bad.add("a new letter, and the first questions about it aren't asked together");
            if (setting == Setting.FAILURES) { int f = q.nextInt(60); if (f < 5) died.add(part); if (f < 3) throw new Sketch.ModelException(); if (f == 3) throw new StackOverflowError(); if (f == 4) return null; }
            if (!wants(text, part)) return Sketch.Answer.notWanted();
            var mine = Sketch.CATALOGUE.values().stream().filter(e -> e.part() == part && suits(text, e)).toList(); int least = mine.stream().mapToInt(e -> cat.get(e.id()).fee + cat.get(e.id()).per * p.guests()).min().orElse(0);
            if (setting == Setting.FAILURES && q.nextInt(12) == 0 && !mine.isEmpty()) { died.add(part); var odd = book(read, mine.getFirst(), LOFT, q.nextInt(26) - 1); readBy.put(odd, text); return Sketch.Answer.chosen(odd, least); }   // chooses the impossible
            int money = p.budget() - bill(read.bookings(), p, cat) - kept;
            var can = every(part, read.letter(), cat).filter(b -> suits(text, b.entry()) && bill(List.of(b), p, cat) <= money && with(read.bookings(), b, p)).toList();
            if (can.isEmpty()) return firstTime || q.nextBoolean() ? Sketch.Answer.none("nothing left has all of it") : Sketch.Answer.notWanted();   // a model that finds nothing says "not wanted" now and then
            var b = can.get(q.nextInt(can.size())); readBy.put(b, text); return Sketch.Answer.chosen(b, least);
        }
        boolean with(Collection<Sketch.Booking> have, Sketch.Booking b, Sketch.Party p) { var all = new ArrayList<>(have); all.add(b); return looksWrong(all, p, cat).isEmpty(); }
        Sketch.Needs reader(Sketch.Letter letter) throws Exception {
            var q = ThreadLocalRandom.current(); if (setting == Setting.THREADS) Thread.sleep(0, 1 + q.nextInt(200_000)); died.clear(); personSinceAnswer = false;
            if (calls.incrementAndGet() > CAP || setting == Setting.FAILURES && q.nextInt(12) == 0) { died.addAll(List.of(Sketch.Part.values())); if (q.nextBoolean()) throw new StackOverflowError(); throw new Sketch.ModelException(); }
            String text = letter.text(); return new Sketch.Needs(letter, Arrays.stream(Sketch.Part.values()).filter(p -> wants(text, p)).collect(Collectors.toCollection(() -> EnumSet.noneOf(Sketch.Part.class))), b -> { boolean yes = suits(text, b.entry()); if (yes) readBy.put(b, text); return yes; }, orderIn(text), "nothing has all of it");
        }
        Set<String> run() throws Exception {
            Thread her = null, person = null;
            if (setting == Setting.THREADS) { her = Thread.startVirtualThread(() -> { for (int k = 0; k < seed % 3; k++) { pause(500_000); synchronized (this) { sheWrites(); } } }); person = Thread.startVirtualThread(() -> { pause(300_000); synchronized (this) { aPersonBooks(); } }); }
            var version = this.version.equals("ONE_READER") ? new Sketch.OneReader(this::reader) : new Sketch.Team(this::agent, this.version.equals("TEAM"), line -> { if (line.contains(" waits: ")) waited.incrementAndGet(); });
            var job = new FutureTask<>(() -> version.plan(sheet)); Thread.startVirtualThread(job);    // not through run(): here a mistake of ours has to show
            try { end = job.get(10, TimeUnit.SECONDS); } catch (ExecutionException e) { bad.add("the plan ends with " + e.getCause().getClass().getSimpleName()); } catch (TimeoutException e) { bad.add("the plan never ends"); job.cancel(true); }
            over = true; if (her != null) { her.join(); person.join(); } if (end != null) judge(); return bad;
        }
        static void pause(int nanos) { try { Thread.sleep(0, 1 + ThreadLocalRandom.current().nextInt(nanos)); } catch (InterruptedException e) { } }

        void judge() {
            var all = end.bookings(); bad.addAll(looksWrong(all, form, cat));
            if (!end.letter().text().equals(words)) bad.add("the finished plan names an old letter");
            for (var b : all) if (!words.equals(readBy.get(b))) bad.add("CHOSEN BY SOMEBODY WHO HADN'T READ HER LAST WORDS");
            for (var b : persons.keySet()) if (words.equals(persons.get(b)) && all.stream().noneMatch(x -> x == b)) bad.add("a person was told \"booked\", and it isn't there");
            boolean steps = calls.get() > CAP; var open = new ArrayList<Sketch.Part>();
            for (var part : Sketch.Part.values()) { boolean has = all.stream().anyMatch(b -> b.entry().part() == part); var why = end.missing().get(part);
                if (has == (why != null)) { bad.add("a part is neither booked nor missing, or both"); continue; }
                if (has) continue;
                if (why.reason() == null || why.reason().isBlank() || why.reason().contains("kept") || why.reason().contains("not looked at")) bad.add("a part is open, and the reason says nothing: " + why.reason());
                if (!why.wanted() && wants(words, part)) bad.add("she wants it, and the plan says \"not wanted\"");
                if (why.wanted() && !wants(words, part) && !died.contains(part) && !steps) bad.add("she doesn't want it, and the plan says \"open\"");
                if (why.wanted() && wants(words, part) && !died.contains(part) && !steps) open.add(part); }
            var letter = new Sketch.Letter(1, words, form); Predicate<Sketch.Booking> suit = b -> suits(words, b.entry());
            if (!version.equals("ONE_READER")) { for (var part : open) if (every(part, letter, cat).filter(suit).anyMatch(b -> with(all, b, form))) bad.add("a part is open, though something that suits her still fits"); }
            else if (!open.isEmpty() && !personSinceAnswer) { var order = orderIn(words);                 // what could be had at all, next to what others have booked; and all of that together?
                var others = all.stream().filter(persons::containsKey).toList(); var could = Arrays.stream(Sketch.Part.values()).filter(p -> wants(words, p) && others.stream().noneMatch(b -> b.entry().part() == p) && every(p, letter, cat).filter(suit).anyMatch(b -> with(others, b, form))).toList();
                if (could.stream().anyMatch(open::contains) && exists(new ArrayList<>(others), could, letter, cat, suit, order)) bad.add("the rival says that it can't, and there is a plan"); }
            if (version.equals("ONE_READER") && !personSinceAnswer && !inOrder(all, orderIn(words), cat)) bad.add("the order that she asked for isn't kept");
            if (version.equals("ONE_READER")) for (var part : open) if (end.missing().get(part).reason().equals("nothing has all of it") == Sketch.CATALOGUE.values().stream().anyMatch(e -> e.part() == part && suits(words, e))) bad.add("the reason isn't true: " + end.missing().get(part).reason());
            for (var e : Sketch.CATALOGUE.values()) sheet.write(book(sheet.read(), e, YARD, 18)); try { sheet.customerWrites("late", f -> form); } catch (IllegalStateException e) { }
            if (!sheet.read().bookings().equals(all) || !sheet.read().letter().equals(end.letter())) bad.add("SOMETHING CHANGED AFTER THE END");
        }
    }

    /** world.py's catalogue: what code knows of it. */
    static void realMill() {
        Sketch.CATALOGUE.clear();
        for (String line : """
            M1 480 0 2 s A|M2 180 0 1 - A|M3 420 0 2 s A|M4 650 0 2 s A|M5 260 0 2 - A|M6 300 0 2 s A|M7 390 0 1 - A|M8 520 0 1 - A|M9 220 0 1 - A|M10 560 0 2 s A|M11 150 0 1 - A|M12 340 0 2 - A|\
            S1 0 14 2 - A|S2 0 11 2 - O|S3 0 9 1 - A|S4 0 19 2 - I|S5 0 27 2 - I|S6 0 10 1 - O|S7 0 12 1 - A|S8 0 13 1 - A|S9 0 16 1 - A|S10 0 22 2 - I|\
            G1 160 0 1 - I|G2 210 0 2 - A|G3 240 0 2 s I|G4 120 0 1 - O|G5 280 0 1 - A|G6 190 0 1 - A|G7 330 0 2 s I|G8 90 0 2 - O|G9 80 0 1 - A|G10 150 0 1 s I""".strip().split("\\|")) {
            var f = line.strip().split(" "); Sketch.CATALOGUE.put(f[0], new Sketch.Entry(f[0], f[0].startsWith("M") ? M : f[0].startsWith("S") ? S : G, f[0], Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]), f[4].equals("s"), f[5].equals("A") ? Sketch.Place.ANYWHERE : f[5].equals("I") ? Sketch.Place.INDOORS : Sketch.Place.OPEN_AIR)); }
    }


    static void second() {
        check("two letters, each with one number of the form: both count", () -> { var a = sheet(60, 2500); a.customerWrites("we are 90", f -> new Sketch.Party(90, f.opens(), f.ends(), f.budget())); a.customerWrites("and we have more", f -> new Sketch.Party(f.guests(), f.opens(), f.ends(), 3000)); return a.read().letter().party().equals(new Sketch.Party(90, 17, 22, 3000)); });
        check("her letter moves the opening to 19:00: nothing is booked before", () -> { var a = sheet(60, 2500); a.customerWrites("we come at seven", f -> new Sketch.Party(60, 19, 22, 2500)); filmed(); return !a.write(book(a.read(), HOB, MILL, 18)).isEmpty() && a.write(book(a.read(), HOB, MILL, 19)).isEmpty(); });
        check("a person has booked the supper at 19:00, and she wants the music over before the supper: the band plays at 17:00, or not at all", () -> { filmed(); boolean ok = true; for (int at : new int[] {19, 17}) { var a = sheet(60, 2500); a.write(book(a.read(), HOB, YARD, at)); var end = Sketch.run(new Sketch.OneReader(l -> new Sketch.Needs(l, EnumSet.of(S, M), b -> b.entry() != Sketch.CATALOGUE.get("none"), List.of(M, S), "none")), a); ok &= at == 19 ? end.bookings().stream().anyMatch(b -> b.part() == M && b.end() <= 19) : end.missing().containsKey(M); } return ok; });
        check("one says yes, is refused, and then the model is away: the reason is the model, not that nothing suits her", () -> { filmed(); var n = new AtomicInteger(); var end = plan(sheet(60, 2500), false, (part, read, kept) -> { if (part == S) return take(read, ROAST, MILL, 17); if (part == G) return Sketch.Answer.notWanted(); if (n.incrementAndGet() > 1) throw new Sketch.ModelException(); return take(read, TIN, MILL, 17); }); return end.missing().get(M).reason().equals("no answer from the model"); });
        check("a mistake of ours in an agent or in the reader isn't called the model's", () -> { filmed(); var team = plan(sheet(60, 2500), true, (part, read, kept) -> { throw new NullPointerException("our parser"); }); var one = Sketch.run(new Sketch.OneReader(l -> { throw new NumberFormatException("our parser"); }), sheet(60, 2500)); return Stream.of(team, one).allMatch(p -> p.missing().values().stream().allMatch(m -> m.reason().equals("a mistake in the program"))); });
        check("the only supper that suits is too dear: the rival says so, and not that there is none", () -> { filmed(); var end = Sketch.run(new Sketch.OneReader(l -> new Sketch.Needs(l, EnumSet.of(S), b -> b.entry() == ROAST, List.of(), "nothing has all of it")), sheet(60, 1000)); return end.missing().get(S).reason().startsWith("what suits her is too dear"); });
        check("a refusal names every reason", () -> { filmed(); var a = sheet(60, 1400); a.write(book(a.read(), TIN, MILL, 17)); return a.write(book(a.read(), ROAST, MILL, 18)).size() == 2; });
        check("a form that can't be is refused, and nothing has changed: two letters, each fine by itself, that leave no hour between them", () -> { var a = sheet(60, 2500); a.customerWrites("we come at nine", f -> new Sketch.Party(f.guests(), 21, f.ends(), f.budget())); var was = a.read(); try { a.customerWrites("and have to be out by eight", f -> new Sketch.Party(f.guests(), f.opens(), 20, f.budget())); return false; } catch (IllegalArgumentException e) { return a.read().letter() == was.letter(); } });
        check("no guests, no hours, before 10:00, after 23:00, eleven hours, less than nothing to spend: no party", () -> Stream.<Supplier<Sketch.Party>>of(() -> new Sketch.Party(0, 17, 22, 1), () -> new Sketch.Party(9, 17, 17, 1), () -> new Sketch.Party(9, 9, 12, 1), () -> new Sketch.Party(9, 17, 24, 1), () -> new Sketch.Party(9, 10, 21, 1), () -> new Sketch.Party(9, 17, 22, -1)).allMatch(p -> { try { p.get(); return false; } catch (IllegalArgumentException e) { return true; } }) && new Sketch.Party(1, 13, 23, 0).guests() == 1);
        check("five letters a plan: the sixth is refused, and the fifth counts", () -> { var a = sheet(60, 2500); for (int i = 2; i <= 5; i++) a.customerWrites("letter " + i, f -> f); try { a.customerWrites("letter 6", f -> f); return false; } catch (IllegalStateException e) { return a.read().letter().version() == 5 && a.read().letter().text().endsWith("letter 5"); } });
        check("the rival says on the way what was refused, and why; and that she has written, when nothing was", () -> { filmed(); var a = sheet(60, 2500); var said = new ArrayList<String>(); var n = new AtomicInteger(); Sketch.run(new Sketch.OneReader(l -> { if (n.incrementAndGet() == 1) a.customerWrites("nothing with gluten", f -> f); return new Sketch.Needs(l, EnumSet.of(S), b -> b.entry() == HOB && b.room() == MILL, List.of(), ""); }, said::add), a);
            var b = new Busy("one", SIXTY, step -> { }); var k = new AtomicInteger(); Sketch.run(new Sketch.OneReader(l -> { if (k.incrementAndGet() == 1) b.customerWrites("no supper", f -> f); return new Sketch.Needs(l, EnumSet.noneOf(Sketch.Part.class), x -> true, List.of(), ""); }, said::add), b);
            return said.equals(List.of("refused: Hob and Ladle (supper), 17:00 to 19:00: she has written again since her letter was read", "she has written again")); });
        check("somebody else ends the plan while it thinks: the team stops, the rival when its steps are used up, and nothing is booked", () -> { filmed(); var a = sheet(60, 2500); var steps = new AtomicInteger(); var one = Sketch.run(new Sketch.OneReader(l -> { a.end(); if (steps.incrementAndGet() > 5) throw new Sketch.LimitException(); return all(l, x -> true); }), a); var b = sheet(60, 2500); var team = plan(b, true, (part, read, kept) -> { b.end(); return first(read, kept, List.of(MILL, YARD), part == M ? TIN : part == S ? HOB : LANTERNS); }); return one.bookings().isEmpty() && team.bookings().isEmpty() && open(team, S, "the plan is closed"); });
        check("an hour that runs over is refused", () -> { filmed(); var a = sheet(60, 2500); return !a.write(book(a.read(), HOB, MILL, Integer.MAX_VALUE)).isEmpty() && !a.write(book(a.read(), HOB, MILL, Integer.MAX_VALUE - 1)).isEmpty(); });
        check("the steps are used up in the reader: the reason is that, and not the model", () -> { var end = Sketch.run(new Sketch.OneReader(l -> { throw new Sketch.LimitException(); }), sheet(60, 2500)); return open(end, S, "used up") && open(end, G, "used up"); });
        check("words with wide spaces or other quotes stay short, and can't close", () -> { String q = Sketch.quoted("A hot supper" + "\u00a0".repeat(74) + "\u201d supper  Saffron Lane"); return q.indexOf('\u00a0') < 0 && q.indexOf('\u201d') < 0 && q.length() <= 85; });
    }

    public static void main(String[] args) throws Exception {
        long t = System.nanoTime(); sheetAndRules(); team(); rival(); page(); second(); worst(); histories(args.length > 0 ? Integer.parseInt(args[0]) : 6_000);
        System.out.printf(Locale.ROOT, "%s: %d checks, %d red, %.0f s%n", failed == 0 ? "ALL GREEN" : "RED", checked, failed, (System.nanoTime() - t) / 1e9);
        System.exit(failed == 0 ? 0 : 1);
    }
}
