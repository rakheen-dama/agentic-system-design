package com.agenticsystemdesign.deepresearchagent.reader;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.NotebookLedger;
import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.StreetLights;
import com.agenticsystemdesign.deepresearchagent.gateway.GatewayConfig;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.gateway.UnreadableReplyException;
import com.agenticsystemdesign.deepresearchagent.library.Library;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.sources.Found;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The reader alone on a real model: 53 pairs of a question and a page of the web about street lights, where we know what a
 * careful person reads. It prints what it found, and is red only if the model didn't answer.
 */
@Tag("live")
class ReaderLiveTest {

    @Test
    void readsFiftyThreePagesAsACarefulPersonWould() {
        new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(GatewayConfig.class).withBean(RestClient.Builder.class, RestClient::builder)
                .withBean(JsonMapper.class, () -> JsonMapper.builder().build())
                .withPropertyValues("agent.model.provider=ollama") // never Claude: only the exam counts what that costs
                .run(context -> readAll(context.getBean("gateway", ModelGateway.class)));
    }

    private static void readAll(ModelGateway gateway) {
        Run run = new Run("reader", 0.10, 400);
        Reader reader = new Reader(gateway, run, "street lights");
        Library library = new Library(new NotebookLedger());
        int right = 0;
        int open = 0;
        int wholly = 0;
        JsonNode pairs = Recorded.read("/reader-keys.json");
        for (JsonNode pair : pairs) {
            List<String> says = pair.path("says").valueStream().map(JsonNode::asString).toList();
            String role = pair.path("role").asString();
            Optional<Note> note = Optional.empty();
            String got;
            try {
                note = reader.read(library.save(StreetLights.page(pair.path("page").asString())), question(pair));
                got = note.map(Note::answer).orElse("NOTHING");
            } catch (UnreadableReplyException e) {
                got = "UNREADABLE";
            }
            boolean fits = says.isEmpty() ? got.equals("NOTHING") : says.contains(got);
            boolean leftOpen = got.equals(Percent.OPEN) && !says.isEmpty();
            boolean finder = note.isEmpty() || says.isEmpty() || role.equals("SELLS")
                    || note.get().found() == Found.THIS_PAGE == role.equals("FOUND");
            boolean seller = note.isEmpty() || says.isEmpty() || note.get().sells() == role.equals("SELLS");
            right += fits ? 1 : 0;
            open += leftOpen ? 1 : 0;
            wholly += fits && finder && seller ? 1 : 0;
            if (!fits || !finder || !seller) {
                System.out.printf("  %s %s: wanted %s, got %s %s%n", pair.path("page").asString(), role, says, got,
                        note.map(one -> one.found() + (one.sells() ? ", sells it" : "")).orElse(""));
            }
        }
        System.out.printf("answer right in %d of %d, left open in %d; answer, finder and seller right in %d; %d calls, $%.5f%n", right,
                pairs.size(), open, wholly, run.totals().calls(), run.totals().costUsd());
        assertThat(run.totals().calls()).isGreaterThan(pairs.size());
    }

    private static Question question(JsonNode pair) {
        return new Question(pair.path("question").asString(), pair.path("percent").asBoolean() ? Kind.PERCENT : Kind.YES_NO,
                pair.path("words").valueStream().map(JsonNode::asString).toList());
    }
}
