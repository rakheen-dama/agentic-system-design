package com.agenticsystemdesign.deepresearchagent.report;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 *  What the independent sources say, counted: "3 agree, 41 to 49 percent; 1 OTHER" or "2 SAY YES, 1 SAYS NO".
 */
final class Together {

    private static final int WITHIN = 10; // points; the same as in Sources

    private Together() { }

    static String inWords(List<String> answers) {
        return answers.getFirst().matches("\\d+") ? percent(answers.stream().map(Integer::valueOf).sorted().toList())
                : Stream.of("YES", "NO").filter(answers::contains).map(word -> says(word, answers))
                        .collect(Collectors.joining(", "));
    }

    private static String says(String word, List<String> answers) {
        long times = answers.stream().filter(word::equals).count();
        return times + (times == 1 ? " SAYS " : " SAY ") + word;
    }

    private static String percent(List<Integer> sorted) {
        List<Integer> most = sorted.stream().map(low -> near(low, sorted))
                .reduce((a, b) -> b.size() > a.size() ? b : a).orElseThrow();
        int others = sorted.size() - most.size();
        return (most.size() > 1 ? "%d agree, %d to %d percent".formatted(most.size(), most.getFirst(), most.getLast())
                : most.getFirst() + " percent") + (others > 0 ? "; " + others + " OTHER" : "");
    }

    private static List<Integer> near(int low, List<Integer> sorted) {
        return sorted.stream().filter(one -> one >= low && one - low <= WITHIN).toList();
    }
}
