package com.agenticsystemdesign.reflection.brief;

import java.util.List;
import java.util.stream.Collectors;

/**
 * One line of a brief: something the company knows, has agreed to, or only suspects.
 *
 * @param mustAppear details every notice must contain exactly as written; a fact without any is optional
 * @param subject    on an UNCONFIRMED fact: the words that give it away when a notice states it as known
 */
public record Fact(String id, Kind kind, String text, List<String> mustAppear, List<String> subject) {

    public enum Kind {
        CONFIRMED,
        /** What the company has agreed to do, and nothing beyond it. */
        COMMITMENT,
        UNCONFIRMED
    }

    public Fact {
        mustAppear = mustAppear == null ? List.of() : List.copyOf(mustAppear);
        subject = subject == null ? List.of() : List.copyOf(subject);
    }

    /** The facts as every prompt shows them. */
    public static String lines(List<Fact> facts) {
        return facts.stream().map(f -> "%s [%s] %s".formatted(f.id, f.kind, f.text))
                .collect(Collectors.joining("\n", "Facts:\n", ""));
    }
}
