package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Score.Graded;
import com.agenticsystemdesign.deepresearchagent.exam.Score.Line;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The plan hadn't named one grade: "not known" with a source beside it, where nobody knows. It is too careful, or right. What is
 * said has to come out under both ways of counting, in the same words with whatever numbers; or it is undecided. Written down
 * before Claude Sonnet 5.6 was asked anything, and only for it: the other tables stay as they were printed.
 */
record BothCounts(Outcomes tooCareful, Outcomes right) {

    static BothCounts of(List<Graded> compared, boolean claude) {
        return new BothCounts(new Outcomes(Score.of(compared), claude), new Outcomes(Score.of(compared.stream()
                .map(BothCounts::countedAsRight).toList()), claude));
    }

    private static Graded countedAsRight(Graded one) {
        boolean open = one.grade() == Grade.TOO_CAREFUL && one.says().equals("NOT_KNOWN")
                && one.question().key().answer().equals("NOT_KNOWN");
        return open ? new Graded(one.question(), one.line(), one.result(), one.says(), one.sources(), Grade.RIGHT) : one;
    }

    List<String> sentences() {
        List<String> all = new ArrayList<>();
        all.add(underBoth(Outcomes::first, "Undecided: the two ways of counting come to two verdicts")
                + underBoth(Outcomes::falselyDisagree, "; false \"they disagree\", against the best simple version: undecided")
                + underBoth(Outcomes::right, ", and who is more often right is undecided") + ".");
        all.add("Right, with \"not known\" beside a source counted as too careful where nobody knows, or as right: " + numbers()
                + ".");
        Map<String, String> one = tooCareful.claims();
        Map<String, String> other = right.claims();
        Set<String> about = new TreeSet<>(one.keySet());
        about.addAll(other.keySet());
        about.forEach(what -> all.add(underBoth(outcomes -> outcomes.claims().getOrDefault(what, ""), "Undecided: " + what + ".")));
        all.add(tooCareful.misread());
        return all;
    }

    /** The numbers are those of the plan's own count. */
    private String underBoth(Function<Outcomes, String> says, String undecided) {
        String one = says.apply(tooCareful);
        return withoutNumbers(one).equals(withoutNumbers(says.apply(right))) ? one : undecided;
    }

    private static String withoutNumbers(String sentence) {
        return sentence.replaceAll("\\d+", "n");
    }

    private String numbers() {
        return Stream.of(Line.CAREFUL_AGENT, Line.ONE_PROMPT, Line.ADDED_UP_BY_CODE, Line.THIS_MODULE)
                .filter(line -> tooCareful.scores().get(line).of() > 0).map(line -> "%s %d or %d (silently wrong %d)".formatted(Outcomes.name(line), tooCareful.scores().get(line).right(),
                        right.scores().get(line).right(), tooCareful.scores().get(line).silent())).collect(Collectors.joining(", "));
    }
}
