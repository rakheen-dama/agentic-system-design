package com.agenticsystemdesign.workflows.chain;

import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** An object, the curator's notes about it, and the makers whom those notes mention. */
public record Exhibit(String title, String description, List<String> notes, List<Maker> makers) {

    /** A line of the museum's makers file. */
    public record Maker(String name, int from, int to) {
        boolean workedIn(int year) {
            return from <= year && year <= to;
        }
    }

    private static final Pattern YEAR = Pattern.compile("(?<!\\d)\\d{4}(?!\\d)");

    public Exhibit {
        String text = String.join("\n", notes);
        makers = makers.stream().filter(m -> Pattern.compile("(?iu)(?<!\\p{L})"
                + Pattern.quote(m.name().substring(m.name().lastIndexOf(' ') + 1)) + "(?!\\p{L})")
                .matcher(text).find()).toList();
    }

    List<Integer> years() {
        return YEAR.matcher(String.join("\n", notes)).results().map(MatchResult::group).map(Integer::valueOf)
                .distinct().sorted().toList();
    }

    String entry() {
        return "Object: " + title + "\nDescription: " + description;
    }

    /** What the first prompt shows of it. */
    @Override
    public String toString() {
        return entry() + "\n\nCurator's notes:\n- " + String.join("\n- ", notes) + "\n\nMakers file:\n"
                + makers.stream().map(m -> "- %s, worked %d to %d".formatted(m.name(), m.from(), m.to()))
                .collect(Collectors.joining("\n"));
    }
}
