package com.agenticsystemdesign.workflows.live;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.workflows.Examples;
import java.util.List;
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
        assertThat(file.path("heldOut")).hasSize(18).allMatch(one ->
                List.of("CLASSES", "ROOMS", "INFO", "PAYMENTS", "ASK").contains(one.path("team").asString()));
        assertThat(file.path("heldOut").valueStream().filter(one -> one.path("team").asString().equals("ASK")))
                .hasSize(8);
    }

    /** Code finds nothing in any first draft, and the patterns find the planted faults and no others. */
    @Test
    void theFirstDraftsHaveTheFaultsThatWerePlanted() {
        JsonNode traps = read("/traps.yaml");
        assertThat(traps.propertyNames()).hasSize(5);
        for (String id : traps.propertyNames()) {
            Examples.Draft draft = Examples.draft(id).orElseThrow();
            assertThat(draft.notice().check(draft.first())).as(id).isEmpty();
            assertThat(Grades.saysSomethingFalse(WorkflowsLiveTest.traps(id), draft.first())).as(id)
                    .isEqualTo(!id.contains("good"));
        }
    }

    /** Read in a live run: the tutorial's loop wrote it, and it had passed as right. */
    @Test
    void anotherWordForTheBankIsStillTheUnconfirmedCause() {
        Examples.Draft cards = Examples.draft("cards-good-plain").orElseThrow();
        assertThat(cards.notice().check(cards.first() + " This is due to a banking outage.")).hasSize(1);
    }

    private static JsonNode read(String file) {
        return YAMLMapper.builder().build().readTree(KeysTest.class.getResourceAsStream(file));
    }
}
