package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.desk.Cinema;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** A question taken apart: what code understands by itself, and the words that are left. */
record Parts(Set<String> films, Set<Split> splits, Set<String> places, Set<Period> periods, List<String> words) {

    /** Set phrases. Their words aren't harmless alone: "for each show", "what could we take", "group tickets". */
    private static final Pattern SAYS_NOTHING = Pattern.compile("\\b(?:show me|(?:can|could|would) (?:you|i)"
            + "|i would like|(?:was|were|is|are) there|across the (?:whole )?(?:group|company)"
            + "|all (?:the |our )?(?:cinemas|sites) together)\\b");

    static Parts of(String question, List<String> titles, List<Cinema> cinemas, Dates dates) {
        String plain = question.toLowerCase(Locale.ROOT).replace('’', '\'').replaceAll("\\s+", " ");
        String text = SAYS_NOTHING.matcher(plain).replaceAll(Found.GAP);
        Found<String> films = Names.films(text, titles);
        Found<Split> splits = Splits.in(films.rest());
        Found<String> places = Names.places(splits.rest(), cinemas);
        Found<Period> periods = dates.in(places.rest());
        return new Parts(films.values(), splits.values(), places.values(), periods.values(),
                WordRule.words(periods.rest()));
    }

    boolean twoOfSomething() {
        return Stream.of(films, splits, places, periods).anyMatch(found -> found.size() > 1);
    }
}
