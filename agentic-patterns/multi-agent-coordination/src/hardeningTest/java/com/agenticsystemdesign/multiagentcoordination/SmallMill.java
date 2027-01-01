package com.agenticsystemdesign.multiagentcoordination;

import com.agenticsystemdesign.multiagentcoordination.mill.Entry;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.mill.Place;
import com.agenticsystemdesign.multiagentcoordination.mill.Room;
import com.agenticsystemdesign.multiagentcoordination.plan.Missing;
import com.agenticsystemdesign.multiagentcoordination.plan.Order;
import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.plan.Plans;
import com.agenticsystemdesign.multiagentcoordination.rival.Needs;
import com.agenticsystemdesign.multiagentcoordination.rival.OneReader;
import com.agenticsystemdesign.multiagentcoordination.rival.PlanSearch;
import com.agenticsystemdesign.multiagentcoordination.rival.Reader;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Rules;
import com.agenticsystemdesign.multiagentcoordination.sheet.Sheet;
import com.agenticsystemdesign.multiagentcoordination.sheet.Snapshot;
import com.agenticsystemdesign.multiagentcoordination.sheet.Understood;
import com.agenticsystemdesign.multiagentcoordination.team.Agent;
import com.agenticsystemdesign.multiagentcoordination.team.Answer;
import com.agenticsystemdesign.multiagentcoordination.team.Team;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/** A mill with a handful of entries, agents made of code instead of a model, and things that happen just before a step. */
public final class SmallMill {

    public static final Party SIXTY = new Party(60, 17, 22, 2500);
    public static final Entry TIN = new Entry("M1", Part.MUSIC, "The Tin Larks", 480, 0, 2, true, Place.ANYWHERE, null, "");
    public static final Entry CHOIR = entry("M11", Part.MUSIC, 150, 1);
    public static final Entry ROAST = new Entry("S10", Part.SUPPER, "Roast and Co", 0, 22, 2, false, Place.INDOORS, null, "");
    public static final Entry HOB = new Entry("S1", Part.SUPPER, "Hob and Ladle", 0, 14, 2, false, Place.ANYWHERE, null, "");
    public static final Entry CURRY = new Entry("S4", Part.SUPPER, "Saffron Lane", 0, 19, 2, false, Place.INDOORS, null, "");
    public static final Entry LANTERNS = entry("G2", Part.GAMES, 210, 2);
    public static final Entry STORIES = entry("G9", Part.GAMES, 80, 1);

    public final Mill mill;
    public final Rules rules;

    public SmallMill(Entry... entries) {
        mill = new Mill(List.of(entries));
        rules = new Rules(mill);
    }

    public static SmallMill filmed() {
        return new SmallMill(TIN, CHOIR, ROAST, HOB, CURRY, LANTERNS, STORIES);
    }

    public static Entry entry(String id, Part part, int fee, int hours) {
        return new Entry(id, part, id, fee, 0, hours, false, Place.ANYWHERE, null, "");
    }

    public Sheet sheet(int guests, int budget) {
        return new Sheet(rules, "one", new Party(guests, 17, 22, budget));
    }

    // ── Agents and a reader made of code ─────────────────────────────

    public static Booking book(Snapshot read, Entry entry, Room room, int hour) {
        return new Booking(read.letter(), entry, room, hour, Understood.BY_HAND);
    }

    public static Answer take(Snapshot read, Entry entry, Room room, int hour) {
        return Answer.chosen(book(read, entry, room, hour), entry.price(read.letter().party()));
    }

    public static Answer notWanted() {
        return Answer.notWanted(null);
    }

    /** Takes the first place where one of these still stands, for the money that it may use. Nothing there: says so. */
    public Answer first(Snapshot read, int kept, List<Room> rooms, Entry... entries) {
        Party party = read.letter().party();
        int least = Arrays.stream(entries).mapToInt(entry -> entry.price(party)).min().orElseThrow();
        for (Entry entry : entries) {
            for (int hour = party.opens(); hour < party.ends(); hour++) {
                for (Room room : rooms) {
                    Booking booking = book(read, entry, room, hour);
                    if (entry.price(party) <= read.left() - kept
                            && rules.against(booking, read.bookings(), party).isEmpty()) {
                        return Answer.chosen(booking, least);
                    }
                }
            }
        }
        return Answer.none("nothing left has all of it");
    }

    public Plan team(Sheet sheet, boolean sideBySide, Consumer<String> onTheWay, Agent agent) {
        return Plans.run(new Team(mill, agent, sideBySide, onTheWay), sheet);
    }

    public Plan team(Sheet sheet, boolean sideBySide, Agent agent) {
        return team(sheet, sideBySide, line -> { }, agent);
    }

    public Plan reader(Sheet sheet, Consumer<String> onTheWay, Reader reader) {
        return Plans.run(new OneReader(reader, new PlanSearch(mill), onTheWay), sheet);
    }

    public Plan reader(Sheet sheet, Reader reader) {
        return reader(sheet, line -> { }, reader);
    }

    /** She wants all three. */
    public static Needs all(Letter letter, Predicate<Booking> fits) {
        return needs(letter, List.of(Part.values()), fits, Order.NONE);
    }

    public static Needs needs(Letter letter, List<Part> wanted, Predicate<Booking> fits, Order order) {
        return new Needs(letter, Set.copyOf(wanted), fits, order, "nothing has all of it", Map.of());
    }

    // ── What came out ────────────────────────────────────────────────

    public static List<Entry> entries(Plan plan) {
        return plan.bookings().stream().map(Booking::entry).toList();
    }

    public static String why(Plan plan, Part part) {
        Missing missing = plan.missing().get(part);
        return missing == null ? "booked" : (missing.wanted() ? "open: " : "not wanted: ") + missing.reason();
    }

    /** How often each part's agent was asked. */
    public static final class Calls {
        private final Map<Part, Integer> of = new ConcurrentHashMap<>();

        public int add(Part part) {
            return of.merge(part, 1, Integer::sum);
        }

        public int of(Part part) {
            return of.getOrDefault(part, 0);
        }

        public int all() {
            return of.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    /** Something can happen just before any step that takes the lock: her letter, or somebody else's booking. */
    public static class Busy extends Sheet {

        private final Consumer<Busy> before;
        private boolean inside;

        public Busy(Rules rules, String text, Party party, Consumer<Busy> before) {
            super(rules, text, party);
            this.before = before;
        }

        private void happens() { // without the lock: what happens may take others
            if (!inside) {
                inside = true;
                try {
                    before.accept(this);
                } finally {
                    inside = false;
                }
            }
        }

        @Override
        public Snapshot read() {
            happens();
            return super.read();
        }

        @Override
        public List<String> write(Booking... together) {
            happens();
            return super.write(together);
        }

        @Override
        public boolean close(Letter planned) {
            happens();
            return super.close(planned);
        }
    }

    public static UnaryOperator<Party> same() {
        return form -> form;
    }
}
