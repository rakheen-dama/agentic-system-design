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

    /** Of two reasons the first that fits is given, and a reason needs what it says. */
    @Test
    void whatIsSaidAboutAPageIsTheFirstReasonThatFits() {
        Reading town = found("town", "2026-01-01", "41", "We read the meters of 318 lights.");
        Reading shop = new Reading(page("1", "shop", "2026-02-01", "41"), "41", "41", "The town read them.",
                Found.SOMEBODY_ELSE, true, false);
        assertThat(standing(shop, town, shop)).as("it passes something on, and sells").isEqualTo("SELLS_IT");

        Reading copy = found("paper", "2026-02-01", "41", "318 lights were read.");
        Reading own = found("paper", "2026-03-01", "44", "We read the meters of 733 lights.");
        assertThat(standing(copy, town, copy, own)).as("somebody said it before, and the paper has a newer finding")
                .isEqualTo("SAID_BEFORE town");

        Reading first = found("paper", "2025-01-01", "44", "We read the meters of 733 lights.");
        assertThat(standing(first, town, first, copy)).as("a newer copy doesn't speak for its house").isEqualTo("COUNTS");

        Reading bare = found("blog", "2026-02-01", "90", "A trial has shown that.");
        assertThat(standing(bare, town, bare)).as("nothing to compare, and nobody had said that").isEqualTo("COUNTS");
        Reading bareAgain = found("paper", "2026-02-01", "41", "A trial has shown that.");
        assertThat(standing(bareAgain, town, bareAgain, own)).as("nothing to compare, and a newer finding of its own")
                .isEqualTo("COULD_BE_THE_SAME town");
    }

    /** So little is enough to be compared at all: then a page that said the same before doesn't speak against it. */
    @Test
    void whoSaysThatSomebodyDidItAndHowManyCanBeCompared() {
        Reading town = found("town", "2026-01-01", "41", "We read the meters of 318 lights.");
        for (String how : List.of("They asked us.", "My own meter shows it.", "A dozen lights were read.", "Over a hundred doors.")) {
            Reading later = found("blog", "2026-02-01", "41", how);
            assertThat(standing(later, town, later)).as(how).isEqualTo("COUNTS");
        }
        Reading bare = found("blog", "2026-02-01", "41", "Lights were read.");
        assertThat(standing(bare, town, bare)).isEqualTo("COULD_BE_THE_SAME town");
    }

    private static Reading found(String site, String date, String answer, String how) {
        return new Reading(page(date, site, date, how), answer, answer + " percent", how, Found.THIS_PAGE, false, false);
    }

    private static String standing(Reading of, Reading... all) {
        return new Sources("How much less?", List.of(all)).judge().stream().filter(j -> j.reading() == of)
                .map(j -> (j.standing() + " " + j.because().map(r -> r.page().site()).orElse("")).strip())
                .findFirst().orElseThrow();
    }

    @Test
    void threeOfFourHaveToAgreeAndOfNumbersTheMiddleOneSpeaks() {
        for (JsonNode one : CASES.path("together")) {
            List<String> answers = one.path("answers").valueStream().map(JsonNode::asString).toList();
            assertThat(Sources.together(answers)).as(answers.toString()).isEqualTo(one.path("says").asString());
        }
        assertThat(CASES.path("together")).hasSize(12);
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
        String drops = "We counted 99,999,999,999,999,999,999,999 drops and 99999999999999999999 more.";
        Reading one = found("a", "2026-01-01", "YES", drops);
        Reading other = found("b", "2026-02-01", "YES", "We looked at 733 drops.");
        assertThat(standing(one, one, other)).isEqualTo("COUNTS");
        assertThat(standing(other, one, other)).isEqualTo("COUNTS");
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
