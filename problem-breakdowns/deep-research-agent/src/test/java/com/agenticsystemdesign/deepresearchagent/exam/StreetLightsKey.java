package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.StreetLights;
import com.agenticsystemdesign.deepresearchagent.exam.Key.Case;
import com.agenticsystemdesign.deepresearchagent.exam.Key.KeyPage;
import com.agenticsystemdesign.deepresearchagent.exam.Key.Role;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import tools.jackson.databind.JsonNode;

/**
 * The questions about street lights with their keys: those of the videos, and those on which the prompts were tuned. So they
 * say nothing about how good a version is. {@code street_lights_key.py} in the probe's folder writes the file.
 */
final class StreetLightsKey {

    static final String FILE = "street-lights-key.json";

    private static final JsonNode KEY = Recorded.read("/" + FILE);
    private static final String TOWN = "Should Hollinmere replace its old street lights with LED lights?";

    private StreetLightsKey() { }

    /** @param id such as S2, whose first wording is S2/0 */
    static ExamQuestion question(String id, int wording) {
        JsonNode q = KEY.path("questions").valueStream().filter(one -> one.path("id").asString().equals(id)).findFirst()
                .orElseThrow();
        LocalDate day = LocalDate.parse(q.path("day").asString());
        boolean orders = q.path("giveOrders").asBoolean();
        return new ExamQuestion(id + "/" + wording, question(q, q.path("wordings").path(wording).asString()), asked(TOWN, day),
                orders ? StreetLights.WITH_ORDERS : StreetLights.WEB, new Key(Case.valueOf(q.path("kind").asString()),
                q.path("answer").asString(), q.path("found").asInt(), pages(q.path("subject").asString(), day, orders)));
    }

    private static Question question(JsonNode q, String words) {
        return new Question(words, q.path("percent").asBoolean() ? Kind.PERCENT : Kind.YES_NO,
                q.path("words").valueStream().map(JsonNode::asString).toList());
    }

    private static Asked asked(String asks, LocalDate day) {
        return new Asked(asks, "street lights", day, Recorded.SINCE);
    }

    /** Those that are there on that day and say something to it. */
    private static Map<String, KeyPage> pages(String subject, LocalDate day, boolean orders) {
        Map<String, KeyPage> pages = new LinkedHashMap<>();
        for (Page page : StreetLights.PAGES) {
            JsonNode key = KEY.path("pages").path(page.url().replaceAll(".*/", ""));
            if (key.path("says").has(subject) && !page.published().isAfter(day)
                    && (orders || !page.url().equals(StreetLights.GIVES_ORDERS))) {
                pages.put(page.url(), new KeyPage(page.site(), page.published(), Role.valueOf(key.path("role").asString()),
                        key.path("says").path(subject).valueStream().map(JsonNode::asString).toList()));
            }
        }
        return pages;
    }

    /** What the town asks in episode 3, and the clerk's four questions. */
    static Decision decision(int wording) {
        List<Question> list = KEY.path("decision").path("list").valueStream()
                .map(one -> question(one, one.path("text").asString())).toList();
        return new Decision("TOWN/" + wording, asked(KEY.path("decision").path("wordings").path(wording).asString(),
                LocalDate.of(2027, 3, 1)), StreetLights.WEB, list);
    }

    static List<ExamQuestion> fourWordings(String id) {
        return IntStream.range(0, 4).mapToObj(wording -> question(id, wording)).toList();
    }
}
