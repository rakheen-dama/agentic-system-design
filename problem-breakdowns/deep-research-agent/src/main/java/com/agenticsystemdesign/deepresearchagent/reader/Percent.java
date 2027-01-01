package com.agenticsystemdesign.deepresearchagent.reader;

import com.agenticsystemdesign.deepresearchagent.question.Way;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * The percentage in the sentence that the model pointed at. Code reads it, and only if there is nothing to
 * misunderstand: one number, no limit and no "not" before it, and it goes the way that the question asks.
 * Else it is OPEN, and a person reads the sentence. It knows the common words, not every sentence.
 */
public final class Percent {

    public static final String OPEN = "OPEN";

    private static final Map<String, Integer> NUMBERS = numbersInWords();
    private static final Map<String, Integer> PARTS = Map.of("three quarters", 75, "two thirds", 67,
            "half", 50, "a third", 33, "one third", 33, "a quarter", 25, "one quarter", 25);

    private static final Pattern PERCENT = Pattern.compile("(?:(?<![\\d.,])(\\d{1,3})(?:[.,]\\d{1,2})?|\\b("
            + anyOf(NUMBERS) + "))\\s*(?:%|percent\\b|per cent\\b)");

    /** Read only if the sentence has no percentage. "Half a year" and "half the lights" are none. */
    private static final Pattern PART = Pattern.compile("\\b(" + anyOf(PARTS) + ")\\b(?! (?:an?|the|of)\\b)");

    /** What stands before a number that isn't the plain result: "up to 72 percent", "not 72 percent". */
    private static final Pattern LIMIT = Pattern.compile("\\b(up to|at least|at most|at best|as much as"
            + "|maximum of|minimum of|max\\.?|min\\.?|over|under|more than|less than|fewer than|between"
            + "|(?<!amounts )(?<!comes )(?<!came )to|from|\\d+ (?:and|to|or)|than)\\s+"
            + "((about|almost|nearly|around|roughly|only|just|some"
            + "|approximately|approx\\.?|circa|ca?\\.)\\s+)?$"
            + "|\\b(not|never|no|nothing|cannot|without|instead|promised|far from)\\b|n['’]t\\b");

    /** "35-45 percent". */
    private static final Pattern RANGE =
            Pattern.compile("\\d\\s*[-\u2010-\u2015]\\s*\\d+(?:[.,]\\d+)?\\s*(?:%|per ?cent)");

    /** A title is a sentence, too, and often a question: whoever asks has found nothing out. */
    private static final Pattern ASKS = Pattern.compile("\\?[^a-z0-9]*$");

    private record Number(int value, String before, String after) { }

    private Percent() { }

    /** @return a number from 0 to 100, or {@link #OPEN} */
    public static String read(String question, String sentence) {
        String text = sentence.toLowerCase(Locale.ROOT);
        if (RANGE.matcher(text).find() || ASKS.matcher(text).find()) return OPEN;
        text = text.replaceAll("[-\u2010\u2011]", " ");
        List<Number> found = numbers(text, PERCENT, NUMBERS);
        if (found.isEmpty()) found = numbers(text, PART, PARTS);
        if (found.stream().mapToInt(Number::value).distinct().count() != 1) return OPEN;
        Way asked = Way.asked(question);
        boolean plain = found.stream().allMatch(n -> !LIMIT.matcher(n.before()).find()
                && (way(n) == null || way(n) == asked));
        int value = found.getFirst().value();
        return plain && value <= 100 ? "" + value : OPEN;
    }

    private static List<Number> numbers(String text, Pattern pattern, Map<String, Integer> inWords) {
        return pattern.matcher(text).results().map(m -> new Number(value(m, inWords),
                text.substring(0, m.start()), text.substring(m.end()))).toList();
    }

    private static int value(MatchResult m, Map<String, Integer> inWords) {
        String digits = m.groupCount() == 2 ? m.group(1) : null;
        return digits != null ? Integer.parseInt(digits) : inWords.get(m.group(m.groupCount()));
    }

    /** The word right behind the number tells its way ("41 percent less"), or the last one before it. */
    private static Way way(Number n) {
        Way behind = Way.of(Way.words(n.after()).stream().limit(1).toList());
        if (behind != null) return behind;
        return Way.words(n.before().replace("more than", "")).reversed().stream()
                .filter(word -> !word.equals("of")).map(word -> Way.of(List.of(word)))
                .filter(way -> way != null).findFirst().orElse(null);
    }

    // ── Numbers in words ─────────────────────────────────────────────

    private static Map<String, Integer> numbersInWords() {
        List<String> ones = List.of(("zero one two three four five six seven eight nine ten eleven twelve"
                + " thirteen fourteen fifteen sixteen seventeen eighteen nineteen").split(" "));
        List<String> tens = List.of("twenty thirty forty fifty sixty seventy eighty ninety".split(" "));
        Map<String, Integer> numbers = new HashMap<>(Map.of("a hundred", 100, "one hundred", 100));
        IntStream.range(0, 20).forEach(i -> numbers.put(ones.get(i), i));
        IntStream.range(0, 8).forEach(t -> {
            numbers.put(tens.get(t), 20 + 10 * t);
            IntStream.range(1, 10)
                    .forEach(i -> numbers.put(tens.get(t) + " " + ones.get(i), 20 + 10 * t + i));
        });
        return numbers;
    }

    private static String anyOf(Map<String, Integer> numbers) {
        return String.join("|", numbers.keySet());
    }
}
