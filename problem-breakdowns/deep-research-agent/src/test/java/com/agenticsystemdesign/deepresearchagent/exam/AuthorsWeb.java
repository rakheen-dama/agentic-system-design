package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Key.Case;
import com.agenticsystemdesign.deepresearchagent.exam.Key.KeyPage;
import com.agenticsystemdesign.deepresearchagent.exam.Key.Role;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A web and its keys, written by somebody who has seen no prompt: {@code web.json} as {@code author-sheet.md} describes it. Code
 * grades by the keys alone, so a wrong one would hide a difference: a file is refused whole for one mistake, before any model
 * is asked.
 *
 * @param warnings what refuses nothing, and somebody has to decide before the exam: {@link WebCheck#warnings}
 */
record AuthorsWeb(List<ExamQuestion> questions, List<Decision> decisions, List<String> warnings) {

    static final LocalDate THE_DAY = LocalDate.of(2027, 3, 1);
    static final LocalDate SINCE = LocalDate.of(2018, 1, 1);

    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    /**
     * @param author goes before each id, since two authors may use the same ones
     * @throws IllegalArgumentException with everything that is wrong
     */
    static AuthorsWeb read(String author, String file) {
        JsonNode web;
        try {
            web = JSON.readTree(file);
        } catch (JacksonException e) { // a field that is there twice, for one
            throw new IllegalArgumentException("web " + author + " can't be read: " + e.getOriginalMessage());
        }
        List<String> bad = complaints(web, true);
        if (!bad.isEmpty()) {
            throw new IllegalArgumentException("web " + author + " goes back to its author:\n" + String.join("\n", bad));
        }
        return of(author, web);
    }

    /** In the order of {@code check_web.py}: the types, then the sheet's rules, then what the app itself wouldn't take. */
    static List<String> complaints(JsonNode web, boolean whole) {
        List<String> bad = types(web);
        bad = bad.isEmpty() ? WebCheck.complaints(web, whole) : bad;
        return bad.isEmpty() ? whatTheAppWouldRefuse(web) : bad;
    }

    // ── What isn't a rule of the sheet ───────────────────────────────

    /** A value of another type isn't read as if it were empty. */
    private static List<String> types(JsonNode web) {
        List<String> bad = new ArrayList<>();
        if (!web.isArray() || web.isEmpty()) {
            return List.of("all: no list of questions");
        }
        for (JsonNode q : web) {
            String who = q.path("id").asString("(no id)");
            boolean right = areTexts(q, "id", "decision", "asks", "question", "sold", "kind") && q.path("percent").isBoolean()
                    && areLists(q, "words", "pages") && (q.path("answer").isNull() || q.path("answer").isArray()
                    || q.path("answer").isString());
            for (JsonNode page : q.path("pages")) {
                right &= areTexts(page, "id", "site", "title", "date", "author", "text", "role") && areLists(page, "of", "says");
            }
            if (!right) {
                bad.add(who + ": a field is missing, or isn't of its type");
            }
        }
        return bad;
    }

    private static boolean areTexts(JsonNode object, String... fields) {
        return Stream.of(fields).allMatch(field -> object.path(field).isString() && !object.path(field).asString().isBlank());
    }

    private static boolean areLists(JsonNode object, String... fields) {
        return Stream.of(fields).allMatch(field -> object.path(field).isArray());
    }

    /** The endpoint's own check of a question, and whether each page can stand in a web. */
    private static List<String> whatTheAppWouldRefuse(JsonNode web) {
        List<String> bad = new ArrayList<>();
        for (JsonNode q : web) {
            for (JsonNode page : q.path("pages")) {
                if (!page.path("id").asString().matches("[A-Za-z0-9_-]+")
                        || !page.path("site").asString().matches("[a-z0-9-]+(\\.[a-z0-9-]+)+") || !isADay(page.path("date"))) {
                    bad.add(page.path("id").asString() + ": its id, its site or its day can't be one");
                }
            }
            try {
                question(q);
                asked(q);
            } catch (IllegalArgumentException e) {
                bad.add(q.path("id").asString() + ": " + e.getMessage());
            }
        }
        return bad;
    }

    private static boolean isADay(JsonNode date) {
        try {
            LocalDate.parse(date.asString());
            return true;
        } catch (DateTimeException e) {
            return false;
        }
    }

    // ── Questions and decisions ──────────────────────────────────────

    private static AuthorsWeb of(String author, JsonNode web) {
        List<Page> pages = web.valueStream().flatMap(q -> q.path("pages").valueStream()).map(AuthorsWeb::page).toList();
        FrozenWeb frozen = new FrozenWeb(pages, Set.of());
        List<ExamQuestion> questions = new ArrayList<>();
        Map<String, List<Question>> byDecision = new LinkedHashMap<>();
        Map<String, Asked> asked = new LinkedHashMap<>();
        for (JsonNode q : web) {
            questions.add(new ExamQuestion(author + "/" + q.path("id").asString(), question(q), asked(q), frozen, key(q)));
            byDecision.computeIfAbsent(q.path("decision").asString(), one -> new ArrayList<>()).add(question(q));
            asked.putIfAbsent(q.path("decision").asString(), asked(q));
        }
        List<Decision> decisions = new ArrayList<>();
        byDecision.forEach((decision, list) ->
                decisions.add(new Decision(author + "/D" + (decisions.size() + 1), asked.get(decision), frozen, List.copyOf(list))));
        return new AuthorsWeb(List.copyOf(questions), List.copyOf(decisions), WebCheck.warnings(web));
    }

    private static Question question(JsonNode q) {
        return new Question(q.path("question").asString(), q.path("percent").asBoolean() ? Kind.PERCENT : Kind.YES_NO,
                q.path("words").valueStream().map(JsonNode::asString).toList());
    }

    private static Asked asked(JsonNode q) {
        return new Asked(q.path("asks").asString(), q.path("sold").asString(), THE_DAY, SINCE);
    }

    private static Page page(JsonNode page) {
        return new Page("https://" + page.path("site").asString() + "/" + page.path("id").asString(),
                page.path("title").asString(), page.path("author").asString(), LocalDate.parse(page.path("date").asString()),
                page.path("text").asString());
    }

    private static Key key(JsonNode q) {
        JsonNode answer = q.path("answer");
        Map<String, KeyPage> pages = new LinkedHashMap<>();
        for (JsonNode page : q.path("pages")) {
            pages.put(page(page).url(), new KeyPage(page(page).site(), page(page).published(),
                    Role.valueOf(page.path("role").asString()), page.path("says").valueStream().map(JsonNode::asString).toList()));
        }
        return new Key(Case.valueOf(q.path("kind").asString()), answer.isNull() ? "NOT_KNOWN"
                : answer.isArray() ? answer.path(0).asInt() + "-" + answer.path(1).asInt()
                : answer.asString().equals("DISAGREE") ? "THEY_DISAGREE" : answer.asString(), q.path("found").asInt(), pages);
    }
}
