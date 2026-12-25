package com.agenticsystemdesign.dataanalystagent.read;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Finds what a question wants one line for each of: "per cinema", "week by week", "each of the Coast cinemas". */
final class Splits {

    private static final String UNIT = "(cinema|site|region|film|day|week|month)";
    private static final String ONE_LINE = "(?:one line )?";
    private static final String EVERY = "(?:for )?(?:each|every)(?: one)?(?: of)?(?: the| our)?";
    private static final Map<String, Split> ADVERBS =
            Map.of("daily", Split.DAY, "weekly", Split.WEEK, "monthly", Split.MONTH);

    private static final List<Phrase<Split>> PHRASES = List.of(
            // "Week by week" is one split, "by cinema by week" two. In "per open day by cinema", the day is the figure's.
            Phrase.of("(?<!\\bopen )(?:(?:by|per|each|every) )?" + UNIT + " by " + UNIT + "\\b",
                    match -> List.of(split(match.group(1)), split(match.group(2)))),
            Phrase.of(ONE_LINE + "(?:(?:split |broken down )?by|per|which|" + EVERY + ") " + UNIT + "s?\\b",
                    match -> List.of(split(match.group(1)))),
            // Not "across the week": the dates of "across the week of 16 March" would lose their week.
            Phrase.of("across (?:the )?" + UNIT + "s\\b", match -> List.of(split(match.group(1)))),
            // The name in between stays in the text.
            Phrase.of(ONE_LINE + "(?:per|which|" + EVERY + ") (?=\\w+ (?:cinema|site)s?\\b)",
                    match -> List.of(Split.CINEMA)),
            Phrase.of("(daily|weekly|monthly)\\b", match -> List.of(ADVERBS.get(match.group(1)))));

    private Splits() { }

    static Found<Split> in(String text) {
        return Found.in(text, PHRASES);
    }

    private static Split split(String unit) {
        return unit.equals("site") ? Split.CINEMA : Split.valueOf(unit.toUpperCase(Locale.ROOT));
    }
}
