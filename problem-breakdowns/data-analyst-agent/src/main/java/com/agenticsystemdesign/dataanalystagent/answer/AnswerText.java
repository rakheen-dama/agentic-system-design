package com.agenticsystemdesign.dataanalystagent.answer;

import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import com.agenticsystemdesign.dataanalystagent.compile.OfficialQuery;
import com.agenticsystemdesign.dataanalystagent.desk.Closures;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.gate.Table;
import com.agenticsystemdesign.dataanalystagent.read.Agreement;
import com.agenticsystemdesign.dataanalystagent.read.Meaning;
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
    private final Wording wording;

    public AnswerText(Closures closures, Wording wording) {
        this.closures = closures;
        this.wording = wording;
    }

    public String of(SavedResult result, Sight sight) {
        return result.query() instanceof OfficialQuery official ? official(result, official.reading(), sight)
                : oneOff(result, sight);
    }

    private String official(SavedResult result, Reading reading, Sight sight) {
        Meaning meaning = reading.meaning();
        Figure figure = meaning.figure();
        StringBuilder text = new StringBuilder(item("OFFICIAL", wording.heading(meaning, sight)));
        List<Line> lines = lines(meaning, result.table());
        if (lines.size() == 1) {
            text.append("             " + lines.getFirst().amount() + "\n");
        }
        for (Line line : lines.size() == 1 ? List.<Line>of() : lines) {
            String gaps = line.gaps().isEmpty() ? "" : "(" + line.gaps() + ")";
            text.append("             %-22s%-50s%14s%n".formatted(line.label(), gaps, line.amount()));
        }
        text.append(ranking(meaning, lines)).append(agreed(reading.agreement(), figure.owner()));
        text.append(item("Means", "%s (%s v%d, %s)".formatted(figure.meaning(), figure.name(), figure.version(),
                figure.owner())));
        notes(meaning).forEach(note -> text.append(item("Note", note)));
        return text.append(item("Data", "up to " + Wording.day(result.dataThrough()) + "."))
                .toString();
    }

    /** Two words for two people: an owner agreed to a sentence, whoever asked picked a meaning. */
    private static String agreed(Agreement agreement, String owner) {
        return switch (agreement) {
            case Agreement.Owner(String sentence) ->
                    item("Agreed", "by %s: \"%s\" asks for this figure".formatted(owner, sentence));
            case Agreement.Asker asker -> item("Asked", '"' + asker.question() + '"') + item("Picked",
                    "by " + asker.person() + (asker.leavesOut().isEmpty() ? "" : ", who was shown that this leaves out "
                            + Wording.quoted(asker.leavesOut(), " and ")));
        };
    }

    /** The last one is the total, which Postgres worked out. */
    public List<Line> lines(Meaning meaning, Table table) {
        Coverage coverage = new Coverage(meaning, closures);
        List<Line> lines = new ArrayList<>();
        for (List<Object> row : table.rows()) {
            String key = row.size() == 1 ? null : (String) row.getFirst();
            String amount = Wording.amount(meaning.figure().unit(), row.getLast());
            lines.add(key == null ? new Line("All together", "", amount, row.getLast())
                    : new Line(coverage.label(key), coverage.gaps(key), amount, row.getLast()));
        }
        return lines;
    }

    public List<String> notes(Meaning meaning) {
        return closures.in(meaning).stream().map(closure -> "%s was closed from %s: %s.".formatted(closure.cinema(),
                Wording.days(closure.days()), closure.reason())).toList();
    }

    /** Only lines that cover equal time are ranked, averages never, and of equal lines none is the highest. */
    private String ranking(Meaning meaning, List<Line> all) {
        List<Line> lines = all.subList(0, all.size() - 1); // without the total
        if (lines.size() < 2 || meaning.figure().per().isPresent()) {
            return "";
        }
        if (meaning.split() == Split.FILM) {
            return item("", "Not ranked: the films didn't all open on the same day.");
        }
        long partial = lines.stream().filter(line -> !line.gaps().isEmpty()).count();
        if (partial > 0) {
            return item("", "Not ranked: %d of the %d lines %s cover a full %s.".formatted(partial, lines.size(),
                    partial == 1 ? "doesn't" : "don't", new Coverage(meaning, closures).unit()));
        }
        Comparator<Line> byAmount = Comparator.comparing(line -> new BigDecimal(line.value().toString()));
        List<Line> sorted = lines.stream().sorted(byAmount).toList();
        String ranks = only("Highest", sorted.getLast(), sorted.get(sorted.size() - 2))
                + only("Lowest", sorted.getFirst(), sorted.get(1));
        return ranks.isEmpty() ? "" : item("", ranks);
    }

    private static String only(String rank, Line line, Line next) {
        return line.amount().equals(next.amount()) ? "" : "%s: %s, %s. ".formatted(rank, line.label(), line.amount());
    }

    private static String oneOff(SavedResult result, Sight sight) {
        Table table = result.table();
        StringBuilder text = new StringBuilder(Wording.lines(result.label(),
                ", asked with access to " + Wording.cinemas(sight)));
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

    private static String item(String label, String text) {
        return Wording.lines("%-11s".formatted(label), text);
    }
}
