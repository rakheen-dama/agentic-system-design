package com.agenticsystemdesign.deepresearchagent.sources;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Cases that were written to fool the rule: each page's standing and its reason. Where the rule counts otherwise than a
 * careful person, the case says why code can't know better.
 */
class CasesTest {

    private static final JsonNode CASES = Recorded.read("/cases.json");

    @Test
    void everyPageHasTheStandingAndTheReasonThatItsCaseSays() {
        String question = CASES.path("question").asString();
        for (JsonNode one : CASES.path("cases")) {
            List<Judged> judged = new Sources(question, one.path("pages").valueStream().map(CasesTest::reading).toList())
                    .judge();
            Map<String, String> wanted = new TreeMap<>();
            one.path("pages").forEach(page -> wanted.put(page.path("id").asString(),
                    (page.path("standing").asString() + " " + page.path("because").asString("")).strip()));
            Map<String, String> got = new TreeMap<>();
            judged.forEach(j -> got.put(id(j.reading()), (j.standing() + " " + j.because().map(CasesTest::id).orElse(""))
                    .strip()));
            assertThat(got).as(one.path("name").asString()).isEqualTo(wanted);

            List<String> counted = judged.stream().filter(j -> j.standing() == Standing.COUNTS)
                    .map(j -> j.reading().answer()).toList();
            assertThat(counted).as(one.path("name").asString()).hasSize(one.path("counts").asInt());
            assertThat(Sources.together(counted)).as(one.path("name").asString()).isEqualTo(one.path("says").asString());
        }
    }

    /** In 61 it counts like a person, in 19 too few, and in 8 too many. */
    @Test
    void whereTheRuleCountsOtherwiseThanAPersonTheCaseSaysWhy() {
        int few = 0;
        int many = 0;
        for (JsonNode one : CASES.path("cases")) {
            int apart = one.path("counts").asInt() - one.path("aPersonCounts").asInt();
            few += apart < 0 ? 1 : 0;
            many += apart > 0 ? 1 : 0;
            if (apart != 0) {
                assertThat(one.path("why").asString("")).as(one.path("name").asString()).isNotBlank();
            }
        }
        assertThat(List.of(CASES.path("cases").size(), few, many)).containsExactly(88, 19, 8);
    }

    @Test
    void threeOfFourHaveToAgreeAndOfNumbersTheMiddleOneSpeaks() {
        for (JsonNode one : CASES.path("together")) {
            List<String> answers = one.path("answers").valueStream().map(JsonNode::asString).toList();
            assertThat(Sources.together(answers)).as(answers.toString()).isEqualTo(one.path("says").asString());
        }
        assertThat(CASES.path("together")).hasSize(10);
    }

    @Test
    void onlyAnOlderPageWithTheSameWordsOrNumberCouldHaveSaidItFirst() {
        for (JsonNode one : CASES.path("older")) {
            Reading finding = reading(one.path("finding"));
            Sources rule = new Sources(one.path("question").asString(), List.of());
            assertThat(one.path("older").valueStream().filter(page -> rule.couldHaveSaidIt(reading(page).page(), finding))
                    .map(page -> page.path("id").asString()))
                    .containsExactlyElementsOf(one.path("couldHaveSaidIt").valueStream().map(JsonNode::asString).toList());
        }
    }

    /** A page may hold any number. One that is too long for an int once ended the whole report. */
    @Test
    void aNumberOfAnyLengthIsOnlyAWord() {
        Page page = page("x", "a", "2026-01-01", "We counted 9,999,999,999,999,999,999 drops and 99999999999999999999 more.");
        Reading reading = new Reading(page, "YES", page.body(), page.body(), Found.THIS_PAGE, false, false);
        assertThat(new Sources("Is it wet?", List.of(reading)).judge()).singleElement()
                .satisfies(one -> assertThat(one.standing()).isEqualTo(Standing.COUNTS));
    }

    private static String id(Reading reading) {
        return reading.page().url().split("/", 4)[3];
    }

    private static Reading reading(JsonNode page) {
        return new Reading(page(page.path("id").asString(), page.path("site").asString(), page.path("date").asString(),
                page.path("text").asString()), page.path("answer").asString(), page.path("says").asString(),
                page.path("how").asString(), Found.valueOf(page.path("found").asString()), page.path("sells").asBoolean(),
                page.path("takenBack").asBoolean());
    }

    private static Page page(String id, String site, String date, String text) {
        return new Page("https://" + site + "/" + id, "", "", LocalDate.parse(date), text);
    }
}
