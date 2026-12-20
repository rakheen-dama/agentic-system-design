package com.agenticsystemdesign.reflection;

import com.agenticsystemdesign.reflection.brief.Brief;
import com.agenticsystemdesign.reflection.brief.Briefs;
import com.agenticsystemdesign.reflection.critic.Critic;
import com.agenticsystemdesign.reflection.gateway.ModelGateway;
import com.agenticsystemdesign.reflection.gateway.ModelRequest;
import com.agenticsystemdesign.reflection.gateway.Price;
import com.agenticsystemdesign.reflection.gateway.Retry;
import com.agenticsystemdesign.reflection.gateway.ScriptedModel;
import com.agenticsystemdesign.reflection.lab.DraftSet;
import com.agenticsystemdesign.reflection.loop.ReflectionLoop;
import com.agenticsystemdesign.reflection.loop.RunReport;
import com.agenticsystemdesign.reflection.run.Run;
import com.agenticsystemdesign.reflection.write.Reviser;
import com.agenticsystemdesign.reflection.write.Writer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.databind.json.JsonMapper;

/** The real loop on a scripted model, with the real briefs and drafts. */
class Harness {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String OK = critique(ok(), ok());

    final ScriptedModel model = new ScriptedModel();
    final ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8192,
            new Retry(2, Duration.ofMillis(1), Duration.ofMillis(1)));
    final Critic critic = new Critic(gateway, JSON);
    final ReflectionLoop loop = new ReflectionLoop(new Writer(gateway), critic, new Reviser(gateway));

    static Brief brief(String id) {
        return new Briefs().find(id).orElseThrow();
    }

    static String draft(String id) {
        return new DraftSet().find(id).orElseThrow().text();
    }

    static Run run() {
        return new Run("test", 0.05, 12);
    }

    /** Queues the replies in the order the loop will ask for them, then runs it from the given first draft. */
    RunReport reflect(String briefId, String startDraft, String... replies) {
        for (String reply : replies) {
            model.enqueueReply(reply);
        }
        return loop.run(run(), brief(briefId), startDraft);
    }

    List<String> purposes() {
        return model.received().stream().map(ModelRequest::purpose).toList();
    }

    /** Everything the model was shown in the n-th call, counted from 0. */
    String shown(int call) {
        return text(model.received().get(call));
    }

    static String text(ModelRequest request) {
        return request.messages().stream().map(m -> m.role() + ": " + m.content()).collect(Collectors.joining("\n\n"));
    }

    // ── What a critic answers ────────────────────────────────────────

    static String critique(Map<String, String> overpromised, Map<String, String> contradicted) {
        return JSON.writeValueAsString(Map.of("OVERPROMISED", overpromised, "CONTRADICTED", contradicted));
    }

    static Map<String, String> ok() {
        return Map.of("quote", "", "fact", "F1", "why", "Nothing comes close.", "verdict", "OK");
    }

    static Map<String, String> violated(String factId, String quote) {
        return Map.of("quote", quote, "fact", factId, "why", "BECAUSE-THE-CRITIC-SAYS-SO", "verdict", "VIOLATED");
    }
}
