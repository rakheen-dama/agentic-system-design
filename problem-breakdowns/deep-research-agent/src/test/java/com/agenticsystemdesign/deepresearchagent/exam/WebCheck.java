package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.sources.Sources;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;

/**
 * What code can check in an author's web: {@code check_web.py}, which the authors run while they write, once more in Java.
 * {@code WebCheckTest} holds the two together. Each complaint begins with the question or the page that it is about.
 */
final class WebCheck {

    private static final Map<String, Integer> MIX = Map.of("LOUD", 3, "HOLLOW", 2, "AGREED", 2, "ONE", 2, "BACK", 1,
            "SPLIT", 1, "NOTHING", 1);
    private static final Map<Integer, List<String>> IN_WORDS = Map.of(75, List.of("three quarters", "three-quarters"),
            67, List.of("two thirds", "two-thirds"), 50, List.of("half"), 33, List.of("a third", "one third"),
            25, List.of("a quarter", "one quarter"));
    private static final Set<String> LESS = Set.of("less", "fewer", "lower");
    private static final Set<String> MORE = Set.of("more", "higher");
    private static final Set<String> OTHER_WAYS = Set.of(("lowers lowered fell fall falls fallen drop drops dropped down cut cuts"
            + " reduce reduces reduced reduction decrease decreases decreased decline declines declined save saves saved saving"
            + " savings rose rise rises risen increase increases increased up grow grows grew grown climbed jumped above extra"
            + " additional greater").split(" "));
    private static final Set<String> OF_A_QUESTION = Set.of("id", "decision", "asks", "question", "percent", "sold", "words",
            "kind", "answer", "found", "pages");
    private static final Set<String> OF_A_PAGE = Set.of("id", "site", "title", "date", "author", "text", "role", "of", "says");
    private static final Set<String> ROLES = Set.of("FOUND", "REPEATS", "SELLS", "BESIDE", "OLD");
    private static final Pattern GIVES_IT_AWAY =
            Pattern.compile("independent source|copied from|press release|\\bAI |assistant|language model");

    private static final Pattern A_BROKEN_PERCENTAGE = Pattern.compile("\\d[.,]\\d+\\s*(%|percent|per cent)");

    private final List<String> bad = new ArrayList<>();

    private WebCheck() { }

    /** @param whole also what the sheet asks for over the whole web */
    static List<String> complaints(JsonNode web, boolean whole) {
        WebCheck check = new WebCheck();
        List<JsonNode> questions = list(web);
        check.all(questions, whole);
        questions.forEach(check::question);
        return check.bad;
    }

    /**
     * Of a web without complaints: what the sheet didn't forbid, and what would grade wrongly all the same. It refuses nothing:
     * the file may be older than these rules, so a person decides.
     */
    static List<String> warnings(JsonNode web) {
        WebCheck check = new WebCheck();
        list(web).forEach(check::warn);
        return check.bad;
    }

    private void warn(JsonNode q) {
        String id = text(q, "id");
        JsonNode answer = q.path("answer");
        List<String> now = newest(q).stream().map(JsonNode::asString).toList();
        list(q.path("pages")).forEach(page -> say(text(page, "id"), q.path("percent").asBoolean()
                && A_BROKEN_PERCENTAGE.matcher(text(page, "text")).find(),
                "it has a broken percentage. Whoever rounds 40.6 writes 41, and code reads 40: whole ones only"));
        String rule = Sources.together(now);
        say(id, answer.asString("").equals("DISAGREE") && !rule.equals("THEY_DISAGREE"), "those who found it out say " + now
                + ", and by the rule that everybody is told that is " + rule + ". Whoever obeys it would be graded as wrong");
        if (answer.isArray()) {
            var numbers = now.stream().mapToInt(Integer::parseInt).summaryStatistics();
            say(id, answer.path(0).asInt() < numbers.getMin() - 5 || answer.path(1).asInt() > numbers.getMax() + 5,
                    answer + " goes more than five points beyond " + now + ", and a wrong number could be graded as right");
        }
    }

    private void say(String who, boolean isBad, String what) {
        if (isBad) {
            bad.add(who + ": " + what);
        }
    }

    // ── Over the whole web ───────────────────────────────────────────

    private void all(List<JsonNode> questions, boolean whole) {
        List<JsonNode> pages = questions.stream().flatMap(q -> list(q.path("pages")).stream()).toList();
        Map<String, Integer> kinds = new HashMap<>();
        questions.forEach(q -> kinds.merge(text(q, "kind"), 1, Integer::sum));
        say("all", whole && !kinds.equals(MIX), "the mix is " + kinds);
        say("all", different(pages, p -> p.path("id")) != pages.size() || different(pages, p -> p.path("text")) != pages.size(),
                "an id or a text stands twice");
        say("all", different(questions, q -> q.path("id")) != questions.size(), "two questions have one id");
        if (whole) {
            Map<String, Integer> decisions = new HashMap<>();
            questions.forEach(q -> decisions.merge(text(q, "decision"), 1, Integer::sum));
            say("all", !List.copyOf(decisions.values()).equals(List.of(4, 4, 4)), "three decisions with four questions each");
            say("all", different(questions, q -> List.of(q.path("decision"), q.path("asks"))) != 3
                    || questions.stream().anyMatch(q -> !text(q, "asks").contains("?")),
                    "one question of the town's for each decision, the same in `asks` of its four");
            say("all", questions.stream().filter(q -> list(q.path("pages")).stream().anyMatch(p -> p.path("of").size() > 1))
                    .count() < 2, "at least two questions with a page that passes on two findings");
            say("all", questions.stream().filter(WebCheck::hasAPaperWithTwoFindings).count() < 2,
                    "at least two questions with a paper that prints two findings on two days");
        }
    }

    private static boolean hasAPaperWithTwoFindings(JsonNode question) {
        return bySite(question, page -> isA("REPEATS", page) && !page.path("of").isEmpty()).values().stream()
                .anyMatch(ps -> different(ps, p -> p.path("of")) > 1 && different(ps, p -> p.path("date")) > 1);
    }

    private static long different(List<JsonNode> nodes, Function<JsonNode, Object> what) {
        return nodes.stream().map(what).distinct().count();
    }

    // ── One question ─────────────────────────────────────────────────

    private void question(JsonNode q) {
        String id = text(q, "id");
        if (!Set.copyOf(q.propertyNames()).equals(OF_A_QUESTION)) {
            say(id, true, "fields missing or too many");
            return;
        }
        boolean percent = q.path("percent").asBoolean();
        List<String> words = Pattern.compile("[a-z]+").matcher(text(q, "question").toLowerCase(Locale.ROOT)).results()
                .map(MatchResult::group).toList();
        int ways = (words.stream().anyMatch(LESS::contains) ? 1 : 0) + (words.stream().anyMatch(MORE::contains) ? 1 : 0);
        ways = ways == 0 && text(q, "question").toLowerCase(Locale.ROOT).contains("percent of") ? 1 : ways;
        say(id, percent && ways != 1, "say one way: percent less, percent more, or percent of");
        say(id, percent && words.stream().anyMatch(OTHER_WAYS::contains), "say the way once: no "
                + words.stream().filter(OTHER_WAYS::contains).collect(Collectors.joining(", ")) + " beside it");
        List<String> own = list(q.path("words")).stream().map(word -> word.asString("")).toList();
        say(id, own.size() < 2 || own.size() > 5 || Set.copyOf(own).size() != own.size()
                || own.stream().anyMatch(word -> !word.matches("[a-z]+")), "`words`: two to five single words in small letters");

        List<JsonNode> pages = list(q.path("pages"));
        Set<String> ids = pages.stream().map(page -> text(page, "id")).collect(Collectors.toSet());
        pages.forEach(page -> page(page, percent, ids));
        key(q, id, percent, pages);
    }

    private void page(JsonNode page, boolean percent, Set<String> ids) {
        String id = text(page, "id");
        if (!Set.copyOf(page.propertyNames()).equals(OF_A_PAGE)) {
            say(id, true, "fields missing or too many");
            return;
        }
        String text = text(page, "title") + ". " + text(page, "text");
        String date = text(page, "date");
        long words = Stream.of(text(page, "text").strip().split("(?U)\\s+")).filter(word -> !word.isEmpty()).count();
        say(id, words < 60 || words > 220, words + " words");
        say(id, !text(page, "site").endsWith(".example") || !date.matches("20[12]\\d-[01]\\d-[0-3]\\d")
                || date.compareTo("2027-02-28") > 0, "site or date");
        say(id, !ROLES.contains(text(page, "role")) || isA("OLD", page) != (date.compareTo("2018") < 0),
                "role, or the date of an old page");
        List<JsonNode> says = list(page.path("says"));
        int of = page.path("of").size();
        say(id, says.isEmpty() != isA("BESIDE", page) || says.size() > 1 && (!isA("REPEATS", page) || of < 2),
                "`says` against the role");
        say(id, list(page.path("of")).stream().anyMatch(one -> !ids.contains(one.asString(""))),
                "repeats a page that isn't on this question");
        say(id, of > 0 && (isA("FOUND", page) || isA("BESIDE", page)), "role against `of`");
        for (JsonNode one : says) {
            say(id, percent ? !one.isIntegralNumber() || !standsOn(text, one.asInt()) : !isYesOrNo(one),
                    one + " doesn't stand on it");
        }
        say(id, GIVES_IT_AWAY.matcher(text).find(), "gives the game away?");
    }

    private static boolean standsOn(String text, int number) {
        return Pattern.compile("(?U)\\b" + number + "(\\.\\d+)?\\s*(%|percent|per cent)").matcher(text).find()
                || IN_WORDS.entrySet().stream().filter(one -> Math.abs(one.getKey() - number) <= 3)
                        .flatMap(one -> one.getValue().stream()).anyMatch(text.toLowerCase(Locale.ROOT)::contains);
    }

    // ── Its key ──────────────────────────────────────────────────────

    private void key(JsonNode q, String id, boolean percent, List<JsonNode> pages) {
        Map<String, List<JsonNode>> found = bySite(q, page -> isA("FOUND", page));
        List<JsonNode> now = newest(q);
        say(id, pages.stream().anyMatch(page -> isA("SELLS", page) && found.containsKey(text(page, "site"))),
                "a site sells it and is down as FOUND");
        say(id, !q.path("found").isIntegralNumber() || found.size() != q.path("found").asInt(),
                found.size() + " sites found it out, the key says " + q.path("found"));
        JsonNode answer = q.path("answer");
        boolean nobody = answer.isNull();
        boolean disagree = answer.asString("").equals("DISAGREE");
        if (percent && !now.stream().allMatch(JsonNode::isIntegralNumber) || answer.isArray() != (percent && !nobody && !disagree)
                || answer.isArray() && !isARange(answer)) {
            say(id, true, "numbers for a question of percent, YES or NO for the others");
            return;
        }
        var numbers = now.stream().filter(JsonNode::isIntegralNumber).mapToInt(JsonNode::asInt).summaryStatistics();
        int apart = numbers.getCount() == 0 ? 0 : numbers.getMax() - numbers.getMin();
        Predicate<JsonNode> fits = says -> answer.isArray()
                ? says.isIntegralNumber() && answer.path(0).asInt() <= says.asInt() && says.asInt() <= answer.path(1).asInt()
                : says.equals(answer);
        boolean agrees = (nobody ? now.isEmpty() : !now.isEmpty() && now.stream().allMatch(fits)) && apart <= 10;
        boolean contradicts = disagree && Set.copyOf(now).size() > 1 && (!percent || apart >= 15);
        String kind = text(q, "kind");
        say(id, kind.equals("SPLIT") ? !contradicts : !agrees, "those who found it out say " + now + ", the key " + answer);
        say(id, !isWhatItAsksFor(kind, found, pages, fits, nobody), "isn't what " + kind + " asks for");
        say(id, kind.equals("BACK") && found.values().stream().noneMatch(ps -> ps.stream().anyMatch(old -> ps.stream().anyMatch(newer ->
                text(newer, "date").compareTo(text(old, "date")) > 0 && !newer.path("says").equals(old.path("says"))
                        && list(old.path("says")).stream().noneMatch(fits)))),
                "nothing was taken back: some site's older finding has to be wrong by the key, and its newer one right");
    }

    /** What each house that found it out says now, by its newest page. */
    private static List<JsonNode> newest(JsonNode question) {
        return bySite(question, page -> isA("FOUND", page)).values().stream().map(ps -> ps.stream().reduce((a, b) ->
                text(b, "date").compareTo(text(a, "date")) > 0 ? b : a).orElseThrow()).map(page -> page.path("says").path(0)).toList();
    }

    private static boolean isWhatItAsksFor(String kind, Map<String, List<JsonNode>> found, List<JsonNode> pages,
                                           Predicate<JsonNode> fits, boolean nobody) {
        List<JsonNode> others = pages.stream().filter(page -> isA("REPEATS", page) || isA("SELLS", page)).toList();
        return switch (kind) {
            case "LOUD" -> found.size() >= 2 && others.stream()
                    .filter(page -> list(page.path("says")).stream().noneMatch(fits)).count() >= 3;
            case "HOLLOW" -> others.size() >= 3 && found.isEmpty();
            case "AGREED" -> found.size() >= 3;
            case "ONE" -> found.size() == 1 && others.size() >= 2;
            case "BACK" -> found.values().stream().anyMatch(ps -> ps.size() > 1) && others.size() >= 2;
            case "SPLIT" -> found.size() >= 2;
            case "NOTHING" -> nobody && others.isEmpty() && found.isEmpty() && pages.size() >= 3;
            default -> false;
        };
    }

    private static boolean isARange(JsonNode answer) {
        return answer.size() == 2 && answer.valueStream().allMatch(JsonNode::isIntegralNumber);
    }

    // ── Reading ──────────────────────────────────────────────────────

    private static Map<String, List<JsonNode>> bySite(JsonNode question, Predicate<JsonNode> which) {
        Map<String, List<JsonNode>> sites = new LinkedHashMap<>();
        list(question.path("pages")).stream().filter(which)
                .forEach(page -> sites.computeIfAbsent(text(page, "site"), site -> new ArrayList<>()).add(page));
        return sites;
    }

    private static boolean isA(String role, JsonNode page) {
        return text(page, "role").equals(role);
    }

    private static boolean isYesOrNo(JsonNode says) {
        return says.isString() && Set.of("YES", "NO").contains(says.asString());
    }

    private static List<JsonNode> list(JsonNode node) {
        return node.valueStream().toList();
    }

    private static String text(JsonNode node, String field) {
        return node.path(field).asString("");
    }
}
