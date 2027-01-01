package com.agenticsystemdesign.deepresearchagent;

import com.agenticsystemdesign.deepresearchagent.gateway.ModelRequest;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import com.agenticsystemdesign.deepresearchagent.gateway.ToolCall;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * A question that one of the other versions was asked on 2027-01-01, with a real model. {@code recorded_rivals.py} in the
 * probe's folder writes the file. An agent's calls on the way weren't saved word for word, only what they searched and opened.
 *
 * @param version ONE_AGENT, CAREFUL_AGENT, ONE_PROMPT, or ALONE: one agent with everything that the town asks
 * @param run     its last request, by its hash, and the reply
 */
public record RecordedRival(String version, Asked asked, Recorded run) {

    public static final List<RecordedRival> ALL = read();

    private static List<RecordedRival> read() {
        try (InputStream in = RecordedRival.class.getResourceAsStream("/recorded/rivals.jsonl")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().map(Recorded.JSON::readTree)
                    .map(RecordedRival::of).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static RecordedRival of(JsonNode one) {
        String version = one.path("version").asString();
        boolean alone = version.equals("ALONE");
        LocalDate day = LocalDate.parse(one.path("day").asString());
        Question question = alone ? null : new Question(one.path("question").asString(),
                one.path("percent").asBoolean() ? Kind.PERCENT : Kind.YES_NO,
                one.path("words").valueStream().map(JsonNode::asString).toList());
        return new RecordedRival(version, new Asked(alone ? one.path("question").asString() : "Should we?", "street lights", day,
                Recorded.SINCE), new Recorded(one.path("file").asString(), one.path("case").asString() + "/" + one.path("q").asInt(),
                question, day, one.path("leftOut").asBoolean() ? StreetLights.WEB : StreetLights.WITH_ORDERS, one));
    }

    /**
     * Its model: each search with the pages that were opened after it in one turn, then a sentence, then its last reply. Of the
     * one that our limit had stopped, each call is a turn of its own.
     */
    public ScriptedModel model() {
        ScriptedModel model = new ScriptedModel();
        boolean stopped = run.saved().path("log").valueStream().anyMatch(step -> step.asString("").equals("our limit"));
        List<String> named = new ArrayList<>();
        List<ToolCall> turn = new ArrayList<>();
        for (JsonNode step : run.saved().path("log")) {
            if (stopped || step.has("search")) {
                send(turn, model);
            }
            if (step.has("search")) {
                turn.add(call("search", "query", step.path("search").asString()));
                step.path("hits").valueStream().map(JsonNode::asString).filter(hit -> !named.contains(hit)).forEach(named::add);
            } else if (step.has("open")) {
                turn.add(call("open_page", "page", "[S" + (named.indexOf(step.path("open").asString()) + 1) + "]"));
            }
        }
        send(turn, model);
        if (!version.equals("ONE_PROMPT")) {
            model.enqueueReply("I have read enough.");
        }
        return model.respondWith(this::lastReply);
    }

    /** One letter more or less in the request, and there is no reply for it. {@link ReplayedModel} knows no request without a form. */
    private ModelResponse lastReply(ModelRequest request) {
        String sent = Recorded.JSON.writeValueAsString(Arrays.asList(request.messages().getFirst().content(),
                request.messages().getLast().content(), request.responseSchema(), request.maxOutputTokens()));
        try {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(sent.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
            JsonNode saved = run.saved().path("replies").path(hash);
            if (!saved.isString()) {
                throw new AssertionError(this + " was never asked this:\n" + request.messages().getLast().content());
            }
            return ScriptedModel.reply(saved.asString());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ToolCall call(String name, String argument, String value) {
        JsonNode arguments = Recorded.JSON.createObjectNode().put(argument, value);
        return new ToolCall("call", name, arguments, arguments.toString());
    }

    private static void send(List<ToolCall> turn, ScriptedModel model) {
        if (!turn.isEmpty()) {
            ModelResponse calls = new ModelResponse("scripted", "", turn, FinishReason.TOOL_CALLS, new Usage(0, 10, 0), 0, -1, 0);
            model.enqueue(request -> calls);
            turn.clear();
        }
    }

    @Override
    public String toString() {
        return version + " " + run;
    }
}
