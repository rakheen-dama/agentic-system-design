package com.agenticsystemdesign.deepresearchagent.question;

import com.agenticsystemdesign.deepresearchagent.search.OneLine;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * One line of the list that a person sends. Only these are searched, all of them, in their order.
 *
 * @param words a page that answers the question holds at least one of them; a page without any isn't read
 */
public record Question(String text, Kind kind, List<String> words) {

    private static final int LONGEST = 300;
    private static final int MOST_WORDS = 8;

    /** @throws IllegalArgumentException if it can't be looked for; the message says why */
    public Question {
        check(text != null && !text.isBlank() && text.length() <= LONGEST,
                "a question has 1 to 300 characters");
        check(text.equals(OneLine.of(text)), "a question is one line");
        check(kind != null, "a question has a kind: PERCENT or YES_NO");
        check(kind != Kind.PERCENT || Way.asked(text) != null,
                "a question for a percentage says which way: less, more, or percent of");
        check(words != null && !words.isEmpty() && words.size() <= MOST_WORDS,
                "a question has 1 to 8 words of its own");
        check(words.stream().allMatch(word -> word != null && word.matches("[a-z]{2,30}")),
                "each of a question's words is one word in small letters");
        words = List.copyOf(words);
    }

    /** Does one of the question's words stand on the page, alone or with an s or es? */
    public boolean hasAWordOn(Page page) {
        Set<String> there = Set.copyOf(Way.words(page.text().toLowerCase(Locale.ROOT)));
        return words.stream().flatMap(word -> Stream.of(word, word + "s", word + "es"))
                .anyMatch(there::contains);
    }

    static void check(boolean holds, String why) {
        if (!holds) {
            throw new IllegalArgumentException(why);
        }
    }
}
