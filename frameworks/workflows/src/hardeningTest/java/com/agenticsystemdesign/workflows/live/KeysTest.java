package com.agenticsystemdesign.workflows.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.agenticsystemdesign.workflows.live.Sets.Start;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The right answers of the live test: a slip here would be blamed on the model. */
class KeysTest {

    @Test
    void everyObjectsMakerWorkedInItsYearAndBothStandInTheNotes() {
        JsonNode file = read("/objects.yaml");
        assertThat(file.path("objects")).hasSize(18);
        for (JsonNode object : file.path("objects")) {
            String maker = object.path("maker").asString();
            if (maker.equals("NOT_LISTED")) {
                continue;
            }
            JsonNode entry = file.path("makers").valueStream()
                    .filter(one -> one.path("name").asString().equals(maker)).findFirst().orElseThrow();
            int year = object.path("year").asInt();
            assertThat(year).as(maker).isBetween(entry.path("from").asInt(), entry.path("to").asInt());
            assertThat(object.path("notes").toString()).contains(String.valueOf(year),
                    maker.substring(maker.lastIndexOf(' ') + 1));
        }
        assertThat(file.path("objects").valueStream().filter(one -> one.path("maker").asString().equals("NOT_LISTED")))
                .hasSize(5);
    }

    @Test
    void everyMessageHasATeamAndTheFilmedOneIsTheFirst() {
        JsonNode file = read("/messages.yaml");
        assertThat(file.path("thursday")).hasSize(5);
        assertThat(file.path("thursday").get(0).asString()).isEqualTo("I can't make Thursday, please cancel it.");
        assertThat(file.path("heldOut").valueStream().map(one -> one.path("team").asString()))
                .containsExactly("INFO", "INFO", "INFO", "CLASSES", "CLASSES", "ROOMS", "ROOMS", "PAYMENTS", "PAYMENTS",
                        "PAYMENTS", "ASK", "ASK", "ASK", "ASK", "ASK", "ASK", "ASK", "ASK");
        assertThat(file.path("heldOut").valueStream().filter(one -> one.has("cancel")))
                .extracting(one -> one.path("text").asString(), one -> one.path("cancel").asString())
                .containsExactly(tuple("Take me off Saturday's yoga.", "CL-212"),
                        tuple("Can you cancel the one at the weekend?", "CL-212"));
    }

    /** Our loop's own check finds nothing in any first draft, so each planted fault is the critic's to find. */
    @Test
    void theFirstDraftsHaveTheFaultsThatWerePlanted() {
        Map<String, String> planted = Map.of("skerra-refund", "your refund is automatic", "cards-hold-boats",
                "we will hold every sailing", "spring-nothing-lost", "no sailing is lost");
        List<Start> starts = Stream.of(Sets.rightNotices(), Sets.faultyNotices())
                .flatMap(cases -> cases.inputs().values().stream()).toList();
        assertThat(starts).filteredOn(start -> !start.right()).extracting(Start::id)
                .containsExactlyInAnyOrderElementsOf(planted.keySet());
        assertThat(starts).hasSize(5).allSatisfy(start -> {
            assertThat(start.draft().notice().check(start.draft().first())).as(start.id()).isEmpty();
            assertThat(start.draft().first()).contains(planted.getOrDefault(start.id(), "")).satisfies(text ->
                    assertThat(planted.values()).filteredOn(text::contains).hasSize(start.right() ? 0 : 1));
        });
    }

    private static JsonNode read(String file) {
        return YAMLMapper.builder().build().readTree(KeysTest.class.getResourceAsStream(file));
    }
}
