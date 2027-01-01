package com.agenticsystemdesign.deepresearchagent.search;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * A web in files, as it was on a given day, with a small search (BM25 over title and text). How rare a word
 * is, it counts over all its pages, also those that aren't there yet on that day.
 */
public final class FrozenWeb {

    private static final Pattern WORD = Pattern.compile("[a-z0-9]+");
    private static final Set<String> TOO_COMMON = Set.of(("a an and are as at be been but by can do does for from had has"
            + " have how if in is it its no not of on or our that the their them they this to was we were what when which"
            + " who will with would you your").split(" "));

    private record Entry(Page page, Map<String, Integer> words, int length) { }

    private final List<Entry> entries;
    private final Set<String> notThere;
    private final double averageLength;

    /** @param notThere addresses that no search brings and nobody can open */
    public FrozenWeb(Collection<Page> pages, Set<String> notThere) {
        this.entries = pages.stream().map(FrozenWeb::entry).toList();
        this.notThere = Set.copyOf(notThere);
        this.averageLength = entries.stream().mapToInt(Entry::length).average().orElseThrow();
    }

    /**
     *  A page's file: a head with id, site, title, date and author between two lines of dashes, then the
     * text.
     */
    public static Page page(String file) {
        String[] parts = file.split("---\n", 3);
        Map<String, String> head = new HashMap<>();
        parts[1].lines().map(line -> line.split(": ", 2)).forEach(pair -> head.put(pair[0], pair[1]));
        return new Page("https://" + head.get("site") + "/" + head.get("id"), head.get("title").replaceAll("^\"|\"$", ""),
                head.get("author"), LocalDate.parse(head.get("date")), parts[2].strip());
    }

    /**
     *  Is there anything to find on that day? A day before the first page's year or after the last page's
     * isn't ours.
     */
    public boolean covers(LocalDate day) {
        var years = entries.stream().map(entry -> entry.page().published()).filter(date -> date != null)
                .mapToInt(LocalDate::getYear).summaryStatistics();
        return years.getMin() <= day.getYear() && day.getYear() <= years.getMax();
    }

    /** The web on that day: a page that is published later isn't there yet. */
    public Web on(LocalDate day) {
        Predicate<Page> isThere = page -> !notThere.contains(page.url())
                && (page.published() == null || !page.published().isAfter(day));
        return new Web() {
            @Override
            public List<Hit> search(String words, int most) {
                return best(words, most, isThere);
            }

            @Override
            public List<Hit> search(String words, int most, String site, LocalDate after) {
                return best(words, most, isThere.and(page -> page.site().equals(site))
                        .and(page -> page.published() != null && page.published().isAfter(after)));
            }

            @Override
            public Page open(String url) {
                return entries.stream().map(Entry::page).filter(isThere).filter(page -> page.url().equals(url)).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("there is no such page"));
            }
        };
    }

    // ── Search ───────────────────────────────────────────────────────

    private record Scored(Page page, double score) { }

    /** The order is fixed: of two pages with one score the address decides. */
    private List<Web.Hit> best(String words, int most, Predicate<Page> wanted) {
        Map<String, Double> weights = new HashMap<>();
        terms(words).distinct().forEach(term -> weights.put(term, weight(term)));
        return entries.stream().filter(entry -> wanted.test(entry.page()))
                .map(entry -> new Scored(entry.page(), score(entry, weights))).filter(one -> one.score() > 0)
                .sorted(Comparator.comparingDouble(Scored::score).reversed().thenComparing(one -> one.page().url()))
                .limit(most).map(one -> hit(one.page())).toList();
    }

    private double weight(String term) {
        long pages = entries.stream().filter(entry -> entry.words().containsKey(term)).count();
        return Math.log(1 + (entries.size() - pages + 0.5) / (pages + 0.5));
    }

    private double score(Entry entry, Map<String, Double> weights) {
        double longPagesCountLess = 1.2 * (0.25 + 0.75 * entry.length() / averageLength);
        return weights.entrySet().stream().mapToDouble(term -> {
            int times = entry.words().getOrDefault(term.getKey(), 0);
            return term.getValue() * times * 2.2 / (times + longPagesCountLess);
        }).sum();
    }

    private static Web.Hit hit(Page page) {
        String body = page.body();
        return new Web.Hit(page.url(), page.title(), page.published(), body.substring(0, Math.min(110, body.length())));
    }

    private static Entry entry(Page page) {
        List<String> terms = terms(page.title() + " " + page.title() + " " + page.body()).toList();
        Map<String, Integer> words = new HashMap<>();
        terms.forEach(term -> words.merge(term, 1, Integer::sum));
        return new Entry(page, words, terms.size());
    }

    private static Stream<String> terms(String text) {
        return WORD.matcher(text.toLowerCase(Locale.ROOT)).results().map(MatchResult::group)
                .filter(word -> !TOO_COMMON.contains(word)).map(FrozenWeb::stem);
    }

    private static String stem(String word) {
        return word.length() > 4 ? word.replaceFirst("(ing|ed|es|s)$", "") : word;
    }
}
