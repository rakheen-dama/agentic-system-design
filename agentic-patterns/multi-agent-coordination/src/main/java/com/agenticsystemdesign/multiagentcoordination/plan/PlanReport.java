package com.agenticsystemdesign.multiagentcoordination.plan;

import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.run.Run;
import com.agenticsystemdesign.multiagentcoordination.run.TraceEvent;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Understood;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * What Tamsin gets, written by code. Whatever a model wrote, or she herself, stands in quotes and can't look
 * like a line of ours. What was understood is printed for every part, if somebody has read her letter for it:
 * nobody has checked that.
 */
public final class PlanReport {

    /** A wider line would wrap wherever the window ends. */
    private static final int WIDTH = 110;
    private static final String BELOW = " ".repeat(10);
    /** Whatever looks like the end of a quote, and whatever looks like nothing at all. */
    private static final String QUOTES =
            "[\"\\p{Pi}\\p{Pf}\u02ba\u02dd\u05f4\u201e\u2033\u275d\u275e\u3003\u301d-\u301f\uff02]";
    private static final String BLANKS = "[\\p{C}\\p{Z}\\s\u115f\u1160\u2800\u3164\uffa0]+";

    private PlanReport() { }

    public static String of(Plans.OnePlan made) {
        List<String> lines = new ArrayList<>();
        Plan plan = made.end().map(Plans.Ended::plan).orElse(null);
        Letter letter = plan == null ? made.newestLetter() : plan.letter();
        Party party = letter.party();
        boolean onTheMap = plan != null && !plan.diary().isEmpty();
        lines.add("Letter %d: %d guests, %d:00 to %d:00, £%d. %s".formatted(letter.version(), party.guests(),
                party.opens(), party.ends(), party.budget(), used(made)));
        if (plan == null) {
            lines.add("still planning");
        } else if (!onTheMap) {
            List.of(Part.values()).forEach(part -> lines.addAll(part(part, plan)));
        }
        if (!made.onTheWay().isEmpty()) {
            lines.add(onTheMap ? "What everybody was told:" : "On the way:");
            made.onTheWay().forEach(line -> lines.add("  " + line));
        }
        if (onTheMap) {
            lines.addAll(diary(plan));
            plan.missing().keySet().forEach(part -> lines.addAll(part(part, plan)));
        }
        if (plan != null) {
            lines.addAll(end(plan, made.newestLetter()));
        }
        return lines.stream().map(PlanReport::folded).collect(Collectors.joining("\n")) + "\n";
    }

    private static List<String> part(Part part, Plan plan) {
        List<String> lines = new ArrayList<>();
        Missing missing = plan.missing().get(part);
        Understood understood;
        if (missing != null) {
            understood = missing.understood();
            lines.add("  %-7s %s".formatted(part, missing.wanted() ? "OPEN: " + missing.reason() + "."
                    : "NOT WANTED, as your letter was understood."));
        } else {
            Booking booking = plan.bookings().stream().filter(one -> one.part() == part).findAny()
                    .orElseThrow();
            understood = booking.understood();
            lines.add("  %-7s %-25s %-10s %d:00 to %d:00  £%d%s".formatted(part, booking.entry().name(),
                    booking.room(), booking.start(), booking.end(), booking.price(),
                    understood == Understood.BY_HAND ? "  booked by hand" : ""));
        }
        if (understood != null && understood != Understood.BY_HAND) {
            if (missing == null || missing.wanted()) {
                lines.add(BELOW + "understood: "
                        + (understood.fields().isEmpty() ? "nothing in particular" : understood.fields()));
            }
            lines.add(BELOW + "in its words: " + quoted(understood.words(), 80));
        }
        return lines;
    }

    /** What the reader of a finished plan has to know besides. */
    private static List<String> end(Plan plan, Letter newest) {
        List<String> lines = new ArrayList<>();
        int budget = plan.letter().party().budget();
        int bill = plan.bookings().stream().mapToInt(Booking::price).sum();
        if (bill > budget) {
            lines.add("Nobody added it up: £%d, and you have £%d.".formatted(bill, budget));
        }
        if (plan.order() == null) {
            lines.add("Nobody checked what your letter says about hours, or about which part comes first.");
        } else if (plan.order().parts().isEmpty()) {
            lines.add("Understood: no part has to be over before another.");
            lines.add("Nobody checked what your letter says about hours.");
        } else {
            lines.add("Understood: first %s, then %s, never both at once.".formatted(
                    plan.order().parts().getFirst().inWords(), plan.order().parts().getLast().inWords()));
            lines.add(BELOW + "copied from your letter, it says: " + quoted(plan.order().words(), 60));
            lines.add("Nobody checked what your letter says about hours.");
        }
        if (newest != plan.letter()) {
            lines.add("Letter %d came while letter %d was being read. Nobody has read it:"
                    .formatted(newest.version(), plan.letter().version()));
            lines.add("  " + quoted(newest.lastMessage(), 100));
        }
        return lines;
    }

    /** The map, as it is now, and who isn't in it though they were told "booked". */
    private static List<String> diary(Plan plan) {
        List<String> lines = new ArrayList<>(List.of("The diary:"));
        plan.diary().forEach((place, booking) ->
                lines.add("  %-17s %s (%s)".formatted(place, booking.entry().name(), booking.part())));
        for (Booking told : plan.bookings()) {
            long hours = plan.diary().values().stream().filter(booking -> booking == told).count();
            if (hours < told.entry().hours()) {
                lines.add("%s was told \"booked\" for %d hour%s, and has %d.".formatted(told.entry().name(),
                        told.entry().hours(), told.entry().hours() == 1 ? "" : "s", hours));
            }
        }
        return lines;
    }

    private static String used(Plans.OnePlan made) {
        long read = 0;
        long written = 0;
        Run.Snapshot run = made.run().snapshot();
        for (TraceEvent call : run.trace()) {
            read += number(call.data(), "inputTokens");
            written += number(call.data(), "outputTokens");
        }
        Instant until = made.end().map(Plans.Ended::at).orElseGet(Instant::now);
        int calls = run.totals().calls();
        return String.format(Locale.ROOT, "%d call%s, %,d tokens read, %,d written, %d s", calls,
                calls == 1 ? "" : "s", read, written, Duration.between(made.began(), until).toSeconds());
    }

    private static long number(Map<String, Object> data, String field) {
        return data.get(field) instanceof Number number ? number.longValue() : 0;
    }

    /** A line of ours, over two if it is too wide. A quote is never so wide: it is cut. */
    private static String folded(String line) {
        int end = line.length() > WIDTH ? line.lastIndexOf(' ', WIDTH) : -1;
        return end < BELOW.length() ? line
                : line.substring(0, end) + "\n" + folded(BELOW + line.substring(end + 1));
    }

    /** One line, in quotes that it can't close, and so narrow that it doesn't wrap into a line of its own. */
    static String quoted(String words, int columns) {
        StringBuilder quote = new StringBuilder("\"");
        int width = 0;
        for (int c : words.replaceAll(BLANKS, " ").replaceAll(QUOTES, "'").strip().codePoints().toArray()) {
            width += c < 0x1100 ? 1 : 2; // Chinese letters and emoji take two columns
            if (width > columns) {
                return quote + "...\"";
            }
            quote.appendCodePoint(c);
        }
        return quote + "\"";
    }
}
