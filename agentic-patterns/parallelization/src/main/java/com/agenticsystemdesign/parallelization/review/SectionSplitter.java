package com.agenticsystemdesign.parallelization.review;

import com.agenticsystemdesign.parallelization.review.Contract.Section;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * Cuts a contract at its {@code ##} headings. The sections are the plan of the fan-out, so every line has to end up in
 * exactly one of them: a line that fell out here would be missing from the review, and nothing later could know.
 */
public final class SectionSplitter {

    private static final Pattern HEADING = Pattern.compile("(?m)^## +(.+)$");
    private static final Pattern CLAUSE = Pattern.compile("(?m)^(\\d+\\.\\d+) ");

    private SectionSplitter() { }

    /** @throws IllegalArgumentException for a contract that can't be planned: no, empty or duplicate sections */
    public static Contract split(String markdown) {
        List<MatchResult> headings = HEADING.matcher(markdown).results().toList();
        if (headings.isEmpty()) {
            throw new IllegalArgumentException("the contract has no '## ' section");
        }
        List<Section> sections = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < headings.size(); i++) {
            int end = i + 1 < headings.size() ? headings.get(i + 1).start() : markdown.length();
            Section section = section(headings.get(i).group(1).strip(),
                    markdown.substring(headings.get(i).end(), end).strip());
            if (!ids.add(section.id())) { // two branches with one id, and one result would hide the other
                throw new IllegalArgumentException("two sections are called " + section.id());
            }
            sections.add(section);
        }
        return new Contract(markdown.substring(0, headings.getFirst().start()).strip(), List.copyOf(sections));
    }

    private static Section section(String heading, String text) {
        List<String> clauses = CLAUSE.matcher(text).results().map(match -> match.group(1)).toList();
        if (clauses.isEmpty()) {
            throw new IllegalArgumentException("section '" + heading + "' has no numbered clause to review");
        }
        String id = heading.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
        return new Section(id, heading, clauses, text);
    }
}
