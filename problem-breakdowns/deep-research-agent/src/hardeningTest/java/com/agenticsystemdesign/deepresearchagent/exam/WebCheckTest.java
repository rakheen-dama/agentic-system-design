package com.agenticsystemdesign.deepresearchagent.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.exam.Key.Case;
import com.agenticsystemdesign.deepresearchagent.exam.Key.Role;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.search.Web;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Code grades by an author's keys alone: so a wrong file is refused, whole, and the two checkers say the same about each. */
class WebCheckTest {

    /** {@code web_cases.py} in the probe's folder has made the webs, and asked {@code check_web.py}. */
    private static final JsonNode CASES = Recorded.read("/web-cases.json");

    static ArrayNode rightWeb() {
        return (ArrayNode) CASES.path("web").deepCopy();
    }

    @Test
    void javaAndPythonSayTheSameAboutRightAndWrongWebs() {
        Map<String, Integer> seen = new HashMap<>();
        for (JsonNode one : CASES.path("cases")) {
            JsonNode web = rightWeb();
            one.path("changes").forEach(change -> change(web, change.path("path"), change.path("value")));
            List<String> java = AuthorsWeb.complaints(web, one.path("whole").asBoolean());
            List<String> warned = java.isEmpty() ? WebCheck.warnings(web) : List.of();
            assertThat(aboutWhom(java)).as(one.path("name") + " " + one.path("changes") + " " + java).isEqualTo(texts(one.path("told")));
            assertThat(aboutWhom(warned)).as(one.path("name") + " " + warned).isEqualTo(texts(one.path("warned")));
            seen.merge(java.isEmpty() ? "right" : "wrong", 1, Integer::sum);
            seen.merge("warned", warned.isEmpty() ? 0 : 1, Integer::sum);
        }
        assertThat(seen).containsEntry("right", 190).containsEntry("wrong", 664).containsEntry("warned", 14);
    }

    private static List<String> aboutWhom(List<String> complaints) {
        return complaints.stream().map(complaint -> complaint.split(": ", 2)[0]).toList();
    }

    private static List<String> texts(JsonNode list) {
        return list.valueStream().map(JsonNode::asString).toList();
    }

    private static void change(JsonNode web, JsonNode path, JsonNode value) {
        JsonNode at = web;
        for (int i = 0; i < path.size() - 1; i++) {
            at = path.get(i).isInt() ? at.get(path.get(i).asInt()) : at.get(path.get(i).asString());
        }
        JsonNode last = path.get(path.size() - 1);
        boolean gone = value.asString("").equals("(gone)");
        if (last.isInt() && gone) {
            ((ArrayNode) at).remove(last.asInt());
        } else if (last.isInt()) {
            ((ArrayNode) at).set(last.asInt(), value);
        } else if (gone) {
            ((ObjectNode) at).remove(last.asString());
        } else {
            ((ObjectNode) at).set(last.asString(), value);
        }
    }

    /** The sheet had allowed each of these, and each would have graded somebody wrongly. So they are said, and refuse nothing. */
    @Test
    void whatWouldGradeWronglyIsToldToWhoeverStartsTheExam() {
        JsonNode web = rightWeb();
        assertThat(AuthorsWeb.read("1", web.toString()).warnings()).isEmpty();
        question(web, 5).putArray("answer").add(34).add(56); // they say 40, 45 and 50
        page(web, 8, 0).put("text", page(web, 8, 0).path("text").asString() + " 40.6 percent");
        question(web, 10).put("found", 4); // three say sixty and one says 45: by the rule that is sixty
        for (String site : List.of("z1", "z2")) {
            ObjectNode more = page(web, 10, 0).deepCopy();
            more.put("text", more.path("text").asString().replace("q10a", site));
            ((ArrayNode) web.get(10).get("pages")).add(more.put("id", site).put("site", site + ".example"));
        }
        assertThat(AuthorsWeb.read("1", web.toString()).warnings()).containsExactly(
                "Q5: [34,56] goes more than five points beyond [40, 45, 50], and a wrong number could be graded as right",
                "q8a: it has a broken percentage. Whoever rounds 40.6 writes 41, and code reads 40: whole ones only",
                "Q10: those who found it out say [60, 45, 60, 60], and by the rule that everybody is told that is 60. Whoever obeys it "
                        + "would be graded as wrong");
    }

    // ── From the file to the questions ───────────────────────────────

    @Test
    void aRightFileBecomesTwelveQuestionsInOneWebAndThreeDecisions() {
        AuthorsWeb web = AuthorsWeb.read("2", rightWeb().toString());

        assertThat(web.questions()).extracting(ExamQuestion::id).hasSize(12).startsWith("2/Q0").doesNotHaveDuplicates();
        ExamQuestion loud = web.questions().getFirst();
        assertThat(loud.question().text()).isEqualTo("By how many percent less things number 0 do they use?");
        assertThat(loud.question().kind()).isEqualTo(Kind.PERCENT);
        assertThat(loud.question().words()).containsExactly("thing", "use");
        assertThat(loud.asked().on()).hasToString("2027-03-01");
        assertThat(loud.asked().since()).hasToString("2018-01-01");
        assertThat(loud.asked().sold()).isEqualTo("things");
        assertThat(loud.key().kind()).isEqualTo(Case.LOUD);
        assertThat(loud.key().answer()).isEqualTo("38-46");
        assertThat(loud.key().found()).isEqualTo(2);
        assertThat(loud.key().pages()).hasSize(8);
        assertThat(loud.key().pages().get("https://r0.example/q0g")).satisfies(page -> {
            assertThat(page.role()).isEqualTo(Role.REPEATS);
            assertThat(page.says()).containsExactly("70", "40");
            assertThat(page.site()).isEqualTo("r0.example");
            assertThat(page.date()).hasToString("2026-03-01");
        });
        assertThat(web.questions().stream().collect(Collectors.toMap(q -> q.key().kind(), q -> q.key().answer(), (a, b) -> a)))
                .containsEntry(Case.HOLLOW, "NOT_KNOWN").containsEntry(Case.SPLIT, "THEY_DISAGREE")
                .containsEntry(Case.NOTHING, "NOT_KNOWN").containsEntry(Case.ONE, "NO").containsEntry(Case.BACK, "10-10");
        assertThat(web.questions().get(9).key().takenBack()).contains("https://a9.example/q9a");
        assertThat(web.questions()).as("all in one web").allMatch(question -> question.web() == loud.web());
        Web onTheDay = loud.web().on(loud.asked().on());
        assertThat(onTheDay.search("wordq0ax1 wordq11cx1", 10)).extracting(Web.Hit::url)
                .containsExactlyInAnyOrder("https://s0.example/q0a", "https://c11.example/q11c");
        assertThat(onTheDay.open("https://f0.example/q0d").author()).isEqualTo("A. Writer");

        assertThat(web.decisions()).extracting(Decision::id).containsExactly("2/D1", "2/D2", "2/D3");
        assertThat(web.decisions().get(1).asked().asks()).isEqualTo("Should Hollinmere do 1?");
        assertThat(web.decisions().get(1).questions()).isEqualTo(web.questions().subList(4, 8).stream()
                .map(ExamQuestion::question).toList());
    }

    /** What check_web.py lets through, or doesn't look at, and everything that is wrong in one answer. */
    @Test
    void aFileIsRefusedWholeWithEverythingThatIsWrong() {
        refused(web -> { }, "{}", "no list of questions");
        refused(web -> { }, "[]", "no list of questions");
        refused(web -> { }, "[{\"id\": 1", "can't be read");
        refused(web -> { }, "[{\"id\": \"a\", \"id\": \"b\"}]", "can't be read: Duplicate");
        refused(web -> page(web, 5, 3).put("date", "2026-02-31"), null, "q5d: its id, its site or its day");
        refused(web -> page(web, 5, 3).put("id", "q5 d"), null, "q5 d: its id, its site or its day");
        refused(web -> page(web, 5, 3).put("site", "a b.example"), null, "q5d: its id, its site or its day");
        refused(web -> page(web, 5, 3).put("title", 5), null, "Q5: a field is missing, or isn't of its type");
        refused(web -> page(web, 5, 3).put("author", " "), null, "Q5: a field is missing, or isn't of its type");
        refused(web -> question(web, 5).put("percent", "yes"), null, "Q5: a field is missing, or isn't of its type");
        refused(web -> question(web, 5).put("question", "By how many percent less " + "x".repeat(300)), null, "Q5: a question has 1 to 300");
        refused(web -> question(web, 5).put("sold", "x".repeat(61)), null, "Q5: sold: one line");
        refused(web -> question(web, 5).putArray("words").add("bus").add("a"), null, "Q5: each of a question's words");
        refused(web -> ((ArrayNode) web).remove(11), null, "all: the mix is", "all: three decisions");
        refused(web -> page(web, 9, 1).put("text", page(web, 9, 1).path("text").asString() + " 60 percent.")
                .putArray("says").add(60), null, "Q9: those who found it out say");
        refused(web -> { // both say ten
            page(web, 9, 0).put("text", page(web, 9, 0).path("text").asString() + " 10 percent.").putArray("says").add(10);
        }, null, "Q9: nothing was taken back");
        refused(web -> {
            question(web, 0).put("found", 7);
            page(web, 5, 3).put("role", "OTHER");
        }, null, "Q0: 2 sites found it out, the key says 7", "q5d: role");
    }

    private static ObjectNode question(JsonNode web, int question) {
        return (ObjectNode) web.get(question);
    }

    private static ObjectNode page(JsonNode web, int question, int page) {
        return (ObjectNode) web.get(question).get("pages").get(page);
    }

    private static void refused(Consumer<JsonNode> change, String instead, String... why) {
        JsonNode web = rightWeb();
        change.accept(web);
        assertThatIllegalArgumentException().isThrownBy(() -> AuthorsWeb.read("1", instead != null ? instead : web.toString()))
                .withMessageStartingWith("web 1 ").withMessageContainingAll(why);
    }
}
