package com.agenticsystemdesign.multiagentcoordination.exam;

import com.agenticsystemdesign.multiagentcoordination.exam.ExamLetter.Wish;
import com.agenticsystemdesign.multiagentcoordination.exam.Result.Placed;
import com.agenticsystemdesign.multiagentcoordination.mill.Entry;
import com.agenticsystemdesign.multiagentcoordination.mill.Facts;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.mill.Place;
import com.agenticsystemdesign.multiagentcoordination.mill.Room;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What is right, for the exam: written again from the catalogue and the rules in words, and without the module's own
 * {@code Rules} and {@code PlanSearch}. A mistake in those shows here.
 */
public final class ExamWorld {

    private static final JsonMapper JSON = JsonMapper.shared();

    private final Mill mill;

    public ExamWorld(Mill mill) {
        this.mill = mill;
    }

    /** Whether everything that she wants can be had together: tries every combination. */
    public boolean canBeDone(ExamLetter letter) {
        List<List<Placed>> options = new ArrayList<>();
        for (Part part : Part.values()) {
            if (letter.wants(part)) {
                options.add(alone(letter, part));
            }
        }
        return extend(letter, options, List.of());
    }

    private boolean extend(ExamLetter letter, List<List<Placed>> options, List<Placed> plan) {
        if (plan.size() == options.size()) {
            return true;
        }
        for (Placed next : options.get(plan.size())) {
            List<Placed> with = new ArrayList<>(plan);
            with.add(next);
            if (between(letter.party(), with).isEmpty() && orderBroken(letter, with).isEmpty()
                    && extend(letter, options, with)) {
                return true;
            }
        }
        return false;
    }

    private List<Placed> alone(ExamLetter letter, Part part) {
        List<Placed> all = new ArrayList<>();
        for (Entry entry : mill.entries(part)) {
            for (Room room : Room.values()) {
                for (int hour = letter.party().opens(); hour < letter.party().ends(); hour++) {
                    Placed one = new Placed(part, entry.id(), room, hour);
                    if (impossible(letter.party(), one).isEmpty() && missed(letter, one).isEmpty()) {
                        all.add(one);
                    }
                }
            }
        }
        return all;
    }

    /** What is wrong with one of them by itself. */
    public List<String> impossible(Party party, Placed one) {
        Entry entry = entry(one);
        int end = one.start() + entry.hours();
        boolean yard = one.room() == Room.YARD;
        List<String> wrong = new ArrayList<>();
        if (one.start() < party.opens() || end > party.ends() || end > (yard ? 21 : 23)) {
            wrong.add(one + " at an hour when it can't be");
        }
        if (party.guests() > (one.room() == Room.LOFT ? 45 : yard ? 150 : 120) || yard && entry.socket()
                || yard && entry.place() == Place.INDOORS || !yard && entry.place() == Place.OPEN_AIR) {
            wrong.add(one + " in a room where it can't be");
        }
        return wrong;
    }

    /** What is wrong between them: one room at one time, one budget. */
    public List<String> between(Party party, List<Placed> plan) {
        List<String> wrong = new ArrayList<>();
        int bill = 0;
        for (int i = 0; i < plan.size(); i++) {
            Placed one = plan.get(i);
            bill += entry(one).fee() + entry(one).perGuest() * party.guests();
            for (Placed other : plan.subList(i + 1, plan.size())) {
                if (one.room() == other.room() && one.start() < other.start() + entry(other).hours()
                        && other.start() < one.start() + entry(one).hours()) {
                    wrong.add("a room twice: " + one + " and " + other);
                }
            }
        }
        if (bill > party.budget()) {
            wrong.add("too dear together: £%d of £%d".formatted(bill, party.budget()));
        }
        return wrong;
    }

    public List<String> orderBroken(ExamLetter letter, List<Placed> plan) {
        List<String> wrong = new ArrayList<>();
        for (List<String> pair : letter.order()) {
            for (Placed first : plan) {
                for (Placed then : plan) {
                    if (first.part().toString().equals(pair.getFirst()) && then.part().toString().equals(pair.getLast())
                            && first.start() + entry(first).hours() > then.start()) {
                        wrong.add("the order " + String.join(" before ", pair));
                    }
                }
            }
        }
        return wrong;
    }

    /** Her wishes that it doesn't have. */
    public List<String> missed(ExamLetter letter, Placed one) {
        return letter.wishes(one.part()).stream().filter(wish -> !holds(wish, value(wish.field(), one, letter.party())))
                .map(wish -> one + ": " + wish).toList();
    }

    private static boolean holds(Wish wish, JsonNode is) {
        return switch (wish.operator()) {
            case "==" -> is.equals(wish.value());
            case "!=" -> !is.equals(wish.value());
            case "<=" -> is.asInt() <= wish.value().asInt();
            case ">=" -> is.asInt() >= wish.value().asInt();
            case "in" -> wish.value().valueStream().anyMatch(is::equals);
            default -> throw new IllegalArgumentException(wish.operator());
        };
    }

    private JsonNode value(String field, Placed one, Party party) {
        Entry entry = entry(one);
        Object value = switch (field) {
            case "cost" -> entry.fee() + entry.perGuest() * party.guests();
            case "room" -> one.room().name();
            case "indoors" -> one.room() != Room.YARD;
            case "stepfree" -> one.room() != Room.LOFT;
            case "start" -> one.start();
            case "end" -> one.start() + entry.hours();
            default -> switch (entry.facts()) {
                case Facts.Music music -> switch (field) {
                    case "style" -> music.style();
                    case "loud" -> music.loud();
                    case "dance" -> music.dance();
                    default -> throw new IllegalArgumentException(field);
                };
                case Facts.Supper supper -> switch (field) {
                    case "vegan" -> supper.vegan();
                    case "nutfree" -> supper.nutFree();
                    case "glutenfree" -> supper.glutenFree();
                    case "hot" -> supper.hot();
                    case "seated" -> supper.seated();
                    default -> throw new IllegalArgumentException(field);
                };
                case Facts.Games games -> switch (field) {
                    case "lo" -> games.youngest();
                    case "hi" -> games.oldest();
                    case "quiet" -> games.quiet();
                    default -> throw new IllegalArgumentException(field);
                };
            };
        };
        return JSON.valueToTree(value);
    }

    private Entry entry(Placed one) {
        return mill.entries(one.part()).stream().filter(entry -> entry.id().equals(one.entry())).findFirst().orElseThrow();
    }
}
