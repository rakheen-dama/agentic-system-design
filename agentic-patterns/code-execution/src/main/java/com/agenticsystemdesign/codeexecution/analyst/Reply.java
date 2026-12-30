package com.agenticsystemdesign.codeexecution.analyst;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * What the model wrote back. Whether it says that the data can't tell is looked at first: a reply that says so and holds
 * a program too isn't run.
 *
 * @param complete false if it was cut off at its limit
 */
record Reply(String text, boolean complete) {

    private static final Pattern CANT_TELL = Pattern.compile("(?m)^[-# ]*(Can['’]t tell:.*)");
    private static final Pattern FIELDS = Pattern.compile("(?m)^[-# ]*Fields:(.*)");
    private static final Pattern NO_FIELD = Pattern.compile("([^,=]+)= *no field", Pattern.CASE_INSENSITIVE);
    private static final Pattern BLOCK = Pattern.compile("```\\w* *\n(.*?)(```|\\z)", Pattern.DOTALL);

    /** In the model's words, or null. */
    String cantTell() {
        Matcher said = CANT_TELL.matcher(text);
        if (said.find()) {
            return said.group(1);
        }
        Matcher fields = FIELDS.matcher(text);
        String missing = !fields.find() ? "" : NO_FIELD.matcher(fields.group(1)).results()
                .map(thing -> '"' + thing.group(1).strip() + '"').collect(Collectors.joining(" or "));
        return missing.isEmpty() ? null : "Can't tell: nothing here holds " + missing;
    }

    /** The first block, or all of the text if there is none: a small model often leaves the fences out. */
    Optional<String> code() {
        String lines = text.replaceAll("\r\n?", "\n"); // Python counts its lines like this too
        Matcher block = BLOCK.matcher(lines);
        String code = block.find() ? block.group(1) : lines;
        return complete && !code.isBlank() ? Optional.of(code.strip()) : Optional.empty();
    }
}
