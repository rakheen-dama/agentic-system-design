package com.agenticsystemdesign.promptchaining.exhibit;

import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/** One object in the museum: its catalogue entry, and what the curator noted about it. */
public record Exhibit(String id, String title, String description, List<String> notes) {

    private static final Pattern FOUR_DIGITS = Pattern.compile("(?<!\\d)\\d{4}(?!\\d)");

    public Exhibit {
        notes = List.copyOf(notes);
    }

    /** The same object, after a person has corrected the notes. */
    public Exhibit withNotes(List<String> corrected) {
        return new Exhibit(id, title, description, corrected);
    }

    /** What every prompt says about the object. The notes aren't part of it. */
    public String catalogueEntry() {
        return "Object: " + title + (description == null ? "" : "\nDescription: " + description);
    }

    /** The years that the notes mention, in order. */
    public List<Integer> yearsInNotes() {
        return FOUR_DIGITS.matcher(String.join("\n", notes)).results()
                .map(MatchResult::group).map(Integer::valueOf).distinct().sorted().toList();
    }
}
