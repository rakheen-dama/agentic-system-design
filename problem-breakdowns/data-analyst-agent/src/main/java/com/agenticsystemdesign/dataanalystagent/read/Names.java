package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.desk.Cinema;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Finds films, cinemas and regions by their names. A misspelt name stays in the text, so the desk asks about it. */
final class Names {

    private Names() { }

    static Found<String> films(String text, List<String> titles) {
        return Found.in(text, titles.stream().map(title -> named(title, "(?:(?:the )?film )?", "")).toList());
    }

    /** Cinemas and regions, also as "the Coast region" or "Millfold's". */
    static Found<String> places(String text, List<Cinema> cinemas) {
        return Found.in(text, Stream.concat(cinemas.stream().map(Cinema::name), cinemas.stream().map(Cinema::region))
                .distinct().map(name -> named(name, "(?:the )?", "(?:'s)?(?: (?:region|cinemas?|sites?|side)\\b)?"))
                .toList());
    }

    /** The cinemas that a name stands for: one, or those of a region. */
    static List<Cinema> cinemas(String name, List<Cinema> cinemas) {
        return cinemas.stream().filter(cinema -> cinema.name().equals(name) || cinema.region().equals(name)).toList();
    }

    private static Phrase<String> named(String name, String before, String after) {
        String letters = name.toLowerCase(Locale.ROOT).replaceAll("\\W+$", ""); // "Otters!" is found without its mark
        return Phrase.of(before + Pattern.quote(letters) + "\\b" + after, match -> List.of(name));
    }
}
