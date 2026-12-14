package com.agenticsystemdesign.supportagent.policy;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits a policy version's body into passages, one per {@code ## } section, so a search result is one clause (with
 * its heading) rather than a whole policy. Pure: the same body always gives the same passages, which is what lets
 * the index be rebuilt from the policy store at any time.
 */
public final class PassageSplitter {

    private static final String HEADING = "## ";

    private PassageSplitter() {
    }

    /** @param ordinal 1-based position in the body; part of the passage id {@code <policy>/v<version>/<ordinal>} */
    public record Section(int ordinal, String heading, String text) { }

    /** Text before the first heading (none in the store today) becomes a passage with an empty heading. */
    public static List<Section> split(String body) {
        List<Section> sections = new ArrayList<>();
        String heading = "";
        StringBuilder text = new StringBuilder();
        for (String line : body.split("\n", -1)) {
            if (line.startsWith(HEADING)) {
                add(sections, heading, text);
                heading = line.substring(HEADING.length()).strip();
                text.setLength(0);
            } else {
                text.append(line).append('\n');
            }
        }
        add(sections, heading, text);
        return List.copyOf(sections);
    }

    private static void add(List<Section> sections, String heading, StringBuilder text) {
        String body = text.toString().strip();
        if (!heading.isEmpty() || !body.isEmpty()) {
            sections.add(new Section(sections.size() + 1, heading, body));
        }
    }
}
