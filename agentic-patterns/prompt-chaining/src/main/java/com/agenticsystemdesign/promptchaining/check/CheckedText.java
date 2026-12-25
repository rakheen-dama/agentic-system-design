package com.agenticsystemdesign.promptchaining.check;

import com.agenticsystemdesign.promptchaining.check.Outcome.Passed;
import com.agenticsystemdesign.promptchaining.check.Outcome.Refused;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * A text that passed its gate, together with the checked facts it was written from. As with {@link CheckedFacts},
 * {@link #check} is the only way to get one.
 */
public final class CheckedText {

    private final CheckedFacts facts;
    private final TextKind kind;
    private final String text;

    private CheckedText(CheckedFacts facts, TextKind kind, String text) {
        this.facts = facts;
        this.kind = kind;
        this.text = text;
    }

    /** The gate after each text. It reads names, digits and length; a false claim made in words passes. */
    public static Outcome<CheckedText> check(CheckedFacts facts, TextKind kind, String reply) {
        String maker = facts.sheet().maker();
        int year = facts.sheet().madeYear();
        List<String> problems = new ArrayList<>();
        if (!Texts.names(reply, maker)) {
            problems.add("it doesn't name the maker, " + maker);
        }
        if (!Texts.givesYear(reply, year)) {
            problems.add("it doesn't give the year, " + year);
        }
        Set<String> invented = Texts.numbers(reply);
        invented.removeAll(Texts.numbers(facts.exhibit().catalogueEntry() + " " + maker + " " + year));
        invented.forEach(number -> problems.add("the facts don't have the number " + number));
        long words = Texts.words(reply);
        if (words > kind.maxWords()) {
            problems.add("it has %d words, and the limit is %d".formatted(words, kind.maxWords()));
        }
        return problems.isEmpty() ? new Passed<>(new CheckedText(facts, kind, reply)) : new Refused<>(problems);
    }

    public CheckedFacts facts() {
        return facts;
    }

    public TextKind kind() {
        return kind;
    }

    public String text() {
        return text;
    }
}
