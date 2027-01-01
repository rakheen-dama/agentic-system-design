package com.agenticsystemdesign.multiagentcoordination.team;

import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.plan.Calls;
import com.agenticsystemdesign.multiagentcoordination.plan.Missing;
import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.plan.Planner;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Sheet;
import com.agenticsystemdesign.multiagentcoordination.sheet.Snapshot;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Three agents on one sheet, side by side or one after the other. It starts them, hands their bookings in one by one, and
 * sends a refused one back to look again. Money that it keeps for the others is a courtesy and an estimate: the sheet knows
 * nothing of it, and it never says no for good.
 */
public final class Team implements Planner {

    private static final int LOOKS = 3;

    private final Mill mill;
    private final Agent agent;
    private final boolean sideBySide;
    private final Consumer<String> onTheWay;

    public Team(Mill mill, Agent agent, boolean sideBySide, Consumer<String> onTheWay) {
        this.mill = mill;
        this.agent = agent;
        this.sideBySide = sideBySide;
        this.onTheWay = onTheWay;
    }

    @Override
    public Plan plan(Sheet sheet) {
        while (true) { // she may write again and again: five letters a plan, and the run's steps, end that
            Snapshot before = sheet.read();
            Map<Part, Answer> last = round(before, sheet);
            if (sheet.close(before.letter())) {
                return Plan.of(sheet.read(), part -> missing(last.get(part)));
            }
            onTheWay.accept("she has written again: everything is planned anew");
        }
    }

    private static Missing missing(Answer answer) {
        return new Missing(answer.wanted(), answer.reason(), answer.understood());
    }

    /** A round belongs to one letter. Whoever had to wait for money gets another turn. */
    private Map<Part, Answer> round(Snapshot before, Sheet sheet) {
        Map<Part, Answer> last = sideBySide ? SideBySide.ask(agent, before) : nobodyAskedYet(before);
        Map<Part, Integer> keep = keepFor(last, before.letter().party());
        while (last.values().stream().anyMatch(Answer::waits)) {
            int estimates = keep.size();
            last.replaceAll((part, answer) -> {
                if (!answer.waits()) {
                    return answer; // booked, not wanted, or given up
                }
                Integer own = keep.remove(part);
                Answer end = turn(part, answer, before.letter(), keep, sheet);
                if (end.waits() && own != null) {
                    keep.put(part, own);
                }
                return end;
            });
            if (keep.size() == estimates) { // nobody got any further: from now on nothing is kept
                keep.clear();
            }
        }
        return last;
    }

    /** One part's turn, three looks at most: it ends booked, open with a reason, or waiting for money. */
    private Answer turn(Part part, Answer answer, Letter letter, Map<Part, Integer> keep, Sheet sheet) {
        int kept = sum(keep);
        for (int look = 1; look <= LOOKS; look++) {
            Snapshot now = sheet.read();
            if (now.letter() != letter || now.has(part)) {
                return answer.off("not looked at any more"); // she wrote, or it is booked
            }
            if (answer.booking() == null) {
                answer = consult(part, now, answer, kept); // the model: seconds
                if (answer.booking() == null) {
                    return answer;
                }
            }
            int free = sheet.read().left() - kept;
            if (kept > 0 && answer.booking().price() > free) { // only an estimate says no: never for good
                onTheWay.accept(whyItWaits(answer.booking(), free + kept, keep));
                if (answer.atLeast() > free || look == LOOKS) {
                    return answer.waiting(); // for its next turn
                }
                answer = answer.off("too dear for now");
                continue;
            }
            List<String> no = sheet.write(answer.booking());
            if (no.isEmpty()) {
                return answer.off("booked");
            }
            onTheWay.accept("%s refused: %s".formatted(part, String.join("; ", no)));
            answer = answer.off(String.join("; ", no)); // it is refused, and looks again
        }
        return answer;
    }

    /**
     * At first an agent is offered everything, since the others may not be wanted; after that, not the money that is kept for
     * them. A "not wanted" counts only as a first answer: later it means that nothing here suits her.
     */
    private Answer consult(Part part, Snapshot now, Answer before, int kept) {
        if (before == Answer.NOT_ASKED) {
            return Calls.ask(() -> agent.answer(part, now, 0), Answer::none);
        }
        Answer answer = Calls.ask(() -> agent.answer(part, now, kept), before::off);
        if (!answer.wanted()) {
            answer = before.off("nothing that is left suits her"); // she did want it a moment ago
        }
        return answer.booking() == null && kept > 0 ? answer.waiting() : answer;
    }

    private static String whyItWaits(Booking booking, int left, Map<Part, Integer> keep) {
        return "%s waits: %s costs £%d; £%d is left, and £%d of it is kept for %s".formatted(booking.part(), booking,
                booking.price(), left, sum(keep),
                keep.keySet().stream().map(Part::toString).collect(Collectors.joining(" and ")));
    }

    private static Map<Part, Answer> nobodyAskedYet(Snapshot before) {
        Map<Part, Answer> last = new LinkedHashMap<>();
        before.open().forEach(part -> last.put(part, Answer.NOT_ASKED));
        return last;
    }

    /**
     * For each part that isn't settled: the cheapest entry that has what its agent wrote down, or, if it wasn't asked yet, the
     * cheapest of its catalogue.
     */
    private Map<Part, Integer> keepFor(Map<Part, Answer> answers, Party party) {
        Map<Part, Integer> keep = new EnumMap<>(Part.class);
        answers.forEach((part, answer) -> {
            if (answer == Answer.NOT_ASKED) {
                keep.put(part, mill.cheapest(part, party));
            } else if (answer.waits()) {
                keep.put(part, answer.atLeast());
            }
        });
        return keep;
    }

    private static int sum(Map<Part, Integer> keep) {
        return keep.values().stream().mapToInt(Integer::intValue).sum();
    }
}
