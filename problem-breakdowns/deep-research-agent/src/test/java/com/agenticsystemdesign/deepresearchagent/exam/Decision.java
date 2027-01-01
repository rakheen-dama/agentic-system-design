package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.question.Way;
import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** What a town has to decide, in one sentence, and the questions that its author thinks have to be answered for it. */
public record Decision(String id, Asked asked, FrozenWeb web, List<Question> questions) {

    /**
     * A search counts for a question if it holds one of its words, alone or with an s or es. A word that stands in what the town
     * asks doesn't count: it could stand in every search, and would count for every question. Unless the question has no other.
     */
    boolean looksFor(Question question, String search) {
        List<String> searched = Way.words(search.toLowerCase(Locale.ROOT));
        List<String> everywhere = Way.words(asked.asks().toLowerCase(Locale.ROOT));
        List<String> own = question.words().stream().filter(word -> forms(word).noneMatch(everywhere::contains)).toList();
        return (own.isEmpty() ? question.words() : own).stream().flatMap(Decision::forms).anyMatch(searched::contains);
    }

    private static Stream<String> forms(String word) {
        return Stream.of(word, word + "s", word + "es");
    }
}
