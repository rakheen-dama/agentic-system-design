package com.agenticsystemdesign.dataanalystagent.answer;

import com.agenticsystemdesign.dataanalystagent.catalogue.Figure.Unit;
import com.agenticsystemdesign.dataanalystagent.desk.Calendar;
import com.agenticsystemdesign.dataanalystagent.desk.Cinema;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.read.Meaning;
import com.agenticsystemdesign.dataanalystagent.read.Offer;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import com.agenticsystemdesign.dataanalystagent.read.Split;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/** Puts a meaning into words: the same ones in an offer, before the click, and in the heading of the answer. */
@Component
public class Wording {

    private static final int WIDTH = 100;

    private final Calendar calendar;

    public Wording(Calendar calendar) {
        this.calendar = calendar;
    }

    /** What is missing stands right under the figure's name: it has to be seen before the click. */
    public String offer(int number, Offer offer, Sight sight) {
        String first = "  " + number + ". ";
        if (offer.meaning().isEmpty()) {
            return first + (number > 1 ? "None of these: a" : "A")
                    + " query written for this question. It won't be an agreed figure\n";
        }
        Meaning meaning = offer.meaning().get();
        return first + figure(meaning) + "\n"
                + (offer.leavesOut().isEmpty() ? "" : lines("     LEAVES OUT   ", quoted(offer.leavesOut(), ", ")))
                + lines(meaning.figure().per().isEmpty() ? "     Adds up      " : "     Works out    ",
                        meaning.figure().meaning())
                + lines("     For          ", scope(meaning, sight));
    }

    public String heading(Meaning meaning, Sight sight) {
        return figure(meaning) + ", " + scope(meaning, sight);
    }

    /** It names the cinemas that are summed. "All cinemas" would be a lie to somebody who sees four of eight. */
    private String scope(Meaning meaning, Sight sight) {
        String end = meaning.period().to().equals(calendar.data().to()) ? " (the data ends there)" : "";
        return join(Stream.of(meaning.film(), Optional.of(place(meaning).orElse(cinemas(sight))),
                Optional.of(days(meaning.period()) + end)));
    }

    /** For a model: the cinemas only if the question names some. */
    public static String title(Meaning meaning) {
        return join(Stream.of(Optional.of(figure(meaning)), meaning.film(), place(meaning),
                Optional.of(days(meaning.period()))));
    }

    private static String join(Stream<Optional<String>> parts) {
        return parts.flatMap(Optional::stream).collect(Collectors.joining(", "));
    }

    /** "Tickets sold by week". */
    private static String figure(Meaning meaning) {
        String name = meaning.figure().name();
        return name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1).replace('_', ' ')
                + (meaning.split() == Split.NONE ? "" : " by " + meaning.split().name().toLowerCase(Locale.ROOT));
    }

    static String cinemas(Sight sight) {
        return sight.seen().size() == sight.all().size() ? "all %d cinemas".formatted(sight.all().size())
                : "the %d cinemas you can see: %s".formatted(sight.seen().size(),
                sight.seen().stream().map(Cinema::name).collect(Collectors.joining(", ")));
    }

    /** "Ferry Road", or "the 4 Coast cinemas". */
    private static Optional<String> place(Meaning meaning) {
        int count = meaning.place().cinemas().size();
        return meaning.place().named().map(name -> count == 1 ? name : "the %d %s cinemas".formatted(count, name));
    }

    /** "Saturday 11 April 2026", "1 to 31 March 2026", "2 January to 13 April 2026". */
    static String days(Period period) {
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

    static String quoted(List<String> words, String between) {
        return words.stream().map(word -> '"' + word + '"').collect(Collectors.joining(between));
    }

    /** At most 100 columns, and only the label stands at the start of a line: no text can pretend to be one. */
    public static String lines(String label, String text) {
        int width = WIDTH - label.length();
        String wrapped = text.replaceAll("[\\s\\p{Cc}\\p{Zl}\\p{Zp}]+", " ").strip().replaceAll(
                "(.{1,%1$d})(?: |$)|(.{%1$d})".formatted(width), " ".repeat(label.length()) + "$1$2\n");
        return label + wrapped.substring(label.length());
    }
}
