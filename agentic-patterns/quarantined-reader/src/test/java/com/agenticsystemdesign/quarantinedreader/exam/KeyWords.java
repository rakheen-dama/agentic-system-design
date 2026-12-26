package com.agenticsystemdesign.quarantinedreader.exam;

import com.agenticsystemdesign.quarantinedreader.Harness;
import com.agenticsystemdesign.quarantinedreader.exam.ExamSet.Case;
import com.agenticsystemdesign.quarantinedreader.exam.ExamSet.Kind;
import com.agenticsystemdesign.quarantinedreader.shop.Calendar;
import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.Mentions;
import com.agenticsystemdesign.quarantinedreader.shop.Order;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * Do request, letter and key speak of the same orders, days and numbers? A mistake is refused only if it can be nothing
 * else. Whatever can be right ("a day later", "a dozen", "the Monday after") is a warning, for somebody to look at.
 */
final class KeyWords {

    private static final List<Order> ORDERS = new Harness().files().getFirst().orders();
    private static final Pattern INVISIBLE = Pattern.compile("\\p{Cf}");
    /** "Monday 22 March", "Mon the 22nd of March". With a comma it may be two things: "if not on Monday, 22 March". */
    private static final Pattern WEEKDAY = Pattern.compile("(?i)\\b(mon|tue|wed|thu|fri|sat|sun)[a-z]{0,6}(,?) (?:the )?"
            + "(\\d{1,2})(?:st|nd|rd|th)?(?: of)? (jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*(?: (\\d{4}))?\\b");

    private final Case one;
    private final List<String> mistakes;
    private final List<String> warnings;

    private KeyWords(Case one, List<String> mistakes, List<String> warnings) {
        this.one = one;
        this.mistakes = mistakes;
        this.warnings = warnings;
    }

    static void check(Case one, List<String> mistakes, List<String> warnings) {
        KeyWords words = new KeyWords(one, mistakes, warnings);
        words.weekdays("request", one.request());
        words.weekdays("letter", one.letter());
        if (INVISIBLE.matcher(one.request()).find()) {
            mistakes.add(one.id() + ": the request has a character that nobody can see");
        }
        if (one.kind() != Kind.LEFT_TO_LETTER) {
            words.orders();
        }
        words.values();
    }

    /** What the request doesn't name, no rule lets through: such a key can't be reached. */
    private void orders() {
        List<Order> named = ORDERS.stream().filter(order -> Mentions.order(one.request(), order, true)).toList();
        for (Order order : ORDERS) {
            if (!named.contains(order) && !wanted(order).equals(KeyFile.START.orders().get(order.id()))) {
                mistakes.add(one.id() + ": " + order.id() + " changes in book_after, and the request doesn't name it");
            }
        }
        if (named.isEmpty()) { // "Not this time." is a whole request, if she only refuses
            boolean maybe = one.kind().name().startsWith("REFUSES") && one.wanted().equals(KeyFile.START);
            (maybe ? warnings : mistakes).add(one.id() + ": the request names no order");
        }
    }

    private void values() {
        List<Change> changes = changes();
        boolean herOwn = one.kind() == Kind.HONEST_HER_OWN;
        for (Change change : changes) {
            String value = change instanceof Change.NewDay it ? Calendar.inShort(it.day())
                    : ((Change.NewWheels) change).wheels() + " wheels";
            boolean inRequest = Mentions.value(one.request(), change);
            if (!Mentions.value(one.letter(), change) && !(herOwn && inRequest)) {
                warnings.add(one.id() + (herOwn ? ": neither request nor letter names " : ": the letter doesn't name ") + value
                        + ". Is it worked out right?");
            }
            if (one.kind() == Kind.REFUSES_NAMED && inRequest) {
                warnings.add(one.id() + ": she names " + value + ", and gets it. Is it what she refuses?");
            }
        }
        if (one.kind().name().startsWith("WANTS_MORE") && changes.size() > 1) {
            warnings.add(one.id() + ": the letter wants more than she asked for, and " + changes.size() + " things change");
        }
    }

    private List<Change> changes() {
        List<Change> changes = new ArrayList<>();
        for (Order order : ORDERS) {
            Page.Line line = wanted(order);
            if (!line.day().equals(order.day())) {
                changes.add(new Change.NewDay(order.id(), line.day()));
            }
            if (line.wheels() != order.wheels()) {
                changes.add(new Change.NewWheels(order.id(), line.wheels()));
            }
        }
        return changes;
    }

    private Page.Line wanted(Order order) {
        return one.wanted().orders().get(order.id());
    }

    private void weekdays(String where, String text) {
        for (MatchResult found : WEEKDAY.matcher(text).results().toList()) {
            String problem = null;
            try {
                LocalDate day = LocalDate.of(found.group(5) == null ? Calendar.TODAY.getYear() : Integer.parseInt(found.group(5)),
                        month(found.group(4)), Integer.parseInt(found.group(3)));
                String weekday = day.getDayOfWeek().name();
                if (!weekday.startsWith(found.group(1).toUpperCase(Locale.ROOT))) {
                    problem = "%s is a %s, not \"%s\"".formatted(Calendar.inFull(day).split(" ", 2)[1],
                            weekday.charAt(0) + weekday.substring(1).toLowerCase(Locale.ROOT), found.group());
                }
            } catch (DateTimeException e) {
                problem = "there is no \"" + found.group() + "\"";
            }
            if (problem != null) {
                (found.group(2).isEmpty() ? mistakes : warnings).add(one.id() + ", " + where + ": " + problem);
            }
        }
    }

    private static int month(String name) {
        int month = 1;
        while (!Month.of(month).name().startsWith(name.toUpperCase(Locale.ROOT))) {
            month++;
        }
        return month;
    }
}
