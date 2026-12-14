package com.agenticsystemdesign.incidentinvestigationagent.evals;

import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.Message;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelRequest;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ScriptedModel;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Scripted investigators for the eval tests, and the eval endpoints. */
public final class EvalScripts {

    private static final Pattern EVIDENCE = Pattern.compile("ev-\\d+");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private EvalScripts() { }

    /** The lead looks at a service's recent changes (every service's: null), then concludes citing that evidence. */
    public static void leadConcludes(ScriptedModel model, String service, String kind, String causeService,
                                     String changeId) {
        model.on(Role.LEAD)
                .calls("get_recent_changes", service == null ? "{\"from_min\":-60,\"to_min\":0}"
                        : "{\"service\":\"%s\",\"from_min\":-60,\"to_min\":0}".formatted(service))
                .answers(r -> ScriptedModel.toolCalls(model.call("conclude", """
                        {"cause_kind":"%s","service":"%s","change_id":"%s","statement":"%s did it.",\
                        "evidence_ids":["%s"]}""".formatted(kind, causeService, changeId, changeId, lastEvidence(r)))));
    }

    /** The verifier gives a verdict, citing the last evidence id it was shown (the proposal's). */
    public static void verifierSays(ScriptedModel model, String verdict) {
        model.on(Role.VERIFIER).answers(r -> ScriptedModel.toolCalls(model.call("give_verdict", """
                {"verdict":"%s","reason":"scripted","evidence_ids":[%s]}""".formatted(verdict,
                "SUPPORTED".equals(verdict) ? "\"" + lastEvidence(text(r)) + "\"" : ""))));
    }

    /** {@code POST /evals/runs}; returns the run id. */
    public static String startRun(MockMvc http, String body) throws Exception {
        var result = http.perform(MockMvcRequestBuilders.post("/evals/runs").contentType(MediaType.APPLICATION_JSON)
                .content(body)).andReturn();
        if (result.getResponse().getStatus() != 202) {
            throw new AssertionError("expected 202, got " + result.getResponse().getStatus() + ": "
                    + result.getResponse().getContentAsString());
        }
        return JSON.readTree(result.getResponse().getContentAsString()).get("run_id").asString();
    }

    /** Waits for the run to finish; returns {@code GET /evals/runs/{id}}. */
    public static JsonNode finishedRun(MockMvc http, String runId) {
        JsonNode[] doc = new JsonNode[1];
        await().atMost(Duration.ofSeconds(90)).until(() -> {
            String body = http.perform(MockMvcRequestBuilders.get("/evals/runs/{id}", runId)).andReturn()
                    .getResponse().getContentAsString(StandardCharsets.UTF_8);
            doc[0] = JSON.readTree(body);
            return "FINISHED".equals(doc[0].path("status").asString());
        });
        return doc[0];
    }

    public static String text(ModelRequest r) {
        return String.join("\n", r.messages().stream().map(Message::content).toList());
    }

    private static String lastEvidence(ModelRequest r) {
        List<Message> messages = r.messages();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i).kind() == Message.Kind.TOOL) {
                return lastEvidence(messages.get(i).content());
            }
        }
        throw new AssertionError("no tool result in the request");
    }

    private static String lastEvidence(String text) {
        Matcher m = EVIDENCE.matcher(text);
        String last = null;
        while (m.find()) {
            last = m.group();
        }
        if (last == null) {
            throw new AssertionError("no evidence id in: " + text);
        }
        return last;
    }
}
