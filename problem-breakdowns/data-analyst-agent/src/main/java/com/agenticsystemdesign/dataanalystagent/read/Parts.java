package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import com.agenticsystemdesign.dataanalystagent.desk.Cinema;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A question taken apart.
 *
 * @param periods only the days that have data
 * @param hasData whether each period had any
 * @param rest    the words that are left, with a gap where something was found
 */
record Parts(Set<String> films, Set<Split> splits, Set<String> places, Set<Period> periods, boolean hasData,
             String rest) {

    /** They tidy the list of what an offer leaves out. No guarantee rests on them. */
    private static final Set<String> SMALL = Set.of("a", "the", "how", "much", "many", "what", "did", "do", "does",
            "is", "was", "were", "we", "our", "us", "of", "and", "it", "please");

    static Parts of(String question, List<String> titles, List<Cinema> cinemas, Dates dates) {
        String text = question.toLowerCase(Locale.ROOT).replace('’', '\'').replaceAll("[\\s\\p{Cc}]+", " ");
        Found<String> films = Names.films(text, titles);
        Found<Split> splits = Splits.in(films.rest());
        Found<String> places = Names.places(splits.rest(), cinemas);
        Found<Period> periods = dates.in(places.rest());
        Set<Period> covered = periods.values().stream().flatMap(period -> dates.covered(period).stream())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return new Parts(films.values(), splits.values(), places.values(), covered,
                periods.values().stream().allMatch(period -> dates.covered(period).isPresent()), periods.rest());
    }

    /** What a sentence would have to have a slot for. */
    Set<String> slots() {
        Map<String, Set<?>> found = Map.of("film", films, "split", splits, "place", places, "when", periods);
        return found.keySet().stream().filter(slot -> !found.get(slot).isEmpty()).collect(Collectors.toSet());
    }

    boolean nameMore() {
        return Stream.of(films, splits, places, periods).anyMatch(found -> found.size() > 1);
    }

    /** What this figure would add up for the question, if one figure can. */
    Optional<Meaning> meaning(Figure figure, Sight sight) {
        boolean byFilm = !films.isEmpty() || splits.contains(Split.FILM);
        if (nameMore() || periods.isEmpty() || byFilm && !figure.byFilm()) {
            return Optional.empty();
        }
        return Optional.of(new Meaning(figure, Place.of(places.stream().findFirst(), sight), films.stream().findFirst(),
                splits.stream().findFirst().orElse(Split.NONE), periods.iterator().next()));
    }

    /** Whole runs of words, from the first unused one to the last: "people have we got on". */
    List<String> leavesOut(Figure figure) {
        List<String> name = List.of(figure.name().split("_"));
        List<String> runs = new ArrayList<>();
        List<String> run = new ArrayList<>();
        int used = 0; // the run's words up to its last unused one
        // Pounds are no answer to "how many".
        String otherUnit = figure.unit() == Figure.Unit.POUNDS ? "many" : "much";
        String previous = "";
        for (String word : (Wordings.plain(rest).strip() + Found.GAP).split(" +")) {
            if (word.equals(Found.GAP.strip()) || name.contains(word)) {
                if (used > 0) {
                    runs.add(String.join(" ", run.subList(0, used)));
                }
                run.clear();
                used = 0;
            } else if (word.equals(otherUnit)) {
                run.add(previous.equals("how") && run.isEmpty() ? "how " + word : word);
                used = run.size();
            } else if (!SMALL.contains(word)) {
                run.add(word);
                used = run.size();
            } else if (used > 0) {
                run.add(word);
            }
            previous = word;
        }
        return runs.stream().distinct().toList();
    }
}
