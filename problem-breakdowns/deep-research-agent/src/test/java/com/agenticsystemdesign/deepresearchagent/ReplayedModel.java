package com.agenticsystemdesign.deepresearchagent;

import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelRequest;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse;
import com.agenticsystemdesign.deepresearchagent.gateway.Price;
import com.agenticsystemdesign.deepresearchagent.gateway.Retry;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Answers a request as the real model answered exactly this request on 2027-01-01. One letter more or less in a request,
 * and there is no answer for it.
 */
public final class ReplayedModel {

    private ReplayedModel() { }

    public static ScriptedModel of(Recorded run) {
        return new ScriptedModel().respondWith(request -> reply(run, request));
    }

    static boolean knows(Recorded run, ModelRequest request) {
        return run.saved().path("replies").has(hash(request));
    }

    public static ModelResponse reply(Recorded run, ModelRequest request) {
        JsonNode saved = run.saved().path("replies").path(hash(request));
        if (!saved.isString()) {
            throw new AssertionError("nobody was ever asked this:\n" + request.messages().getLast().content());
        }
        return ScriptedModel.reply(saved.asString());
    }

    /** A gateway with room for a whole report. */
    public static ModelGateway gateway(ScriptedModel model) {
        return new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8192,
                new Retry(3, Duration.ofMillis(1), Duration.ofMillis(1)));
    }

    /** The first 16 digits of a SHA-256 over system, user, form and limit, as recorded.py makes them. */
    private static String hash(ModelRequest request) {
        String sent = Recorded.JSON.writeValueAsString(List.of(request.messages().getFirst().content(),
                request.messages().getLast().content(), request.responseSchema(), request.maxOutputTokens()));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(sent.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
