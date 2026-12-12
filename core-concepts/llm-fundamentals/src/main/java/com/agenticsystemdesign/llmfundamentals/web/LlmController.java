package com.agenticsystemdesign.llmfundamentals.web;

import com.agenticsystemdesign.llmfundamentals.budget.RunBudget;
import com.agenticsystemdesign.llmfundamentals.budget.RunBudget.RunTotals;
import com.agenticsystemdesign.llmfundamentals.gateway.Message;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.DeltaKind;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelGateway;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest.Sampling;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse;
import com.agenticsystemdesign.llmfundamentals.sampling.SamplingLab;
import com.agenticsystemdesign.llmfundamentals.tokens.KvCacheEstimator;
import com.agenticsystemdesign.llmfundamentals.tokens.TokenEstimator;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Endpoints for the model-level components: gateway, tokens, KV cache, sampling, reasoning. */
@RestController
class LlmController {

    private final ModelGateway gateway;
    private final RunBudget budget;
    private final SamplingLab lab;
    private final KvCacheEstimator kv;

    LlmController(ModelGateway gateway, RunBudget budget, SamplingLab lab, KvCacheEstimator kv) {
        this.gateway = gateway;
        this.budget = budget;
        this.lab = lab;
        this.kv = kv;
    }

    record CompleteRequest(String system, String prompt, Boolean think, Integer maxOutputTokens, Double temperature,
                           Boolean showReasoning) {

        ModelRequest toModelRequest(String runId) {
            List<Message> messages = new ArrayList<>();
            if (system != null && !system.isBlank()) {
                messages.add(Message.system(system));
            }
            messages.add(Message.user(prompt));
            return ModelRequest.of(runId, "complete", messages)
                    .withThink(Boolean.TRUE.equals(think))
                    .withMaxOutputTokens(maxOutputTokens == null ? 1024 : maxOutputTokens)
                    .withSampling(temperature == null ? Sampling.MODEL_DEFAULTS : Sampling.temperature(temperature));
        }
    }

    /**
     * What a developer sees about a call. The reasoning text is left out unless asked for: in a product it
     * never reaches the user, and here only its size matters for latency and cost.
     */
    record CompletionView(String runId, String model, String content, String reasoning, int reasoningChars,
                          ModelResponse.FinishReason finishReason, ModelResponse.Usage usage,
                          ModelResponse.Timings timings, double costUsd, RunTotals run) { }

    @PostMapping("/llm/complete")
    CompletionView complete(@RequestAttribute(RunInterceptor.RUN_ID) String runId, @RequestBody CompleteRequest req) {
        ModelResponse r = gateway.complete(req.toModelRequest(runId));
        return view(runId, r, Boolean.TRUE.equals(req.showReasoning()));
    }

    /**
     * The same call, streamed. Answer text arrives as {@code delta} events. While the model reasons, the user
     * gets {@code thinking} progress events (a token count, not the reasoning itself): the lesson's "separate
     * progress signal" for the wait before the first answer token.
     */
    @PostMapping(path = "/llm/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(@RequestAttribute(RunInterceptor.RUN_ID) String runId, @RequestBody CompleteRequest req) {
        SseEmitter emitter = new SseEmitter(300_000L);
        AtomicInteger reasoningDeltas = new AtomicInteger();
        AtomicBoolean sent = new AtomicBoolean();
        Thread.ofVirtual().name("sse-" + runId).start(() -> {
            try {
                ModelResponse r = gateway.complete(req.toModelRequest(runId), (kind, text) -> {
                    try {
                        if (kind == DeltaKind.CONTENT) {
                            sent.set(true);
                            emitter.send(SseEmitter.event().name("delta").data(text));
                        } else if (reasoningDeltas.incrementAndGet() % 20 == 0) {
                            sent.set(true);
                            emitter.send(SseEmitter.event().name("thinking").data(reasoningDeltas.get()));
                        }
                    } catch (IOException e) {
                        throw new IllegalStateException("client went away", e);
                    }
                });
                emitter.send(SseEmitter.event().name("done").data(view(runId, r, false), MediaType.APPLICATION_JSON));
                emitter.complete();
            } catch (Exception e) {
                SseErrors.fail(emitter, e, sent.get());
            }
        });
        return emitter;
    }

    record TokensRequest(String text) { }

    record TokenCount(String model, int chars, int modelTokens, int estimatedTokens, double charsPerToken) { }

    /** The model's own count next to the estimate the module uses before a call. */
    @PostMapping("/llm/tokens")
    TokenCount tokens(@RequestAttribute(RunInterceptor.RUN_ID) String runId, @RequestBody TokensRequest req) {
        int exact = gateway.countTokens(runId, req.text());
        return new TokenCount(gateway.model(), req.text().length(), exact, gateway.estimateTokens(req.text()),
                exact == 0 ? 0 : (double) req.text().length() / exact);
    }

    @GetMapping("/llm/kv-cache")
    List<KvCacheEstimator.Row> kvCache(@RequestParam(defaultValue = "2048,8192,32768") List<Integer> tokens) {
        return kv.table(tokens);
    }

    record NextTokenRequest(String text, Integer top, List<Double> temperatures, Integer draws) { }

    @PostMapping("/llm/next-token")
    SamplingLab.NextToken nextToken(@RequestAttribute(RunInterceptor.RUN_ID) String runId,
                                    @RequestBody NextTokenRequest req) {
        return lab.nextToken(runId, req.text(), req.top() == null ? 8 : req.top(),
                req.temperatures() == null ? List.of(0.0, 0.5, 1.0, 1.5) : req.temperatures(),
                req.draws() == null ? 1000 : req.draws());
    }

    record RepeatRequest(String text, Integer n, Double temperature, Integer maxTokens) { }

    @PostMapping("/llm/repeat")
    SamplingLab.Repeats repeat(@RequestAttribute(RunInterceptor.RUN_ID) String runId, @RequestBody RepeatRequest req) {
        return lab.repeat(runId, req.text(), req.n() == null ? 5 : Math.min(req.n(), 8),
                req.temperature() == null ? 0.0 : req.temperature(), req.maxTokens() == null ? 8 : req.maxTokens());
    }

    @GetMapping("/runs/{runId}")
    RunTotals run(@PathVariable String runId) {
        return budget.totals(runId).orElseThrow(() -> new NoSuchElementException("no run " + runId));
    }

    @GetMapping("/llm/model")
    Map<String, Object> model() {
        return Map.of("provider", gateway.provider(), "model", gateway.model(), "contextWindow",
                gateway.contextWindow());
    }

    private CompletionView view(String runId, ModelResponse r, boolean showReasoning) {
        return new CompletionView(runId, r.model(), r.content(), showReasoning ? r.reasoning() : null,
                r.reasoning().length(), r.finishReason(), r.usage(), r.timings(), r.costUsd(),
                budget.totals(runId).orElse(null));
    }
}
