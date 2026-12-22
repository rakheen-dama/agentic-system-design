package com.agenticsystemdesign.a2a.desk.lunch;

import com.agenticsystemdesign.a2a.desk.lunch.OfferCheck.Offer.Line;
import com.agenticsystemdesign.a2a.desk.partner.PartnerText;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskState;

/**
 * Compares what the caterer says it will cook with what was ordered. "Completed" is the other agent's view of its own
 * work: the protocol has no field for "as you asked". What this check doesn't understand, it refuses. It never reads the
 * task's message, and it can't know whether a dish that is called vegan is vegan.
 */
public final class OfferCheck {

    private static final List<String> COURSES = List.of("starter", "main", "dessert");
    private static final Set<String> ALLERGENS =
            Set.of("celery", "egg", "fish", "gluten", "milk", "mustard", "nuts");
    private static final List<String> ANIMAL = List.of("milk", "egg", "fish");
    private static final int MOST_LINES = 12;
    private static final int MOST_PORTIONS = 1_000;

    /** A caterer's offer as the hall reads it: its own record of the JSON shape that the card documents. */
    public record Offer(LocalDate date, int guests, String hold, List<Line> lines) {

        public record Line(String course, String dish, int portions, boolean vegan, List<String> contains) { }
    }

    public sealed interface Verdict {

        /** The only verdict with an offer to announce. */
        record Met(Offer offer) implements Verdict { }

        /** @param hold the reference of the place the kitchen holds all the same, or null if we can't read it */
        record Unmet(List<String> reasons, String hold) implements Verdict { }
    }

    private OfferCheck() { }

    public static Verdict check(LunchOrder order, Task task) {
        if (task.status().state() != TaskState.TASK_STATE_COMPLETED) {
            return new Verdict.Unmet(List.of("the task isn't completed"), null);
        }
        Offer offer;
        try {
            offer = read(task);
        } catch (IllegalArgumentException e) {
            return new Verdict.Unmet(List.of(e.getMessage()), null);
        }
        List<String> reasons = reasons(order, offer);
        return reasons.isEmpty() ? new Verdict.Met(offer) : new Verdict.Unmet(reasons, offer.hold());
    }

    /** Every reason, not just the first. */
    private static List<String> reasons(LunchOrder order, Offer offer) {
        List<String> reasons = new ArrayList<>();
        if (!offer.date().equals(order.date())) {
            reasons.add("it is for " + offer.date() + ", not " + order.date());
        }
        if (offer.guests() != order.guests()) {
            reasons.add("it is for " + offer.guests() + " guests, not " + order.guests());
        }
        for (String course : COURSES) {
            List<Line> lines = offer.lines().stream().filter(line -> line.course().equals(course)).toList();
            count(reasons, course + ": %d of %d portions", lines, order.guests());
            count(reasons, course + ": %d of %d vegan portions", lines.stream().filter(Line::vegan).toList(),
                    order.vegans());
        }
        for (Line line : offer.lines()) {
            if (!COURSES.contains(line.course())) {
                reasons.add("unknown course " + line.course());
            }
            for (String allergen : line.contains()) { // "walnuts" isn't "no nuts", it's a word we don't know
                if (!ALLERGENS.contains(allergen)) {
                    reasons.add(line.dish() + " contains " + allergen + ", a word the card doesn't document");
                }
            }
            if (order.noNuts() && line.contains().contains("nuts")) {
                reasons.add(line.dish() + " contains nuts");
            }
            if (line.vegan() && line.contains().stream().anyMatch(ANIMAL::contains)) {
                reasons.add(line.dish() + " is called vegan but contains " + String.join(", ", line.contains()));
            }
        }
        return reasons;
    }

    private static void count(List<String> reasons, String reason, List<Line> lines, int wanted) {
        int offered = lines.stream().mapToInt(Line::portions).sum(); // 12 lines of 1,000 at most
        if (offered < wanted) {
            reasons.add(reason.formatted(offered, wanted));
        }
    }

    // ── Reading the offer ────────────────────────────────────────────

    /**
     * It is outside data, so reading is strict. A field we don't know could be a condition that nobody here has read.
     *
     * @throws IllegalArgumentException with what we can't read, when the task's result isn't exactly one offer
     */
    private static Offer read(Task task) {
        if (task.artifacts() == null || task.artifacts().size() != 1
                || task.artifacts().getFirst().parts().size() != 1
                || !(task.artifacts().getFirst().parts().getFirst() instanceof DataPart part)) {
            throw new IllegalArgumentException("its result isn't one offer");
        }
        Map<?, ?> fields = fields(part.data(), Set.of("date", "guests", "hold", "lines"));
        List<?> lines = value(fields, "lines", List.class);
        if (lines.size() > MOST_LINES) {
            throw new IllegalArgumentException("the offer has more than " + MOST_LINES + " lines");
        }
        List<Offer.Line> read = new ArrayList<>();
        for (Object line : lines) {
            read.add(line(fields(line, Set.of("course", "dish", "portions", "vegan", "contains"))));
        }
        return new Offer(day(text(fields, "date")), whole(fields, "guests"), text(fields, "hold"), read);
    }

    private static Offer.Line line(Map<?, ?> fields) {
        List<String> contains = new ArrayList<>();
        for (Object word : value(fields, "contains", List.class)) {
            if (!(word instanceof String allergen)) {
                throw new IllegalArgumentException("contains isn't a list of words");
            }
            contains.add(PartnerText.shown(allergen));
        }
        return new Offer.Line(text(fields, "course"), text(fields, "dish"), whole(fields, "portions"),
                value(fields, "vegan", Boolean.class), contains);
    }

    /** These fields and no others. */
    private static Map<?, ?> fields(Object data, Set<String> names) {
        if (!(data instanceof Map<?, ?> fields)) {
            throw new IllegalArgumentException("the offer isn't in the shape the card documents");
        }
        for (Object name : fields.keySet()) {
            if (!names.contains(name)) {
                throw new IllegalArgumentException("unknown field " + PartnerText.shown(String.valueOf(name)));
            }
        }
        return fields;
    }

    private static <T> T value(Map<?, ?> fields, String name, Class<T> type) {
        if (!type.isInstance(fields.get(name))) {
            throw new IllegalArgumentException(name + " is missing or isn't what the card documents");
        }
        return type.cast(fields.get(name));
    }

    private static String text(Map<?, ?> fields, String name) {
        String text = PartnerText.shown(value(fields, name, String.class));
        if (text.isEmpty()) {
            throw new IllegalArgumentException(name + " is empty");
        }
        return text;
    }

    /** Every number arrives as a double, because a data part travels as a protobuf value. 39.5 must not become 39. */
    private static int whole(Map<?, ?> fields, String name) {
        double number = value(fields, name, Number.class).doubleValue();
        if (number != Math.rint(number) || number < 1 || number > MOST_PORTIONS) {
            throw new IllegalArgumentException(name + " isn't a whole number from 1 to " + MOST_PORTIONS);
        }
        return (int) number;
    }

    private static LocalDate day(String text) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("date isn't a day", e);
        }
    }
}
