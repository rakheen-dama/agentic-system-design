package com.agenticsystemdesign.llmfundamentals.structured;

import com.agenticsystemdesign.llmfundamentals.gateway.Message;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.StreamListener;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelGateway;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.llmfundamentals.tokens.ContextBudget;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Gets a reply the application can use, in layers, each catching what the one before can't:
 * <ol>
 *   <li><b>schema</b> (if the request has one): the provider constrains decoding, so the reply has the right
 *       fields and types;</li>
 *   <li><b>parse</b> into a record, strictly: no unknown fields, no prose around the JSON;</li>
 *   <li><b>Bean Validation</b> on the record: non-blank, ranges, the rules a schema can't say well;</li>
 *   <li><b>semantic check</b>: do the fields make sense together? ({"Paris", "Germany"} is valid JSON.)</li>
 * </ol>
 * When a layer rejects the reply, the model sees its reply and the errors, and tries again, up to
 * {@code maxRetries} times, as long as the grown request still fits the context window. Every try is a model call, so it counts against the run's budget and step cap.
 * If reasoning used up the whole output limit, the retry turns thinking off.
 */
public class StructuredCall {

    private final ModelGateway gateway;
    private final Validator validator;
    private final JsonMapper strict;

    public StructuredCall(ModelGateway gateway, Validator validator) {
        this.gateway = gateway;
        this.validator = validator;
        this.strict = JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .build();
    }

    public <T> Result<T> call(ModelRequest request, Class<T> type, Function<T, List<String>> semanticCheck,
                              int maxRetries, StreamListener listener) {
        List<Attempt> attempts = new ArrayList<>();
        List<ModelResponse> responses = new ArrayList<>();
        ModelRequest next = request;
        for (int n = 1; n <= maxRetries + 1; n++) {
            ContextBudget.require(next, gateway); // a retry carries the last reply and the errors: it grows
            ModelResponse r = gateway.complete(next, listener);
            responses.add(r);
            if (r.finishReason() == FinishReason.REASONING_TRUNCATED) {
                attempts.add(new Attempt(n, r.content(), List.of("the output limit ran out while reasoning: no answer"),
                        r.finishReason()));
                next = next.withThink(false);
                continue;
            }
            List<String> errors = new ArrayList<>();
            T value = parse(r.content(), type, errors);
            if (value != null) {
                for (ConstraintViolation<T> v : validator.validate(value)) {
                    errors.add(v.getPropertyPath() + " " + v.getMessage());
                }
            }
            if (value != null && errors.isEmpty()) {
                errors.addAll(semanticCheck.apply(value));
            }
            attempts.add(new Attempt(n, r.content(), errors, r.finishReason()));
            if (errors.isEmpty()) {
                return new Result<>(value, attempts, responses);
            }
            next = next.append(Message.assistant(r.content()), Message.user(
                    "Your reply was rejected:\n- " + String.join("\n- ", errors)
                            + "\nReply again with only the corrected JSON object."));
        }
        return new Result<>(null, attempts, responses);
    }

    private <T> T parse(String content, Class<T> type, List<String> errors) {
        if (content == null || content.isBlank()) {
            errors.add("the reply was empty");
            return null;
        }
        try {
            T value = strict.readValue(content.strip(), type);
            if (value == null) {
                errors.add("the reply was JSON null, not a " + type.getSimpleName());
            }
            return value;
        } catch (JacksonException e) {
            errors.add("not valid JSON for " + type.getSimpleName() + ": " + e.getOriginalMessage());
            return null;
        }
    }

    /** One try: what the model wrote and why it was rejected (no errors means accepted). */
    public record Attempt(int number, String raw, List<String> errors, FinishReason finishReason) { }

    public record Result<T>(T value, List<Attempt> attempts, List<ModelResponse> responses) {

        public boolean ok() {
            return value != null;
        }

        public ModelResponse last() {
            return responses.getLast();
        }

        public double costUsd() {
            return responses.stream().mapToDouble(ModelResponse::costUsd).sum();
        }
    }
}
