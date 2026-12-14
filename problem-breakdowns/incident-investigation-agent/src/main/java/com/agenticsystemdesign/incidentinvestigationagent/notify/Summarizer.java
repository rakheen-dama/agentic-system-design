package com.agenticsystemdesign.incidentinvestigationagent.notify;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.BudgetExceededException;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ContextOverflowException;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Message;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelException;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelGateway;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelRequest;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelUnavailableException;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.temporal.Heartbeats;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The summarizer role (the local 4B, thinking off): a small model for a narrow job. It answers in a fixed JSON shape
 * (constrained decoding), and any failure (a malformed answer, the budget, the model down) is "nothing to post": an
 * update is never worth failing the investigation for, and the heartbeat covers the silence.
 */
@Component
class Summarizer {

    /** @param evidenceIds as the model wrote them ({@code "ev-7"}); the caller keeps only this investigation's */
    record Answer(boolean shouldPost, String message, List<String> evidenceIds) {

        boolean posts() {
            return shouldPost && message != null && !message.isBlank();
        }
    }

    static final String AUTHOR = "summarizer";
    private static final Logger LOG = LoggerFactory.getLogger("harness");
    private static final int REPLY_TOKENS = 400;
    private static final String SCHEMA = """
            {"type":"object","properties":{"should_post":{"type":"boolean"},"message":{"type":"string"},
             "evidence_ids":{"type":"array","items":{"type":"string"}}},
             "required":["should_post","message","evidence_ids"]}""";

    private final ModelGateway gateway;
    private final JsonMapper json;
    private final JsonNode schema;
    private final String prompt;

    Summarizer(ModelGateway gateway, JsonMapper json) {
        this.gateway = gateway;
        this.json = json;
        this.schema = json.readTree(SCHEMA);
        try {
            this.prompt = new ClassPathResource("prompts/summarizer.md").getContentAsString(StandardCharsets.UTF_8)
                    .strip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Whether the findings at {@code version} are worth a post, and the post. */
    Optional<Answer> update(String inv, int version, String alert, String findings, String lastPosted) {
        return ask(inv, "summarizer/findings-" + version, """
                Alert: %s

                Working summary now:
                %s

                Last message posted to the thread:
                %s""".formatted(alert, findings, lastPosted));
    }

    /** The report's prose, from the report text code built. */
    Optional<Answer> report(String inv, String reportText) {
        return ask(inv, "summarizer/report", "Write the report's prose from this report text:\n\n" + reportText);
    }

    private Optional<Answer> ask(String inv, String callKey, String user) {
        var request = new ModelRequest(callKey, List.of(Message.system(prompt), Message.user(user)), List.of(),
                REPLY_TOKENS, null, schema);
        try {
            String content = Heartbeats.beating(() -> gateway.call(Role.SUMMARIZER, inv, AUTHOR, request)).content();
            JsonNode a = json.readTree(content);
            List<String> ids = a.path("evidence_ids").valueStream().map(JsonNode::asString).toList();
            return Optional.of(new Answer(a.path("should_post").asBoolean(false), a.path("message").asString(""),
                    ids));
        } catch (JacksonException | BudgetExceededException | ContextOverflowException | ModelException
                 | ModelUnavailableException e) {
            LOG.info("investigation={} summarizer {}: no post ({})", inv, callKey, e.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
