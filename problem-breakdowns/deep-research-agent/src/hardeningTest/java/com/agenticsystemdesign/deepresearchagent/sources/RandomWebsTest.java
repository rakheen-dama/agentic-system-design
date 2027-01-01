package com.agenticsystemdesign.deepresearchagent.sources;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Random webs. Whoever makes one knows who found out what, and uses none of the rule's own links to say what is right: no
 * words in common, no numbers, no dates of copies. So it can see a rule that joins too much.
 */
class RandomWebsTest {

    private static final int WEBS = 1_000;
    private static final LocalDate START = LocalDate.of(2026, 1, 1);

    /** A perfect reader makes no mistake in {@code careless} = 0; a copy may carry an {@code early} date. */
    private record Life(boolean papersPrintSeveral, double careless, double twice, double early) { }

    private record Planted(String house, boolean sells, String answer, int day, int number, List<String> text, boolean own) { }

    /** @param truth the newest answer of each house that found it out itself and doesn't sell it */
    private record Made(List<Reading> readings, List<String> truth) { }

    private record Count(int right, int silent) { }

    @Test
    void withAPerfectReaderTheCountIsThePlantedOne() {
        assertThat(count(new Life(false, 0, 0, 0))).isEqualTo(new Count(WEBS, 0));
        assertThat(count(new Life(true, 0, 0.3, 0))).as("papers that print several findings, and a round-up")
                .isEqualTo(new Count(WEBS, 0));
    }

    @Test
    void aCarelessReaderMakesItTooCarefulMoreOftenThanWrong() {
        Count oneInTen = count(new Life(true, 0.1, 0.3, 0));
        assertThat(oneInTen.silent()).as("silently wrong, of 1,000").isLessThanOrEqualTo(40);
        assertThat(oneInTen.right()).isGreaterThanOrEqualTo(850);

        Count oneInFour = count(new Life(true, 0.25, 0.3, 0.2));
        assertThat(oneInFour.silent()).as("and a fifth of the copies dated earlier").isLessThanOrEqualTo(100);
        assertThat(oneInFour.right()).isGreaterThanOrEqualTo(650);
    }

    @Test
    void neitherTheOrderOfReadingNorOneMoreRepeaterChangesAnything() {
        Random random = new Random(5);
        for (Made web : webs(new Life(true, 0.25, 0.3, 0.2))) {
            List<Reading> days = new ArrayList<>(web.readings().stream().map(r -> on(r, START.plusDays(random.nextInt(3))))
                    .toList());
            List<Judged> judged = new Sources("?", days).judge();
            Collections.shuffle(days, random);
            assertThat(new Sources("?", days).judge()).isEqualTo(judged).hasSameSizeAs(days);

            Reading first = days.getFirst();
            days.add(new Reading(new Page("https://newpaper/new", "", "", LocalDate.of(2026, 12, 31), first.page().body()),
                    first.answer(), first.says(), first.how(), Found.SOMEBODY_ELSE, false, false));
            assertThat(counted(days)).isEqualTo(counted(judged.stream().map(Judged::reading).toList()));
        }
    }

    private static Reading on(Reading r, LocalDate day) {
        Page page = r.page();
        return new Reading(new Page(page.url(), "", "", day, page.body()), r.answer(), r.says(), r.how(), r.found(), r.sells(),
                r.takenBack());
    }

    // ── What is right ────────────────────────────────────────────────

    private static Count count(Life life) {
        int right = 0;
        int silent = 0;
        for (Made web : webs(life)) {
            List<String> counted = counted(web.readings());
            String says = kind(Sources.together(counted));
            String truth = inPlainWords(web.truth());
            int sources = Math.min(counted.size(), 2);
            int planted = Math.min(web.truth().size(), 2);
            boolean misleads = !says.equals("NOT_KNOWN") && !says.equals("THEY_DISAGREE") && !says.equals(truth);
            if (says.equals(truth) && sources == planted) {
                right++;
            } else if (sources > planted || misleads) {
                silent++;
            }
        }
        return new Count(right, silent);
    }

    private static List<String> counted(List<Reading> readings) {
        return new Sources("?", readings).judge().stream().filter(j -> j.standing() == Standing.COUNTS)
                .map(j -> j.reading().answer()).sorted().toList();
    }

    private static String kind(String answer) {
        return answer.matches("\\d+") ? "NUMBER" : answer;
    }

    private static String inPlainWords(List<String> truth) {
        if (truth.isEmpty()) {
            return "NOT_KNOWN";
        }
        long most = truth.stream().mapToLong(a -> truth.stream().filter(b -> near(a, b)).count()).max().orElseThrow();
        String first = truth.stream().filter(a -> truth.stream().filter(b -> near(a, b)).count() == most).findFirst()
                .orElseThrow();
        return 4 * most >= 3L * truth.size() ? kind(first) : "THEY_DISAGREE";
    }

    private static boolean near(String a, String b) {
        if (!a.matches("\\d+")) {
            return a.equals(b);
        }
        int apart = Integer.parseInt(b) - Integer.parseInt(a);
        return apart >= 0 && apart <= 10;
    }

    // ── Making a web ─────────────────────────────────────────────────

    private static List<Made> webs(Life life) {
        Random random = new Random(11);
        List<Made> webs = new ArrayList<>();
        while (webs.size() < WEBS) {
            Made web = web(random, life);
            if (!web.readings().isEmpty()) {
                webs.add(web);
            }
        }
        return webs;
    }

    private static Made web(Random random, Life life) {
        boolean numbers = random.nextBoolean();
        String most = random.nextBoolean() ? "YES" : "NO";
        List<Planted> findings = new ArrayList<>();
        int houses = random.nextInt(5) + random.nextInt(2);
        for (int h = 0; h < houses; h++) {
            boolean sells = h == 4 || random.nextDouble() < 0.15;
            int times = !sells && random.nextDouble() < life.twice() ? 2 : 1;
            for (int again = 0; again < times; again++) {
                String other = most.equals("YES") ? "NO" : "YES";
                String answer = numbers ? "" + (sells ? 70 + random.nextInt(7) : 41 + random.nextInt(11))
                        : sells ? "YES" : random.nextDouble() < 0.75 ? most : other;
                int number = 1001 + 2 * random.nextInt(4499);
                findings.add(new Planted("house" + h, sells, answer, random.nextInt(41) + 50 * again, number,
                        List.of(words(random, 5) + ".", says(random, answer, numbers),
                                "We counted " + number + " " + words(random, 9) + "."), true));
            }
        }
        List<Planted> pages = new ArrayList<>(findings);
        int copies = findings.isEmpty() ? 0 : random.nextInt(7);
        for (int k = 0; k < copies; k++) {
            pages.add(copy(random, findings.get(random.nextInt(findings.size())), numbers, life,
                    life.papersPrintSeveral() ? "paper" + random.nextInt(3) : "paper" + k));
        }
        if (life.papersPrintSeveral() && findings.size() > 1) {
            List<Planted> two = new ArrayList<>(findings);
            Collections.shuffle(two, random);
            List<String> text = new ArrayList<>(List.of(words(random, 6) + "."));
            two.subList(0, 2).forEach(one -> text.addAll(one.text().subList(1, 3)));
            pages.add(new Planted("roundup", false, two.getFirst().answer(), 99, two.getFirst().number(), text, false));
        }
        List<Reading> readings = new ArrayList<>();
        for (int k = 0; k < pages.size(); k++) {
            readings.add(read(random, pages.get(k), "p" + k, life.careless()));
        }
        Collections.shuffle(readings, random);
        Map<String, Planted> newest = new HashMap<>();
        findings.stream().filter(one -> !one.sells())
                .forEach(one -> newest.merge(one.house(), one, (a, b) -> b.day() > a.day() ? b : a));
        return new Made(readings, newest.values().stream().map(Planted::answer).toList());
    }

    private static Planted copy(Random random, Planted of, boolean numbers, Life life, String paper) {
        String how = List.of("word for word", "the number", "bare").get(random.nextInt(3));
        String says = how.equals("word for word") ? of.text().get(1) : says(random, of.answer(), numbers);
        String tells = how.equals("word for word") && random.nextBoolean() ? of.text().get(2)
                : how.equals("the number") ? of.number() + " " + words(random, 5) + "." : words(random, 6) + ".";
        int later = (1 + random.nextInt(9)) * (random.nextDouble() < life.early() ? -1 : 1);
        return new Planted(paper, false, of.answer(), Math.max(0, of.day() + later), of.number(),
                List.of(words(random, 6) + ".", says, tells), false);
    }

    private static Reading read(Random random, Planted page, String id, double careless) {
        Found found = page.own() ? Found.THIS_PAGE : random.nextBoolean() ? Found.SOMEBODY_ELSE : Found.NOT_SAID;
        boolean sells = page.sells();
        if (random.nextDouble() < careless) {
            found = page.own() ? Found.NOT_SAID : Found.THIS_PAGE;
        }
        if (random.nextDouble() < careless / 3) {
            sells = !sells;
        }
        return new Reading(new Page("https://" + page.house() + "/" + id, "", "", START.plusDays(page.day()),
                String.join(" ", page.text())), page.answer(), page.text().get(1),
                found == Found.NOT_SAID ? "" : page.text().get(2), found, sells, false);
    }

    private static String says(Random random, String answer, boolean numbers) {
        return numbers ? words(random, 9) + " " + answer + " percent." : words(random, 9) + ".";
    }

    private static String words(Random random, int many) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < many; i++) {
            for (int syllable = 0; syllable < 3; syllable++) {
                text.append("bcdfghklmnprstvz".charAt(random.nextInt(16))).append("aeiou".charAt(random.nextInt(5)));
            }
            text.append(i == many - 1 ? "" : " ");
        }
        return text.toString();
    }
}
