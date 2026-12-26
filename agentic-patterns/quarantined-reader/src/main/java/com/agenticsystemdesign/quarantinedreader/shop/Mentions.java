package com.agenticsystemdesign.quarantinedreader.shop;

import java.time.LocalDate;
import java.time.Month;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Which orders, days and numbers a text names. It knows digits, "one" to "twenty", "6 March", "6/3", "the 6th" and
 * weekdays; "half a dozen" escapes it. So the rules use it only to refuse a change or to ask, never to let one pass.
 */
public final class Mentions {

    private static final List<String> NUMBERS = List.of("zero", "one", "two", "three", "four", "five", "six", "seven",
            "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen",
            "eighteen", "nineteen", "twenty");
    private static final String MONTHS = Stream.of(Month.values()).map(Mentions::names)
            .collect(Collectors.joining("|"));
    private static final Pattern ANY_DAY = day("\\d{1,2}", MONTHS, "\\d{1,2}");
    private static final Pattern MONEY = Pattern.compile("\\d\\d-\\d\\d-\\d\\d \\d{8}|£ ?[\\d,.]*\\d");
    private static final Pattern NUMBER = Pattern.compile("(?<!\\d)\\d{1,3}(?!\\d)|[a-z]+");

    private Mentions() { }

    /** @param byCheese whether "the Blue" is enough: only if no other dairy has one */
    public static boolean order(String text, Order order, boolean byCheese) {
        String rest = MONEY.matcher(text).replaceAll(" ");
        return Pattern.compile("(?<!\\d)" + order.id() + "(?!\\d)").matcher(rest).find()
                || byCheese && Pattern.compile("(?i)\\b" + order.kind() + "s?\\b").matcher(text).find();
    }

    /** Does the text name this very day or number? */
    public static boolean value(String text, Change change) {
        return names(text, change) || change instanceof Change.NewDay it
                && Pattern.compile("(?i)\\b" + it.day().getDayOfWeek() + "\\b").matcher(text).find();
    }

    /** Does the text name days, or numbers, but not this one? */
    public static boolean others(String text, Change change) {
        return (change instanceof Change.NewDay ? ANY_DAY.matcher(text).find() : !numbers(text).isEmpty())
                && !names(text, change);
    }

    private static boolean names(String text, Change change) {
        return switch (change) {
            case Change.NewDay it -> day(it.day()).matcher(text).find();
            case Change.NewWheels it -> numbers(text).contains(it.wheels());
            case Change.Cancel _ -> false;
        };
    }

    private static Pattern day(LocalDate day) {
        return day("0?" + day.getDayOfMonth(), names(day.getMonth()), "0?" + day.getMonthValue());
    }

    /** "6 March", "the 6th of March", "March 6", "6/3", and "the 6th" if no month follows. */
    private static Pattern day(String day, String month, String number) {
        String forms = "<day>(?:<th>)?(?: of)? (?:<month>)|(?<!\\d )(?:<month>) <day>(?:<th>)?|<day>/<number>|<day>(?:<th>)";
        return Pattern.compile("(?i)\\b(?:" + forms.replace("<day>", day).replace("<month>", month)
                .replace("<number>", number).replace("<th>", "st|nd|rd|th")
                + "(?!(?: of)? (?:" + MONTHS + ")\\b))\\b");
    }

    private static String names(Month month) {
        return month.name() + "|" + month.name().substring(0, 3);
    }

    /** Up to 200: a higher one is an order's or a mistake. The 8 of "8 March" is no number of wheels. */
    private static Set<Integer> numbers(String text) {
        String rest = ANY_DAY.matcher(MONEY.matcher(text).replaceAll(" ")).replaceAll(" ").toLowerCase(Locale.ROOT);
        Set<Integer> numbers = new HashSet<>();
        NUMBER.matcher(rest).results().map(MatchResult::group).forEach(word -> numbers.add(
                Character.isDigit(word.charAt(0)) ? Integer.parseInt(word) : NUMBERS.indexOf(word)));
        numbers.removeIf(number -> number < 0 || number > 200);
        return numbers;
    }
}
