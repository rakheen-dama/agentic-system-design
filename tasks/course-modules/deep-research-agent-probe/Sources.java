import java.util.*;
import java.util.regex.*;
import java.util.stream.*;

/** What each page's answer is worth. No model, no Spring, no database. */
public class Sources {

    enum Found { THIS_PAGE, SOMEBODY_ELSE, NOT_SAID }

    /** What an answer is worth. Each has exactly one of these, and only COUNTS is an independent source. */
    enum Standing {
        COUNTS, READ_IT_YOURSELF, SELLS_IT, SAID_BEFORE, COULD_BE_THE_SAME, NEWER_FINDING, TAKEN_BACK,
        IN_DOUBT, PASSES_IT_ON, DOESNT_SAY_HOW
    }

    /** The id is the page's address. Its site, in small letters, is the house whose page it is. */
    record Page(String id, String site, int published, String text) {}

    /** What the reader wrote down. Both passages were cut from the page by code.
     *  The answer is a number, YES, NO, or OPEN if code couldn't tell which number it is. */
    record Reading(Page page, String answer, String says, String how, Found found, boolean sells,
                   boolean takenBack) {
        boolean foundOut() { return found == Found.THIS_PAGE && !how.isBlank(); }
        boolean sameHouse(Reading other) { return page.site().equals(other.page.site()); }
    }

    /** An answer with its standing, and the page that is the reason for it, if one is. */
    record Judged(Reading reading, Standing standing, Optional<Reading> because) {}

    /** The older page first; on one day whoever sells it, then by address. No order of reading matters. */
    static final Comparator<Reading> OLDER = Comparator.<Reading>comparingInt(r -> r.page().published())
            .thenComparing(r -> !r.sells()).thenComparing(r -> r.page().id());

    private static final Pattern COMPARES = Pattern.compile("\\d|\\b(we|our|us|i|my|two|three|four|five|six"
            + "|seven|eight|nine|ten|eleven|twelve|twenty|dozen|hundred)\\b");

    private final String question;
    private final List<Reading> all;

    Sources(String question, List<Reading> all) { this.question = question; this.all = all; }

    List<Judged> judge() { return all.stream().sorted(OLDER).map(this::judge).toList(); }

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
        if (COMPARES.matcher(r.how().toLowerCase()).find()) return Optional.empty();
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
    private Stream<Reading> house(Reading r) { return all.stream().filter(r::sameHouse); }

    /** The same answer, and eight words in a row or a telling number in common. */
    private boolean sameFinding(Reading a, Reading b) {
        return agree(a.answer(), b.answer())
                && (shares(runs(a.page().text()), runs(b.page().text())) || shares(telling(a), telling(b)));
    }

    /** Before a page is read: could it be the one that said this first? Research looks for such pages. */
    boolean couldHaveSaidIt(Page older, Reading r) {
        return !older.site().equals(r.page().site()) && older.published() <= r.page().published()
                && (shares(runs(older.text()), runs(r.page().text()))
                    || shares(numbers(older.text()), telling(r)));
    }

    /** Numbers agree within ten points. What is open could be the same. */
    static boolean agree(String a, String b) {
        if (a.equals("OPEN") || b.equals("OPEN")) return true;
        if (!isNumber(a) || !isNumber(b)) return a.equals(b);
        return Math.abs(Integer.parseInt(a) - Integer.parseInt(b)) <= 10;
    }

    /** All runs of eight words in a row. */
    static Set<String> runs(String text) {
        List<String> w = Pattern.compile("[\\p{L}\\p{N}]+").matcher(text.toLowerCase())
                .results().map(MatchResult::group).toList();
        return IntStream.rangeClosed(0, w.size() - 8).mapToObj(i -> String.join(" ", w.subList(i, i + 8)))
                .collect(Collectors.toSet());
    }

    /** 41 lamps, 1,860 lights: numbers that two counts hardly share by chance. Not the answer, none of the
     *  question's, no days or months (under 32), no year, no round number. */
    Set<Integer> telling(Reading r) {
        Set<Integer> out = numbers(r.says() + " " + r.how());
        out.removeAll(numbers(question));
        out.removeIf(n -> n < 32 || n >= 1900 && n <= 2100 || ("" + n).matches("\\d0+"));
        out.removeIf(n -> r.answer().equals("" + n));
        return out;
    }

    static Set<Integer> numbers(String text) {
        return Pattern.compile("(?<![\\d.])\\d{1,3}(?:,\\d{3})+|(?<![\\d.])\\d{1,8}(?!\\d)").matcher(text)
                .results().map(m -> Integer.valueOf(m.group().replace(",", ""))).collect(Collectors.toSet());
    }

    /** What those who count say together: at least three of four say the same, or they disagree. */
    static String together(List<String> answers) {
        if (answers.isEmpty()) return "nobody";
        List<String> most = answers.stream().sorted(Comparator.comparing(String::length).thenComparing(a -> a))
                .map(a -> from(a, answers))
                .reduce((a, b) -> b.size() > a.size() ? b : a).orElseThrow();
        if (4 * most.size() < 3 * answers.size()) return "they disagree";
        if (!isNumber(most.getFirst())) return most.getFirst();
        return "" + most.stream().mapToInt(Integer::parseInt).sorted().toArray()[most.size() / 2];
    }

    /** All that say the same as this one; of numbers, those from it up to ten points more. */
    private static List<String> from(String a, List<String> answers) {
        return answers.stream().filter(b -> agree(a, b))
                .filter(b -> !isNumber(a) || Integer.parseInt(b) >= Integer.parseInt(a)).toList();
    }

    private static boolean isNumber(String s) { return s.matches("\\d+"); }
    private static <T> boolean shares(Set<T> a, Set<T> b) { return a.stream().anyMatch(b::contains); }

    /** From Python. One block a question: its words, then a line for each answer (id, site, yyyymmdd, text, answer, says, how, found, sells, taken back; tabs between), then an empty line.
     *  With an argument: which pages could have said the first line's finding before? Only their ids come back. */
    public static void main(String[] args) {
        var in = new Scanner(System.in, "UTF-8");
        while (in.hasNextLine()) {
            String question = in.nextLine();
            var readings = new ArrayList<Reading>();
            for (String line = in.nextLine(); !line.isBlank(); line = in.nextLine()) {
                String[] f = line.split("\t", -1);
                readings.add(new Reading(new Page(f[0], f[1], Integer.parseInt(f[2]), f[3]), f[4], f[5], f[6], Found.valueOf(f[7]), f[8].equals("YES"), f[9].equals("TAKEN_BACK")));
            }
            if (args.length > 0) {
                var rule = new Sources(question, readings);
                readings.stream().skip(1).filter(o -> rule.couldHaveSaidIt(o.page(), readings.getFirst())).forEach(o -> System.out.println(o.page().id()));
                continue;
            }
            List<Judged> judged = new Sources(question, readings).judge();
            List<String> counted = judged.stream().filter(j -> j.standing() == Standing.COUNTS).map(j -> j.reading().answer()).toList();
            System.out.println(counted.size() + "\t" + together(counted));
            for (Judged j : judged) System.out.println(j.reading().page().id() + "\t" + j.standing() + "\t" + j.reading().answer() + "\t" + j.because().map(o -> o.page().id()).orElse(""));
            System.out.println();
        }
    }
}
