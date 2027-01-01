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
 * What Tamsin gets, written by code. Whatever a model wrote, or she herself, stands in quotes and can't look like
 * a line of ours. What was understood is printed for every part: nobody has checked that against her letter.
 */
public final class PlanReport {

    private PlanReport() { }

    public static String of(Plans.OnePlan made) {
        List<String> lines = new ArrayList<>();
        Plan plan = made.end().map(Plans.Ended::plan).orElse(null);
        Letter letter = plan == null ? made.newestLetter() : plan.letter();
        Party party = letter.party();
        lines.add("Letter %d: %d guests, %d:00 to %d:00, £%d. %s".formatted(letter.version(), party.guests(),
                party.opens(), party.ends(), party.budget(), used(made)));
        if (plan == null) {
            lines.add("still planning");
        } else if (plan.diary().isEmpty()) {
            for (Part part : Part.values()) {
                lines.addAll(part(part, plan));
            }
        }
        if (!made.onTheWay().isEmpty()) {
            lines.add(plan != null && !plan.diary().isEmpty() ? "What everybody was told:" : "On the way:");
            made.onTheWay().forEach(line -> lines.add("  " + line));
        }
        if (plan != null) {
            lines.addAll(end(plan, made.newestLetter()));
        }
        return String.join("\n", lines) + "\n";
    }

    private static List<String> part(Part part, Plan plan) {
        Missing missing = plan.missing().get(part);
        if (missing != null) {
            String why = missing.wanted() ? "OPEN: " + missing.reason() + "."
                    : "NOT WANTED, as her letter was understood.";
            return withWords("  %-7s %s".formatted(part, why), missing.understood());
        }
        Booking booking = plan.bookings().stream().filter(one -> one.part() == part).findAny().orElseThrow();
        return withWords("  %-7s %-24s %-10s %d:00 to %d:00  £%-5d".formatted(part, booking.entry().name(),
                booking.room(), booking.start(), booking.end(), booking.price()), booking.understood());
    }

    private static List<String> withWords(String line, Understood understood) {
        if (understood == null) {
            return List.of(line);
        }
        if (understood == Understood.BY_HAND) {
            return List.of(line + " booked by hand");
        }
        return List.of(line + (understood.fields().isEmpty() ? "" : " understood: " + understood.fields()),
                "          in its words: " + quoted(understood.words(), 80));
    }

    /** What the reader of a finished plan has to know besides. */
    private static List<String> end(Plan plan, Letter newest) {
        List<String> lines = new ArrayList<>();
        if (!plan.diary().isEmpty()) {
            lines.addAll(diary(plan));
        }
        int budget = plan.letter().party().budget();
        int bill = plan.bookings().stream().mapToInt(Booking::price).sum();
        if (bill > budget) {
            lines.add("Nobody added it up: £%d, and she has £%d.".formatted(bill, budget));
        }
        if (plan.order() == null) {
            lines.add("Nobody checked what your letter says about hours, or about which part comes first.");
        } else if (plan.order().parts().isEmpty()) {
            lines.add("Understood: no part has to be over before another.");
            lines.add("Nobody checked what your letter says about hours.");
        } else {
            lines.add("Understood: %s has to be over before %s starts, in your words: %s.".formatted(
                    plan.order().parts().getFirst(), plan.order().parts().getLast(), quoted(plan.order().words(), 50)));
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

    /** One line, in quotes that it can't close, and short enough not to wrap into a line of its own. */
    static String quoted(String words, int longest) {
        String line = words.replaceAll("[\\p{C}\\p{Z}\\s]+", " ")
                .replaceAll("[\"\\p{Pi}\\p{Pf}\u201e\uff02]", "'").strip();
        return '"' + (line.codePointCount(0, line.length()) > longest
                ? line.substring(0, line.offsetByCodePoints(0, longest)) + "..." : line) + '"';
    }
}
