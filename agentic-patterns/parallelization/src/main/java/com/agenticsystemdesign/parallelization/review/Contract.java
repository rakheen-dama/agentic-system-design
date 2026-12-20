package com.agenticsystemdesign.parallelization.review;

import java.util.List;

/** @param preamble what comes before the first section: who the parties are. Every branch gets it */
public record Contract(String preamble, List<Section> sections) {

    /**
     * @param id      the heading in lower case with hyphens, such as "data-protection"
     * @param clauses the numbers of its clauses, the only ones a finding may name
     */
    public record Section(String id, String heading, List<String> clauses, String text) {

        public String markdown() {
            return "## " + heading + "\n\n" + text;
        }
    }

    public List<String> sectionIds() {
        return sections.stream().map(Section::id).toList();
    }

    public Section section(String id) {
        return sections.stream().filter(section -> section.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no section " + id));
    }
}
