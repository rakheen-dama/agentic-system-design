package com.agenticsystemdesign.multiagentcoordination.exam;

import com.agenticsystemdesign.multiagentcoordination.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Room;
import com.agenticsystemdesign.multiagentcoordination.plan.Missing;
import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * One letter, planned by one version: how it ended, and every call on the way. This is a line of the results file, and all
 * that the grader gets.
 *
 * @param stop    why this is no answer of the model's, or null if it is one
 * @param booked what somebody was told is booked
 * @param open   every other part: {@code wanted} or not, and the reason
 * @param calls  in the order in which they came back, failed ones too
 * @param earlier calls of tries that came to nothing, when the plan was made again
 * @param waited milliseconds from the letter to the end of the plan
 */
public record Result(String letter, Version version, Stop stop, List<Placed> booked, Map<Part, Open> open, List<Call> calls,
                     List<Call> earlier, List<String> onTheWay, long waited) {

    /** Who has ended it: the model, which gave no answer, or we. */
    public enum By { MODEL, OUR_LIMIT, OUR_MISTAKE }

    public record Stop(By by, String what) { }

    public record Placed(Part part, String entry, Room room, int start) {

        @Override
        public String toString() {
            return "%s %s %s %d:00".formatted(part, entry, room, start);
        }
    }

    public record Open(boolean wanted, String reason) { }

    /**
     * @param finish  null if there was no answer, and then {@code error} says what there was
     * @param ms      the time the model worked on it, or if it doesn't say (Claude), the time that the call took
     * @param usd     of a failed call the most that it can have cost: whether it was billed, nobody tells
     */
    public record Call(String who, String reply, FinishReason finish, String error, int tokensRead, int cached,
                       int tokensWritten, long ms, double usd) { }

    static Result of(String letter, Version version, Plan plan, Stop stop, List<Call> calls, List<Call> earlier,
                     List<String> onTheWay, long waited) {
        Map<Part, Open> open = new EnumMap<>(Part.class);
        for (Map.Entry<Part, Missing> missing : plan.missing().entrySet()) {
            open.put(missing.getKey(), new Open(missing.getValue().wanted(), missing.getValue().reason()));
        }
        return new Result(letter, version, stop, plan.bookings().stream().map(booking -> new Placed(booking.part(),
                booking.entry().id(), booking.room(), booking.start())).toList(), open, calls,
                List.copyOf(earlier), onTheWay, waited);
    }
}
