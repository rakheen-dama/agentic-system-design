package com.agenticsystemdesign.dataanalystagent.compile;

import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import com.agenticsystemdesign.dataanalystagent.catalogue.Part;
import com.agenticsystemdesign.dataanalystagent.read.Meaning;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import com.agenticsystemdesign.dataanalystagent.read.Reading;
import com.agenticsystemdesign.dataanalystagent.read.Split;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Writes the SQL of an agreed figure. Its parts stand under each other (UNION ALL), never beside each other in a join
 * that would multiply their rows. Only the closed lists of a {@link Meaning} reach the text, never words of a question.
 */
@Component
public class Compiler {

    public OfficialQuery compile(Reading reading) {
        return OfficialQuery.of(reading, sql(reading.meaning()));
    }

    /** For the comparisons too. A text isn't an {@link OfficialQuery}, and its rows can't be saved. */
    public String sql(Meaning meaning) {
        Figure figure = meaning.figure();
        boolean split = meaning.split() != Split.NONE;
        return """
                WITH line (cinema, region, business_day, film, top, bottom) AS (
                  %s
                )
                SELECT %s%s AS %s FROM line
                WHERE %s%s""".formatted(String.join("\n  UNION ALL ", lines(meaning)),
                split ? key(meaning.split()) + ", " : "", value(figure), figure.name(),
                String.join(" AND ", conditions(meaning)),
                // The last row is the total, worked out from all lines: never an average of averages.
                split ? "\nGROUP BY GROUPING SETS ((1), ()) ORDER BY 1 NULLS LAST" : "");
    }

    /** What is added up is in {@code top}, what it is divided by in {@code bottom}. */
    private static List<String> lines(Meaning meaning) {
        Figure figure = meaning.figure();
        Period period = meaning.period();
        List<String> lines = new ArrayList<>();
        if (meaning.film().isEmpty() && meaning.split() != Split.FILM) {
            lines.add(everyDay("0, 0", period)); // so that a closed cinema shows as 0.00 instead of missing
        }
        figure.add().forEach(part -> lines.add(line(part, "%s, 0", period)));
        figure.subtract().forEach(part -> lines.add(line(part, "-%s, 0", period)));
        figure.per().ifPresent(part -> lines.add(line(part, "0, %s", period)));
        return lines;
    }

    private static String line(Part part, String amounts, Period period) {
        if (part.table().isEmpty()) { // the days on which a cinema was open
            return everyDay(amounts.formatted("1"), period) + """

                      WHERE NOT EXISTS (SELECT FROM mart.closures z
                        WHERE z.cinema_id = c.cinema_id AND d.day BETWEEN z.closed_from AND z.closed_to)""";
        }
        String table = part.table().get();
        return "SELECT cinema, region, business_day, %s, %s FROM mart.%s".formatted(
                table.equals("ticket_facts") ? "film" : "NULL", amounts.formatted(part.value()), table);
    }

    /** One line for every day and every cinema that the login may see. */
    private static String everyDay(String amounts, Period period) {
        return """
                SELECT c.name, c.region, d.day::date, NULL, %s FROM mart.cinemas c JOIN mart.access USING (cinema_id)
                    CROSS JOIN generate_series(date '%s', date '%s', interval '1 day') AS d(day)"""
                .formatted(amounts, period.from(), period.to());
    }

    private static String value(Figure figure) {
        return figure.per().isPresent() ? "round(sum(top) / nullif(sum(bottom), 0), 2)" : "coalesce(sum(top), 0)";
    }

    private static List<String> conditions(Meaning meaning) {
        List<String> conditions = new ArrayList<>();
        conditions.add("business_day BETWEEN date '%s' AND date '%s'"
                .formatted(meaning.period().from(), meaning.period().to()));
        meaning.place().named().ifPresent(name -> {
            boolean cinema = meaning.place().cinemas().getFirst().name().equals(name);
            conditions.add((cinema ? "cinema = " : "region = ") + quoted(name));
        });
        meaning.film().ifPresent(film -> conditions.add("film = " + quoted(film)));
        return conditions;
    }

    private static String key(Split split) {
        return switch (split) {
            case NONE -> throw new IllegalArgumentException("no split, no key");
            case CINEMA -> "cinema";
            case REGION -> "region";
            case FILM -> "film";
            case DAY -> "business_day::text AS day";
            case WEEK -> "date_trunc('week', business_day)::date::text AS week";
            case MONTH -> "to_char(business_day, 'YYYY-MM') AS month";
        };
    }

    private static String quoted(String name) {
        return "'" + name.replace("'", "''") + "'";
    }
}
