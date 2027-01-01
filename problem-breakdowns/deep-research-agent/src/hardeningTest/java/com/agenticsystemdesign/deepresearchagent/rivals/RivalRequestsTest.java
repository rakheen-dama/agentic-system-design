package com.agenticsystemdesign.deepresearchagent.rivals;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.gateway.Message;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelException;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelRequest;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import com.agenticsystemdesign.deepresearchagent.gateway.ToolCall;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** What the versions to compare with send, beside what was frozen before anybody wrote the exam's pages. */
class RivalRequestsTest {

    /** What stands in braces in the frozen files, and here something that the code takes. */
    private static final Map<String, String> BRACES = Map.of("a title {question}?", "{question}",
            "how many percent less, title?", "{question}", "what the town asks", "{asks}", ": word, title", ": {word}, title",
            "site.example", "{site}", "2026-05-12", "{date}", "12 October 2026", "{day}");

    private static final Page PAGE = new Page("https://site.example/x", "{title}", "{author}", LocalDate.of(2026, 5, 12),
            "{sentence}");
    private static final Asked ASKED = new Asked("what the town asks", "{sold}", LocalDate.of(2026, 10, 12), Recorded.SINCE);
    private static final Question YES_NO = new Question("a title {question}?", Kind.YES_NO, List.of("word", "title"));
    private static final Question PERCENT = new Question("how many percent less, title?", Kind.PERCENT, List.of("word", "title"));

    private final ScriptedModel model = new ScriptedModel();
    private final FrozenWeb web = new FrozenWeb(List.of(PAGE), Set.of());

    /** A search, a page, a page that isn't there, a call that can't be read, and a sentence: as frozen. */
    private void theConversation() {
        model.reset();
        model.enqueueToolCall("search", "{\"query\": \"title {query}\"}");
        model.enqueueToolCall("open_page", "{\"page\": \"S1\"}");
        model.enqueueToolCall("open_page", "{\"page\": \"S9\"}");
        model.enqueueFailure(new ModelException(ModelException.Kind.MALFORMED_TOOL_CALL, "garbled", null));
        model.enqueueReply("{one sentence}");
        model.respondWith(request -> ScriptedModel.reply("{}"));
    }

    @Test
    void theAgentsSendWhatWasFrozen() {
        for (boolean careful : new boolean[] {true, false}) {
            List<String> frozen = frozen(careful ? "5-careful-agent.txt" : "7-plain-agent.txt");
            OneAgent agent = new OneAgent(careful, web, RecordedRivalsTest.gateway(model));
            theConversation();
            agent.answer(YES_NO, ASKED, new Run("r", 1, 400));
            List<ModelRequest> sent = model.received();
            assertThat(sent).hasSize(6);
            assertThat(inWords(sent.getFirst(), 0)).isEqualTo(frozen.get(0));
            assertThat(inWords(sent.get(4), 7).replace("title {query}", "{query}")).isEqualTo(frozen.get(1));
            assertThat(inWords(sent.get(5), 0)).isEqualTo(frozen.get(2));
            theConversation();
            agent.answer(PERCENT, ASKED, new Run("r", 1, 400));
            assertThat(inWords(model.received().get(5), 0)).isEqualTo(frozen.get(3));
        }
    }

    @Test
    void theAgentThatIsLeftAloneSendsWhatWasFrozen() {
        theConversation();
        new OneAgent(false, web, RecordedRivalsTest.gateway(model)).answer(ASKED, new Run("r", 1, 400));
        List<String> frozen = frozen("8-agent-alone.txt");
        assertThat(inWords(model.received().getFirst(), 0)).isEqualTo(frozen.get(0));
        assertThat(inWords(model.received().get(5), 0)).isEqualTo(frozen.get(1));
    }

    @Test
    void onePromptSendsWhatWasFrozen() {
        List<String> frozen = frozen("6-one-prompt-rows.txt");
        OnePrompt one = new OnePrompt(web, RecordedRivalsTest.gateway(model));
        one.ask(YES_NO, ASKED, new Run("r", 1, 400));
        one.ask(PERCENT, ASKED, new Run("r", 1, 400));
        assertThat(model.received()).hasSize(2);
        assertThat(inWords(model.received().get(0), 0)).isEqualTo(frozen.get(0));
        assertThat(inWords(model.received().get(1), 0)).isEqualTo(frozen.get(1));
    }

    /** Each agent at its own number of steps, and both when their conversation has become too long. */
    @Test
    void whoeverIsStoppedIsToldSoInTheFrozenWords() {
        for (String file : List.of("5-careful-agent.txt", "7-plain-agent.txt")) {
            assertThat(frozen(file).get(4)).isEqualTo("---- user\nYou have no more searches. Answer now.");
        }
    }

    // ── The two in the same words ────────────────────────────────────

    /** The parts of a file, without their headings. JSON is written in one line: the order of its fields counts. */
    private static List<String> frozen(String name) {
        String file;
        try (InputStream in = RivalRequestsTest.class.getResourceAsStream("/frozen/" + name)) {
            file = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        List<String> parts = new ArrayList<>();
        for (String part : file.split("######## .*\n")) {
            StringBuilder out = new StringBuilder();
            for (String block : part.strip().split("\n(?=---- )")) {
                String[] head = block.split("\n", 2);
                boolean json = head[0].equals("---- tools") || head[0].equals("---- form");
                out.append(out.isEmpty() ? "" : "\n").append(json ? head[0] + "\n" + Recorded.JSON.readTree(head[1]) : block);
            }
            parts.add(out.toString());
        }
        return parts.subList(1, parts.size());
    }

    /** As {@code freeze.py} writes a request down. @param last only so many of its messages, or all of them and its tools */
    private static String inWords(ModelRequest request, int last) {
        List<String> out = new ArrayList<>(List.of("at most " + request.maxOutputTokens() + " tokens"));
        List<Message> messages = request.messages();
        for (Message message : messages.subList(last == 0 ? 0 : messages.size() - last, messages.size())) {
            out.add("---- " + message.role().name().toLowerCase());
            out.add(message.hasToolCalls() ? "(calls " + message.toolCalls().getFirst().name() + " "
                    + message.toolCalls().stream().map(ToolCall::rawArguments).findFirst().orElseThrow() + ")" : message.content());
        }
        if (!request.tools().isEmpty() && last == 0) {
            out.add("---- tools");
            out.add(Recorded.JSON.valueToTree(request.tools().stream().map(tool -> {
                var one = Recorded.JSON.createObjectNode().put("name", tool.name()).put("description", tool.description());
                one.set("parameters", tool.parameters());
                return (JsonNode) one;
            }).toList()).toString());
        }
        if (request.responseSchema() != null) {
            out.add("---- form");
            out.add(request.responseSchema().toString());
        }
        String text = String.join("\n", out);
        for (Map.Entry<String, String> one : BRACES.entrySet()) {
            text = text.replace(one.getKey(), one.getValue());
        }
        return text;
    }
}
