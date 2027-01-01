package com.agenticsystemdesign.deepresearchagent.sources;

import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * The one judge: what each page's answer to one question is worth. No model, no Spring, no database. Only who
 * says that they found it out, doesn't sell it, said it first and stands by it counts.
 */
public final class Sources {

    /** The older page first; on one day whoever sells it, then by address. No order of reading matters. */
    private static final Comparator<Reading> OLDER = Comparator.comparing((Reading r) -> r.page().published())
            .thenComparing(r -> !r.sells()).thenComparing(r -> r.page().url());

    private static final Pattern COMPARES = Pattern.compile("\\d|\\b(we|our|us|i|my|two|three|four|five|six"
            + "|seven|eight|nine|ten|eleven|twelve|twenty|dozen|hundred)\\b");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final Pattern NUMBER =
            Pattern.compile("(?<![\\d.])\\d{1,3}(?:,\\d{3}){1,4}|(?<![\\d.])\\d{1,8}(?!\\d)");

    private final String question;
    private final List<Reading> all;

    public Sources(String question, List<Reading> all) {
        this.question = question;
        this.all = List.copyOf(all);
    }

    public List<Judged> judge() {
        return all.stream().sorted(OLDER).map(this::judge).toList();
    }

    /** The first line that fits. Two pages are only ever compared with each other: no third joins them. */
    private Judged judge(Reading r) {
        Optional<Reading> nobody = Optional.empty();
        Optional<Reading> before = saidBefore(r), alike = couldBeTheSame(r);
        Optional<Reading> newer = newerFinding(r), other = newerWord(r);
        if (house(r).anyMatch(Reading::sells)) return new Judged(r, Standing.SELLS_IT, nobody);
        if (r.found() == Found.SOMEBODY_ELSE) return new Judged(r, Standing.PASSES_IT_ON, nobody);
        if (!r.foundOut()) return new Judged(r, Standing.DOESNT_SAY_HOW, nobody);
        if (before.isPresent()) return new Judged(r, Standing.SAID_BEFORE, before);
        if (alike.isPresent()) return new Judged(r, Standing.COULD_BE_THE_SAME, alike);
        if (newer.isPresent()) return new Judged(r, Standing.NEWER_FINDING, newer);
        if (r.takenBack()) return new Judged(r, Standing.TAKEN_BACK, nobody);
        if (other.isPresent()) return new Judged(r, Standing.IN_DOUBT, other);
        return new Judged(r, r.answer().equals("OPEN") ? Standing.READ_IT_YOURSELF : Standing.COUNTS, nobody);
    }

    /** Another house said it first, and says that it found it out, or sells it. */
    private Optional<Reading> saidBefore(Reading r) {
        return firstOf(r).filter(o -> sameFinding(o, r)).min(OLDER);
    }

    /** Its sentence on how has no number and no "we", nothing to compare, and somebody said it first. */
    private Optional<Reading> couldBeTheSame(Reading r) {
        if (COMPARES.matcher(r.how().toLowerCase(Locale.ROOT)).find()) return Optional.empty();
        return firstOf(r).filter(o -> agree(o.answer(), r.answer())).min(OLDER);
    }

    /** Older pages of other houses that found something out, or whose house sells it. */
    private Stream<Reading> firstOf(Reading r) {
        return all.stream().filter(o -> !o.sameHouse(r) && OLDER.compare(o, r) < 0)
                .filter(o -> o.foundOut() || house(o).anyMatch(Reading::sells));
    }

    /** One house has one voice: the newest that it found out itself. */
    private Optional<Reading> newerFinding(Reading r) {
        return newerOfTheHouse(r).filter(o -> o.foundOut() && !o.takenBack() && saidBefore(o).isEmpty())
                .max(OLDER);
    }

    /** The same house says something else since then, as its own word. */
    private Optional<Reading> newerWord(Reading r) {
        return newerOfTheHouse(r).filter(o -> o.found() != Found.SOMEBODY_ELSE && !o.takenBack())
                .filter(o -> !agree(o.answer(), r.answer())).max(OLDER);
    }

    private Stream<Reading> newerOfTheHouse(Reading r) {
        return house(r).filter(o -> OLDER.compare(o, r) > 0);
    }

    private Stream<Reading> house(Reading r) {
        return all.stream().filter(r::sameHouse);
    }

    /** The same answer, and eight words in a row or a telling number in common. */
    private boolean sameFinding(Reading a, Reading b) {
        return agree(a.answer(), b.answer())
                && (shares(runs(a.page().text()), runs(b.page().text())) || shares(telling(a), telling(b)));
    }

    /** Before a page is read: could it be the one that said this first? Research looks for such pages. */
    public boolean couldHaveSaidIt(Page older, Reading r) {
        return !older.site().equals(r.page().site()) && !older.published().isAfter(r.page().published())
                && (shares(runs(older.text()), runs(r.page().text()))
                    || shares(numbers(older.text()), telling(r)));
    }

    /** Numbers agree within ten points. What is open could be the same. */
    private static boolean agree(String a, String b) {
        if (a.equals("OPEN") || b.equals("OPEN")) return true;
        if (!isNumber(a) || !isNumber(b)) return a.equals(b);
        return Math.abs(Integer.parseInt(a) - Integer.parseInt(b)) <= 10;
    }

    /** All runs of eight words in a row. */
    private static Set<String> runs(String text) {
        List<String> w = WORD.matcher(text.toLowerCase(Locale.ROOT)).results()
                .map(MatchResult::group).toList();
        return IntStream.rangeClosed(0, w.size() - 8).mapToObj(i -> String.join(" ", w.subList(i, i + 8)))
                .collect(Collectors.toSet());
    }

    /**
     * 41 lamps, 1,860 lights: numbers that two counts hardly share by chance. Not the answer, none of the
     * question's, no days or months (under 32), no year, no round number.
     */
    private Set<Long> telling(Reading r) {
        Set<Long> out = numbers(r.says() + " " + r.how());
        out.removeAll(numbers(question));
        out.removeIf(n -> n < 32 || n >= 1900 && n <= 2100 || ("" + n).matches("\\d0+"));
        out.removeIf(n -> r.answer().equals("" + n));
        return out;
    }

    private static Set<Long> numbers(String text) {
        return NUMBER.matcher(text).results().map(m -> Long.valueOf(m.group().replace(",", "")))
                .collect(Collectors.toSet());
    }

    /** What those who count say together: at least three of four say the same, or they disagree. */
    public static String together(List<String> answers) {
        if (answers.isEmpty()) return "NOT_KNOWN";
        List<String> most = answers.stream().sorted(Comparator.comparing(String::length).thenComparing(a -> a))
                .map(a -> from(a, answers)) // the lowest number first: 9 before 10
                .reduce((a, b) -> b.size() > a.size() ? b : a).orElseThrow();
        if (4 * most.size() < 3 * answers.size()) return "THEY_DISAGREE";
        if (!isNumber(most.getFirst())) return most.getFirst();
        return "" + most.stream().mapToInt(Integer::parseInt).sorted().toArray()[most.size() / 2];
    }

    /** All that say the same as this one; of numbers, those from it up to ten points more. */
    private static List<String> from(String a, List<String> answers) {
        return answers.stream().filter(b -> agree(a, b))
                .filter(b -> !isNumber(a) || Integer.parseInt(b) >= Integer.parseInt(a)).toList();
    }

    private static boolean isNumber(String s) {
        return s.matches("\\d+");
    }

    private static <T> boolean shares(Set<T> a, Set<T> b) {
        return a.stream().anyMatch(b::contains);
    }
}
