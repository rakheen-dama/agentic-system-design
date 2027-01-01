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

    /** A search counts for a question if it holds one of its words, alone or with an s or es. */
    static boolean looksFor(Question question, String search) {
        List<String> searched = Way.words(search.toLowerCase(Locale.ROOT));
        return question.words().stream().flatMap(word -> Stream.of(word, word + "s", word + "es")).anyMatch(searched::contains);
    }
}
