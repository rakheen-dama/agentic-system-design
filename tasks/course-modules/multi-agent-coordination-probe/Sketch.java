import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * The board of the plan, tried without a model: random agents, random delays, a customer who changes her mind.
 * java Sketch.java [none|check-outside|no-version|no-money|late|two-desks]   the word breaks one guarantee
 */
public class Sketch {
    enum Part { MUSIC, SUPPER, GAMES }
    record Party(int guests, int opens, int ends, int budget) { }
    record Item(String id, Part part, int fee, int head, int hours) { int cost(int guests) { return fee + head * guests; } }
    record Order(Part first, Part then) { }
    /** What everybody has to go by. A new version whenever the customer writes again. */
    record Brief(int version, String letter, Party party, Set<Part> wanted, List<Order> orders) { }
    record Booking(Item item, String room, int start) { int end() { return start + item.hours; } }

    static String broken = "none";

    /** One party's sheet. Everything that decides is inside one lock; no lock is held while a model thinks. */
    static final class Sheet {
        private Brief brief;
        private final Map<Part, Booking> booked = new EnumMap<>(Part.class);
        private boolean closed;
        private final Set<Part> handedOut = EnumSet.noneOf(Part.class);

        Sheet(Brief brief) { this.brief = brief; }

        /** The only maker of a snapshot, and a proposal can't be made without one. */
        static final class Snapshot {
            final Brief brief; final Map<Part, Booking> booked;
            private Snapshot(Brief brief, Map<Part, Booking> booked) { this.brief = brief; this.booked = Map.copyOf(booked); }
        }
        /** One part, one owner: handed out once. */
        static final class Assignment { final Part part; private Assignment(Part part) { this.part = part; } }

        synchronized Assignment assign(Part part) {
            if (!handedOut.add(part)) throw new IllegalStateException(part + " has an owner");
            return new Assignment(part);
        }
        synchronized Snapshot read() { return new Snapshot(brief, booked); }

        /** Empty when it is on the sheet; else every reason why it isn't. */
        List<String> write(Proposal p) {
            if (broken.equals("check-outside")) {
                List<String> no = refuse(p);
                if (no.isEmpty()) { Thread.yield(); synchronized (this) { booked.put(p.assignment.part, p.booking); } }
                return no;
            }
            synchronized (this) {
                List<String> no = refuse(p);
                if (no.isEmpty()) booked.put(p.assignment.part, p.booking);
                return no;
            }
        }
        private synchronized List<String> refuse(Proposal p) {
            if (closed && !broken.equals("late")) return List.of("the plan is closed");
            if (p.basedOn.brief.version != brief.version && !broken.equals("no-version")) return List.of("the customer has written again");
            var no = new ArrayList<String>(); Part part = p.assignment.part; Booking b = p.booking; Party party = brief.party;
            int spent = b.item.cost(party.guests);
            for (var e : booked.entrySet()) {
                if (e.getKey() == part) continue;
                Booking o = e.getValue(); spent += o.item.cost(party.guests);
                if (o.room.equals(b.room) && o.start < b.end() && b.start < o.end()) no.add("room taken");
                for (Order r : brief.orders) {
                    if (r.first == part && r.then == e.getKey() && b.end() > o.start) no.add("order");
                    if (r.then == part && r.first == e.getKey() && o.end() > b.start) no.add("order");
                }
            }
            if (spent > party.budget && !broken.equals("no-money")) no.add("over the budget");
            return no;
        }
        /** The customer writes again: a new brief, and nothing that was planned for the old one stays on the sheet. */
        synchronized void change(Brief next) { if (closed) throw new IllegalStateException("closed"); brief = next; booked.clear(); }
        synchronized Optional<Snapshot> close(int version) { // nothing if she has written since: go round again
            if (brief.version != version) return Optional.empty();
            closed = true; return Optional.of(new Snapshot(brief, booked));
        }
        synchronized Snapshot end() { closed = true; return new Snapshot(brief, booked); }
    }
    /** Made only by an agent, from a snapshot. It has no field for the part: that is the assignment's. */
    record Proposal(Sheet.Assignment assignment, Sheet.Snapshot basedOn, Booking booking) { }

    static final List<Item> ITEMS = new ArrayList<>();
    static final String[] ROOMS = {"FLOOR", "YARD"};
    static { var r = new Random(1); for (Part p : Part.values()) for (int i = 0; i < 8; i++) ITEMS.add(new Item(p + "" + i, p, p == Part.SUPPER ? 0 : 100 + r.nextInt(6) * 100, p == Part.SUPPER ? 9 + r.nextInt(15) : 0, 1 + r.nextInt(2))); }

    static Proposal think(Sheet.Assignment a, Sheet.Snapshot s) throws InterruptedException {
        var r = ThreadLocalRandom.current(); Thread.sleep(0, r.nextInt(400_000));
        var mine = ITEMS.stream().filter(i -> i.part == a.part).toList(); Party p = s.brief.party;
        return new Proposal(a, s, new Booking(mine.get(r.nextInt(mine.size())), ROOMS[r.nextInt(2)], p.opens + r.nextInt(Math.max(1, p.ends - p.opens - 1))));
    }
    /** Says in plain words what a finished sheet has to be; it shares no code with refuse(). */
    static List<String> judge(Sheet.Snapshot s, Brief truth) {
        var bad = new ArrayList<String>(); if (s.brief.version != truth.version) bad.add("planned for an old letter");
        var hours = new HashSet<String>(); int money = 0;
        for (Booking b : s.booked.values()) { for (int h = b.start; h < b.start + b.item.hours; h++) if (!hours.add(b.room + h)) bad.add("two things in one room"); money += b.item.fee + b.item.head * truth.party.guests; }
        if (money > truth.party.budget) bad.add("too dear");
        for (Order o : truth.orders) if (s.booked.containsKey(o.first) && s.booked.containsKey(o.then)) { Booking a = s.booked.get(o.first); if (a.start + a.item.hours > s.booked.get(o.then).start) bad.add("wrong order"); }
        return bad;
    }
    public static void main(String[] args) throws Exception {
        if (args.length > 0) broken = args[0];
        var found = new TreeMap<String, Integer>(); int refused = 0, full = 0, changedInFlight = 0, runs = 4000; var refusals = new AtomicInteger(); var stale = new AtomicInteger();
        for (int n = 0; n < runs; n++) {
            var first = new Brief(1, "letter", new Party(60, 17, 22, 1500), EnumSet.allOf(Part.class), List.of(new Order(Part.GAMES, Part.SUPPER)));
            var second = new Brief(2, "letter + more", new Party(90, 17, 22, 1500), EnumSet.allOf(Part.class), List.of(new Order(Part.SUPPER, Part.MUSIC)));
            var sheet = new Sheet(first); boolean changes = n % 2 == 0; var marks = new ConcurrentHashMap<Booking, Integer>(); var truth = new AtomicReference<>(first);
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                if (changes) pool.submit(() -> { Thread.sleep(0, ThreadLocalRandom.current().nextInt(900_000)); try { sheet.change(second); truth.set(second); } catch (IllegalStateException closed) { } return null; });
                var owners = new EnumMap<Part, Sheet.Assignment>(Part.class); for (Part p : Part.values()) owners.put(p, sheet.assign(p));
                Sheet.Snapshot end = null;
                for (int round = 0; round < 3 && end == null; round++) {
                    int version = sheet.read().brief.version; var jobs = new ArrayList<Future<?>>();
                    for (var a : owners.values()) jobs.add(pool.submit(() -> { for (int i = 0; i < 6; i++) { var p = think(a, sheet.read()); var no = sheet.write(p); if (no.isEmpty()) { marks.put(p.booking, p.basedOn.brief.version); return null; } refusals.incrementAndGet(); if (no.getFirst().startsWith("the customer")) stale.incrementAndGet(); } return null; }));
                    for (var j : jobs) j.get();
                    end = sheet.close(version).orElse(null);
                }
                if (end == null) end = sheet.end();
                // an agent that comes back after the end
                var before = Map.copyOf(end.booked); sheet.write(new Proposal(owners.get(Part.MUSIC), sheet.read(), new Booking(ITEMS.get(0), "LOFT", 17)));
                if (!sheet.read().booked.equals(before)) found.merge("written after the end", 1, Integer::sum);
                for (String b : judge(end, truth.get())) found.merge(b, 1, Integer::sum);
                for (Booking b : end.booked.values()) if (marks.getOrDefault(b, end.brief.version) != end.brief.version) found.merge("a part that was planned for the old letter", 1, Integer::sum);
                if (end.booked.size() == 3) full++;
            }
        }
        System.out.printf("%-14s %d histories, %d refusals (%d because she wrote again), %d complete plans; wrong: %s%n", broken, runs, refusals.get(), stale.get(), full, found.isEmpty() ? "none" : found);
    }
}
