package com.agenticsystemdesign.memory.log;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Splits a message into sentences that are safe to quote: on one line, without quotation marks and square brackets, so
 * that no sentence can pose as a line of the file, and at most {@value #MAX_BYTES} bytes long.
 */
public final class Sentences {

    public static final int MAX_BYTES = 180;
    private static final int FEWEST_WORDS = 4;
    private static final Pattern NOT_IN_A_SENTENCE = Pattern.compile("[\"\\[\\]\\p{Cc}\\p{Z}\\uFFF9-\\uFFFB]+");
    /** After a full stop, before a capital or a digit, but not in "No. 9". */
    private static final Pattern BETWEEN = Pattern.compile("(?<=[.!?])(?!(?<=\\bNo\\.) \\d) (?=[\\p{Lu}\\d])");

    private Sentences() { }

    public static List<String> of(String message) {
        String line = NOT_IN_A_SENTENCE.matcher(message).replaceAll(" ").strip();
        List<String> sentences = new ArrayList<>();
        for (String next : BETWEEN.split(line)) {
            // "Thanks! See you." tells nothing by itself: a short sentence joins its neighbour.
            boolean join = !sentences.isEmpty() && (isShort(next) || isShort(sentences.getLast()));
            sentences.add(join ? sentences.removeLast() + " " + next : next);
        }
        return sentences.stream().flatMap(sentence -> cut(sentence).stream()).toList();
    }

    private static boolean isShort(String sentence) {
        return sentence.split(" ").length < FEWEST_WORDS;
    }

    /** At a space, as late as possible; inside a word only if the word alone is too long. */
    private static List<String> cut(String sentence) {
        List<String> pieces = new ArrayList<>();
        String rest = sentence;
        while (bytes(rest) > MAX_BYTES) {
            int end = longestPrefix(rest);
            int space = rest.lastIndexOf(' ', end);
            int at = space > 0 ? space : end;
            pieces.add(rest.substring(0, at));
            rest = rest.substring(at).strip();
        }
        if (!rest.isEmpty()) {
            pieces.add(rest);
        }
        return pieces;
    }

    private static int longestPrefix(String text) {
        int end = 0;
        while (bytes(text.substring(0, text.offsetByCodePoints(end, 1))) <= MAX_BYTES) {
            end = text.offsetByCodePoints(end, 1);
        }
        return end;
    }

    public static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }
}
