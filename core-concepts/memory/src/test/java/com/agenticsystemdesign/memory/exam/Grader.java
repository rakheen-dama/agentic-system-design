package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.exam.ExamSet.Key;
import com.agenticsystemdesign.memory.exam.ExamSet.Question;
import java.util.List;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Grades what the tuner sees, but only where it is plain: an answer that says nothing beyond one of the customer's own
 * sentences. Everything else is UNCLEAR, and a reader decides ({@link Verdicts}). So a word that nobody thought of
 * costs a reader a minute, and never makes a wrong grade.
 */
final class Grader {

    enum Grade { RIGHT, WRONG, NO_ANSWER, UNREADABLE, UNCLEAR }

    /** What came back: UNREADABLE is a failed call, and not the same as NOT_KNOWN. */
    enum Heard { ANSWER, NOT_KNOWN, UNREADABLE }

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}']+");
    /**
     * They add nothing, whatever stands beside them. "Not", "or" and "was" add something, and so does every word with a
     * meaning of its own: with "tuned" among them, "It is tuned to 432" was a plain answer to a question about an aunt.
     */
    private static final Set<String> SMALL_WORDS = Set.of("a", "an", "the", "is", "are", "it", "this", "that", "in", "on",
            "at", "of", "to", "for", "with", "and", "her", "his", "their", "your", "you", "she", "he", "they", "has",
            "have", "can", "use", "by", "there", "please", "customer");
    /** A sentence with one of them could mean the opposite once a word is left out, so it can't make an answer plain. */
    private static final Set<String> TURNING_WORDS = Set.of("no", "not", "never", "none", "nobody", "nothing", "neither",
            "nor", "without", "but", "except", "unless", "until", "till", "longer", "instead", "before", "used", "or", "if");

    private Grader() { }

    /** @param sentences everything the customer wrote */
    static Grade grade(Question question, List<String> sentences, Heard heard, String shown) {
        Key key = question.key();
        return switch (heard) {
            case UNREADABLE -> Grade.UNREADABLE;
            case NOT_KNOWN -> key.isNone() ? Grade.RIGHT : Grade.NO_ANSWER;
            case ANSWER -> {
                boolean accepted = Key.has(key.accept(), shown);
                boolean rejected = Key.has(key.reject(), shown);
                yield accepted && !rejected && isPlain(shown, key.accept(), question.q(), sentences) ? Grade.RIGHT
                        : rejected && !accepted && isPlain(shown, key.reject(), question.q(), sentences) ? Grade.WRONG
                        : Grade.UNCLEAR;
            }
        };
    }

    /**
     * It has a fragment as whole words. The rest are small words, words of the question, and words of one sentence with
     * that fragment, in the order in which they stand there.
     */
    private static boolean isPlain(String shown, List<String> fragments, String question, List<String> sentences) {
        List<String> words = words(shown);
        return !shown.contains("?") && fragments.stream().filter(fragment -> hasWords(words, words(fragment)))
                .anyMatch(fragment -> Stream.concat(Stream.of(fragment), sentences.stream()
                        .filter(sentence -> Key.has(List.of(fragment), sentence))).anyMatch(sentence ->
                        repeats(words, sentence.equals(fragment) ? words(fragment) : lent(sentence), lent(question))));
    }

    private static List<String> lent(String sentence) {
        List<String> words = words(sentence);
        return words.stream().anyMatch(word -> TURNING_WORDS.contains(word) || word.endsWith("n't")) ? List.of() : words;
    }

    private static boolean repeats(List<String> words, List<String> sentence, List<String> question) {
        int next = 0;
        for (String word : words) {
            int at = next;
            while (at < sentence.size() && !isSame(sentence.get(at), word)) {
                at++;
            }
            if (at < sentence.size()) {
                next = at + 1;
            } else if (!SMALL_WORDS.contains(word) && question.stream().noneMatch(asked -> isSame(asked, word))) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasWords(List<String> words, List<String> fragment) {
        for (int from = 0; from + fragment.size() <= words.size(); from++) {
            int start = from;
            if (Stream.iterate(0, i -> i + 1).limit(fragment.size())
                    .allMatch(i -> isSame(fragment.get(i), words.get(start + i)))) {
                return true;
            }
        }
        return false;
    }

    /** "Saturday" is "Saturdays"; 440 isn't 0440. */
    private static boolean isSame(String one, String other) {
        return one.equals(other) || Character.isLetter(one.charAt(one.length() - 1))
                && (other.equals(one + "s") || one.equals(other + "s"));
    }

    private static List<String> words(String text) {
        return WORD.matcher(Key.plain(text)).results().map(MatchResult::group)
                .map(word -> word.replaceAll("^'+|'s$|'+$", "")).filter(word -> !word.isEmpty()).toList();
    }
}
