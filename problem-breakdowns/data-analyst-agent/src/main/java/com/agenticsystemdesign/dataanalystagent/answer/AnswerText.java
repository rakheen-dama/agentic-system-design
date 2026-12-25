package com.agenticsystemdesign.dataanalystagent.answer;

import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import com.agenticsystemdesign.dataanalystagent.compile.OfficialQuery;
import com.agenticsystemdesign.dataanalystagent.desk.Closures;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.gate.Table;
import com.agenticsystemdesign.dataanalystagent.read.Reading;
import com.agenticsystemdesign.dataanalystagent.read.Split;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Writes the answer from the saved result. Code knows every number and every gap in it, so no model retells them. */
@Component
public class AnswerText {

    private static final int MOST_ROWS = 20;

    /** @param gaps what the line doesn't cover, or empty */
    public record Line(String label, String gaps, String amount, Object value) { }

    private final Closures closures;

    public AnswerText(Closures closures) {
        this.closures = closures;
    }

    public String of(SavedResult result, Sight sight) {
        return result.query() instanceof OfficialQuery official ? official(result, official.reading(), sight)
                : oneOff(result, sight);
    }

    private String official(SavedResult result, Reading reading, Sight sight) {
        Figure figure = reading.figure();
        StringBuilder text = new StringBuilder(item(result.label(), Wording.heading(reading, sight)));
        List<Line> lines = lines(reading, result.table());
        if (lines.size() == 1) {
            text.append("             " + lines.getFirst().amount() + "\n");
        }
        for (Line line : lines.size() == 1 ? List.<Line>of() : lines) {
            String gaps = line.gaps().isEmpty() ? "" : "(" + line.gaps() + ")";
            text.append("             %-22s%-50s%14s%n".formatted(line.label(), gaps, line.amount()));
        }
        text.append(ranking(reading, lines));
        text.append(item("Means", "%s (%s v%d, %s)".formatted(figure.says(), figure.name(), figure.version(),
                figure.owner())));
        notes(reading).forEach(note -> text.append(item("Note", note)));
        return text.append(item("Data", "up to " + Wording.day(result.dataThrough()) + "."))
                .toString();
    }

    /** The last one is the total, which Postgres worked out. */
    public List<Line> lines(Reading reading, Table table) {
        Coverage coverage = new Coverage(reading, closures);
        List<Line> lines = new ArrayList<>();
        for (List<Object> row : table.rows()) {
            String key = row.size() == 1 ? null : (String) row.getFirst();
            String amount = Wording.amount(reading.figure().unit(), row.getLast());
            lines.add(key == null ? new Line("All together", "", amount, row.getLast())
                    : new Line(coverage.label(key), coverage.gaps(key), amount, row.getLast()));
        }
        return lines;
    }

    public List<String> notes(Reading reading) {
        return closures.in(reading).stream().map(closure -> "%s was closed from %s: %s.".formatted(closure.cinema(),
                Wording.days(closure.days()), closure.reason())).toList();
    }

    /** Only lines that cover equal time are ranked. Averages never are. */
    private String ranking(Reading reading, List<Line> all) {
        List<Line> lines = all.subList(0, all.size() - 1); // without the total
        if (lines.size() < 2 || reading.figure().per().isPresent()) {
            return "";
        }
        if (reading.split() == Split.FILM) {
            return item("", "Not ranked: the films didn't all open on the same day.");
        }
        long partial = lines.stream().filter(line -> !line.gaps().isEmpty()).count();
        if (partial > 0) {
            return item("", "Not ranked: %d of the %d lines %s cover a full %s.".formatted(partial, lines.size(),
                    partial == 1 ? "doesn't" : "don't", new Coverage(reading, closures).unit()));
        }
        Comparator<Line> byAmount = Comparator.comparing(line -> new BigDecimal(line.value().toString()));
        Line highest = lines.stream().max(byAmount).orElseThrow();
        Line lowest = lines.stream().min(byAmount).orElseThrow();
        return item("", "Highest: %s, %s. Lowest: %s, %s.".formatted(highest.label(), highest.amount(), lowest.label(),
                lowest.amount()));
    }

    private static String oneOff(SavedResult result, Sight sight) {
        Table table = result.table();
        StringBuilder text = new StringBuilder(result.label() + ", for " + Wording.cinemas(sight) + "\n");
        text.append(row(table.columns().stream().map(column -> column.name()).toList()));
        table.rows().stream().limit(MOST_ROWS).forEach(cells -> text.append(row(cells)));
        if (table.rows().size() > MOST_ROWS) {
            text.append(item("", "... and %s more rows".formatted(
                    table.cutOff() ? "many" : table.rows().size() - MOST_ROWS)));
        }
        return text.append(item("SQL", result.query().sql()))
                .append(item("", "Written for this question by a model. Check it before you use it.")).toString();
    }

    private static String row(List<?> cells) {
        String row = cells.stream().map(String::valueOf).map(cell -> cut(cell, 40)).collect(Collectors.joining(" | "));
        return "             " + cut(row, 87) + "\n";
    }

    private static String cut(String text, int longest) {
        return text.length() <= longest ? text : text.substring(0, longest - 3) + "...";
    }

    /** At most 100 columns, and only the label stands at the start of a line: no SQL can pretend to be one. */
    private static String item(String label, String text) {
        String wrapped = text.replaceAll("[\\s\\p{Cc}\\p{Zl}\\p{Zp}]+", " ").strip()
                .replaceAll("(.{1,89})(?: |$)|(.{89})", "           $1$2\n");
        return label + wrapped.substring(Math.min(label.length(), 11));
    }
}
