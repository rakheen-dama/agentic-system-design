package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import java.util.List;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * Every word of a question has to be explained: by the figure it asks for, or by the list of words that change nothing.
 * There is no list of dangerous words, which would never be complete: a word that nobody thought of is unexplained.
 */
final class WordRule {

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}£%'-]+");

    private final Set<String> harmless;

    WordRule(Set<String> harmless) {
        this.harmless = harmless;
    }

    /** The words of a text, without quotes around them or an 's at the end. */
    static List<String> words(String text) {
        return WORD.matcher(text).results().map(MatchResult::group)
                .map(word -> word.replaceAll("^'+|'+$", "").replaceAll("'s$", ""))
                .filter(word -> !word.isEmpty()).distinct().toList();
    }

    List<String> unexplained(List<String> words, Figure figure) {
        return words.stream().filter(word -> !harmless.contains(word) && !belongs(word, figure, words)).toList();
    }

    /** Whether at least one word asks for this figure, and not just for any. */
    boolean tells(List<String> words, Figure figure) {
        return words.stream().anyMatch(word -> figure.tells().contains(word) && belongs(word, figure, words));
    }

    private static boolean belongs(String word, Figure figure, List<String> words) {
        if (!figure.tells().contains(word) && !figure.also().contains(word)) {
            return false;
        }
        Set<String> partners = figure.onlyWith().get(word); // "drinks" alone is only half of the snacks
        return partners == null || words.stream().anyMatch(partners::contains);
    }
}
