package com.agenticsystemdesign.deepresearchagent.exam;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Two authors who don't know of each other, and use the same names: every question of both is asked, each in its own web. */
class ExamSetTest {

    @TempDir private Path module;

    /** The same questions in other words: with the same ids, the same decisions and the same sites. */
    static JsonNode another() {
        ArrayNode web = WebCheckTest.rightWeb();
        web.forEach(q -> ((ObjectNode) q).put("question", q.path("question").asString().replace("things number", "others number"))
                .put("asks", q.path("asks").asString().replace("do", "buy")));
        ((ObjectNode) web.get(5)).putArray("answer").add(34).add(50);
        return web;
    }

    static void write(Path module, JsonNode... webs) throws IOException {
        Path folder = Files.createDirectories(module.resolve("src/test/resources/exam"));
        for (int i = 0; i < webs.length; i++) {
            Files.writeString(folder.resolve("web-" + (i + 1) + ".json"), webs[i].toString());
        }
    }

    @Test
    void everyQuestionOfBothAuthorsIsAskedInItsOwnWeb() throws IOException {
        write(module, WebCheckTest.rightWeb(), another());
        ExamSet set = ExamSet.of(ExamSet.EXAM, module);

        assertThat(set.questions()).extracting(ExamQuestion::id).hasSize(24).doesNotHaveDuplicates().startsWith("1/Q0").endsWith("2/Q11");
        assertThat(set.questions()).extracting(one -> one.question().text()).doesNotHaveDuplicates();
        for (ExamQuestion one : set.questions()) {
            assertThat(one.question().text()).contains(one.id().startsWith("1/") ? "things number" : "others number");
        }
        assertThat(set.questions().get(0).web()).isNotSameAs(set.questions().get(12).web()).isSameAs(set.questions().get(11).web());
        assertThat(set.decisions()).extracting(Decision::id).containsExactly("1/D1", "1/D2", "1/D3", "2/D1", "2/D2", "2/D3");
        assertThat(set.decisions()).extracting(one -> one.asked().asks()).contains("Should Hollinmere do 0?", "Should Hollinmere buy 2?")
                .doesNotHaveDuplicates();
    }

    @Test
    void whatSomebodyHasToDecideNamesItsFile() throws IOException {
        assertThat(ExamSet.warnings(module)).as("nothing is there yet").isEmpty();
        write(module, WebCheckTest.rightWeb(), another());
        assertThat(ExamSet.warnings(module)).singleElement().asString().startsWith("web-2.json, Q5: [34,50] goes more than five points");
    }
}
