package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.desk.Cinema;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/** A question taken apart: what code understands by itself, and the words that are left. */
record Parts(Set<String> films, Set<Split> splits, Set<String> places, Set<Period> periods, List<String> words) {

    static Parts of(String question, List<String> titles, List<Cinema> cinemas, Dates dates) {
        String text = question.toLowerCase(Locale.ROOT).replace('’', '\'').replaceAll("\\s+", " ")
                .replaceAll("\\bshow me\\b", ""); // "show" alone is a word of its own: "for each show"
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
