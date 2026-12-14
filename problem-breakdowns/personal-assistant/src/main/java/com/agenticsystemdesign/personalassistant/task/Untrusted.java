package com.agenticsystemdesign.personalassistant.task;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Wraps text that came from outside (a page, a memory note that may echo one) in a tag the system prompt names as
 * data, never instructions. The text can't close the tag or open a fake one: any {@code <tag} or {@code </tag} in it
 * loses its bracket, and attribute values lose their quotes. This makes the boundary unforgeable; it doesn't make the
 * model obey it, which is why writes still need the user's approval.
 */
public final class Untrusted {

    private Untrusted() {
    }

    public static String wrap(String tag, Map<String, String> attributes, String text) {
        String attrs = attributes.entrySet().stream()
                .map(e -> " " + e.getKey() + "=\"" + neutralise(tag, e.getValue()).replace("\"", "'") + "\"")
                .collect(Collectors.joining());
        return "<" + tag + attrs + ">\n" + neutralise(tag, text) + "\n</" + tag + ">";
    }

    /** {@code <page} and {@code </page} (any case) become {@code [page} and {@code [/page}. */
    static String neutralise(String tag, String text) {
        if (text == null) {
            return "";
        }
        Matcher m = Pattern.compile("<(/?)\\s*(" + Pattern.quote(tag) + ")", Pattern.CASE_INSENSITIVE).matcher(text);
        return m.replaceAll(r -> Matcher.quoteReplacement("[" + r.group(1) + r.group(2)));
    }
}
