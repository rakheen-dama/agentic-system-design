package com.agenticsystemdesign.deepresearchagent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.gateway.Message;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelRequest;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Proposer;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.reader.Reader;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Each request of the proposer and of the reader is the frozen one, word for word, its form and its limit too. */
public class FrozenRequestsTest {

    private static final String ASKS = "Should we?";
    private static final Question YES_NO = new Question("Do they last?", Kind.YES_NO, List.of("last"));
    private static final Question PERCENT = new Question("How much percent less?", Kind.PERCENT, List.of("much"));
    private static final SavedPage PAGE = new SavedPage(1, new Page("https://site.example/1", "The title", "The author",
            LocalDate.of(2026, 5, 12), "We counted."), List.of("The title", "We counted."));
    private static final Map<String, String> NAMES = Map.of(ASKS, "{asks}", YES_NO.text(), "{question}", PERCENT.text(),
            "{question}", "site.example", "{site}", "The title", "{title}", "The author", "{author}", "2026-05-12", "{date}",
            "We counted.", "{sentence}", "the sold thing", "{sold}", "2026-01-02", "{date of the older page}");

    private final ScriptedModel model = new ScriptedModel();
    private final Run run = new Run("frozen", 1.00, 400);
    private final Reader reader = new Reader(ReplayedModel.gateway(model), run, "the sold thing");

    @Test
    void theProposerSendsWhatWasFrozen() throws IOException {
        model.enqueueReply(Recorded.proposals());
        new Proposer(ReplayedModel.gateway(model)).propose(ASKS, run);
        assertThat(sent(0)).isEqualTo(frozen("1-proposer.txt", "The proposer"));
    }

    @Test
    void theReaderSendsWhatWasFrozen() throws IOException {
        String how = """
                {"who_found_out": "THIS_PAGE", "how_sentences": [2], "publisher_sells": "NO", "paid_sentence": 0}""";
        model.enqueueReply("{\"in_short\": \"x\", \"answer\": \"YES\", \"answer_sentence\": 2}").enqueueReply(how)
                .enqueueReply("{\"in_short\": \"x\", \"answer_sentence\": 2}").enqueueReply(how)
                .enqueueReply("{\"takes_back\": \"STANDS\", \"sentence\": 2}");
        reader.read(PAGE, YES_NO);
        reader.read(PAGE, PERCENT);
        reader.stillSo("The older sentence.", LocalDate.of(2026, 1, 2), PAGE);

        assertThat(sent(0)).isEqualTo(frozen("2-reader-what.txt", "For a question of yes or no"));
        assertThat(sent(2)).isEqualTo(frozen("2-reader-what.txt", "For a question of percent"));
        assertThat(sent(1)).isEqualTo(frozen("3-reader-how.txt", "Who found it out, and how"));
        assertThat(sent(3)).isEqualTo(sent(1));
        assertThat(sent(4).replace("The older sentence.", "{sentence of the older page}"))
                .isEqualTo(frozen("4-reader-still.txt", "A newer page of the same site"));
    }

    private String sent(int nr) {
        String request = inWords(model.received().get(nr));
        for (Map.Entry<String, String> name : NAMES.entrySet()) {
            request = request.replace(name.getKey(), name.getValue());
        }
        return request;
    }

    /** As the frozen files have it: the limit, the messages, and the form, each key in its place. */
    public static String inWords(ModelRequest request) {
        StringBuilder text = new StringBuilder("at most " + request.maxOutputTokens() + " tokens\n");
        for (Message message : request.messages()) {
            text.append("---- ").append(message.role().name().toLowerCase(Locale.ROOT)).append('\n')
                    .append(message.content()).append('\n');
        }
        return text + "---- form\n" + indented(request.responseSchema(), "\n");
    }

    /** One section of a frozen file, without its heading. */
    public static String frozen(String file, String heading) throws IOException {
        try (InputStream in = FrozenRequestsTest.class.getResourceAsStream("/frozen/" + file)) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return text.split("######## \\Q" + heading + "\\E[^\n]*\n")[1].split("\n\n######## ")[0].stripTrailing();
        }
    }

    /** Like Python's json.dumps with an indent of one. */
    private static String indented(JsonNode node, String newLine) {
        if (!node.isContainer()) {
            return node.toString();
        }
        String inner = newLine + " ";
        List<String> parts = node.isArray() ? node.valueStream().map(one -> indented(one, inner)).toList()
                : node.propertyStream().map(field -> Recorded.JSON.writeValueAsString(field.getKey()) + ": "
                + indented(field.getValue(), inner)).toList();
        String open = node.isArray() ? "[" : "{";
        String close = node.isArray() ? "]" : "}";
        return parts.isEmpty() ? open + close : open + inner + String.join("," + inner, parts) + newLine + close;
    }
}
