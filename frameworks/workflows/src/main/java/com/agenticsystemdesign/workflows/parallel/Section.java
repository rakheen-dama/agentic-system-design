package com.agenticsystemdesign.workflows.parallel;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/** One section of the contract. Its text is what a prompt shows of it. */
public record Section(String heading, String text) {

    private static final Pattern CLAUSE = Pattern.compile("(?m)^(\\d+\\.\\d+) ");

    /** Cuts the contract at its headings. What stands before the first one says who the parties are. */
    static List<Section> of(String contract) {
        List<Section> sections = new ArrayList<>();
        for (String part : contract.split("(?m)^## ")) {
            String heading = part.lines().findFirst().orElse("");
            sections.add(new Section(heading, "## " + part.strip()));
        }
        return sections.subList(1, sections.size());
    }

    static String preamble(String contract) {
        return contract.substring(0, contract.indexOf("\n## ")).strip();
    }

    List<String> clauses() {
        return CLAUSE.matcher(text).results().map((MatchResult m) -> m.group(1)).toList();
    }

    @Override
    public String toString() {
        return text;
    }
}
