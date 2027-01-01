package com.agenticsystemdesign.deepresearchagent.rivals;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.RecordedRival;
import com.agenticsystemdesign.deepresearchagent.ReplayedModel;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.gateway.Price;
import com.agenticsystemdesign.deepresearchagent.gateway.Retry;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import com.agenticsystemdesign.deepresearchagent.rivals.OnePrompt.Twice;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * What the other versions were asked before this module was written, with two real models. With the same searches, Java
 * finds the same pages, sends the same last request, letter for letter, and comes to the same answers as the probe's Python.
 */
class RecordedRivalsTest {

    @Test
    void theAgentsFindTheSamePagesAskTheSameAndAnswerTheSame() {
        int seen = 0;
        for (RecordedRival rival : RecordedRival.ALL) {
            if (rival.version().equals("ONE_PROMPT")) {
                continue;
            }
            seen++;
            Recorded saved = rival.run();
            OneAgent agent = new OneAgent(rival.version().equals("CAREFUL_AGENT"), saved.web(), gateway(rival.model()));
            Run run = new Run("replay", 1.00, 400);
            Answer answer = saved.question() == null ? agent.answer(rival.asked(), run).orElseThrow()
                    : agent.answer(saved.question(), rival.asked(), run);

            String found = saved.saved().path("log").valueStream().filter(step -> step.has("search"))
                    .map(step -> ids(step.path("hits"))).toList().toString();
            if (rival.toString().equals("CAREFUL_AGENT r1-haiku H1/0")) { // p33 was written anew after this run
                found = found.replace("p05, p22]", "p05, p33]");
            }
            assertThat(pages(run, "SEARCH", "brought")).as(rival + ": found").isEqualTo(found);
            if (saved.saved().path("log").valueStream().anyMatch(step -> step.asString("").equals("our limit"))) {
                assertThat(answer.says()).as("12 steps: no answer of its own").isEqualTo("STOPPED");
            } else if (saved.question() == null) {
                assertThat(answer.says()).as(rival.toString()).isEqualTo("REPORT");
            } else {
                assertThat(answer.says() + " " + answer.sources()).as(rival.toString())
                        .isEqualTo(inWords(saved.saved().path("model_says")));
            }
            assertThat(answer.lines()).as(rival.toString()).allMatch(line -> line.length() <= 110);
        }
        assertThat(seen).isEqualTo(71);
    }

    @Test
    void theRowsOfOnePromptAddUpToTheSameTwice() {
        int seen = 0;
        for (RecordedRival rival : RecordedRival.ALL) {
            if (!rival.version().equals("ONE_PROMPT")) {
                continue;
            }
            seen++;
            Recorded saved = rival.run();
            Twice twice = new OnePrompt(saved.web(), gateway(rival.model())).ask(saved.question(), rival.asked(),
                    new Run("replay", 1.00, 400));
            assertThat(twice.model().says() + " " + twice.model().sources()).as(rival + ", the model")
                    .isEqualTo(inWords(saved.saved().path("model_says")));
            assertThat(twice.code().says() + " " + twice.code().sources()).as(rival + ", the code")
                    .isEqualTo(inWords(saved.saved().path("code_says")));
            Map<String, String> standings = new TreeMap<>();
            twice.rows().forEach(row -> standings.put(id(row.reading().page().url()), row.standing().name()));
            Map<String, String> before = new TreeMap<>();
            saved.saved().path("code_says").path("standings").propertyStream()
                    .forEach(one -> before.put(one.getKey(), one.getValue().asString()));
            assertThat(standings).as(rival.toString()).isEqualTo(before);
            assertThat(twice.model().lines()).as(rival.toString()).allMatch(line -> line.length() <= 110);
        }
        assertThat(seen).isEqualTo(41);
    }

    static ModelGateway gateway(ScriptedModel model) {
        return new ModelGateway(model, new Price(0.10, 0.50, 0.01), 32_768, new Retry(1, Duration.ZERO, Duration.ZERO));
    }

    private static String inWords(JsonNode said) {
        return said.path("says").asString() + " " + said.path("sources").asInt();
    }

    @SuppressWarnings("unchecked")
    private static String pages(Run run, String kind, String field) {
        return run.trace().stream().filter(event -> event.kind().equals(kind))
                .map(event -> ((List<String>) event.data().get(field)).stream().map(RecordedRivalsTest::id).toList()).toList()
                .toString();
    }

    private static List<String> ids(JsonNode hits) {
        return hits.valueStream().map(JsonNode::asString).toList();
    }

    private static String id(String url) {
        return url.replaceAll(".*/", "");
    }
}
