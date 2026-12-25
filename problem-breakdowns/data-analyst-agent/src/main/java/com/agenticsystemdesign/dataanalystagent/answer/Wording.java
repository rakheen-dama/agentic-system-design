package com.agenticsystemdesign.dataanalystagent.answer;

import com.agenticsystemdesign.dataanalystagent.catalogue.Figure.Unit;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import com.agenticsystemdesign.dataanalystagent.read.Reading;
import com.agenticsystemdesign.dataanalystagent.read.Split;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** How a reading is put into words: the same ones in an option, before the click, and in the heading, after it. */
public final class Wording {

    private Wording() { }

    /** "Tickets sold, without regard to 'student'". */
    public static String figure(String name, List<String> ignored) {
        return capital(name) + ignored(ignored);
    }

    /** It names the cinemas that were summed. "All cinemas" would be a lie to somebody who sees four of eight. */
    public static String heading(Reading reading, Sight sight) {
        return title(reading, reading.place().named().isPresent() ? place(reading) : Optional.of(cinemas(sight)));
    }

    /** The heading without its cinemas, if the question names none. */
    public static String title(Reading reading) {
        return title(reading, place(reading));
    }

    private static String title(Reading reading, Optional<String> place) {
        String split = reading.split() == Split.NONE ? "" : " by " + reading.split().name().toLowerCase(Locale.ROOT);
        String figure = capital(reading.figure().name()) + split + ignored(reading.ignored());
        return Stream.of(Optional.of(figure), reading.film(), place, Optional.of(days(reading.period())))
                .flatMap(Optional::stream).collect(Collectors.joining(", "));
    }

    public static String cinemas(Sight sight) {
        if (sight.seen().size() == sight.all().size()) {
            return "all %d cinemas".formatted(sight.all().size());
        }
        return "the %d cinemas you can see: %s".formatted(sight.seen().size(),
                sight.seen().stream().map(cinema -> cinema.name()).collect(Collectors.joining(", ")));
    }

    /** "Ferry Road", or "the 4 Coast cinemas". */
    private static Optional<String> place(Reading reading) {
        int count = reading.place().cinemas().size();
        return reading.place().named().map(name -> count == 1 ? name : "the %d %s cinemas".formatted(count, name));
    }

    private static String capital(String name) {
        return name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1).replace('_', ' ');
    }

    private static String ignored(List<String> words) {
        return words.isEmpty() ? "" : ", without regard to '" + String.join("', '", words) + "'";
    }

    /** "Saturday 11 April 2026", "1 to 31 March 2026", "2 January to 13 April 2026". */
    public static String days(Period period) {
        if (period.days() == 1) {
            return day(period.from());
        }
        boolean oneMonth = period.from().getMonth() == period.to().getMonth();
        return date(oneMonth ? "d" : "d MMMM", period.from()) + " to " + date("d MMMM uuuu", period.to());
    }

    public static String day(LocalDate date) {
        return date("EEEE d MMMM uuuu", date);
    }

    static String date(String pattern, LocalDate date) {
        return DateTimeFormatter.ofPattern(pattern, Locale.UK).format(date);
    }

    /** An average of nothing is no number. */
    static String amount(Unit unit, Object value) {
        return value == null ? "none"
                : String.format(Locale.UK, unit == Unit.POUNDS ? "£%,.2f" : "%,.0f", new BigDecimal(value.toString()));
    }
}
