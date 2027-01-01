package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Score.Line;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What the first screen of the README says, for each way in which the exam can come out. Written down before anybody had seen
 * the exam's pages; here it is only looked up.
 *
 * <p>A difference counts from three questions on, in either direction. Of each table the first line that fits. "Better" and
 * "safer" are only said of a version that isn't three or more behind in the other thing.
 *
 * @param scores over the questions that every version has finished that is compared here: {@link Score#comparable}
 */
record Outcomes(Map<Line, Score> scores, boolean claude) {

    /** From here on two numbers are different. */
    private static final int DIFFERENT = 3;
    private static final int TOO_MANY_SILENT = 4;

    /** The simple versions. Of two that are equal in all three numbers, the one further to the front is called the better one. */
    private static final List<Line> SIMPLE = List.of(Line.ADDED_UP_BY_CODE, Line.ONE_PROMPT, Line.CAREFUL_AGENT);

    /** Those of them that were asked. */
    private Stream<Line> simple() {
        return SIMPLE.stream().filter(line -> score(line).of() > 0);
    }

    List<String> sentences() {
        List<String> all = new ArrayList<>();
        all.add(first() + falselyDisagree() + right() + ".");
        all.addAll(claims().values());
        all.add(misread());
        return all;
    }

    /** What is only said if it is so, by what it is about. */
    Map<String, String> claims() {
        Map<String, String> all = new LinkedHashMap<>();
        scores.forEach((line, score) -> {
            if (score.finished() > 0 && score.right() <= score.unknown()) {
                all.put("whether " + name(line) + " is of any use", ("%s: of no use: %d of %d right, and \"not known\" to everything "
                        + "gets %d.").formatted(name(line), score.right(), score.finished(), score.unknown()));
            }
        });
        if (oneCallDidAsWell()) {
            all.put("whether one call, and the same rule in code, did as well", "One call, and the same rule in code, did %s %s calls: %s. \"Use it when\" begins with %s.".formatted(
                    didBetter(score(Line.ADDED_UP_BY_CODE), module()) ? "better than" : "as well as", calls(Line.THIS_MODULE), both(Line.ADDED_UP_BY_CODE), name(Line.ADDED_UP_BY_CODE)));
        }
        return all;
    }

    String misread() {
        return "Misread, of the sources that code counts: %s %s, %s %s.".formatted(name(Line.THIS_MODULE), misread(Line.THIS_MODULE),
                name(Line.ADDED_UP_BY_CODE), misread(Line.ADDED_UP_BY_CODE));
    }

    // ── The first sentence ───────────────────────────────────────────

    String first() {
        return claude ? withAStrongModel() : onTheSmallModel();
    }

    private String onTheSmallModel() {
        int module = module().silent();
        int rival = score(best()).silent();
        List<Line> safer = simple().filter(line -> fewerSilent(score(line), module()) && !moreRight(module(), score(line)))
                .sorted(bestFirst()).toList();
        if (module > TOO_MANY_SILENT) {
            return ("It doesn't solve the problem on this model: wrong without a word %d times in %d, and the best simple "
                    + "version (%s) %d times").formatted(module, module().of(), name(best()), rival);
        } else if (rival - module >= DIFFERENT) {
            return "Wrong without a word %d times in %d, the best simple version (%s) %d times".formatted(module, module().of(),
                    name(best()), rival);
        } else if (!safer.isEmpty()) {
            return "A simple version is safer: %s was wrong without a word %d times in %d, against %d".formatted(
                    name(safer.getFirst()), score(safer.getFirst()).silent(), module().of(), module);
        } else if (module - rival >= DIFFERENT) {
            return eachIsAhead(best());
        }
        return "No safer than a simple version: wrong without a word %d times in %d, against %d (%s)".formatted(module, module().of(),
                rival, name(best()));
    }

    private String withAStrongModel() {
        List<Line> better = simple().filter(line -> didBetter(score(line), module())).sorted(bestFirst()).toList();
        List<Line> mixed = simple().filter(line -> eachIsAhead(score(line), module())).sorted(bestFirst()).toList();
        if (!better.isEmpty()) {
            return "With a strong model, don't: %s did better (%s)".formatted(name(better.getFirst()), both(better.getFirst()));
        } else if (!mixed.isEmpty()) {
            return eachIsAhead(mixed.getFirst());
        } else if (simple().allMatch(line -> fewerSilent(module(), score(line)))) {
            return ("Safer with a strong model, too, for %s calls instead of %s: wrong without a word %d times in %d, the best "
                    + "simple version (%s) %d times").formatted(calls(Line.THIS_MODULE), calls(best()), module().silent(), module().of(), name(best()),
                            score(best()).silent());
        } else if (simple().allMatch(line -> moreRight(module(), score(line)))) {
            return "Worth its %s calls with a strong model, too: %s".formatted(calls(Line.THIS_MODULE),
                    both("right", mostRight(), Score::right));
        }
        return "With a strong model, start with %s (%s)".formatted(name(best()), both(best()));
    }

    // ── Three make a difference ──────────────────────────────────────

    private static boolean moreRight(Score one, Score other) {
        return one.right() - other.right() >= DIFFERENT;
    }

    private static boolean fewerSilent(Score one, Score other) {
        return other.silent() - one.silent() >= DIFFERENT;
    }

    /** Ahead in one of the two, and not behind in the other. */
    private static boolean didBetter(Score one, Score other) {
        return (moreRight(one, other) || fewerSilent(one, other)) && !eachIsAhead(one, other);
    }

    private static boolean eachIsAhead(Score one, Score other) {
        return moreRight(one, other) && fewerSilent(other, one) || moreRight(other, one) && fewerSilent(one, other);
    }

    /** Who is right more often is also wrong without a word more often: both numbers, and no word for it. */
    private String eachIsAhead(Line simple) {
        return "It depends on which mistake costs you more, this module's or that of %s (%s)".formatted(name(simple), both(simple));
    }

    // ── What goes on in the same sentence ────────────────────────────

    /** "They disagree", where they don't: no silent mistake, and a mistake all the same. */
    String falselyDisagree() {
        int module = module().silent() + module().falselyDisagree();
        int rival = score(best()).silent() + score(best()).falselyDisagree();
        String more = module - rival >= DIFFERENT ? ", and wrong more often in all"
                : rival - module < DIFFERENT ? ", and wrong as often in all" : "";
        return "; false \"they disagree\": %d, against %d (%s)%s".formatted(module().falselyDisagree(),
                score(best()).falselyDisagree(), name(best()), more);
    }

    String right() {
        if (score(mostRight()).right() - module().right() >= DIFFERENT) {
            return ", and less often right than %s (%d against %d)".formatted(name(mostRight()), module().right(),
                    score(mostRight()).right());
        } else if (module().right() - score(mostRight()).right() >= DIFFERENT) {
            return ", and more often right (%d against %s)".formatted(module().right(), simple()
                    .map(line -> "" + score(line).right()).collect(Collectors.joining(", ")));
        }
        return "";
    }

    /** Not three behind in right answers, not three more silent mistakes, and of use at all. */
    private boolean oneCallDidAsWell() {
        Score added = score(Line.ADDED_UP_BY_CODE);
        return added.right() > added.unknown() && module().right() - added.right() < DIFFERENT && added.silent() - module().silent() < DIFFERENT;
    }

    // ── Who is the best of the simple versions ───────────────────────

    /** The fewest silent mistakes; of those with as many, the most right; and of those, the fewest false "they disagree". */
    Line best() {
        return simple().min(bestFirst()).orElseThrow();
    }

    private Comparator<Line> bestFirst() {
        return Comparator.<Line>comparingInt(line -> score(line).silent()).thenComparingInt(line -> -score(line).right())
                .thenComparingInt(line -> score(line).falselyDisagree());
    }

    private Line mostRight() { // of those with as many, max() takes the first
        return simple().sorted(bestFirst()).max(Comparator.comparingInt(line -> score(line).right())).orElseThrow();
    }

    private Score score(Line line) {
        return scores.get(line);
    }

    private Score module() {
        return score(Line.THIS_MODULE);
    }

    // ── Words ────────────────────────────────────────────────────────

    private String both(Line simple) {
        return both("right", simple, Score::right) + ", " + both("silently wrong", simple, Score::silent);
    }

    private String both(String what, Line simple, ToIntFunction<Score> count) {
        return "%s %d against this module's %d".formatted(what, count.applyAsInt(score(simple)), count.applyAsInt(module()));
    }

    private String misread(Line line) {
        return score(line).misread() + " of " + score(line).counted();
    }

    private String calls(Line line) {
        return "" + Math.round(score(line).cost().calls());
    }

    static String name(Line line) {
        return switch (line) {
            case PLAIN_AGENT -> "one plain agent";
            case CAREFUL_AGENT -> "one careful agent";
            case ONE_PROMPT -> "one prompt with a row for each page";
            case ADDED_UP_BY_CODE -> "one prompt whose rows code adds up";
            case THIS_MODULE -> "this module";
        };
    }
}
