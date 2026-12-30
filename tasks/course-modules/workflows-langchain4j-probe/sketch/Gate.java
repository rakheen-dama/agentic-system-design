package com.agenticsystemdesign.workflows;

import com.fasterxml.jackson.annotation.Nulls;
import dev.langchain4j.guardrail.OutputGuardrail;
import dev.langchain4j.guardrail.OutputGuardrailRequest;
import dev.langchain4j.guardrail.OutputGuardrailResult;
import dev.langchain4j.model.output.FinishReason;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Between an agent and the next step: makes a value of ours from the raw reply, sends it back, or stops. The framework
 * sends back once: its default. It never parses the reply itself.
 */
public abstract class Gate<T> implements OutputGuardrail {

    /** Nothing but the JSON that was asked for: no null, no number for a name, no prose around it. */
    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .changeDefaultNullHandling(nulls -> nulls.withValueNulls(Nulls.FAIL).withContentNulls(Nulls.FAIL))
            .build();

    public sealed interface Verdict<T> {
        record Pass<T>(T value) implements Verdict<T> { }
        record Repair<T>(String why) implements Verdict<T> { }
        record Stop<T>(String why) implements Verdict<T> { }
    }

    /** @param inputs what the agent was called with, by the names in its {@code @V} */
    protected abstract Verdict<T> read(String reply, Map<String, Object> inputs);

    protected static <R> Optional<R> json(String reply, Class<R> type) {
        try {
            return Optional.ofNullable(STRICT.readValue(reply, type));
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    @Override
    public final OutputGuardrailResult validate(OutputGuardrailRequest request) {
        if (request.responseFromLLM().finishReason() == FinishReason.LENGTH) {
            return fatal("the reply was cut off at its limit");
        }
        String reply = Objects.requireNonNullElse(request.responseFromLLM().aiMessage().text(), "");
        return switch (read(reply, request.requestParams().variables())) {
            case Verdict.Pass<T>(T value) -> successWith(reply, value);
            case Verdict.Repair<T>(String why) -> reprompt(why, why + "\nAnswer again.");
            case Verdict.Stop<T>(String why) -> fatal(why);
        };
    }
}
